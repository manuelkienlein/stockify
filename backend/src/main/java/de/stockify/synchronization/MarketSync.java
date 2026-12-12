package de.stockify.synchronization;

import de.stockify.catalog.CatalogService;
import de.stockify.catalog.FeedMapping;
import de.stockify.catalog.FeedRepository;
import de.stockify.catalog.InstrumentRepository;
import de.stockify.fundamentals.FundamentalsStore;
import de.stockify.marketdata.MarketValidation;
import de.stockify.marketdata.PriceRepository;
import de.stockify.shared.ApiProblem;
import de.stockify.synchronization.EodhdClient.ProviderError;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

import static de.stockify.marketdata.MarketModels.FundamentalsBatchInput;
import static de.stockify.marketdata.MarketModels.InstrumentKind;
import static de.stockify.marketdata.MarketModels.PriceBatchInput;

@ApplicationScoped
public class MarketSync {
    private static final Logger LOG = Logger.getLogger(MarketSync.class);

    private static final Duration FUNDAMENTALS_INTERVAL = Duration.ofDays(7);
    private static final int INITIAL_DAYS = 365;
    private static final int MAX_DAYS = 730;
    private static final int OVERLAP_DAYS = 14;
    private static final int MAX_MAPPINGS = 50;

    private final EodhdClient provider;
    private final InstrumentRepository market;
    private final CatalogService catalog;
    private final FeedRepository feeds;
    private final PriceRepository prices;
    private final FundamentalsStore fundamentals;
    private final String token;
    private final byte[] syncKey;
    private final Map<String, FeedMapping> mappings;
    private final Set<String> running = ConcurrentHashMap.newKeySet();
    private final Map<String, Run> latest = new ConcurrentHashMap<>();
    private final Map<String, Instant> scheduledFundamentals = new ConcurrentHashMap<>();

    @Inject
    MarketSync(CatalogService catalog, FeedRepository feeds, PriceRepository prices,
               EodhdClient provider, InstrumentRepository market, FundamentalsStore fundamentals,
               @ConfigProperty(name = "stockify.market.eodhd-token") Optional<String> token,
               @ConfigProperty(name = "stockify.market.sync-key") Optional<String> syncKey,
               @ConfigProperty(name = "stockify.market.mappings") Optional<String> mappings) {
        this.provider = provider;
        this.market = market;
        this.catalog = catalog;
        this.feeds = feeds;
        this.prices = prices;
        this.fundamentals = fundamentals;
        this.token = token.orElse("").strip();
        this.syncKey = syncKey.orElse("").strip().getBytes(StandardCharsets.UTF_8);
        this.mappings = parseMappings(mappings.orElse(""));
    }

    void seedMappings(@jakarta.enterprise.event.Observes io.quarkus.runtime.StartupEvent event) {
        feeds.seedMappings(mappings);
    }

    boolean manualEnabled() {
        return pricesEnabled() && syncKey.length > 0;
    }

    boolean pricesEnabled() {
        return !token.isEmpty();
    }

