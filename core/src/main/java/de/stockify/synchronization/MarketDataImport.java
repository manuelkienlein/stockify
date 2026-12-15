package de.stockify.synchronization;

import de.stockify.exchange.CatalogExchange;
import de.stockify.shared.Jdbc;
import io.quarkus.narayana.jta.runtime.TransactionConfiguration;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import javax.sql.DataSource;

@ApplicationScoped
class MarketDataImport {
    private final DataSource db;
    private final CatalogExchange exchange;

    @Inject
    MarketDataImport(DataSource db, CatalogExchange exchange) {
        this.db = db;
        this.exchange = exchange;
    }

    // Only the worker that still owns the lease may publish data and advance the checkpoint.
    @Transactional
    @TransactionConfiguration(timeout = 1800)
    void commit(Path file, String endpoint, UUID lease, Instant through) {
        var changed = exchange.loadMarketData(file);
        var completed = Jdbc.rows(db, """
                UPDATE market_data_pull SET state='SUCCEEDED',stage=NULL,finished_at=now(),watermark=?,changed=?,
                    lease=NULL,lease_until=NULL WHERE endpoint=? AND lease=? RETURNING endpoint
                """, row -> row.getString(1), Timestamp.from(through), changed, endpoint, lease);
        if (completed.isEmpty()) throw new IllegalStateException("Market Data lease expired");
    }
}
