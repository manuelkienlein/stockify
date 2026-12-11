package de.stockify.ledger;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.sql.*;
import java.util.*;
import static de.stockify.ledger.LedgerModels.*;

@ApplicationScoped
public class PendingImports {

    @Inject
    ObjectMapper json;

    @Inject
    LedgerRepository ledger;

    public record Summary(UUID id, String filename) {
    }

    record Identifier(String id, String isin, String name) {
    }

    UUID stage(Connection connection, String portfolio, ImportInput input, List<Identifier> missing) throws SQLException {
        UUID id;
        try (var statement = connection.prepareStatement("""
            INSERT INTO pending_import (id,portfolio_id,filename,payload) VALUES (?,?,?,?::jsonb)
            ON CONFLICT (portfolio_id,(md5(payload::text))) DO UPDATE SET filename=excluded.filename
            WHERE pending_import.payload=excluded.payload RETURNING id
            """)) {
            statement.setObject(1, UUID.randomUUID());
            statement.setString(2, portfolio);
            statement.setString(3, input.filename());
            statement.setString(4, json.writeValueAsString(input));
            try (var row = statement.executeQuery()) {
                if (!row.next())
                    throw ApiProblem.conflict("Import fingerprint conflict.");
                id = row.getObject(1, UUID.class);
            }
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        try (var statement = connection.prepareStatement("INSERT INTO pending_identifier(import_id,broker_id,isin,name) VALUES (?,?,?,?) ON CONFLICT DO NOTHING")) {
            for (var i : missing) {
                statement.setObject(1, id);
                statement.setString(2, i.id());
                statement.setString(3, i.isin());
                statement.setString(4, i.name());
                statement.addBatch();
            }
            statement.executeBatch();
        }
        return id;
    }

    List<Summary> list(String portfolio) {
        return ledger.withConnection(connection -> {
            try (var statement = connection.prepareStatement("SELECT id,filename FROM pending_import WHERE portfolio_id=? ORDER BY received_at")) {
                statement.setString(1, portfolio);
                try (var row = statement.executeQuery()) {
                    var items = new ArrayList<Summary>();
                    while (row.next()) items.add(new Summary(row.getObject(1, UUID.class), row.getString(2)));
                    return items;
                }
            }
        });
    }

    ImportInput load(Connection connection, String portfolio, UUID id) throws SQLException {
        ImportInput input;
        try (var statement = connection.prepareStatement("SELECT payload FROM pending_import WHERE id=? AND portfolio_id=? FOR UPDATE")) {
            statement.setObject(1, id);
            statement.setString(2, portfolio);
            try (var row = statement.executeQuery()) {
                if (!row.next())
                    throw ApiProblem.notFound("Pending import not found.");
                input = json.readValue(row.getString(1), ImportInput.class);
            }
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        Map<String, String> aliases = new HashMap<>();
        try (var statement = connection.prepareStatement("SELECT broker_id,resolved_id FROM pending_identifier WHERE import_id=? AND resolved_id IS NOT NULL")) {
            statement.setObject(1, id);
            try (var row = statement.executeQuery()) {
                while (row.next()) aliases.put(row.getString(1), row.getString(2));
            }
        }
        if (aliases.isEmpty())
            return input;
        var entries = input.transactions().stream().map(e -> new EntryInput(aliases.getOrDefault(e.instrumentId(), e.instrumentId()),
            e.date(), e.timestamp(), e.type(), e.amount(), e.fee(), e.quantity(), e.unitPrice(), e.currency(), e.externalReference(),
            e.note(), e.existingEntryId())).toList();
        return new ImportInput(input.filename(), input.source(),
            input.instruments().stream().filter(i -> !aliases.containsKey(i.id())).toList(), entries);
    }

    void remove(Connection connection, String portfolio, UUID id) throws SQLException {
        try (var statement = connection.prepareStatement("DELETE FROM pending_import WHERE portfolio_id=? AND id=?")) {
            statement.setString(1, portfolio);
            statement.setObject(2, id);
            statement.executeUpdate();
        }
    }
}