    boolean authorized(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return false;
        }
        return MessageDigest.isEqual(syncKey, authorization.substring(7).getBytes(StandardCharsets.UTF_8));
    }

    Status status(String id) {
        FeedMapping mapping = mapping(id);
        market.instrument(id);
        return new Status(id, mapping.symbol(), mapping.source(), mapping.currency(), mapping.fundamentals(), latest.get(id));
    }

    Run runConfigured(String id) {
        if (token.isEmpty()) throw ApiProblem.conflict("Für den Kursabruf fehlt der EODHD-API-Token.");
        var mapping = mapping(id);
        return run(id, new Request(null, null, mapping.fundamentals()), mapping);
    }

    Run runPrices(String id) {
        if (!pricesEnabled()) throw ApiProblem.conflict("Für den Kursabruf fehlt der EODHD-API-Token.");
        var profile = catalog.profile(id);
        if (profile.providerSymbol() == null) throw ApiProblem.conflict("Für dieses Instrument fehlt ein EODHD-Symbol.");
        return run(id, new Request(null, null, false), FeedMapping.of(profile.providerSymbol(), profile.quoteCurrency(), false));
    }

    Run run(String id, Request request) {
        return run(id, request, mapping(id));
    }

    private Run run(String id, Request request, FeedMapping mapping) {
        var instrument = market.instrument(id);
        if (request.fundamentals() && (!mapping.fundamentals() || instrument.kind() != InstrumentKind.STOCK)) {
            throw ApiProblem.badRequest("Fundamentals sync is not enabled for this stock.");
        }
        if (!running.add(id)) {
            throw ApiProblem.conflict("A market sync is already running for this instrument.");
        }
        try {
            LocalDate today = LocalDate.now(ZoneOffset.UTC);
            LocalDate lastPrice = request.from() == null && request.to() == null
                    ? prices.latestPriceDate(id, mapping.source(), mapping.currency(), today) : null;
            Range range = range(request, lastPrice, today);
            return fetchAndSave(id, mapping, range, request.fundamentals(), today);
        } finally {
            running.remove(id);
        }
    }

    private Run fetchAndSave(String id, FeedMapping mapping, Range range, boolean includeFundamentals, LocalDate today) {
        Instant startedAt = Instant.now();
        latest.put(id, new Run(State.RUNNING, range.from(), range.to(), startedAt, null, 0, 0, null));
        int prices = 0;
        int periods = 0;
        Failure failure = null;
        String stage = "PRICES";
        try {
            var priceRows = provider.prices(token, mapping, range.from(), range.to());
            if (!priceRows.isEmpty()) {
                prices = this.prices.upsertPrices(id, new PriceBatchInput(mapping.source(), mapping.currency(), priceRows)).upserted();
            }
            if (includeFundamentals) {
                stage = "FUNDAMENTALS";
                var financialRows = provider.fundamentals(token, mapping, today);
                if (!financialRows.isEmpty()) {
                    periods = fundamentals.importPeriods(id, new FundamentalsBatchInput(mapping.source(), financialRows)).upserted();
                }
            }
        } catch (ProviderError error) {
            failure = new Failure(stage, error.code(), error.getMessage());
        } catch (ApiProblem exception) {
            failure = new Failure(stage, "INVALID_UPSTREAM_DATA", "EODHD returned data that could not be stored.");
        } catch (RuntimeException exception) {
            LOG.errorf(exception, "Could not store %s during market sync for instrument %s", stage, id);
            failure = new Failure(stage, "STORAGE_ERROR", "Could not store market data.");
        }
        int upserted = prices + periods;
        State state = failure == null
                ? (upserted == 0 ? State.NO_DATA : State.SUCCESS)
                : (upserted == 0 ? State.FAILED : State.PARTIAL);
        var result = new Run(state, range.from(), range.to(), startedAt, Instant.now(), prices, periods, failure);
        latest.put(id, result);
        return result;
    }

    @Scheduled(cron = "${stockify.market.sync-cron:off}", timeZone = "UTC", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void runScheduled() {
        if (token.isEmpty()) return;
        for (var entry : feeds.activeMappings().entrySet()) {
            String id = entry.getKey();
            FeedMapping mapping = entry.getValue();
            Instant now = Instant.now();
            Instant lastFundamentals = scheduledFundamentals.get(id);
            boolean includeFundamentals = mapping.fundamentals()
                    && (lastFundamentals == null || Duration.between(lastFundamentals, now).compareTo(FUNDAMENTALS_INTERVAL) >= 0);
            try {
                var result = run(id, new Request(null, null, includeFundamentals), mapping);
                var failure = result.failure();
                if (includeFundamentals && failure == null) {
                    scheduledFundamentals.put(id, now);
                }
                if (failure != null) {
                    LOG.warnf("Scheduled market sync for instrument %s: %s (%s)", id, failure.code(), failure.dataset());
                    if (failure.code().equals("RATE_LIMITED") || failure.code().equals("MINUTE_LIMIT") || failure.code().equals("INTERRUPTED")
                            || (failure.code().equals("ACCESS_DENIED") && failure.dataset().equals("PRICES"))) {
                        break;
                    }
                }
            } catch (ApiProblem exception) {
                LOG.warnf("Scheduled market sync skipped for instrument %s: %s", id, exception.getMessage());
            } catch (RuntimeException exception) {
                LOG.errorf(exception, "Scheduled market sync failed for instrument %s", id);
            }
        }
    }

    private FeedMapping mapping(String id) {
        FeedMapping mapping = feeds.activeMappings().get(id);
        if (mapping == null) {
            throw ApiProblem.notFound("This instrument has no configured EODHD mapping.");
        }
        return mapping;
    }

    static Map<String, FeedMapping> parseMappings(String input) {
        if (input.isBlank()) return Map.of();
        Map<String, FeedMapping> mappings = new LinkedHashMap<>();
        for (String item : input.split(",", -1)) {
            String[] pair = item.strip().split("=", -1);
            if (pair.length != 2 || mappings.size() >= MAX_MAPPINGS) throw mappingError();
            String id;
            String currency;
            String[] parts = pair[1].strip().split(":", -1);
            if (parts.length < 2 || parts.length > 3 || (parts.length == 3 && !parts[2].strip().equals("fundamentals"))) {
                throw mappingError();
            }
            FeedMapping validated;
            String symbol = parts[0].strip().toUpperCase(Locale.ROOT);

            try {
                id = MarketValidation.instrumentId(pair[0]);
                String denomination = parts[1].strip();
                currency = MarketValidation.currency(denomination.equals("GBp") ? "GBX" : denomination);
                validated = FeedMapping.of(symbol, currency, parts.length == 3);
            } catch (ApiProblem exception) {
                throw mappingError();
            }
            if (mappings.putIfAbsent(id, validated) != null) {
                throw mappingError();
            }
        }
        return Collections.unmodifiableMap(mappings);
    }

    private static IllegalStateException mappingError() {
        return new IllegalStateException("Configure up to 50 unique EODHD mappings as instrument-id=SYMBOL.EXCHANGE:CURRENCY[:fundamentals].");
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

    public record Request(LocalDate from, LocalDate to, boolean fundamentals) {}

    public enum State { RUNNING, SUCCESS, NO_DATA, PARTIAL, FAILED }

    public record Failure(String dataset, String code, String message) {}

    public record Run(
            State state,
            LocalDate from,
            LocalDate to,
            Instant startedAt,
            @Schema(nullable = true) Instant finishedAt,
            int pricesUpserted,
            int fundamentalsUpserted,
            @Schema(nullable = true) Failure failure) {}

    public record Status(String instrumentId, String symbol, String source, String quoteCurrency,
                         boolean fundamentalsEnabled, Run lastRun) {}
}
