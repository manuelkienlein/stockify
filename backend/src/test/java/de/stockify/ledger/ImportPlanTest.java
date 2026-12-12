package de.stockify.ledger;

import de.stockify.shared.ApiProblem;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static de.stockify.ledger.LedgerModels.*;
import static org.junit.jupiter.api.Assertions.*;

class ImportPlanTest {
    @Test
    void overlappingImportDeduplicatesByReferenceAndDecimalValue() {
        EntryInput stored = deposit("a", "2.50000");
        ImportPlan plan = ImportPlan.compare(Source.TRADE_REPUBLIC, Map.of("a", stored), Map.of(),
            List.of(deposit("a", "2.5"), deposit("b", "10.00"), deposit("b", "10")));

        assertEquals(2, plan.duplicates());
        assertEquals(0, plan.conflicts());
        assertEquals(List.of("b"), plan.entries().stream().map(EntryInput::externalReference).toList());
    }

    @Test
    void incompatibleTaxLegQuarantinesItsBrokerGroup() {
        EntryInput previous = tax("tr:primary:buy1:tax", "2.40");
        ImportPlan plan = ImportPlan.compare(Source.CSV, Map.of(previous.externalReference(), previous), Map.of(),
            List.of(deposit("tr:primary:buy1", "30"), tax("tr:primary:buy1:tax", "2.41"), deposit("other", "10")));

        assertEquals(2, plan.conflicts());
        assertEquals(List.of("tr:primary:buy1"), plan.conflictReferences());
        assertEquals(List.of("other"), plan.entries().stream().map(EntryInput::externalReference).toList());
    }

    @Test
    void mixedExportMatchesBookkeepingIdsAndNativeReferences() {
        UUID manualId = UUID.randomUUID();
        EntryInput manual = deposit(null, "23.000000000000000001");
        EntryInput broker = deposit("tr:default:cash", "40.05");
        EntryInput roundTrip = LedgerValidation.entry(exported(manualId, null, "23.000000000000000001"), "EUR", true);
        ImportPlan plan = ImportPlan.compare(Source.CSV, Map.of(broker.externalReference(), broker),
            Map.of(manualId, manual), List.of(roundTrip, broker));

        assertEquals(2, plan.duplicates());
        assertEquals(0, plan.conflicts());
        assertTrue(plan.entries().isEmpty());
    }

    @Test
    void changedReferencesAndAmountsCannotReplaceAnExportedBooking() {
        UUID id = UUID.randomUUID();
        EntryInput stored = deposit("tr:default:cash", "40.05");
        EntryInput changedReference = exported(id, "tr:default:changed", "40.05");
        EntryInput changedAmount = exported(id, stored.externalReference(), "40.050000000000000001");
        ImportPlan plan = ImportPlan.compare(Source.CSV, Map.of(), Map.of(id, stored),
            List.of(changedReference, changedAmount, tax("tr:default:cash:tax", "2")));

        assertEquals(3, plan.conflicts());
        assertEquals(0, plan.duplicates());
        assertTrue(plan.entries().isEmpty());
    }

    @Test
    void foreignBookingCanBeRestoredOnceUsingItsStableReference() {
        UUID id = UUID.randomUUID();
        EntryInput imported = LedgerValidation.entry(exported(id, null, "23"), "EUR", true);
        assertEquals("stockify:" + id, imported.externalReference());
        assertEquals(List.of(imported), ImportPlan.compare(Source.CSV, Map.of(), Map.of(), List.of(imported)).entries());

        var stored = Map.of(imported.externalReference(), deposit(imported.externalReference(), "23.00"));
        assertEquals(1, ImportPlan.compare(Source.CSV, stored, Map.of(), List.of(imported)).duplicates());
    }

    @Test
    void multilineNotesAreKeptAndUnsupportedControlsRejected() {
        var row = new EntryInput(null, LocalDate.parse("2026-03-01"), null, BookingType.DEPOSIT, BigDecimal.TEN,
            BigDecimal.ZERO, null, null, "EUR", "sample", "Erste Zeile\r\nZweite\tZeile");

        assertEquals("Erste Zeile\nZweite\tZeile", LedgerValidation.entry(row, "EUR", true).note());
        var unsupported = new EntryInput(null, row.date(), null, row.type(), row.amount(),
            row.fee(), null, null, "EUR", "sample", "Erste\u0000Zeile");
        assertThrows(ApiProblem.class, () -> LedgerValidation.entry(unsupported, "EUR", true));
    }

