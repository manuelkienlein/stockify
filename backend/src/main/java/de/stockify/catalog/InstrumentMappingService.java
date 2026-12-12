package de.stockify.catalog;

import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.sql.*;
import java.util.*;
import javax.sql.DataSource;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

import static de.stockify.marketdata.MarketModels.*;
import static de.stockify.shared.Jdbc.*;

@ApplicationScoped
public class InstrumentMappingService {
    private final DataSource db;
    private final InstrumentRepository market;

    @Inject
    public InstrumentMappingService(DataSource db, InstrumentRepository market) {
        this.db = db;
        this.market = market;
    }

    public record Identifier(String brokerId, @Schema(nullable = true) String isin, String name, String source) {
    }

    public List<Identifier> pending() {
        return rows(db, "SELECT DISTINCT broker_id,isin,name,source FROM import_instrument_match n JOIN import_batch p ON p.id=n.import_id WHERE p.status='PENDING' AND resolved_id IS NULL ORDER BY name,broker_id",
            row -> new Identifier(row.getString(1), row.getString(2), row.getString(3), row.getString(4)));
    }

    @Transactional
    public void resolve(String id, Identifier item) {
        var instrument = market.instrument(id);
        if (item == null || (item.isin() != null && !item.isin().equals(instrument.isin())))
            throw ApiProblem.badRequest("ISIN must match the selected instrument.");
        try (var connection = db.getConnection()) {
            try (var statement = query(connection, """
                UPDATE import_instrument_match n SET resolved_id=? FROM import_batch p
                WHERE p.status='PENDING' AND p.id=n.import_id AND p.source=? AND broker_id=? AND isin IS NOT DISTINCT FROM ?
                  AND name=? AND resolved_id IS NULL
                """, id, item.source(), item.brokerId(), item.isin(), item.name())) {
                if (statement.executeUpdate() == 0)
                    throw ApiProblem.conflict("Identifier already resolved.");
            }
            if (item.isin() == null) {
                try (var statement = query(connection, """
                    INSERT INTO instrument_broker_alias VALUES (?,?,?,?)
                    ON CONFLICT(source,broker_id,broker_name) DO UPDATE SET instrument_id=excluded.instrument_id
                    WHERE instrument_broker_alias.instrument_id=excluded.instrument_id
                    """, item.source(), item.brokerId(), item.name(), id)) {
                    if (statement.executeUpdate() == 0)
                        throw ApiProblem.conflict("Provider identifier already assigned.");
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot resolve identifier", e);
        }
    }
}
