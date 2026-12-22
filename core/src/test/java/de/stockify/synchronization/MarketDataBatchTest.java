package de.stockify.synchronization;

import de.stockify.catalog.FeedRepository;
import de.stockify.catalog.FeedRepository.MarketData;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static de.stockify.marketdata.MarketModels.InstrumentKind.STOCK;
import static de.stockify.synchronization.MarketDataBatch.*;
import static org.junit.jupiter.api.Assertions.*;

class MarketDataBatchTest {
    private static final Instant RETRY = Instant.parse("2026-01-02T03:04:05Z");
    private static final MarketData STOCK_DATA = stock("TEST.US");
    private final MarketDataPull direct = new MarketDataPull(null, null, null, null, false) {
        @Override boolean enabled() { return false; }
    };
    private final Jobs jobs = new Jobs();
    private final FeedRepository catalog = new FeedRepository(null) {
        @Override public Optional<MarketData> findMarketData(String id) { return Optional.of(STOCK_DATA); }
    };

    @Test
    void addingEntriesOnlyImportsNewKeysAndRemovingThemNeverStartsAPull() {
        var paused = MarketDataSelection.paused();
        var first = new MarketDataSelection(false, MarketDataSelection.Dataset.ALL,
                List.of("US0231351067"), List.of("EUR/USD"), List.of("EUR"));
        var both = new MarketDataSelection(false, MarketDataSelection.Dataset.ALL,
                List.of("US0231351067", "crypto:BTC"), List.of("EUR/USD", "EUR/GBP"), List.of("EUR", "GBP"));
        var all = new MarketDataSelection(true, MarketDataSelection.Dataset.ALL, List.of(), List.of(), List.of());
        assertEquals(first, first.additionsSince(paused));
        assertEquals(new MarketDataSelection(false, MarketDataSelection.Dataset.ALL,
                List.of("crypto:BTC"), List.of("EUR/GBP"), List.of("GBP")), both.additionsSince(first));
        assertEquals(all, all.additionsSince(both));
        assertTrue(first.additionsSince(all).empty());
        assertTrue(first.additionsSince(both).empty());
        assertTrue(first.additionsSince(first).empty());
        assertTrue(paused.additionsSince(both).empty());
        assertEquals(first, first.additionsSince(new MarketDataSelection(false, MarketDataSelection.Dataset.PRICES,
                first.instruments(), List.of(), List.of())));
    }

    @Test
    void automaticDirectPricesRequireAnExplicitMappingAndNeverReplaceAnActiveMarketDataConnection() {
        var feeds = new FeedRepository(null) {
            boolean scheduled;
            @Override public boolean schedulePrices(String id, boolean enabled) {
                if (!id.equals("test")) return false;
                scheduled = enabled;
                return true;
            }
        };
        var sync = new MarketSync(null, null, null, null, null, null, null, null) {
            boolean enabled;
            @Override boolean directEnabled() { return enabled; }
        };
        var batch = new MarketDataBatch(feeds, sync, null, null, jobs, direct);
        var enable = new EodhdSchedule("test", true);
        assertThrows(de.stockify.shared.ApiProblem.class, () -> batch.scheduleEodhd(enable));
        sync.enabled = true;
        assertThrows(de.stockify.shared.ApiProblem.class, () -> batch.scheduleEodhd(new EodhdSchedule("missing", true)));
        batch.scheduleEodhd(enable);
        assertTrue(feeds.scheduled);
        sync.enabled = false;
        batch.scheduleEodhd(new EodhdSchedule("test", false));
        assertFalse(feeds.scheduled);
        sync.enabled = true;
        var remote = new MarketDataPull(null, null, null, null, true) {
            @Override boolean enabled() { return true; }
        };
        var connected = new MarketDataBatch(feeds, sync, null, null, jobs, remote);
        assertThrows(de.stockify.shared.ApiProblem.class, () -> connected.scheduleEodhd(enable));
        assertFalse(feeds.scheduled);
    }

