package de.stockify.pricealert;

import de.stockify.notification.NotificationPublisher;
import de.stockify.shared.ApiProblem;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static de.stockify.pricealert.PriceAlerts.*;
import static de.stockify.pricealert.PriceAlerts.Rule.*;
import static org.junit.jupiter.api.Assertions.*;

class PriceAlertsTest {
    private static Quote day(int day, String price, String peak) {
        return new Quote("EUR", LocalDate.of(2025, 1, day), new BigDecimal(price), new BigDecimal(peak));
    }

    private static Alert alert(Rule rule, String threshold, Quote quote, Instant triggeredAt) {
        return new Alert(UUID.randomUUID(), "test", "Test AG", "TEST", rule, new BigDecimal(threshold), quote, triggeredAt);
    }

    @Test
    void bothDirectionsIncludeEqualityWithoutRounding() {
        var target = new BigDecimal("100.01");
        assertTrue(AT_OR_ABOVE.matches(target, day(2, "100.010", "103")));
        assertTrue(AT_OR_BELOW.matches(target, day(2, "100.010", "103")));
        assertFalse(AT_OR_ABOVE.matches(target, day(2, "100.009999999999999999", "103")));
        assertFalse(AT_OR_BELOW.matches(target, day(2, "100.010000000000000001", "103")));
    }

    @Test
    void drawdownUsesEachQuotesOwnPeakAndFirstHitBeforeRecovery() {
        var first = day(1, "100", "100");
        var alarm = alert(DRAWDOWN, "15", first, null);
        var hit = day(4, "102", "120");
        assertFalse(DRAWDOWN.matches(alarm.threshold(), day(3, "102.000000000000000001", "120")));
        assertEquals(hit, alarm.firstHit(List.of(first, day(2, "120", "120"), day(3, "103", "120"),
                hit, day(5, "99", "120"), day(6, "120", "120"))));
        var message = alarm.message(hit);
        assertEquals(NotificationPublisher.Type.PRICE_ALERT, message.type());
        assertTrue(message.title().contains("TEST"));
        assertTrue(message.body().contains("102 EUR am 04.01.2025"));
        assertTrue(message.body().contains("120 EUR"));
        assertTrue(message.body().contains("15 %"));
    }

    @Test
    void firstPriceSkipsHistoryAndOtherAlertsCannotMoveTheCursorBackwards() {
        var older = day(1, "110", "110");
        var later = day(2, "90", "110");
        var waiting = alert(AT_OR_ABOVE, "100", new Quote("EUR", null, null, null), null);
        assertNull(waiting.firstHit(List.of(older, later)));
        assertEquals(older, waiting.firstHit(List.of(older)));
        var active = alert(AT_OR_ABOVE, "100", later, null);
        assertNull(active.firstHit(List.of(older, later)));
        var correction = day(2, "102", "110");
        assertEquals(correction, active.firstHit(List.of(older, correction)));
        assertNull(alert(AT_OR_ABOVE, "100", correction, Instant.now()).firstHit(List.of(correction)));
    }

    @Test
    void validatesPercentageCurrencyAndPricePrecision() {
        assertEquals("EUR", validate(new Input("test", "eur", DRAWDOWN, new BigDecimal("15.25"))).currency());
        assertThrows(ApiProblem.class, () -> validate(null));
        assertThrows(ApiProblem.class, () -> validate(new Input("test", "EUR", null, BigDecimal.TEN)));
        for (String value : List.of("0", "-1", "100", "100.1", "0.0000000000000000001")) {
            assertThrows(ApiProblem.class, () -> validate(new Input("test", "EUR", DRAWDOWN, new BigDecimal(value))));
        }
        assertThrows(ApiProblem.class, () -> validate(new Input("test", "EUR", AT_OR_BELOW, new BigDecimal("1e20"))));
    }
}
