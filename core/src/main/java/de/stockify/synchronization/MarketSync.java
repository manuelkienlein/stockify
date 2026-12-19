package de.stockify.synchronization;

import de.stockify.catalog.FeedMapping;
import de.stockify.catalog.FeedRepository;
import de.stockify.catalog.InstrumentRepository;
import de.stockify.marketdata.MarketValidation;
import de.stockify.marketdata.PriceRepository;
import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.jboss.logging.Logger;

import static de.stockify.marketdata.MarketModels.InstrumentKind;
import static de.stockify.marketdata.MarketModels.PriceBatchInput;

@ApplicationScoped
public class MarketSync {
    private static final Logger LOG = Logger.getLogger(MarketSync.class);

    private static final int INITIAL_DAYS = 365;
    private static final int MAX_DAYS = 730;
    private static final int OVERLAP_DAYS = 14;

    private final PriceProvider provider;
    private final MarketDataClient remote;
    private final MarketDataImport importer;
    private final InstrumentRepository market;
    private final FeedRepository feeds;
    private final PriceRepository prices;
    private final FundamentalsImport fundamentals;
    private final InstrumentSyncStatus status;

    @Inject
    MarketSync(FeedRepository feeds, PriceRepository prices, PriceProvider provider, InstrumentRepository market,
               FundamentalsImport fundamentals, InstrumentSyncStatus status, MarketDataClient remote, MarketDataImport importer) {
        this.importer = importer;
        this.remote = remote;
        this.status = status;
        this.provider = provider;
        this.market = market;
        this.feeds = feeds;
        this.prices = prices;
        this.fundamentals = fundamentals;
    }

    boolean pricesEnabled() {
        return remote.enabled() || provider.enabled();
    }

    boolean directEnabled() {
        return provider.enabled();
    }

    Status status(String id) {
        var instrument = market.instrument(id);
        var key = MarketDataClient.Key.forInstrument(instrument.kind(), instrument.isin(), instrument.symbol());
        var mapping = feeds.mapping(id, false);
        return new Status(id, mapping == null ? null : mapping.symbol(), mapping == null ? null : mapping.source(),
                mapping == null ? null : mapping.currency(), mapping != null && mapping.fundamentals(), status.latest(id),
                remote.enabled(), key.valid(), directEnabled(), fundamentals.secEnabled());
    }

    Run runConfigured(String id, Request request) {
        if (request == null) request = new Request(null, null, null, null);
        var instrument = market.instrument(id);
        var key = MarketDataClient.Key.forInstrument(instrument.kind(), instrument.isin(), instrument.symbol());
        return run(id, request, feeds.mapping(id, false), instrument.kind(), key, null);
    }

    // A null split count means the price request succeeded but the split request is still due.
    record Checkpoint(int prices, Integer splits, LocalDate latestPriceDate) {}

    Run runPrices(FeedRepository.MarketData instrument, boolean scheduled, Checkpoint checkpoint, SyncSource source) {
        String id = instrument.id();
        var key = MarketDataClient.Key.forInstrument(instrument.kind(), instrument.isin(), instrument.symbol());
        var mapping = scheduled ? feeds.mapping(id, true) : instrument.providerSymbol() == null ? null
                : FeedMapping.of(instrument.providerSymbol(), instrument.providerCurrency(), false);
        if (scheduled && (mapping == null || !mapping.symbol().equals(instrument.providerSymbol())
                || !mapping.currency().equals(instrument.providerCurrency()))) {
            throw ApiProblem.conflict("Die Anbieterzuordnung wurde seit dem Start geändert.");
        }
        boolean reportsDue = scheduled && mapping.fundamentals() && feeds.reportsDue(id, mapping.source());
        return run(id, new Request(null, null, reportsDue, source), mapping, instrument.kind(), key, checkpoint);
    }

