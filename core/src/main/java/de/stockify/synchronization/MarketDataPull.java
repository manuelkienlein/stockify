package de.stockify.synchronization;

import de.stockify.exchange.CatalogExchange;
import de.stockify.shared.ApiProblem;
import de.stockify.shared.Jdbc;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import javax.sql.DataSource;
import org.jboss.logging.Logger;

/** One durable queue entry per service. Downloads never hold a database transaction. */
@ApplicationScoped
class MarketDataPull {
    private static final Logger LOG = Logger.getLogger(MarketDataPull.class);
    private final DataSource db;
    private final MarketDataClient client;
    private final MarketDataImport importer;

    @Inject
    MarketDataPull(DataSource db, MarketDataClient client, MarketDataImport importer) {
        this.db = db;
        this.client = client;
        this.importer = importer;
    }

    enum PullState { IDLE, QUEUED, RUNNING, SUCCEEDED, FAILED }
    record PullStatus(PullState state, Instant startedAt, Instant finishedAt, Instant watermark, long changed, String error) {}
    private record Claim(UUID lease, Instant since) {}

    boolean enabled() { return client.enabled(); }

    PullStatus status() {
        if (!enabled()) return null;
        return Jdbc.rows(db, """
                SELECT state,started_at,finished_at,watermark,changed,error FROM market_data_pull WHERE endpoint=?
                """, row -> new PullStatus(PullState.valueOf(row.getString(1)), instant(row.getTimestamp(2)),
                instant(row.getTimestamp(3)), instant(row.getTimestamp(4)), row.getLong(5), row.getString(6)),
                client.endpoint()).stream().findFirst().orElse(new PullStatus(PullState.IDLE,null,null,null,0,null));
    }

    private static Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }

    PullStatus enqueue(boolean scheduled) {
        if (!enabled()) throw ApiProblem.conflict("Market Data ist nicht konfiguriert.");
        var queued = Jdbc.rows(db, """
                INSERT INTO market_data_pull AS p (endpoint,state) VALUES (?,'QUEUED')
                ON CONFLICT (endpoint) DO UPDATE SET state='QUEUED',requested_at=now(),
                    started_at=NULL,finished_at=NULL,error=NULL,changed=0
                WHERE p.state IN ('SUCCEEDED','FAILED') AND (NOT ? OR p.requested_at<now()-interval '30 seconds')
                RETURNING endpoint
                """, row -> row.getString(1), client.endpoint(), scheduled);
        if (!scheduled && queued.isEmpty()) throw ApiProblem.conflict("Ein Market-Data-Abgleich ist bereits aktiv.");
        return status();
    }

    @Scheduled(every = "5s", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void process() {
        if (!enabled()) return;
        var claims = Jdbc.rows(db, """
                UPDATE market_data_pull SET state='RUNNING',started_at=now(),lease=gen_random_uuid(),
                    lease_until=now()+interval '7 minutes'
                WHERE endpoint=? AND (state='QUEUED' OR (state='RUNNING' AND lease_until<now()))
                RETURNING lease,watermark
                """, row -> new Claim(row.getObject(1,UUID.class),instant(row.getTimestamp(2))), client.endpoint());
        if (claims.isEmpty()) return;
        var claim = claims.getFirst();
        try {
            var file = Files.createTempFile("stockify-market-data-", ".zip");
            try {
                var through = client.download(file, claim.since(), CatalogExchange.MAX_UPLOAD_BYTES);
                // Cover the import's 30-minute transaction timeout without delaying
                // recovery that long if the process dies during the download.
                var renewed = Jdbc.rows(db, """
                        UPDATE market_data_pull SET lease_until=now()+interval '31 minutes'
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
                    UPDATE market_data_pull SET state='FAILED',error=?,finished_at=now(),lease=NULL,lease_until=NULL
                    WHERE endpoint=? AND lease=? RETURNING endpoint
                    """, row -> row.getString(1), message, client.endpoint(), claim.lease());
        }
    }
}