    @Test
    void bothSchedulesUseTheCatalogQueueWhenMarketDataIsEnabled() {
        var remote = new MarketDataPull(null, null, null, null, true) {
            int scheduled;
            @Override boolean enabled() { return true; }
            @Override void schedule() { scheduled++; }
        };
        var batch = new MarketDataBatch(null, null, null, null, jobs, remote);
        batch.schedulePrices();
        assertEquals(1, remote.scheduled);
        batch.scheduleSecReports();
        assertEquals(2, remote.scheduled);
    }

    @Test
    void priceLookupByIsinKeepsAmbiguousAndUnchangedOutcomesSeparateWithoutStoppingTheBatch() {
        var instrument = stock(null);
        assertFalse(MarketDataBatch.eligible(Mode.PRICES, instrument));
        var imported = new FeedRepository(null) {
            @Override public Optional<MarketData> findMarketData(String id) { return Optional.of(instrument); }
        };
        var remote = new MarketDataPull(null, null, null, null, false) {
            @Override boolean enabled() { return true; }
        };
        var sync = new MarketSync(null, null, null, null, null, null, null, null) {
            @Override Run runPrices(MarketData item, boolean scheduled, MarketSync.Checkpoint checkpoint, SyncSource source) {
                assertFalse(scheduled);
                assertNull(item.providerSymbol());
                return result;
            }
            Run result;
        };
        var batch = new MarketDataBatch(imported, sync, null, null, jobs, remote);
        var pending = new SyncJobs.Claim(UUID.randomUUID(), UUID.randomUUID(), Mode.PRICES, SyncSource.MARKET_DATA, false,
                instrument.id(), SyncJobs.mappingHash(Mode.PRICES, instrument), 0, null);
        jobs.pending = pending;
        var failure = new MarketSync.Failure("PRICES", "MARKET_DATA_AMBIGUOUS", "Mehrere Kursreihen");
        sync.result = new MarketSync.Run(MarketSync.State.FAILED, null, null, null, null, 0, 0, 0, failure, null);
        batch.processPending();
        assertEquals(new Outcome("test", ItemState.FAILED, 0, failure.message(), null), jobs.outcome);
        assertFalse(jobs.stopped);
        jobs.pending = pending;
        sync.result = new MarketSync.Run(MarketSync.State.SUCCESS, null, null, null, null, 0, 0, 0, null, null);
        batch.processPending();
        assertEquals(new Outcome("test", ItemState.SAVED, 0, null, null), jobs.outcome);
        jobs.pending = pending;
        sync.result = new MarketSync.Run(MarketSync.State.NO_DATA, null, null, null, null, 0, 0, 0, null, null);
        batch.processPending();
        assertEquals(new Outcome("test", ItemState.NO_DATA, 0, null, null), jobs.outcome);
    }

    @Test
    void manualBatchPersistsTheResolvedRouteAndRequiresLocalCredentialsForDirectAccess() {
        var remote = new MarketDataPull(null, null, null, null, false) {
            @Override boolean enabled() { return true; }
        };
        var sync = new MarketSync(null, null, null, null, null, null, null, null) {
            boolean enabled;
            @Override boolean directEnabled() { return enabled; }
        };
        var data = new FeedRepository(null) {
            @Override public List<MarketData> marketData() { return List.of(STOCK_DATA, stockWithoutFeed); }
            final MarketData stockWithoutFeed = new MarketData("other", "Other", "OTHER", "US0000000002", STOCK,
                    null, null, false, null, null, null, null, null, false, null);
        };
        var queue = new Jobs() {
            SyncSource recorded;
            @Override UUID create(Mode mode, boolean scheduled, List<MarketData> instruments, SyncSource source) {
                assertFalse(scheduled);
                recorded = source;
                return UUID.randomUUID();
            }
            @Override Run get(UUID id) { return null; }
        };
        var reports = new FundamentalsImport(null, null, null, null) {
            boolean configured;
            @Override boolean secEnabled() { return configured; }
        };
        var batch = new MarketDataBatch(data, sync, reports, null, queue, remote);
        var all = List.of("test", "other");
        batch.start(new Request(Mode.PRICES, all, null));
        assertEquals(SyncSource.MARKET_DATA, queue.recorded);
        var directRequest = new Request(Mode.PRICES, List.of("test"), SyncSource.DIRECT);
        assertEquals(409, assertThrows(de.stockify.shared.ApiProblem.class, () -> batch.start(directRequest)).status());
        sync.enabled = true;
        assertThrows(de.stockify.shared.ApiProblem.class, () -> batch.start(new Request(Mode.PRICES, all, SyncSource.DIRECT)));
        var sec = new Request(Mode.SEC_REPORTS, all, SyncSource.DIRECT);
        assertEquals(409, assertThrows(de.stockify.shared.ApiProblem.class, () -> batch.start(sec)).status());
        batch.start(new Request(Mode.SEC_REPORTS, all, null));
        assertEquals(SyncSource.MARKET_DATA, queue.recorded);
        reports.configured = true;
        batch.start(sec);
        assertEquals(SyncSource.DIRECT, queue.recorded);
        batch.start(directRequest);
        assertEquals(SyncSource.DIRECT, queue.recorded);
        batch.start(new Request(Mode.EODHD_REPORTS, List.of("test"), null));
        assertEquals(SyncSource.MARKET_DATA, queue.recorded);
    }

