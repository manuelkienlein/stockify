package de.stockify.synchronization;

import de.stockify.catalog.FeedRepository.MarketData;
import de.stockify.marketdata.SecIdentifier;
import de.stockify.shared.ApiProblem;
import de.stockify.shared.Jdbc;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;

import static de.stockify.synchronization.MarketDataBatch.*;

@ApplicationScoped
class SyncJobs {
    private final DataSource db;

    @Inject
    SyncJobs(DataSource db) {
        this.db = db;
    }

    record Claim(UUID runId, UUID lease, Mode mode, SyncSource source, boolean scheduled, String instrumentId, String mappingHash,
                 int interruptions, MarketSync.Checkpoint checkpoint) {}

    record Summary(UUID id, Mode mode, SyncSource source, State state, boolean scheduled, Instant startedAt, Instant finishedAt,
                   int total, int completed, int failed) {}

    // Include only mapping fields, never volatile prices, credentials or other application data.
    static String mappingHash(Mode mode, MarketData instrument) {
        String[] fields = switch (mode) {
            case SEC_REPORTS -> new String[]{instrument.isin(), instrument.symbol(), instrument.secCik(),
                SecIdentifier.usTicker(instrument.isin(), instrument.symbol(), instrument.providerSymbol())};
            case PRICES, EODHD_REPORTS -> new String[]{
                instrument.isin() == null && instrument.kind() == de.stockify.marketdata.MarketModels.InstrumentKind.CRYPTO
                        ? "crypto:" + instrument.symbol() : instrument.isin(), instrument.providerSymbol(),
                instrument.providerCurrency()};
        };
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            for (var field : fields) {
                if (field != null) hash.update(field.getBytes(StandardCharsets.UTF_8));
                hash.update((byte) 0);
            }
            return HexFormat.of().formatHex(hash.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Transactional
    UUID create(Mode mode, boolean scheduled, List<MarketData> instruments, SyncSource source) {
        if (instruments.isEmpty()) throw ApiProblem.badRequest("Mindestens ein Instrument ist erforderlich.");
        UUID id = UUID.randomUUID();
        try (var connection = db.getConnection(); var insert = Jdbc.query(connection, """
                INSERT INTO market_sync_run (id, mode, scheduled, sync_source) VALUES (?, ?, ?, ?)
                ON CONFLICT (state) WHERE state = 'RUNNING' DO NOTHING
                """, id, mode.name(), scheduled, source.name())) {
            if (insert.executeUpdate() == 0) throw ApiProblem.conflict("Es läuft bereits ein Sammelabruf.");
            try (var item = connection.prepareStatement("""
                    INSERT INTO market_sync_item (run_id, position, instrument_id, mapping_hash) VALUES (?, ?, ?, ?)
                    """)) {
                int position = 0;
                for (var instrument : instruments) {
                    item.setObject(1, id);
                    item.setInt(2, position++);
                    item.setString(3, instrument.id());
                    item.setString(4, mappingHash(mode, instrument));
                    item.addBatch();
                }
                item.executeBatch();
            }
            return id;
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot create sync job.", e);
        }
    }

    // No DB transaction spans an HTTP request. A crashed worker's lease can be reclaimed.
    @Transactional
    Claim claim() {
        try (var connection = db.getConnection(); var query = connection.prepareStatement("""
                SELECT id, mode, sync_source, scheduled, lease_id FROM market_sync_run
                WHERE state = 'RUNNING' AND (waiting_until IS NULL OR waiting_until <= now())
                  AND (lease_until IS NULL OR lease_until <= now())
                  AND NOT EXISTS (SELECT FROM market_data_pull WHERE state = 'RUNNING' AND lease_until > now())
                FOR UPDATE SKIP LOCKED
                """); var row = query.executeQuery()) {
            if (!row.next()) return null;
            UUID id = row.getObject("id", UUID.class);
            UUID lease = UUID.randomUUID();
            // Read the pending item only after acquiring the run lock, so it sees the last completed item.
            try (var next = Jdbc.query(connection, """
                    SELECT instrument_id, mapping_hash, interruptions, prices_checkpoint, splits_checkpoint, latest_price_date FROM market_sync_item
                    WHERE run_id = ? AND state IS NULL ORDER BY position LIMIT 1
                    """, id); var item = next.executeQuery()) {
                if (!item.next()) throw new IllegalStateException("Active sync job has no pending item.");
                String instrument = item.getString("instrument_id");
                int interruptions = item.getInt("interruptions");
                if (row.getObject("lease_id") != null) {
                    interruptions++;
                    Jdbc.update(connection, """
                        UPDATE market_sync_item SET interruptions = ? WHERE run_id = ? AND instrument_id = ?
                        """, interruptions, id, instrument);
                }
                Jdbc.update(connection, """
                    UPDATE market_sync_run SET lease_id = ?, lease_until = now() + interval '150 seconds',
                        waiting_until = NULL WHERE id = ?
                    """, lease, id);
                var saved = item.getObject("prices_checkpoint", Integer.class);
                var checkpoint = saved == null ? null : new MarketSync.Checkpoint(saved, item.getObject("splits_checkpoint", Integer.class),
                        item.getObject("latest_price_date", LocalDate.class));
                return new Claim(id, lease, Mode.valueOf(row.getString("mode")), source(row), row.getBoolean("scheduled"),
                        instrument, item.getString("mapping_hash"), interruptions, checkpoint);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot claim sync job.", e);
        }
    }

    @Transactional
    void defer(Claim claim, Instant retryAt, MarketSync.Checkpoint checkpoint) {
        try (var connection = db.getConnection(); var release = Jdbc.query(connection, """
                UPDATE market_sync_run SET lease_id = NULL, lease_until = NULL, waiting_until = ?
                WHERE id = ? AND lease_id = ?
                """, Timestamp.from(retryAt), claim.runId(), claim.lease())) {
            if (release.executeUpdate() == 1 && checkpoint != null) {
                Jdbc.update(connection, """
                    UPDATE market_sync_item SET prices_checkpoint = ?, splits_checkpoint = ?, latest_price_date = ?
                    WHERE run_id = ? AND instrument_id = ?
                    """, checkpoint.prices(), checkpoint.splits(), checkpoint.latestPriceDate(), claim.runId(), claim.instrumentId());
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot schedule sync retry.", e);
        }
    }

    @Transactional
    boolean complete(Claim claim, Outcome outcome, boolean stop) {
        try (var connection = db.getConnection(); var lock = Jdbc.query(connection, """
                SELECT id FROM market_sync_run WHERE id = ? AND lease_id = ? FOR UPDATE
                """, claim.runId(), claim.lease()); var row = lock.executeQuery()) {
            if (!row.next()) return false;
            Jdbc.update(connection, """
                UPDATE market_sync_item SET state = ?, saved = ?, message = ?, latest_price_date = ?
                WHERE run_id = ? AND instrument_id = ?
                """, outcome.state().name(), outcome.saved(), outcome.message(), outcome.latestPriceDate(), claim.runId(), claim.instrumentId());
            try (var finish = Jdbc.query(connection, """
                    UPDATE market_sync_run SET lease_id = NULL, lease_until = NULL,
                        state = CASE WHEN ? THEN 'STOPPED' WHEN pending THEN 'RUNNING' ELSE 'FINISHED' END,
                        finished_at = CASE WHEN ? OR NOT pending THEN now() END, stop_reason = ?
                    FROM (SELECT EXISTS (SELECT FROM market_sync_item WHERE run_id = ? AND state IS NULL) AS pending) rest
                    WHERE id = ? RETURNING state
                    """, stop, stop, stop ? outcome.message() : null, claim.runId(), claim.runId());
                 var result = finish.executeQuery()) {
                return result.next() && result.getString(1).equals("RUNNING");
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot finish sync item.", e);
        }
    }

    Run latest() {
        return read("SELECT * FROM market_sync_run ORDER BY started_at DESC, id LIMIT 1");
    }

    Run get(UUID id) {
        var run = read("SELECT * FROM market_sync_run WHERE id = ?", id);
        if (run == null) throw ApiProblem.notFound("Market data run not found.");
        return run;
    }

    private Run read(String select, Object... args) {
        String sql = "SELECT r.*, i.instrument_id, i.state AS item_state, i.saved, i.message, i.latest_price_date FROM (" + select
                + ") r JOIN market_sync_item i ON i.run_id = r.id ORDER BY i.position";
        try (var connection = db.getConnection(); var statement = Jdbc.query(connection, sql, args);
             var row = statement.executeQuery()) {
            if (!row.next()) return null;
            var id = row.getObject("id", UUID.class);
            var mode = Mode.valueOf(row.getString("mode"));
            var source = source(row);
            var state = State.valueOf(row.getString("state"));
            var started = time(row, "started_at");
            var finished = time(row, "finished_at");
            var waiting = time(row, "waiting_until");
            var reason = row.getString("stop_reason");
            var instruments = new ArrayList<String>();
            var outcomes = new ArrayList<Outcome>();
            String current = null;
            do {
                var instrument = row.getString("instrument_id");
                instruments.add(instrument);
                var item = row.getString("item_state");
                if (item != null) {
                    outcomes.add(new Outcome(instrument, ItemState.valueOf(item), row.getInt("saved"), row.getString("message"),
                            row.getObject("latest_price_date", LocalDate.class)));
                } else if (current == null && state == State.RUNNING) {
                    current = instrument;
                }
            } while (row.next());
            return new Run(id, mode, source, state, started, finished, instruments, current, waiting, outcomes, reason);
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot read sync job.", e);
        }
    }

    record Statistics(long running, long pending, long expiredLeases, long stopped, long failed, long lastSuccess) {}

    Statistics statistics() {
        return Jdbc.rows(db, """
            SELECT count(*) FILTER (WHERE state = 'RUNNING') AS running,
                   count(*) FILTER (WHERE lease_until < now()) AS expired_leases,
                   count(*) FILTER (WHERE state = 'STOPPED' AND finished_at > now() - interval '24 hours') AS stopped,
                   (SELECT count(*) FROM market_sync_item i JOIN market_sync_run r ON i.run_id = r.id
                     WHERE r.state = 'RUNNING' AND i.state IS NULL) AS pending,
                   (SELECT count(*) FROM market_sync_item i JOIN market_sync_run r ON i.run_id = r.id
                     WHERE i.state = 'FAILED' AND r.finished_at > now() - interval '24 hours') AS failed,
                   extract(epoch FROM max(finished_at) FILTER (WHERE state = 'FINISHED' AND NOT EXISTS
                       (SELECT FROM market_sync_item i WHERE i.run_id = r.id AND i.state = 'FAILED'))) AS last_success
            FROM market_sync_run r
            """, row -> new Statistics(row.getLong("running"), row.getLong("pending"), row.getLong("expired_leases"),
                    row.getLong("stopped"), row.getLong("failed"), row.getLong("last_success"))).getFirst();
    }

    List<Summary> recent(int limit) {
        if (limit < 1 || limit > 100) throw ApiProblem.badRequest("Limit must be between 1 and 100.");
        return Jdbc.rows(db, """
            SELECT r.id, r.mode, r.sync_source, r.scheduled, r.state, r.started_at, r.finished_at,
                count(*) AS total, count(i.state) AS completed,
                count(*) FILTER (WHERE i.state = 'FAILED') AS failed
            FROM (SELECT * FROM market_sync_run ORDER BY started_at DESC, id LIMIT ?) r
            JOIN market_sync_item i ON i.run_id = r.id
            GROUP BY r.id, r.mode, r.sync_source, r.scheduled, r.state, r.started_at, r.finished_at
            ORDER BY r.started_at DESC, r.id
            """, row -> new Summary(row.getObject("id", UUID.class), Mode.valueOf(row.getString("mode")), source(row),
                State.valueOf(row.getString("state")), row.getBoolean("scheduled"), time(row, "started_at"),
                time(row, "finished_at"), row.getInt("total"), row.getInt("completed"), row.getInt("failed")), limit);
    }

    private static SyncSource source(ResultSet row) throws SQLException {
        var source = row.getString("sync_source");
        return source == null ? null : SyncSource.valueOf(source);
    }

    private static Instant time(ResultSet row, String name) throws SQLException {
        var value = row.getTimestamp(name);
        return value == null ? null : value.toInstant();
    }
}