    @Test
    void validatesDatabaseLimitsAndTruncatesTimestampToMicroseconds() {
        var input = new EntryInput(null, LocalDate.parse("2026-03-01"), OffsetDateTime.parse("2026-03-01T10:00:00.123456789+01:00"),
            BookingType.DEPOSIT, new BigDecimal("42.00"), null, null, null, "eur", "sample", null);
        var valid = LedgerValidation.entry(input, "EUR", true);

        assertEquals(OffsetDateTime.parse("2026-03-01T09:00:00.123456Z"), valid.timestamp());
        assertEquals("EUR", valid.currency());
        assertEquals(new BigDecimal("42"), valid.amount());
        assertThrows(ApiProblem.class, () -> LedgerValidation.portfolio(new PortfolioInput("broker", "Broker", "USD")));
        assertThrows(ApiProblem.class, () -> LedgerValidation.portfolio(new PortfolioInput("Upper", "Broker", "EUR")));
        assertThrows(ApiProblem.class, () -> LedgerValidation.entry(deposit("imp", "1E-19"), "EUR", true));
    }

    @Test
    void exactReferencesRecognizeLegacySubsetsAndKeepDistinctValues() {
        String hash = "a".repeat(64);
        String old = "csv:" + hash + ":2";
        String current = "csv:v2:" + hash + ":" + "b".repeat(64) + ":";
        String other = "csv:v2:" + hash + ":" + "c".repeat(64) + ":1";
        var existing = new java.util.HashMap<>(Map.of(old, deposit(old, "1.000000000000000001")));
        var incoming = List.of(deposit(other, "1.000000000000000002"), deposit(current + 1, "1.000000000000000001"),
                deposit(current + 2, "1.000000000000000001"));
        assertArrayEquals(new String[]{hash}, CsvReferences.legacyHashes(List.of(other, current + 1, old)));
        CsvReferences.includeLegacyMatches(existing, incoming);
        var plan = ImportPlan.compare(Source.CSV, existing, Map.of(), incoming);
        assertEquals(1, plan.duplicates());
        assertEquals(0, plan.conflicts());
        assertEquals(List.of(incoming.getFirst(), incoming.getLast()), plan.entries());
    }

    @Test
    void derivesMissingTradeAmountWithHalfUpRounding() {
        var trade = new EntryInput("alpha", LocalDate.of(2026, 3, 1), null, BookingType.BUY,
                null, null, new BigDecimal("0.01005"), new BigDecimal("100"), "EUR", "reference", null);
        assertEquals(new BigDecimal("1.01"), LedgerValidation.entry(trade, "EUR", false).amount());
        assertEquals(new BigDecimal("1.01"), LedgerValidation.entry(trade, "EUR", true).amount());
    }

    @Test
    void distinguishesLastDecimalAndIndependentBrokerReferences() {
        var stored = deposit("tr:one", "1.000000000000000001");
        var different = deposit("tr:one", "1.000000000000000002");
        var separate = deposit("tr:two", "1.000000000000000001");
        var result = ImportPlan.compare(Source.TRADE_REPUBLIC, Map.of("tr:one", stored), Map.of(),
                List.of(different, tax("tr:one:tax", "0.1"), separate));
        assertEquals(2, result.conflicts());
        assertEquals(List.of(separate), result.entries());
    }

    private static EntryInput deposit(String reference, String amount) {
        return row(BookingType.DEPOSIT, reference, amount);
    }

    private static EntryInput exported(UUID id, String reference, String amount) {
        return new EntryInput(null, LocalDate.parse("2026-03-01"), null, BookingType.DEPOSIT, new BigDecimal(amount),
            BigDecimal.ZERO, null, null, "EUR", reference, null, id);
    }

    private static EntryInput tax(String reference, String amount) {
        return row(BookingType.TAX, reference, amount);
    }

    private static EntryInput row(BookingType type, String reference, String amount) {
        return new EntryInput(null, LocalDate.parse("2026-03-01"), null, type, new BigDecimal(amount), BigDecimal.ZERO,
            null, null, "EUR", reference, null);
    }
}
