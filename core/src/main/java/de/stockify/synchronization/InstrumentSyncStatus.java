package de.stockify.synchronization;

import de.stockify.shared.ApiProblem;
import de.stockify.shared.Jdbc;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import javax.sql.DataSource;

import static de.stockify.synchronization.MarketSync.*;

@ApplicationScoped
class InstrumentSyncStatus {
    private final DataSource db;

    @Inject
    InstrumentSyncStatus(DataSource db) {
        this.db = db;
    }

    UUID start(String id, Range range, Instant startedAt) {
        var execution = UUID.randomUUID();
        try (var connection = db.getConnection(); var insert = Jdbc.query(connection, """
                INSERT INTO instrument_sync_status(instrument_id, execution_id, state, from_date, to_date, started_at)
                VALUES (?, ?, 'RUNNING', ?, ?, ?)
                ON CONFLICT (instrument_id) DO UPDATE SET execution_id = excluded.execution_id, state = 'RUNNING',
                    from_date = excluded.from_date, to_date = excluded.to_date, started_at = excluded.started_at,
                    finished_at = NULL, latest_price_date = NULL, prices_upserted = 0, fundamentals_upserted = 0, splits_upserted = 0,
                    failure_stage = NULL, failure_code = NULL, failure_message = NULL
                WHERE instrument_sync_status.state <> 'RUNNING'
                   OR instrument_sync_status.started_at < now() - interval '2 minutes'
                """, id, execution, range.from(), range.to(), Timestamp.from(startedAt))) {
            if (insert.executeUpdate() == 0) throw ApiProblem.conflict("A market sync is already running for this instrument.");
            return execution;
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot start instrument sync.", e);
        }
    }

    void finish(String id, UUID execution, Run run) {
        var error = run.failure();
        try (var connection = db.getConnection()) {
            Jdbc.update(connection, """
                UPDATE instrument_sync_status SET state = ?, finished_at = ?, prices_upserted = ?, fundamentals_upserted = ?,
                    splits_upserted = ?, latest_price_date = ?, failure_stage = ?, failure_code = ?, failure_message = ?
                WHERE instrument_id = ? AND execution_id = ? AND state = 'RUNNING'
                """, run.state().name(), Timestamp.from(run.finishedAt()), run.pricesUpserted(), run.fundamentalsUpserted(), run.splitsUpserted(), run.latestPriceDate(),
                error == null ? null : error.dataset(), error == null ? null : error.code(),
                error == null ? null : error.message(), id, execution);
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot finish instrument sync.", e);
        }
    }

    Run latest(String id) {
        var results = Jdbc.rows(db, "SELECT * FROM instrument_sync_status WHERE instrument_id = ?", row -> {
            String code = row.getString("failure_code");
            var failure = code == null ? null : new Failure(row.getString("failure_stage"), code, row.getString("failure_message"));
            var finished = row.getTimestamp("finished_at");
            return new Run(State.valueOf(row.getString("state")), row.getObject("from_date", LocalDate.class),
                row.getObject("to_date", LocalDate.class), row.getTimestamp("started_at").toInstant(),
                finished == null ? null : finished.toInstant(), row.getInt("prices_upserted"),
                row.getInt("fundamentals_upserted"), row.getInt("splits_upserted"), failure, row.getObject("latest_price_date", LocalDate.class));
        }, id);
        return results.isEmpty() ? null : results.getFirst();
    }

    @Scheduled(every = "1m")
    void expireInterrupted() {
        try (var connection = db.getConnection()) {
            Jdbc.update(connection, """
                UPDATE instrument_sync_status SET state = 'FAILED', finished_at = now(),
                    failure_stage = 'SYNC', failure_code = 'INTERRUPTED', failure_message = 'Der Abruf wurde unterbrochen.'
                WHERE state = 'RUNNING' AND started_at < now() - interval '2 minutes'
                """);
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot recover instrument sync status.", e);
        }
    }
}
