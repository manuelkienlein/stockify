package de.stockify.synchronization;

import de.stockify.catalog.FeedRepository;
import de.stockify.marketdata.MarketModels;
import de.stockify.marketdata.MarketValidation;
import de.stockify.shared.ApiProblem;
import io.quarkus.scheduler.Scheduled;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jboss.logging.Logger;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

@ApplicationScoped
class MarketDataBatch {
    private static final Logger LOG = Logger.getLogger(MarketDataBatch.class);
    private final FeedRepository catalog;
    private final MarketSync sync;
    private final FundamentalsImport fundamentals;
    private final EodhdQuota quota;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            Thread.ofVirtual().name("market-data-batch").factory());
    private Progress latest;

    @Inject
    MarketDataBatch(FeedRepository catalog, MarketSync sync, FundamentalsImport fundamentals, EodhdQuota quota) {
        this.catalog = catalog;
        this.sync = sync;
        this.fundamentals = fundamentals;
        this.quota = quota;
    }

    Overview overview() {
        var instruments = catalog.marketData().stream().map(instrument -> new InstrumentStatus(instrument,
                Arrays.stream(Mode.values()).filter(mode -> eligible(mode, instrument)).toList())).toList();
        return new Overview(instruments, sync.pricesEnabled(), fundamentals.secEnabled(), quota.snapshot(), latest());
    }

    synchronized Run latest() {
        return latest == null ? null : latest.snapshot();
    }

    @Scheduled(cron = "${stockify.market.sec-report-cron:off}", timeZone = "UTC", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    synchronized void scheduleSecReports() {
        if (!fundamentals.secEnabled() || latest != null && latest.state == State.RUNNING) return;
        var due = catalog.dueSecReports();
        if (!due.isEmpty()) start(new Request(Mode.SEC_REPORTS, due));
    }

    synchronized Run start(Request request) {
        if (latest != null && latest.state == State.RUNNING) {
            throw ApiProblem.conflict("Es läuft bereits ein Sammelabruf.");
        }
        if (request == null || request.mode == null || request.instrumentIds == null || request.instrumentIds.isEmpty()) {
            throw ApiProblem.badRequest("Wähle die Datenquelle und mindestens ein Instrument aus.");
        }
        Mode mode = request.mode;
        if (mode == Mode.SEC_REPORTS ? !fundamentals.secEnabled() : !sync.pricesEnabled()) {
            throw ApiProblem.conflict(mode == Mode.SEC_REPORTS ? "Für SEC EDGAR fehlt eine Kontakt-E-Mail im Backend."
                    : "Für EODHD fehlt der API-Token im Backend.");
        }
        var ids = new LinkedHashSet<String>();
        request.instrumentIds.forEach(id -> ids.add(MarketValidation.instrumentId(id)));
        var catalogById = catalog.marketData().stream().collect(Collectors.toMap(FeedRepository.MarketData::id, Function.identity()));
        var instruments = new ArrayList<FeedRepository.MarketData>();
        for (String id : ids) {
            var instrument = catalogById.get(id);
            if (instrument == null) throw ApiProblem.notFound("Ein ausgewähltes Instrument wurde nicht gefunden.");
            if (!eligible(mode, instrument)) throw ApiProblem.badRequest("Für „" + instrument.name() + "“ fehlt eine eindeutige Anbieterzuordnung.");
            instruments.add(instrument);
        }
        var progress = new Progress(mode, List.copyOf(ids));
        worker.submit(() -> execute(progress, instruments));
        latest = progress;
        return progress.snapshot();
    }

    static boolean eligible(Mode mode, FeedRepository.MarketData instrument) {
        boolean stock = instrument.kind() == MarketModels.InstrumentKind.STOCK;
        return switch (mode) {
            case PRICES -> instrument.providerSymbol() != null;
            case EODHD_REPORTS -> stock && instrument.providerSymbol() != null;
            case SEC_REPORTS -> stock && !instrument.ambiguousSecCik() && (instrument.secCik() != null
                    || FundamentalsImport.usTicker(instrument.isin(), instrument.symbol(), instrument.providerSymbol()) != null);
        };
    }

    private void execute(Progress progress, List<FeedRepository.MarketData> instruments) {
        String stopReason = null;
        try {
            var companies = new HashMap<String, SecEdgarClient.CompanyReports>();
            for (var instrument : instruments) {
                synchronized (this) {
                    progress.currentId = instrument.id();
                }
                var result = fetch(progress.mode, instrument, companies);
                while (result.retryAt != null) {
                    synchronized (this) {
                        progress.waitingUntil = result.retryAt;
                    }
                    Thread.sleep(Math.max(25, result.retryAt.toEpochMilli() - System.currentTimeMillis() + 25));
                    result = fetch(progress.mode, instrument, companies);
                }
                synchronized (this) {
                    progress.waitingUntil = null;
                    progress.outcomes.add(result.outcome);
                }
                if (result.stop) {
                    stopReason = result.outcome.message;
                    break;
                }
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            stopReason = "Der Sammelabruf wurde unterbrochen.";
        } catch (RuntimeException error) {
            LOG.error("Market data batch could not continue", error);
            stopReason = "Der Sammelabruf konnte nicht fortgesetzt werden.";
        } finally {
            synchronized (this) {
                progress.currentId = null;
                progress.waitingUntil = null;
                progress.stopReason = stopReason;
                progress.finishedAt = Instant.now();
                progress.state = stopReason == null ? State.FINISHED : State.STOPPED;
            }
        }
    }

    private Result fetch(Mode mode, FeedRepository.MarketData instrument, Map<String, SecEdgarClient.CompanyReports> companies) {
        String id = instrument.id();
        try {
            if (mode == Mode.PRICES) {
                var result = sync.runPrices(id);
                if (result.failure() != null) return providerFailure(id, result.failure().code(), result.failure().message());
                return saved(id, result.pricesUpserted());
            }
            var provider = mode == Mode.SEC_REPORTS ? FundamentalsImport.Provider.SEC : FundamentalsImport.Provider.EODHD;
            var reports = fundamentals.importReports(instrument, provider, companies);
            if (reports.isEmpty()) return saved(id, 0);
            return new Result(new Outcome(id, ItemState.SAVED, reports.getAsInt(), null), false, null);
        } catch (EodhdClient.ProviderError error) {
            return providerFailure(id, error.code(), error.getMessage());
        } catch (ApiProblem error) {
            return failed(id, error.getMessage(), error.status() == 429);
        } catch (RuntimeException error) {
            LOG.errorf(error, "Market data could not be updated for instrument %s", id);
            return failed(id, "Die Daten konnten nicht gespeichert werden.", true);
        }
    }

    private static Result saved(String id, int count) {
        return new Result(new Outcome(id, count == 0 ? ItemState.NO_DATA : ItemState.SAVED, count, null), false, null);
    }

    private Result providerFailure(String id, String code, String message) {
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
        return new Result(new Outcome(id, ItemState.FAILED, 0, message), stop, null);
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }

    enum Mode { PRICES, SEC_REPORTS, EODHD_REPORTS }
    @Schema(name = "BatchState")
    enum State { RUNNING, FINISHED, STOPPED }
    enum ItemState { SAVED, NO_DATA, FAILED }
    @Schema(name = "BatchRequest")
    record Request(Mode mode, List<String> instrumentIds) {}
    record InstrumentStatus(FeedRepository.MarketData instrument, List<Mode> availableModes) {}
    record Overview(
            List<InstrumentStatus> instruments,
            boolean eodhdConfigured,
            boolean secConfigured,
            EodhdQuota.Snapshot eodhd,
            @Schema(nullable = true) Run latest) {}
    record Outcome(String instrumentId, ItemState state, int saved, @Schema(nullable = true) String message) {}
    @Schema(name = "BatchRun")
    record Run(
            Mode mode,
            State state,
            Instant startedAt,
            @Schema(nullable = true) Instant finishedAt,
            List<String> instrumentIds,
            @Schema(nullable = true) String currentId,
            @Schema(nullable = true) Instant waitingUntil,
            List<Outcome> outcomes,
            @Schema(nullable = true) String stopReason) {}
    private record Result(Outcome outcome, boolean stop, Instant retryAt) {}

    private static final class Progress {
        final Mode mode;
        final List<String> instrumentIds;
        final Instant startedAt = Instant.now();
        final List<Outcome> outcomes = new ArrayList<>();
        State state = State.RUNNING;
        Instant finishedAt;
        Instant waitingUntil;
        String currentId;
        String stopReason;

        Progress(Mode mode, List<String> instrumentIds) {
            this.mode = mode;
            this.instrumentIds = instrumentIds;
        }

        Run snapshot() {
            return new Run(mode, state, startedAt, finishedAt, instrumentIds, currentId, waitingUntil, List.copyOf(outcomes), stopReason);
        }
    }
}
