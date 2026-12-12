package de.stockify.synchronization;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EodhdQuotaTest {
    private static final long NOW = Instant.parse("2026-12-11T23:59:50Z").toEpochMilli();
    private static final LocalDate DAY = LocalDate.of(2026, 12, 11);

    @Test
    void dailyBudgetCountsCreditsButTheMinuteWindowCountsRequests() {
        var empty = new EodhdQuota.Window(DAY, 0, List.of(), 0);
        var one = empty.reserve(EodhdQuota.FUNDAMENTALS_COST, NOW, 20, 2);
        assertEquals(10, one.callsUsed());
        assertEquals(1, one.requestTimes().size());
        assertNull(one.nextMinuteRequestAt(2));
        var two = one.reserve(EodhdQuota.PRICES_COST, NOW + 100, 20, 2);
        assertEquals(11, two.callsUsed());
        assertEquals(Instant.ofEpochMilli(NOW + 60_000), two.nextMinuteRequestAt(2));
        assertEquals("MINUTE_LIMIT", assertThrows(EodhdClient.ProviderError.class,
                () -> two.reserve(EodhdQuota.PRICES_COST, NOW + 200, 20, 2)).code());
        assertEquals("RATE_LIMITED", assertThrows(EodhdClient.ProviderError.class,
                () -> two.reserve(EodhdQuota.FUNDAMENTALS_COST, NOW + 200, 20, 2)).code());
    }

    @Test
    void midnightResetsDailyCreditsWithoutResettingTheRollingMinuteOrWaitingPeriod() {
        var stored = new EodhdQuota.Window(DAY, 20, List.of(NOW - 60_000, NOW), NOW + 15_000);
        var nextDay = stored.at(NOW + 10_000);
        assertEquals(DAY.plusDays(1), nextDay.utcDay());
        assertEquals(0, nextDay.callsUsed());
        assertEquals(List.of(NOW), nextDay.requestTimes());
        assertEquals("RATE_LIMITED", assertThrows(EodhdClient.ProviderError.class,
                () -> nextDay.reserve(1, NOW + 10_000, 20, 2)).code());
        var nextMinute = nextDay.at(NOW + 60_000);
        assertEquals(List.of(), nextMinute.requestTimes());
        assertEquals(1, nextMinute.reserve(1, NOW + 60_000, 20, 2).callsUsed());
    }
}
