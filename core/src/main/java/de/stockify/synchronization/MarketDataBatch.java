package de.stockify.synchronization;

import de.stockify.catalog.FeedRepository;
import de.stockify.marketdata.MarketModels;
import de.stockify.marketdata.MarketValidation;
import de.stockify.marketdata.SecIdentifier;
import de.stockify.shared.ApiProblem;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jboss.logging.Logger;

@ApplicationScoped
class MarketDataBatch {
    static final String PRICE_SCHEDULE = "market-prices";
    static final String SEC_SCHEDULE = "market-sec";
    private static final Logger LOG = Logger.getLogger(MarketDataBatch.class);
    private final FeedRepository catalog;
    private final MarketSync sync;
    private final FundamentalsImport fundamentals;
    private final EodhdQuota quota;
    private final SyncJobs jobs;
    private final MarketDataPull pull;

    @Inject
    MarketDataBatch(FeedRepository catalog, MarketSync sync, FundamentalsImport fundamentals, EodhdQuota quota, SyncJobs jobs, MarketDataPull pull) {
        this.pull = pull;
        this.jobs = jobs;
        this.catalog = catalog;
        this.sync = sync;
        this.fundamentals = fundamentals;
        this.quota = quota;
    }

    Overview overview() {
        var source = pull.enabled() ? SyncSource.MARKET_DATA : SyncSource.DIRECT;
        var instruments = catalog.marketData().stream().map(instrument -> {
            var direct = Arrays.stream(Mode.values()).filter(mode -> eligible(mode, instrument)).toList();
            var defaults = source == SyncSource.DIRECT ? direct
                    : Arrays.stream(Mode.values()).filter(mode -> available(source, mode, instrument)).toList();
            return new InstrumentStatus(instrument, defaults, direct);
        }).toList();
        return new Overview(instruments, sync.directEnabled(), fundamentals.secEnabled(), quota.snapshot(), jobs.latest(),
                pull.status(), pull.nextPriceAt());
    }

    record EodhdSchedule(String instrumentId, Boolean enabled) {}

    void scheduleEodhd(EodhdSchedule request) {
        if (request == null || request.enabled() == null) throw ApiProblem.badRequest("Zeitplaneinstellung fehlt.");
        if (pull.enabled()) throw ApiProblem.conflict("Automatische Abrufe laufen über Market Data.");
        if (request.enabled() && !sync.directEnabled()) throw ApiProblem.conflict("Für EODHD fehlt der API-Token im Backend.");
        if (!catalog.schedulePrices(MarketValidation.instrumentId(request.instrumentId()), request.enabled()))
            throw ApiProblem.conflict("Bitte zuerst EODHD-Symbol und Kurswährung speichern.");
    }

