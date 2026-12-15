package de.stockify.synchronization;

import de.stockify.catalog.FeedRepository;
import de.stockify.catalog.FeedRepository.MarketData;
import java.time.Instant;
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
            @Override Run runPrices(MarketData item, boolean scheduled, MarketSync.Checkpoint checkpoint) {
                assertFalse(scheduled);
                assertNull(item.providerSymbol());
                return result;
            }
            Run result;
        };
        var batch = new MarketDataBatch(imported, sync, null, null, jobs, remote);
        var pending = new SyncJobs.Claim(UUID.randomUUID(), UUID.randomUUID(), Mode.PRICES, false,
                instrument.id(), SyncJobs.mappingHash(Mode.PRICES, instrument), 0, null);
        jobs.pending = pending;
        var failure = new MarketSync.Failure("PRICES", "MARKET_DATA_AMBIGUOUS", "Mehrere Kursreihen");
        sync.result = new MarketSync.Run(MarketSync.State.FAILED, null, null, null, null, 0, 0, 0, failure);
        batch.processPending();
        assertEquals(new Outcome("test", ItemState.FAILED, 0, failure.message()), jobs.outcome);
        assertFalse(jobs.stopped);
        jobs.pending = pending;
        sync.result = new MarketSync.Run(MarketSync.State.SUCCESS, null, null, null, null, 0, 0, 0, null);
        batch.processPending();
        assertEquals(new Outcome("test", ItemState.SAVED, 0, null), jobs.outcome);
        jobs.pending = pending;
        sync.result = new MarketSync.Run(MarketSync.State.NO_DATA, null, null, null, null, 0, 0, 0, null);
        batch.processPending();
        assertEquals(new Outcome("test", ItemState.NO_DATA, 0, null), jobs.outcome);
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
            @Override Run runPrices(MarketData instrument, boolean scheduled, MarketSync.Checkpoint checkpoint) {
                assertTrue(scheduled);
                if (checkpoint == null) {
                    var failure = new Failure("SPLITS", "MINUTE_LIMIT", "Wait");
                    return new Run(State.PARTIAL, null, null, null, null, 27, 0, 0, failure);
                }
                if (checkpoint.splits() == null) {
                    var failure = new Failure("FUNDAMENTALS", "MINUTE_LIMIT", "Wait");
                    return new Run(State.PARTIAL, null, null, null, null, checkpoint.prices(), 0, 1, failure);
                }
                assertEquals(new MarketSync.Checkpoint(27, 1), checkpoint);
                return new Run(State.SUCCESS, null, null, null, null, checkpoint.prices(), 2, checkpoint.splits(), null);
            }
        };
        jobs.pending = claim(STOCK_DATA, 0, null);
        new MarketDataBatch(catalog, sync, null, quota, jobs, direct).processPending();
        assertEquals(RETRY, jobs.waiting);
        assertEquals(new MarketSync.Checkpoint(27, null), jobs.checkpoint);
        assertNull(jobs.outcome);
        jobs.pending = claim(STOCK_DATA, 0, jobs.checkpoint);
        new MarketDataBatch(catalog, sync, null, quota, jobs, direct).processPending();
        assertEquals(new MarketSync.Checkpoint(27, 1), jobs.checkpoint);
        assertNull(jobs.outcome);
        jobs.pending = claim(STOCK_DATA, 0, jobs.checkpoint);
        new MarketDataBatch(catalog, sync, null, quota, jobs, direct).processPending();
        assertEquals(new Outcome("test", ItemState.SAVED, 30, null), jobs.outcome);
        assertFalse(jobs.stopped);
    }

    @Test
    void dailyLimitStopsTheRunAndRetainsAlreadySavedPrices() {
        var sync = new MarketSync(null, null, null, null, null, null, null, null) {
            @Override Run runPrices(MarketData instrument, boolean scheduled, MarketSync.Checkpoint checkpoint) {
                var failure = new Failure("FUNDAMENTALS", "RATE_LIMITED", "Daily limit");
                return new Run(State.PARTIAL, null, null, null, null, 17, 0, 0, failure);
            }
        };
        jobs.pending = claim(STOCK_DATA, 0, null);
        new MarketDataBatch(catalog, sync, null, null, jobs, direct).processPending();
        assertEquals(new Outcome("test", ItemState.FAILED, 17, "Daily limit"), jobs.outcome);
        assertTrue(jobs.stopped);
    }

    private static MarketData stock(String providerSymbol) {
        return new MarketData("test", "Test", "TEST", "US0000000001", STOCK, providerSymbol, "USD",
                true, null, null, null, null, null, false, null);
    }

    private static SyncJobs.Claim claim(MarketData data, int interruptions, MarketSync.Checkpoint checkpoint) {
        return new SyncJobs.Claim(UUID.randomUUID(), UUID.randomUUID(), Mode.PRICES, true, data.id(),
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
