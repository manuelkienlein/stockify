package de.stockify.ledger;

import de.stockify.marketdata.MarketModels.InstrumentInput;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public final class LedgerModels {
    private LedgerModels() {
    }

    public enum BookingType {
        BUY, SELL, DIVIDEND, INTEREST, DEPOSIT, WITHDRAWAL, FEE, TAX, TAX_REFUND, SPLIT
    }

    public enum Source {
        MANUAL, TRADE_REPUBLIC, CSV
    }

    public record Portfolio(String id, String name, String baseCurrency, OffsetDateTime createdAt) {
    }

    public record PortfolioInput(String id, String name, String baseCurrency) {
    }

    public record PortfolioName(String name) {}

    public record EntryInput(
        String instrumentId, LocalDate date, OffsetDateTime timestamp, BookingType type, BigDecimal amount,
        BigDecimal fee, BigDecimal quantity, BigDecimal unitPrice, String currency, String externalReference, String note,
        UUID existingEntryId
    ) {
        public EntryInput(String instrumentId, LocalDate date, OffsetDateTime timestamp, BookingType type, BigDecimal amount,
                          BigDecimal fee, BigDecimal quantity, BigDecimal unitPrice, String currency,
                          String externalReference, String note) {
            this(instrumentId, date, timestamp, type, amount, fee, quantity, unitPrice, currency, externalReference, note, null);
        }
    }

    public record ForeignBooking(EntryInput booking, BigDecimal exchangeRate) {}
    public record Settlement(
            String currency,
            BigDecimal amount,
            BigDecimal fee,
            BigDecimal unitPrice,
            BigDecimal exchangeRate) {}
    public record Split(
            UUID actionId,
            String instrumentId,
            LocalDate exDate,
            int newUnits,
            int oldUnits,
            String source,
            String beforeUnits,
            String afterUnits,
            String state,
            UUID entryId) {}
    public record ApplySplit(BigDecimal expectedUnits) {}

    public record Entry(
            UUID id,
            long sequence,
            String portfolioId,
            String instrumentId,
            LocalDate date,
            OffsetDateTime timestamp,
            BookingType type,
            BigDecimal amount,
            BigDecimal fee,
            BigDecimal quantity,
            BigDecimal unitPrice,
            String currency,
            Source source,
            String externalReference,
            String note,
            UUID importBatchId,
            Settlement settlement,
            UUID corporateActionId) {
        EntryInput input() {
            return new EntryInput(instrumentId, date, timestamp, type, amount, fee, quantity, unitPrice,
                currency, externalReference, note);
        }
    }

    public record EntryPage(List<Entry> items, long total, int limit, int offset, BigDecimal netAmount) {
    }

    public record LedgerOverview(
            long total,
            BigDecimal buys,
            BigDecimal sales,
            BigDecimal income,
            LocalDate firstBookingDate,
            List<Integer> years,
            List<String> instrumentIds) {}

    public record EntryFilter(LocalDate from, LocalDate to, BookingType type, String instrumentId,
                              String query, boolean newestFirst, int limit, int offset) {
    }

    public record ImportInput(String filename, Source source, List<InstrumentInput> instruments,
                              List<EntryInput> transactions, UUID uploadId) {
        public ImportInput(String filename, Source source, List<InstrumentInput> instruments, List<EntryInput> transactions) {
            this(filename, source, instruments, transactions, null);
        }
    }

    public record ImportConflict(int inputIndex, EntryInput previous, EntryInput incoming) {}

    public record ImportResult(
            int added,
            int duplicates,
            int conflicts,
            UUID batchId,
            List<String> conflictReferences,
            List<ImportConflict> differences,
            int pending,
            UUID pendingId) {
    }

    public record ImportBatch(UUID id, String portfolioId, Source source, String filename, OffsetDateTime receivedAt,
                              int added, int duplicates, int conflicts, String status, boolean hasOriginal) {
    }
}