    @Scheduled(identity = PRICE_SCHEDULE, cron = "${stockify.market.sync-cron}", timeZone = "UTC", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void schedulePrices() {
        if (pull.enabled()) {
            pull.schedule();
            return;
        }
        if (!sync.pricesEnabled()) return;
        schedule(Mode.PRICES, catalog.marketData().stream().filter(FeedRepository.MarketData::scheduled)
                .filter(item -> eligible(Mode.PRICES, item)).toList());
    }

    @Scheduled(identity = SEC_SCHEDULE, cron = "${stockify.market.sec-report-cron}", timeZone = "UTC", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void scheduleSecReports() {
        if (pull.enabled()) {
            pull.schedule();
            return;
        }
        if (!fundamentals.secEnabled()) return;
        var due = catalog.dueSecReports();
        if (due.isEmpty()) return;
        var instruments = catalogById();
        schedule(Mode.SEC_REPORTS, due.stream().map(instruments::get)
                .filter(item -> item != null && eligible(Mode.SEC_REPORTS, item)).toList());
    }

    private void schedule(Mode mode, List<FeedRepository.MarketData> instruments) {
        if (instruments.isEmpty()) return;
        try {
            jobs.create(mode, true, instruments, SyncSource.DIRECT);
        } catch (ApiProblem problem) {
            if (problem.status() != 409) throw problem;
            LOG.warnf("Skipping scheduled %s because another sync is running", mode);
        }
    }

    private Map<String, FeedRepository.MarketData> catalogById() {
        return catalog.marketData().stream().collect(Collectors.toMap(FeedRepository.MarketData::id, Function.identity()));
    }

    Run start(Request request) {
        if (request == null || request.mode == null || request.instrumentIds == null || request.instrumentIds.isEmpty()) {
            throw ApiProblem.badRequest("Wähle die Datenquelle und mindestens ein Instrument aus.");
        }
        Mode mode = request.mode;
        var source = SyncSource.resolve(request.source, pull.enabled());
        if (source == SyncSource.DIRECT && (mode == Mode.SEC_REPORTS ? !fundamentals.secEnabled() : !sync.directEnabled())) {
            throw ApiProblem.conflict(mode == Mode.SEC_REPORTS ? "Für SEC EDGAR fehlt eine Kontakt-E-Mail im Backend."
                    : "Für EODHD fehlt der API-Token im Backend.");
        }
        var ids = new LinkedHashSet<String>();
        request.instrumentIds.forEach(id -> ids.add(MarketValidation.instrumentId(id)));
        var catalogById = catalogById();
        var instruments = new ArrayList<FeedRepository.MarketData>();
        for (String id : ids) {
            var instrument = catalogById.get(id);
            if (instrument == null) throw ApiProblem.notFound("Ein ausgewähltes Instrument wurde nicht gefunden.");
            if (!available(source, mode, instrument)) throw ApiProblem.badRequest("Für „" + instrument.name() + "“ fehlt eine eindeutige Anbieterzuordnung.");
            instruments.add(instrument);
        }
        return jobs.get(jobs.create(mode, false, instruments, source));
    }

    private static boolean available(SyncSource source, Mode mode, FeedRepository.MarketData instrument) {
        if (source == SyncSource.DIRECT) return eligible(mode, instrument);
        if (!MarketDataClient.Key.forInstrument(instrument.kind(), instrument.isin(), instrument.symbol()).valid()) return false;
        return switch (mode) {
            case PRICES -> true;
            case SEC_REPORTS -> instrument.kind() == MarketModels.InstrumentKind.STOCK && !instrument.ambiguousSecCik();
            case EODHD_REPORTS -> instrument.kind() == MarketModels.InstrumentKind.STOCK;
        };
    }

    static boolean eligible(Mode mode, FeedRepository.MarketData instrument) {
        boolean stock = instrument.kind() == MarketModels.InstrumentKind.STOCK;
        return switch (mode) {
            case PRICES -> instrument.providerSymbol() != null;
            case EODHD_REPORTS -> stock && instrument.providerSymbol() != null;
            case SEC_REPORTS -> stock && !instrument.ambiguousSecCik() && (instrument.secCik() != null
                    || SecIdentifier.usTicker(instrument.isin(), instrument.symbol(), instrument.providerSymbol()) != null);
        };
    }

    @Scheduled(every = "3s", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void processPending() {
        var companies = new HashMap<String, ReportProvider.Download>();
        while (!Thread.currentThread().isInterrupted()) {
            var claim = jobs.claim();
            if (claim == null) return;
            var result = process(claim, companies);
            if (Thread.currentThread().isInterrupted()) return;
            if (result.retryAt() != null) {
                jobs.defer(claim, result.retryAt(), result.checkpoint());
                return;
            }
            if (!jobs.complete(claim, result.outcome(), result.stop())) return;
        }
    }

    private Result process(SyncJobs.Claim claim, Map<String, ReportProvider.Download> companies) {
        String id = claim.instrumentId();
        if (claim.interruptions() >= 3) return failed(id, "Der Abruf wurde mehrfach unterbrochen.", true);
        var instrument = catalog.findMarketData(id).orElse(null);
        var mode = claim.mode();
        var source = claim.source();
        if (source == SyncSource.MARKET_DATA && !pull.enabled()
                || source == SyncSource.DIRECT && pull.enabled() && claim.scheduled()) {
            return failed(id, "Die Abrufquelle hat sich geändert. Bitte den Abruf erneut starten.", true);
        }
        if (instrument == null || !available(source, mode, instrument)
                || (claim.scheduled() && mode == Mode.PRICES && !instrument.scheduled())
                || !claim.mappingHash().equals(SyncJobs.mappingHash(mode, instrument))) {
            return failed(id, "Die Anbieterzuordnung fehlt oder wurde seit dem Start geändert.", false);
        }
        try {
            if (mode == Mode.PRICES) {
                var result = sync.runPrices(instrument, claim.scheduled(), claim.checkpoint(), source);
                var failure = result.failure();
                if (failure != null) {
                    var error = providerFailure(id, failure.code(), failure.message());
                    if (failure.dataset().equals("FUNDAMENTALS") || failure.dataset().equals("SPLITS")) {
                        if (error.retryAt() != null) {
                            var checkpoint = new MarketSync.Checkpoint(result.pricesUpserted(),
                                    failure.dataset().equals("SPLITS") ? null : result.splitsUpserted(), result.latestPriceDate());
                            return new Result(null, false, error.retryAt(), checkpoint);
                        }
                        // A missing subscription must not prevent the remaining price downloads.
                        var partial = new Outcome(id, ItemState.FAILED, result.pricesUpserted() + result.splitsUpserted(), error.outcome().message(), result.latestPriceDate());
                        return new Result(partial, error.stop() && !failure.code().equals("ACCESS_DENIED"), null);
                    }
                    return error;
                }
                return completed(id, result.state() == MarketSync.State.SUCCESS,
                        result.pricesUpserted() + result.fundamentalsUpserted() + result.splitsUpserted(), result.latestPriceDate());
            }
            var reports = fundamentals.importReports(source, instrument, mode.provider(), companies);
            return completed(id, reports.isPresent(), reports.orElse(0), null);
        } catch (ProviderError error) {
            return providerFailure(id, error.code(), error.getMessage());
        } catch (ApiProblem error) {
            return failed(id, error.getMessage(), error.status() == 429);
        } catch (RuntimeException error) {
            LOG.errorf(error, "Market data could not be updated for instrument %s", id);
            return failed(id, "Die Daten konnten nicht gespeichert werden.", true);
        }
    }

    private static Result completed(String id, boolean received, int count, LocalDate latest) {
        return new Result(new Outcome(id, received ? ItemState.SAVED : ItemState.NO_DATA, count, null, latest), false, null);
    }

    private Result providerFailure(String id, String code, String message) {
        if (code.startsWith("MARKET_DATA_")) {
            return failed(id, message, !code.equals("MARKET_DATA_INVALID") && !code.equals("MARKET_DATA_AMBIGUOUS"));
        }
        return switch (code) {
            case "MINUTE_LIMIT" -> {
                var next = quota.snapshot().nextMinuteRequestAt();
                yield new Result(null, false, next == null ? Instant.now() : next);
            }
            case "RATE_LIMITED" -> failed(id, message, true);
            case "ACCESS_DENIED" -> failed(id, "EODHD verweigert den Zugriff. Prüfe API-Token und gebuchte Datenpakete.", true);
            case "INTERRUPTED" -> failed(id, "Der Abruf wurde unterbrochen.", true);
            case "STORAGE_ERROR" -> failed(id, "Die Daten konnten nicht gespeichert werden.", true);
            case "SYMBOL_NOT_FOUND" -> failed(id, "EODHD kennt das gespeicherte Symbol nicht.", false);
            default -> failed(id, "Der EODHD-Abruf ist fehlgeschlagen.", false);
        };
    }

    private static Result failed(String id, String message, boolean stop) {
        return new Result(new Outcome(id, ItemState.FAILED, 0, message, null), stop, null);
    }

    enum Mode {
        PRICES, SEC_REPORTS, EODHD_REPORTS;
        ProviderId provider() { return this == SEC_REPORTS ? ProviderId.SEC : ProviderId.EODHD; }
    }
    enum State { RUNNING, FINISHED, STOPPED }
    enum ItemState { SAVED, NO_DATA, FAILED }
    record Request(Mode mode, List<String> instrumentIds, SyncSource source) {}
    record InstrumentStatus(FeedRepository.MarketData instrument, List<Mode> availableModes, List<Mode> directModes) {}
    record Overview(
            List<InstrumentStatus> instruments,
            boolean eodhdConfigured,
            boolean secConfigured,
            EodhdQuota.Snapshot eodhd,
            Run latest,
            MarketDataPull.PullStatus marketData,
            Instant nextPriceAt) {}
    record Outcome(String instrumentId, ItemState state, int saved, String message, LocalDate latestPriceDate) {}
    record Run(
            UUID id,
            Mode mode,
            SyncSource source,
            State state,
            Instant startedAt,
            Instant finishedAt,
            List<String> instrumentIds,
            String currentId,
            Instant waitingUntil,
            List<Outcome> outcomes,
            String stopReason) {}
    private record Result(Outcome outcome, boolean stop, Instant retryAt, MarketSync.Checkpoint checkpoint) {
        Result(Outcome outcome, boolean stop, Instant retryAt) {
            this(outcome, stop, retryAt, null);
        }
    }
}
