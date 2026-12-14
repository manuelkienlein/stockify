package de.stockify.synchronization;

import de.stockify.shared.Jdbc;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import javax.sql.DataSource;

import static jakarta.transaction.Transactional.TxType.REQUIRES_NEW;

@ApplicationScoped
class ProviderUsage {
    private final DataSource db;

    @Inject
    ProviderUsage(DataSource db) {
        this.db = db;
    }

    record Balance(LocalDate day, int used, Instant blockedUntil) {
        int remaining(LocalDate today, int limit) {
            return day.equals(today) ? Math.max(0, limit - used) : limit;
        }
    }

    Balance balance(String provider) {
        return Jdbc.rows(db, "SELECT utc_day, credits_used, blocked_until FROM api_provider_usage WHERE provider = ?",
            row -> {
                var block = row.getTimestamp("blocked_until");
                return new Balance(row.getObject("utc_day", LocalDate.class), row.getInt("credits_used"),
                    block == null ? null : block.toInstant());
            }, provider).getFirst();
    }

    // One conditional write makes the daily budget atomic even across backend processes.
    @Transactional(REQUIRES_NEW)
    boolean debit(String provider, LocalDate today, Instant now, int cost, int limit) {
        try (var connection = db.getConnection(); var statement = Jdbc.query(connection, """
                UPDATE api_provider_usage
                SET credits_used = CASE WHEN utc_day = ? THEN credits_used ELSE 0 END + ?, utc_day = ?
                WHERE provider = ? AND (blocked_until IS NULL OR blocked_until <= ?)
                  AND (utc_day < ? OR (utc_day = ? AND credits_used <= ?))
                """, today, cost, today, provider, Timestamp.from(now), today, today, limit - cost)) {
            return cost <= limit && statement.executeUpdate() == 1;
        } catch (SQLException error) {
            throw new IllegalStateException("Could not debit provider credits.", error);
        }
    }

    @Transactional(REQUIRES_NEW)
    void blockUntil(String provider, Instant time) {
        try (var connection = db.getConnection()) {
            Jdbc.update(connection, """
                UPDATE api_provider_usage SET blocked_until = greatest(blocked_until, ?) WHERE provider = ?
                """, Timestamp.from(time), provider);
        } catch (SQLException error) {
            throw new IllegalStateException("Could not save provider pause.", error);
        }
    }
}
