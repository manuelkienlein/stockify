package de.stockify.catalog;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.sql.*;
import java.util.*;
import javax.sql.DataSource;

import static de.stockify.marketdata.MarketModels.*;
import static de.stockify.shared.Jdbc.*;

@ApplicationScoped
public class InstrumentMappingService {
    private final DataSource db;
    private final InstrumentRepository market;
    private final ObjectMapper json;

    @Inject
    public InstrumentMappingService(DataSource db, InstrumentRepository market, ObjectMapper json) {
        this.json = json;
        this.db = db;
        this.market = market;
    }

    public record Identifier(String brokerId, String isin, String name, String source) {
    }

    public List<Identifier> pending() {
        return rows(db, """
                SELECT DISTINCT broker_id,isin,name,source FROM pending_instrument_match
                WHERE NOT matched ORDER BY name,broker_id
                """,
            row -> new Identifier(row.getString(1), row.getString(2), row.getString(3), row.getString(4)));
    }

    public List<String> pendingKeys() {
        return rows(db, """
                SELECT DISTINCT coalesce(isin,'crypto:'||upper(substr(broker_id,4))) FROM pending_instrument_match
                WHERE NOT matched AND (isin IS NOT NULL OR source='TRADE_REPUBLIC' AND broker_id LIKE 'tr-%')
                """, row -> row.getString(1));
    }

    public List<String> localKeys() {
        return rows(db, """
                SELECT coalesce(isin,'crypto:'||upper(symbol)) FROM instrument WHERE isin IS NOT NULL OR kind='CRYPTO'
                """, row -> row.getString(1));
    }

    public record ImportMatch(Identifier identifier, String instrumentId, boolean confirmed) {}

    public List<ImportMatch> matches() {
        return rows(db, """
                SELECT DISTINCT broker_id,isin,name,source,matched_id,confirmed
                FROM pending_instrument_match ORDER BY name,broker_id,source
                """, row -> new ImportMatch(
                new Identifier(row.getString(1), row.getString(2), row.getString(3), row.getString(4)),
                row.getString(5), row.getBoolean(6)));
    }

    @Transactional
    public int assignMatches(List<ImportMatch> matches) {
        if (matches == null || matches.isEmpty() || matches.stream().anyMatch(m ->
                m == null || m.identifier() == null || m.instrumentId() == null || m.confirmed()))
            throw ApiProblem.badRequest("Nur erkannte Treffer können automatisch zugeordnet werden.");

        // Check the displayed target again in the UPDATE. A concurrent sync may
        // have made a symbol ambiguous. Never create a permanent broker alias here.
        try {
            return rows(db, """
                    WITH requested AS (
                        SELECT item->'identifier' AS i, item->>'instrumentId' AS target
                        FROM jsonb_array_elements(?::jsonb) AS r(item)
                    ), assigned AS (
                        UPDATE import_instrument_match n SET resolved_id=m.matched_id
                        FROM pending_instrument_match m JOIN requested r
                          ON m.source=r.i->>'source' AND m.broker_id=r.i->>'brokerId'
                         AND m.isin IS NOT DISTINCT FROM (r.i->>'isin') AND m.name=r.i->>'name'
                         AND m.matched_id=r.target
                        WHERE NOT m.confirmed AND n.import_id=m.import_id AND n.broker_id=m.broker_id
                          AND n.resolved_id IS NULL
                        RETURNING m.source,m.broker_id,m.isin,m.name,m.matched_id
                    )
                    SELECT count(DISTINCT (source,broker_id,isin,name,matched_id)) FROM assigned
                    """, row -> row.getInt(1), json.writeValueAsString(matches)).getFirst();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize import matches", e);
        }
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
