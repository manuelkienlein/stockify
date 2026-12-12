package de.stockify.synchronization;

import de.stockify.shared.Jdbc;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

@ApplicationScoped
class EodhdQuota {
    static final int PRICES_COST = 1;
    static final int FUNDAMENTALS_COST = 10;
    private static final long MINUTE = Duration.ofMinutes(1).toMillis();
    private final DataSource db;
    private final int dailyCalls;
    private final int requestsPerMinute;

    @Inject
    EodhdQuota(DataSource db, @ConfigProperty(name = "stockify.market.eodhd-daily-calls") int dailyCalls,
               @ConfigProperty(name = "stockify.market.eodhd-requests-per-minute") int requestsPerMinute) {
        if (dailyCalls < 1 || requestsPerMinute < 1 || requestsPerMinute > 1000) {
            throw new IllegalStateException("Configure positive EODHD limits and at most 1000 requests per minute.");
        }
        this.db = db;
        this.dailyCalls = dailyCalls;
        this.requestsPerMinute = requestsPerMinute;
    }

    Snapshot snapshot() {
        try (var connection = db.getConnection()) {
            long now = System.currentTimeMillis();
            var state = read(connection, false).at(now);
            return new Snapshot(dailyCalls, Math.max(0, dailyCalls - state.callsUsed), requestsPerMinute,
                    state.requestTimes.size(), resetAt(now), state.blockedUntil > now ? Instant.ofEpochMilli(state.blockedUntil) : null,
                    state.nextMinuteRequestAt(requestsPerMinute), PRICES_COST, FUNDAMENTALS_COST);
        } catch (SQLException e) {
            throw new IllegalStateException("Could not read the EODHD quota.", e);
        }
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    void reserve(int cost) {
        try (var connection = db.getConnection()) {
            var stored = read(connection, true);
            long now = System.currentTimeMillis();
            var state = stored.at(now).reserve(cost, now, dailyCalls, requestsPerMinute);
            try (var update = Jdbc.query(connection, """
                    UPDATE api_eodhd_quota SET utc_day=?, calls_used=?, request_times=? WHERE singleton
                    """, state.utcDay, state.callsUsed, connection.createArrayOf("bigint", state.requestTimes.toArray(Long[]::new)))) {
                update.executeUpdate();
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not reserve an EODHD request.", e);
        }
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    void blockUntil(Instant time) {
        try (var connection = db.getConnection()) {
            Jdbc.update(connection, "UPDATE api_eodhd_quota SET blocked_until=greatest(blocked_until, ?) WHERE singleton",
                    time.toEpochMilli());
        } catch (SQLException e) {
            throw new IllegalStateException("Could not record an EODHD limit.", e);
        }
    }

    private static Window read(Connection connection, boolean lock) throws SQLException {
        try (var statement = Jdbc.query(connection, """
                SELECT utc_day,calls_used,request_times,blocked_until FROM api_eodhd_quota WHERE singleton
                """ + (lock ? "FOR UPDATE" : "")); var row = statement.executeQuery()) {
            if (!row.next()) throw new IllegalStateException("The EODHD quota row is missing.");
            return new Window(row.getObject("utc_day", LocalDate.class), row.getInt("calls_used"),
                    List.of((Long[]) row.getArray("request_times").getArray()), row.getLong("blocked_until"));
        }
    }

    static Instant resetAt(long now) {
        return utcDay(now).plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);
    }

    private static LocalDate utcDay(long now) {
        return Instant.ofEpochMilli(now).atOffset(ZoneOffset.UTC).toLocalDate();
    }

    record Window(LocalDate utcDay, int callsUsed, List<Long> requestTimes, long blockedUntil) {
        Window at(long now) {
            LocalDate today = EodhdQuota.utcDay(now);
            return new Window(today, today.equals(utcDay) ? callsUsed : 0,
                    requestTimes.stream().filter(time -> time > now - MINUTE).toList(), blockedUntil);
        }

        Window reserve(int cost, long now, int dailyCalls, int requestsPerMinute) {
            if (blockedUntil > now) throw limited("EODHD hat das Abruflimit erreicht. Bitte später erneut versuchen.");
            if (cost > dailyCalls - callsUsed) throw limited("Das konfigurierte EODHD-Tageskontingent reicht für diesen Abruf nicht aus.");
            if (requestTimes.size() >= requestsPerMinute) {
                throw new EodhdClient.ProviderError("MINUTE_LIMIT", "Das konfigurierte EODHD-Minutenlimit ist erreicht. Bitte kurz warten.");
            }
            var updated = new ArrayList<>(requestTimes);
            updated.add(now);
            return new Window(utcDay, callsUsed + cost, List.copyOf(updated), blockedUntil);
        }

        Instant nextMinuteRequestAt(int requestsPerMinute) {
            return requestTimes.size() < requestsPerMinute ? null
                    : Instant.ofEpochMilli(requestTimes.get(requestTimes.size() - requestsPerMinute) + MINUTE);
        }
    }

    private static EodhdClient.ProviderError limited(String message) {
        return new EodhdClient.ProviderError("RATE_LIMITED", message);
    }

    record Snapshot(
            int dailyCalls,
            int callsRemaining,
            int requestsPerMinute,
            int requestsLastMinute,
            Instant resetsAt,
            @Schema(nullable = true) Instant blockedUntil,
            @Schema(nullable = true) Instant nextMinuteRequestAt,
            int pricesCost,
            int fundamentalsCost) {}
}
