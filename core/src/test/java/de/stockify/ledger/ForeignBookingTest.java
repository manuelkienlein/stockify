package de.stockify.ledger;

import de.stockify.shared.ApiProblem;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

import static de.stockify.ledger.LedgerModels.*;
import static org.junit.jupiter.api.Assertions.*;

class ForeignBookingTest {
    private static ForeignBooking buy(String currency, String rate) {
        return new ForeignBooking(new EntryInput("stock", LocalDate.of(2024, 1, 5), null, BookingType.BUY,
                new BigDecimal("25.005"), new BigDecimal("1.05"), BigDecimal.ONE, new BigDecimal("25.005"),
                currency, "reference", "note"), new BigDecimal(rate));
    }

    @Test
    void roundsCashAndFeeSeparatelyAndPreservesTheOriginal() {
        var converted = LedgerValidation.foreign("EUR", buy("usd", "0.9"));
        var booked = converted.booked();
        assertEquals("EUR", booked.currency());
        assertEquals(new BigDecimal("22.5"), booked.amount());
        assertEquals(new BigDecimal("0.95"), booked.fee());
        assertEquals(new BigDecimal("22.5045"), booked.unitPrice());
        assertEquals("reference", booked.externalReference());
        assertEquals("USD", converted.original().currency());
        assertEquals(new BigDecimal("25.005"), converted.original().amount());
        assertTrue(ImportPlan.sameSettlement(converted.original(), LedgerValidation.foreign("EUR", buy("USD", "0.900")).original()));
        assertFalse(ImportPlan.sameSettlement(converted.original(), LedgerValidation.foreign("EUR", buy("CAD", "0.9")).original()));
    }

    @Test
    void foreignBookingsUseThePortfolioCurrency() {
        var converted = LedgerValidation.foreign("USD", buy("EUR", "1.25"));
        assertEquals("USD", converted.booked().currency());
        assertEquals("EUR", converted.original().currency());
        assertEquals(new BigDecimal("31.26"), converted.booked().amount());
        assertThrows(ApiProblem.class, () -> LedgerValidation.foreign("USD", buy("USD", "1")));
    }

    @Test
    void roundsOnlyDerivedCashToTheSettlementCurrency() {
        var yen = LedgerValidation.foreign("JPY", buy("USD", "100")).booked();
        assertEquals(new BigDecimal("2501"), yen.amount());
        assertEquals(new BigDecimal("105"), yen.fee());
        assertEquals(new BigDecimal("2500.5"), yen.unitPrice());
        var dinar = LedgerValidation.foreign("KWD", buy("USD", "0.9")).booked();
        assertEquals(new BigDecimal("22.505"), dinar.amount());
        assertEquals(new BigDecimal("0.945"), dinar.fee());
        assertEquals(new BigDecimal("22.5045"), dinar.unitPrice());
        var trade = new EntryInput("stock", LocalDate.of(2026, 1, 5), null, BookingType.BUY,
            null, null, BigDecimal.ONE, new BigDecimal("12.5"), "JPY", null, null);
        assertEquals(new BigDecimal("13"), LedgerValidation.entry(trade, "JPY", false).amount());
    }

    @Test
    void rejectsZeroNegativeExcessivelyPreciseOrUnrepresentableConversion() {
        for (String invalid : new String[]{"0", "-1", "0.1234567890123456789", "0.00001", "99999999999999999999"}) {
            assertThrows(ApiProblem.class, () -> LedgerValidation.foreign("EUR", buy("USD", invalid)));
        }
        assertThrows(ApiProblem.class, () -> LedgerValidation.foreign("EUR", buy("EUR", "1")));
        assertThrows(ApiProblem.class, () -> LedgerValidation.foreign("EUR", null));
    }
}
