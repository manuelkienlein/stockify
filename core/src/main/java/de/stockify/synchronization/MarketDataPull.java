package de.stockify.synchronization;

import de.stockify.exchange.CatalogExchange;
import de.stockify.shared.ApiProblem;
import de.stockify.shared.Jdbc;
import io.quarkus.scheduler.Scheduled;
import io.quarkus.scheduler.Scheduler;
import io.quarkus.scheduler.Trigger;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.io.IOException;
import java.nio.file.Files;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/** One durable queue entry per service. Downloads never hold a database transaction. */
@ApplicationScoped
class MarketDataPull {
    private static final Logger LOG = Logger.getLogger(MarketDataPull.class);
    private final DataSource db;
    private final MarketDataClient client;
    private final MarketDataImport importer;
    private final Scheduler scheduler;
    private final boolean scheduledFull;

    @Inject
    MarketDataPull(DataSource db, MarketDataClient client, MarketDataImport importer, Scheduler scheduler,
                   @ConfigProperty(name = "stockify.market.data-full-sync") boolean scheduledFull) {
        this.db = db;
        this.client = client;
        this.importer = importer;
        this.scheduler = scheduler;
        this.scheduledFull = scheduledFull;
    }

    enum PullState { IDLE, QUEUED, RUNNING, SUCCEEDED, FAILED }
    enum PullStage { DOWNLOADING, IMPORTING }
    record PullStatus(PullState state, PullStage stage, boolean full, Instant startedAt, Instant finishedAt,
                      Instant watermark, long changed, String error, Instant nextScheduledAt, boolean scheduledFull) {}
    private record Claim(UUID lease, Instant watermark, boolean full, String selection) {}

    boolean enabled() { return client.enabled(); }

    Instant nextPriceAt() {
        var trigger = scheduler.isRunning() ? scheduler.getScheduledJob(MarketDataBatch.PRICE_SCHEDULE) : null;
        return trigger == null ? null : trigger.getNextFireTime();
    }

    private Instant nextScheduledAt() {
        if (!scheduler.isRunning()) return null;
        return Stream.of(MarketDataBatch.PRICE_SCHEDULE, MarketDataBatch.SEC_SCHEDULE)
                .map(scheduler::getScheduledJob).filter(Objects::nonNull).map(Trigger::getNextFireTime)
                .filter(Objects::nonNull).min(Instant::compareTo).orElse(null);
    }

    PullStatus status() {
        if (!enabled()) return null;
        var next = nextScheduledAt();
        return Jdbc.rows(db, """
                SELECT state,stage,full_sync,started_at,finished_at,watermark,changed,error
                FROM market_data_pull WHERE endpoint=?
                """, row -> new PullStatus(PullState.valueOf(row.getString("state")),
                row.getString("stage") == null ? null : PullStage.valueOf(row.getString("stage")),
                row.getBoolean("full_sync"), instant(row.getTimestamp("started_at")), instant(row.getTimestamp("finished_at")),
                instant(row.getTimestamp("watermark")), row.getLong("changed"), row.getString("error"), next, scheduledFull),
                client.endpoint()).stream().findFirst().orElse(
                new PullStatus(PullState.IDLE, null, true, null, null, null, 0, null, next, scheduledFull));
    }

