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

    Status status(String id) {
        FeedMapping mapping = mapping(id);
        return new Status(id, mapping.symbol(), mapping.source(), mapping.currency(), mapping.fundamentals(), status.latest(id));
    }

    Run runConfigured(String id, Request request) {
        requirePrices();
        var mapping = mapping(id);
        var instrument = market.instrument(id);
        var key = MarketDataClient.Key.forInstrument(instrument.kind(), instrument.isin(), instrument.symbol());
        return run(id, request == null ? new Request(null, null, null) : request, mapping, instrument.kind(), key, null);
    }

    private void requirePrices() {
        if (!pricesEnabled()) throw ApiProblem.conflict("Für den Kursabruf fehlt der EODHD-API-Token.");
    }

    // A null split count means the price request succeeded but the split request is still due.
    record Checkpoint(int prices, Integer splits) {}

    Run runPrices(FeedRepository.MarketData instrument, boolean scheduled, Checkpoint checkpoint) {
        requirePrices();
        String id = instrument.id();
        var key = MarketDataClient.Key.forInstrument(instrument.kind(), instrument.isin(), instrument.symbol());
        if (remote.enabled() && !scheduled && instrument.providerSymbol() == null) {
            LocalDate today = LocalDate.now(ZoneOffset.UTC);
            return fetchAndSave(id, null, range(new Request(null, null, false), null, today),
                    false, today, key, false, checkpoint);
        }
        var mapping = scheduled ? mapping(id)
                : FeedMapping.of(instrument.providerSymbol(), instrument.providerCurrency(), false);
        if (!mapping.symbol().equals(instrument.providerSymbol()) || !mapping.currency().equals(instrument.providerCurrency())) {
            throw ApiProblem.conflict("Die Anbieterzuordnung wurde seit dem Start geändert.");
        }
        boolean reportsDue = mapping.fundamentals() && feeds.reportsDue(id, mapping.source());
        return run(id, new Request(null, null, reportsDue), mapping, instrument.kind(), key, checkpoint);
    }

    private Run run(String id, Request request, FeedMapping mapping, InstrumentKind kind, MarketDataClient.Key key, Checkpoint checkpoint) {
        boolean includeFundamentals = request.includeFundamentals(mapping, kind);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        // A local BTC/EUR quote says nothing about the coverage of BTC/USD in Market Data.
        boolean remoteCoin = remote.enabled() && key.assetCode() != null;
        LocalDate lastPrice = !remoteCoin && request.from() == null && request.to() == null
                ? prices.latestPriceDate(id, mapping.source(), mapping.currency(), today) : null;
        return fetchAndSave(id, mapping, range(request, lastPrice, today), includeFundamentals, today, key, kind != InstrumentKind.CRYPTO, checkpoint);
    }

    private Run fetchAndSave(String id, FeedMapping mapping, Range range, boolean includeFundamentals,
                             LocalDate today, MarketDataClient.Key key, boolean security, Checkpoint checkpoint) {
        Instant startedAt = Instant.now();
        var execution = status.start(id, range, startedAt);
        int prices = checkpoint == null ? 0 : checkpoint.prices();
        boolean splitsDue = checkpoint == null || checkpoint.splits() == null;
        int splits = splitsDue ? 0 : checkpoint.splits();
        boolean received = prices > 0 || splits > 0;
        int periods = 0;
        Failure failure = null;
        String stage = "PRICES";
        try {
            if (checkpoint == null) {
                var result = fetchPrices(id, key, mapping, range);
                received = result.received();
                prices = result.prices();
                splits = result.splits();
            }
            if (security && !remote.enabled() && splitsDue) {
                stage = "SPLITS";
                var actions = provider.splits(id, mapping, today);
                if (!actions.isEmpty()) {
                    splits = importer.commitSplits(actions);
                    received = true;
                }
            }
            if (includeFundamentals) {
                stage = "FUNDAMENTALS";
                periods = fundamentals.syncReports(id, provider.source(), mapping, today);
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
                ? (received || periods > 0 ? State.SUCCESS : State.NO_DATA)
                : (upserted == 0 ? State.FAILED : State.PARTIAL);
        var result = new Run(state, range.from(), range.to(), startedAt, Instant.now(), prices, periods, splits, failure);
        status.finish(id, execution, result);
        return result;
    }

    record SeriesResult(boolean received, int prices, int splits) {}

    private SeriesResult fetchPrices(String id, MarketDataClient.Key key, FeedMapping mapping, Range range) {
        if (remote.enabled()) {
            var data = MarketDataReader.prices(remote, key, mapping, range.from(), range.to());
            var actions = MarketDataReader.splits(remote, key, id);
            return importer.commitSeries(id, data, actions);
        }
        var rows = provider.prices(mapping, range.from(), range.to());
        if (rows.isEmpty()) return new SeriesResult(false, 0, 0);
        var result = prices.upsertPrices(id, new PriceBatchInput(mapping.source(), mapping.currency(), rows));
        return new SeriesResult(true, result.upserted(), 0);
    }

    private FeedMapping mapping(String id) {
        FeedMapping mapping = feeds.activeMapping(id);
        if (mapping == null) {
            throw ApiProblem.notFound("This instrument has no configured EODHD mapping.");
        }
        return mapping;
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

    public record Request(LocalDate from, LocalDate to, Boolean fundamentals) {
        boolean includeFundamentals(FeedMapping mapping, InstrumentKind kind) {
            boolean include = fundamentals == null ? mapping.fundamentals() : fundamentals;
            if (include && (!mapping.fundamentals() || kind != InstrumentKind.STOCK)) {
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
            Failure failure) {}

    public record Status(String instrumentId, String symbol, String source, String quoteCurrency,
                         boolean fundamentalsEnabled, Run lastRun) {}
}