    @Test
    void workerUsesExplicitSecSourceEvenWithoutAnEodhdFeed() {
        var remote = new MarketDataPull(null, null, null, null, false) {
            @Override boolean enabled() { return true; }
        };
        var stock = stock(null);
        var catalog = new FeedRepository(null) {
            @Override public Optional<MarketData> findMarketData(String id) { return Optional.of(stock); }
        };
        var reports = new FundamentalsImport(null, null, null, null) {
            @Override OptionalInt importReports(SyncSource source, MarketData instrument, ProviderId provider,
                                                Map<String, ReportProvider.Download> companies) {
                assertEquals(SyncSource.DIRECT, source);
                assertEquals(ProviderId.SEC, provider);
                return OptionalInt.of(2);
            }
        };
        jobs.pending = new SyncJobs.Claim(UUID.randomUUID(), UUID.randomUUID(), Mode.SEC_REPORTS, SyncSource.DIRECT,
                false, stock.id(), SyncJobs.mappingHash(Mode.SEC_REPORTS, stock), 0, null);
        new MarketDataBatch(catalog, null, reports, null, jobs, remote).processPending();
        assertEquals(new Outcome("test", ItemState.SAVED, 2, null, null), jobs.outcome);
    }

    @Test
    void losingMarketDataConfigurationCannotRedirectAQueuedJobToEodhd() {
        jobs.pending = new SyncJobs.Claim(UUID.randomUUID(), UUID.randomUUID(), Mode.PRICES, SyncSource.MARKET_DATA,
                false, "test", SyncJobs.mappingHash(Mode.PRICES, STOCK_DATA), 0, null);
        new MarketDataBatch(catalog, null, null, null, jobs, direct).processPending();
        assertTrue(jobs.stopped);
        assertTrue(jobs.outcome.message().contains("Abrufquelle"));
    }

    @Test
    void changedMappingFailsWithoutUsingTheNewSymbol() {
        jobs.pending = claim(stock("OTHER.US"), 1, null);
        new MarketDataBatch(catalog, null, null, null, jobs, direct).processPending();
        assertEquals(ItemState.FAILED, jobs.outcome.state());
        assertTrue(jobs.outcome.message().contains("Anbieterzuordnung"));
        assertFalse(jobs.stopped);
    }

    @Test
    void repeatedCrashesStopTheRunBeforeTheNextNetworkRequest() {
        jobs.pending = claim(STOCK_DATA, 3, null);
        new MarketDataBatch(null, null, null, null, jobs, direct).processPending();
        assertTrue(jobs.stopped);
        assertEquals(ItemState.FAILED, jobs.outcome.state());
    }