    private Run run(String id, Request request, FeedMapping mapping, InstrumentKind kind, MarketDataClient.Key key, Checkpoint checkpoint) {
        var source = SyncSource.resolve(request.source(), remote.enabled());
        if (source == SyncSource.DIRECT) {
            if (!directEnabled()) throw ApiProblem.conflict("Für den Kursabruf fehlt der EODHD-API-Token.");
            if (mapping == null) throw ApiProblem.conflict("Bitte zuerst EODHD-Symbol und Kurswährung speichern.");
        } else if (!key.valid()) {
            throw ApiProblem.conflict("Für Market Data fehlt die ISIN oder das Kryptokürzel.");
        }
        boolean includeFundamentals = request.includeFundamentals(mapping, kind);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        // A local EODHD mapping cannot describe coverage of other listings in Market Data.
        LocalDate lastPrice = source == SyncSource.DIRECT && request.from() == null && request.to() == null
                ? prices.latestPriceDate(id, mapping.source(), mapping.currency(), today) : null;
        Range range = range(request, lastPrice, today);
        Instant startedAt = Instant.now();
        var execution = status.start(id, range, startedAt);
        int prices = checkpoint == null ? 0 : checkpoint.prices();
        boolean splitsDue = checkpoint == null || checkpoint.splits() == null;
        int splits = splitsDue ? 0 : checkpoint.splits();
        LocalDate latest = checkpoint == null ? null : checkpoint.latestPriceDate();
        int periods = 0;
        Failure failure = null;
        String stage = "PRICES";
        try {
            if (checkpoint == null) {
                var result = fetchPrices(id, key, mapping, range, source);
                latest = result.latestPriceDate();
                prices = result.prices();
                splits = result.splits();
            }
            if (kind != InstrumentKind.CRYPTO && source == SyncSource.DIRECT && splitsDue) {
                stage = "SPLITS";
                var actions = provider.splits(id, mapping, today);
                if (!actions.isEmpty()) {
                    splits = importer.commitSplits(actions);
                }
            }
            if (includeFundamentals) {
                stage = "FUNDAMENTALS";
                periods = fundamentals.syncReports(source, id, provider.source(), mapping, today);
            }
        } catch (ProviderError error) {
            failure = new Failure(stage, error.code(), error.getMessage());
        } catch (ApiProblem exception) {
            failure = new Failure(stage, "INVALID_UPSTREAM_DATA", "Die abgerufenen Daten konnten nicht gespeichert werden.");
        } catch (RuntimeException exception) {
            LOG.errorf(exception, "Could not store %s during market sync for instrument %s", stage, id);
            failure = new Failure(stage, "STORAGE_ERROR", "Could not store market data.");
        }
        int upserted = prices + periods + splits;
        State state = failure == null
                ? (latest != null || upserted > 0 ? State.SUCCESS : State.NO_DATA)
                : (upserted == 0 ? State.FAILED : State.PARTIAL);
        var result = new Run(state, range.from(), range.to(), startedAt, Instant.now(), prices, periods, splits, failure, latest);
        status.finish(id, execution, result);
        return result;
    }

    record SeriesResult(LocalDate latestPriceDate, int prices, int splits) {}

    private SeriesResult fetchPrices(String id, MarketDataClient.Key key, FeedMapping mapping, Range range, SyncSource source) {
        if (source == SyncSource.MARKET_DATA) {
            var data = MarketDataReader.prices(remote, key, mapping, range.from(), range.to());
            var actions = MarketDataReader.splits(remote, key, id);
            return importer.commitSeries(id, data, actions);
        }
        var rows = provider.prices(mapping, range.from(), range.to());
        if (rows.isEmpty()) return new SeriesResult(null, 0, 0);
        var result = prices.importDirect(id, new PriceBatchInput(mapping.source(), mapping.currency(), rows));
        return new SeriesResult(rows.stream().map(row -> row.date()).max(LocalDate::compareTo).orElseThrow(), result.upserted(), 0);
    }

    static Range range(Request request, LocalDate latestPrice, LocalDate today) {
        LocalDate to = request.to() == null ? today : MarketValidation.calendarDate(request.to(), "To");
        LocalDate from = request.from();
        if (from == null) {
            LocalDate initial = to.minusDays(INITIAL_DAYS - 1);
            LocalDate overlap = latestPrice == null ? initial : latestPrice.minusDays(OVERLAP_DAYS - 1);
            from = overlap.isAfter(initial) ? overlap : initial;
        }
        MarketValidation.calendarDate(from, "From");
        if (to.isAfter(today) || from.isAfter(to) || from.isBefore(to.minusDays(MAX_DAYS - 1))) {
            throw ApiProblem.badRequest("Choose an inclusive price range of up to 730 days ending today or earlier.");
        }
        return new Range(from, to);
    }

    record Range(LocalDate from, LocalDate to) {}

    public record Request(LocalDate from, LocalDate to, Boolean fundamentals, SyncSource source) {
        boolean includeFundamentals(FeedMapping mapping, InstrumentKind kind) {
            boolean include = fundamentals == null ? mapping != null && mapping.fundamentals() : fundamentals;
            if (include && (mapping == null || !mapping.fundamentals() || kind != InstrumentKind.STOCK)) {
                throw ApiProblem.badRequest("Fundamentals sync is not enabled for this stock.");
            }
            return include;
        }
    }

    public enum State { RUNNING, SUCCESS, NO_DATA, PARTIAL, FAILED }

    public record Failure(String dataset, String code, String message) {}

    public record Run(
            State state,
            LocalDate from,
            LocalDate to,
            Instant startedAt,
            Instant finishedAt,
            int pricesUpserted,
            int fundamentalsUpserted,
            int splitsUpserted,
            Failure failure,
            LocalDate latestPriceDate) {}

    public record Status(String instrumentId, String symbol, String source, String quoteCurrency,
                         boolean fundamentalsEnabled, Run lastRun, boolean marketDataConfigured,
                         boolean marketDataEligible, boolean eodhdConfigured, boolean secConfigured) {}
}
