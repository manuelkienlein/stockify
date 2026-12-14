package de.stockify.synchronization;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EodhdQuotaTest {
    private static final Instant NOW = Instant.parse("2026-12-11T23:59:50Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private final Usage usage = new Usage();

    @Test
    void minuteCountsRequestsAndDailyLimitCountsCredits() {
        var quota = new EodhdQuota(usage, 20, 2, CLOCK);
        quota.reserve(EodhdQuota.FUNDAMENTALS_COST);
        quota.reserve(EodhdQuota.PRICES_COST);
        assertEquals(9, quota.snapshot().callsRemaining());
        assertEquals(2, quota.snapshot().requestsLastMinute());
        assertEquals(NOW.plusSeconds(60), quota.snapshot().nextMinuteRequestAt());
        assertEquals("MINUTE_LIMIT", assertThrows(ProviderError.class, () -> quota.reserve(1)).code());
        assertEquals(9, quota.snapshot().callsRemaining());
        var restarted = new EodhdQuota(usage, 20, 2, CLOCK);
        assertEquals(0, restarted.snapshot().requestsLastMinute());
        assertEquals("RATE_LIMITED", assertThrows(ProviderError.class, () -> restarted.reserve(10)).code());
        assertEquals(9, restarted.snapshot().callsRemaining());
    }

    @Test
    void minuteWindowExpiresEachRequestIndividuallyEvenAcrossMidnight() {
        var clock = new Clock() {
            Instant now = NOW;
            @Override public Instant instant() { return now; }
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        };
        var quota = new EodhdQuota(usage, 20, 2, clock);
        quota.reserve(1);
        clock.now = NOW.plusSeconds(5);
        quota.reserve(1);
        clock.now = NOW.plusSeconds(60).minusMillis(1);
        assertEquals("MINUTE_LIMIT", assertThrows(ProviderError.class, () -> quota.reserve(1)).code());
        clock.now = NOW.plusSeconds(60);
        quota.reserve(1);
        assertEquals(NOW.plusSeconds(65), quota.snapshot().nextMinuteRequestAt());
        assertEquals(19, quota.snapshot().callsRemaining());
    }

    @Test
    void midnightRenewsCreditsButKeepsTheProviderPause() {
        var quota = new EodhdQuota(usage, 20, 2, CLOCK);
        quota.reserve(10);
        quota.blockUntil(NOW.plusSeconds(20));
        var tomorrow = new EodhdQuota(usage, 20, 2, Clock.offset(CLOCK, java.time.Duration.ofSeconds(10)));
        assertEquals(20, tomorrow.snapshot().callsRemaining());
        assertEquals(NOW.plusSeconds(20), tomorrow.snapshot().blockedUntil());
        assertThrows(ProviderError.class, () -> tomorrow.reserve(1));
        assertEquals(NOW.plusSeconds(10), quota.snapshot().resetsAt());
    }

    @Test
    void concurrentRequestsCannotOverdrawTheMinuteLimit() {
        var quota = new EodhdQuota(usage, 500, 7, CLOCK);
        var denied = new AtomicInteger();
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 50; i++) workers.submit(() -> {
                try { quota.reserve(1); } catch (ProviderError limited) { denied.incrementAndGet(); }
            });
        }
        assertEquals(43, denied.get());
        assertEquals(493, quota.snapshot().callsRemaining());
    }

    private static final class Usage extends ProviderUsage {
        private Balance state = new Balance(LocalDate.ofInstant(NOW, ZoneOffset.UTC), 0, null);

        Usage() { super(null); }

        @Override Balance balance(String provider) { return state; }
        @Override boolean debit(String provider, LocalDate day, Instant now, int cost, int limit) {
            if (state.blockedUntil() != null && now.isBefore(state.blockedUntil())) return false;
            if (state.remaining(day, limit) < cost) return false;
            state = new Balance(day, limit - state.remaining(day, limit) + cost, state.blockedUntil());
            return true;
        }
        @Override void blockUntil(String provider, Instant until) {
            state = new Balance(state.day(), state.used(), until);
        }
    }
}