    private static Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }

    MarketDataSelection subscription() {
        return Jdbc.rows(db, "SELECT selection FROM market_data_subscription WHERE endpoint=?",
                row -> client.selection(row.getString(1)), client.endpoint()).stream().findFirst()
                .orElseGet(MarketDataSelection::paused);
    }

    void subscribe(MarketDataSelection request) {
        var selection = MarketDataSelection.validate(request, true);
        Jdbc.rows(db, """
                INSERT INTO market_data_subscription AS s(endpoint,selection) VALUES (?,?::jsonb)
                ON CONFLICT(endpoint) DO UPDATE SET selection=excluded.selection,
                  watermark=CASE WHEN s.selection=excluded.selection THEN s.watermark END
                RETURNING endpoint
                """, row -> row.getString(1), client.endpoint(), client.encode(selection));
    }

    @Transactional
    PullStatus changeSubscription(MarketDataSelection previous, MarketDataSelection requested) {
        var expected = MarketDataSelection.validate(previous, true);
        var next = MarketDataSelection.validate(requested, true);
        var additions = next.additionsSince(expected);
        // Keep the worker's lock order (pull before subscription). A stale tab or
        // a busy queue must roll back both the change and the initial import.
        if (!additions.empty()) enqueue(false, true, additions);
        if (expected.equals(MarketDataSelection.paused())) {
            Jdbc.rows(db, """
                    INSERT INTO market_data_subscription(endpoint,selection) VALUES (?,?::jsonb)
                    ON CONFLICT DO NOTHING RETURNING endpoint
                    """, row -> row.getString(1), client.endpoint(), client.encode(expected));
        }
        var changed = Jdbc.rows(db, """
                UPDATE market_data_subscription SET selection=?::jsonb,
                  watermark=CASE WHEN selection=?::jsonb THEN watermark END
                WHERE endpoint=? AND selection=?::jsonb RETURNING endpoint
                """, row -> row.getString(1), client.encode(next), client.encode(next), client.endpoint(), client.encode(expected));
        if (changed.isEmpty()) throw ApiProblem.conflict("Die automatische Auswahl hat sich geändert. Bitte erneut prüfen.");
        return status();
    }

    void schedule() {
        var selection = subscription();
        if (!selection.empty()) enqueue(true, scheduledFull, selection);
    }

    PullStatus start(boolean full) {
        enqueue(false, full, null);
        return status();
    }

    PullStatus start(MarketDataSelection selection) {
        enqueue(false, true, MarketDataSelection.validate(selection, false));
        return status();
    }

    private void enqueue(boolean scheduled, boolean full, MarketDataSelection selection) {
        if (!enabled()) throw ApiProblem.conflict("Market Data ist nicht konfiguriert.");
        // The global checkpoint is valid only for the complete catalog. Manual
        // subsets always fetch history, even after an unrelated successful pull.
        String scope = selection == null || selection.all() && selection.dataset() == MarketDataSelection.Dataset.ALL
                ? null : client.encode(selection);
        var queued = Jdbc.rows(db, """
                INSERT INTO market_data_pull AS p (endpoint,state,full_sync,selection) VALUES (?,'QUEUED',true,?::jsonb)
                ON CONFLICT (endpoint) DO UPDATE SET state='QUEUED',requested_at=now(),
                    selection=excluded.selection,full_sync=(? OR CASE WHEN excluded.selection IS NULL
                      THEN p.watermark IS NULL ELSE NOT EXISTS (
                        SELECT FROM market_data_subscription s WHERE s.endpoint=p.endpoint
                        AND s.selection=excluded.selection AND s.watermark IS NOT NULL) END),stage=NULL,
                    started_at=NULL,finished_at=NULL,error=NULL,changed=0
                WHERE p.state IN ('SUCCEEDED','FAILED') AND (NOT ? OR p.requested_at<now()-interval '30 seconds')
                RETURNING endpoint
                """, row -> row.getString(1), client.endpoint(), scope, full, scheduled);
        if (!scheduled && queued.isEmpty()) throw ApiProblem.conflict("Ein Market-Data-Abgleich ist bereits aktiv.");
    }

    @Scheduled(every = "5s", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void process() {
        if (!enabled()) return;
        var claims = Jdbc.rows(db, """
                UPDATE market_data_pull SET state='RUNNING',stage='DOWNLOADING',started_at=now(),lease=gen_random_uuid(),
                    lease_until=now()+interval '7 minutes'
                WHERE endpoint=? AND (state='QUEUED' OR (state='RUNNING' AND lease_until<now()))
                  AND NOT EXISTS (SELECT FROM market_sync_run WHERE state='RUNNING')
                RETURNING lease,CASE WHEN selection IS NULL THEN watermark ELSE (
                    SELECT s.watermark FROM market_data_subscription s WHERE s.endpoint=market_data_pull.endpoint
                    AND s.selection=market_data_pull.selection) END,full_sync,selection
                """, row -> new Claim(row.getObject(1, UUID.class), instant(row.getTimestamp(2)), row.getBoolean(3), row.getString(4)),
                client.endpoint());
        if (claims.isEmpty()) return;
        var claim = claims.getFirst();
        try {
            var file = Files.createTempFile("stockify-market-data-", ".zip");
            try {
                var through = client.download(file, claim.watermark(), claim.full(), CatalogExchange.MAX_UPLOAD_BYTES, claim.selection());
                // Cover the import's 30-minute transaction timeout without delaying
                // recovery that long if the process dies during the download.
                var renewed = Jdbc.rows(db, """
                        UPDATE market_data_pull SET stage='IMPORTING',lease_until=now()+interval '31 minutes'
                        WHERE endpoint=? AND lease=? RETURNING endpoint
                        """, row -> row.getString(1), client.endpoint(), claim.lease());
                if (renewed.isEmpty()) return;
                importer.commit(file, client.endpoint(), claim.lease(), through);
            } finally {
                Files.deleteIfExists(file);
            }
        } catch (IOException | RuntimeException e) {
            String message = e instanceof ProviderError ? e.getMessage()
                    : "Der Market-Data-Import ist fehlgeschlagen. Daten und Dienstprotokoll prüfen.";
            LOG.warnf("Market Data pull failed (%s): %s", e.getClass().getSimpleName(), message);
            Jdbc.rows(db, """
                    UPDATE market_data_pull SET state='FAILED',stage=NULL,error=?,finished_at=now(),lease=NULL,lease_until=NULL
                    WHERE endpoint=? AND lease=? RETURNING endpoint
                    """, row -> row.getString(1), message, client.endpoint(), claim.lease());
        }
    }
}
