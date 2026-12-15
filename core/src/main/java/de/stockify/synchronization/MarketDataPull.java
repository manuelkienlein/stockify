package de.stockify.synchronization;

import de.stockify.exchange.CatalogExchange;
import de.stockify.shared.ApiProblem;
import de.stockify.shared.Jdbc;
import io.quarkus.scheduler.Scheduled;
import io.quarkus.scheduler.Scheduler;
import io.quarkus.scheduler.Trigger;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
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
    private record Claim(UUID lease, Instant watermark, boolean full) {}

    boolean enabled() { return client.enabled(); }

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

    void schedule() {
        enqueue(true, scheduledFull);
    }

    PullStatus start(boolean full) {
        enqueue(false, full);
        return status();
    }

    private void enqueue(boolean scheduled, boolean full) {
        if (!enabled()) throw ApiProblem.conflict("Market Data ist nicht konfiguriert.");
        var queued = Jdbc.rows(db, """
                INSERT INTO market_data_pull AS p (endpoint,state,full_sync) VALUES (?,'QUEUED',true)
                ON CONFLICT (endpoint) DO UPDATE SET state='QUEUED',requested_at=now(),
                    full_sync=(? OR p.watermark IS NULL),stage=NULL,
                    started_at=NULL,finished_at=NULL,error=NULL,changed=0
                WHERE p.state IN ('SUCCEEDED','FAILED') AND (NOT ? OR p.requested_at<now()-interval '30 seconds')
                RETURNING endpoint
                """, row -> row.getString(1), client.endpoint(), full, scheduled);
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
                RETURNING lease,watermark,full_sync
                """, row -> new Claim(row.getObject(1, UUID.class), instant(row.getTimestamp(2)), row.getBoolean(3)),
                client.endpoint());
        if (claims.isEmpty()) return;
        var claim = claims.getFirst();
        try {
            var file = Files.createTempFile("stockify-market-data-", ".zip");
            try {
                var through = client.download(file, claim.watermark(), claim.full(), CatalogExchange.MAX_UPLOAD_BYTES);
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
