package de.stockify.synchronization;

import de.stockify.exchange.CatalogExchange;
import de.stockify.marketdata.MarketEventsService;
import de.stockify.marketdata.PriceRepository;
import de.stockify.shared.Jdbc;
import io.quarkus.narayana.jta.runtime.TransactionConfiguration;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;

@ApplicationScoped
class MarketDataImport {
    private final DataSource db;
    private final CatalogExchange exchange;
    private final PriceRepository prices;
    private final MarketEventsService events;

    @Inject
    MarketDataImport(DataSource db, CatalogExchange exchange, PriceRepository prices, MarketEventsService events) {
        this.prices = prices;
        this.events = events;
        this.db = db;
        this.exchange = exchange;
    }

    @Transactional
    int commitSplits(List<MarketEventsService.ActionInput> actions) {
        int splits = 0;
        for (var action : actions) splits += events.register(action, null).changed();
        return splits;
    }

    // A conflicting action must roll back the associated price update too.
    @Transactional
    MarketSync.SeriesResult commitSeries(String id, Optional<MarketDataReader.Quotes> data, List<MarketEventsService.ActionInput> actions) {
        int splits = commitSplits(actions);
        int changed = data.map(q -> prices.importRevisions(id, q.batch(), q.revisions()).upserted()).orElse(0);
        return new MarketSync.SeriesResult(data.isPresent() || !actions.isEmpty(), changed, splits);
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
