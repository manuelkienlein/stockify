package de.stockify.ledger;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

import static de.stockify.ledger.LedgerModels.*;

/** Recognize pre-v2 CSV bookings without treating a floating point hash collision as identity. */
final class CsvReferences {
    private static final Pattern OLD = Pattern.compile("csv:([0-9a-f]{64}):[1-9][0-9]*");
    private static final Pattern CURRENT = Pattern.compile("csv:v2:([0-9a-f]{64}):[0-9a-f]{64}:([1-9][0-9]{0,4})");

    private CsvReferences() {}

    static String[] legacyHashes(Collection<String> references) {
        return references.stream().map(CURRENT::matcher).filter(m -> m.matches())
                .map(m -> m.group(1)).distinct().toArray(String[]::new);
    }

    // The old ordinal counted distinct high-precision values together. Count only
    // equal financial entries so a subset or reordered file can be replayed safely.
    static void includeLegacyMatches(Map<String, EntryInput> existing, Collection<EntryInput> incoming) {
        Map<LegacyKey, Integer> counts = new HashMap<>();
        existing.forEach((reference, entry) -> {
            var match = OLD.matcher(reference);
            if (match.matches()) counts.merge(key(match.group(1), entry), 1, Integer::sum);
        });
        if (counts.isEmpty()) return;
        for (var entry : incoming) {
            var match = CURRENT.matcher(entry.externalReference());
            if (match.matches() && counts.getOrDefault(key(match.group(1), entry), 0) >= Integer.parseInt(match.group(2))) {
                existing.putIfAbsent(entry.externalReference(), entry);
            }
        }
    }

    private record LegacyKey(String hash, String instrument, LocalDate date, OffsetDateTime timestamp,
                             BookingType type, String currency, BigDecimal amount, BigDecimal fee,
                             BigDecimal quantity, BigDecimal unitPrice) {}

    private static LegacyKey key(String hash, EntryInput row) {
        return new LegacyKey(hash, row.instrumentId(), row.date(), row.timestamp(), row.type(), row.currency(),
                decimal(row.amount()), decimal(row.fee()), decimal(row.quantity()), decimal(row.unitPrice()));
    }

    private static BigDecimal decimal(BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros();
    }
}