    @Test
    void minuteLimitsResumeWithSplitsThenReportsWithoutDoubleCounting() {
        var quota = new EodhdQuota(null, 20, 1) {
            @Override Snapshot snapshot() { return new Snapshot(20, 19, 1, 1, null, null, RETRY, 1, 10); }
        };
        var sync = new MarketSync(null, null, null, null, null, null, null, null) {
            @Override Run runPrices(MarketData instrument, boolean scheduled, MarketSync.Checkpoint checkpoint, SyncSource source) {
                assertTrue(scheduled);
                if (checkpoint == null) {
                    var failure = new Failure("SPLITS", "MINUTE_LIMIT", "Wait");
                    return new Run(State.PARTIAL, null, null, null, null, 27, 0, 0, failure, null);
                }
                if (checkpoint.splits() == null) {
                    var failure = new Failure("FUNDAMENTALS", "MINUTE_LIMIT", "Wait");
                    return new Run(State.PARTIAL, null, null, null, null, checkpoint.prices(), 0, 1, failure, null);
                }
                assertEquals(new MarketSync.Checkpoint(27, 1, null), checkpoint);
                return new Run(State.SUCCESS, null, null, null, null, checkpoint.prices(), 2, checkpoint.splits(), null, null);
            }
        };
        jobs.pending = claim(STOCK_DATA, 0, null);
        new MarketDataBatch(catalog, sync, null, quota, jobs, direct).processPending();
        assertEquals(RETRY, jobs.waiting);
        assertEquals(new MarketSync.Checkpoint(27, null, null), jobs.checkpoint);
        assertNull(jobs.outcome);
        jobs.pending = claim(STOCK_DATA, 0, jobs.checkpoint);
        new MarketDataBatch(catalog, sync, null, quota, jobs, direct).processPending();
        assertEquals(new MarketSync.Checkpoint(27, 1, null), jobs.checkpoint);
        assertNull(jobs.outcome);
        jobs.pending = claim(STOCK_DATA, 0, jobs.checkpoint);
        new MarketDataBatch(catalog, sync, null, quota, jobs, direct).processPending();
        assertEquals(new Outcome("test", ItemState.SAVED, 30, null, null), jobs.outcome);
        assertFalse(jobs.stopped);
    }

    @Test
    void dailyLimitStopsTheRunAndRetainsAlreadySavedPrices() {
        var sync = new MarketSync(null, null, null, null, null, null, null, null) {
            @Override Run runPrices(MarketData instrument, boolean scheduled, MarketSync.Checkpoint checkpoint, SyncSource source) {
                var failure = new Failure("FUNDAMENTALS", "RATE_LIMITED", "Daily limit");
                return new Run(State.PARTIAL, null, null, null, null, 17, 0, 0, failure, null);
            }
        };
        jobs.pending = claim(STOCK_DATA, 0, null);
        new MarketDataBatch(catalog, sync, null, null, jobs, direct).processPending();
        assertEquals(new Outcome("test", ItemState.FAILED, 17, "Daily limit", null), jobs.outcome);
        assertTrue(jobs.stopped);
    }

    private static MarketData stock(String providerSymbol) {
        return new MarketData("test", "Test", "TEST", "US0000000001", STOCK, providerSymbol, "USD",
                true, null, null, null, null, null, false, null);
    }

    private static SyncJobs.Claim claim(MarketData data, int interruptions, MarketSync.Checkpoint checkpoint) {
        return new SyncJobs.Claim(UUID.randomUUID(), UUID.randomUUID(), Mode.PRICES, SyncSource.DIRECT, true, data.id(),
                SyncJobs.mappingHash(Mode.PRICES, data), interruptions, checkpoint);
    }

    private static class Jobs extends SyncJobs {
        Claim pending;
        Instant waiting;
        MarketSync.Checkpoint checkpoint;
        Outcome outcome;
        boolean stopped;

        Jobs() { super(null); }

        @Override Claim claim() {
            var next = pending;
            pending = null;
            return next;
        }

        @Override void defer(Claim claim, Instant retryAt, MarketSync.Checkpoint pricesCheckpoint) {
            waiting = retryAt;
            checkpoint = pricesCheckpoint;
        }

        @Override boolean complete(Claim claim, Outcome result, boolean stop) {
            outcome = result;
            stopped = stop;
            return false;
        }
    }
}
