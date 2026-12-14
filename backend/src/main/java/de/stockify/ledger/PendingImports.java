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

    private final ObjectMapper json;

    private final LedgerRepository ledger;

    @Inject
    public PendingImports(ObjectMapper json, LedgerRepository ledger) {
        this.json = json;
        this.ledger = ledger;
    }

    public record PendingSummary(UUID id, String filename, int bookings, int unresolved) {
    }

    record Identifier(String id, String isin, String name) {
    }

    void stage(Connection connection, UUID id, ImportInput input, List<Identifier> missing) throws SQLException {
        try (var statement = connection.prepareStatement("UPDATE import_batch SET pending_payload=?::jsonb,status='PENDING' WHERE id=?")) {
            statement.setString(1, json.writeValueAsString(input));
            statement.setObject(2,id);
            statement.executeUpdate();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        try (var statement = connection.prepareStatement("INSERT INTO import_instrument_match(import_id,broker_id,isin,name) VALUES (?,?,?,?) ON CONFLICT DO NOTHING")) {
            for (var i : missing) {
                statement.setObject(1, id);
                statement.setString(2, i.id());
                statement.setString(3, i.isin());
                statement.setString(4, i.name());
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }

    List<PendingSummary> list(String portfolio) {
        return ledger.withConnection(connection -> {
            try (var statement = connection.prepareStatement("""
                    SELECT id, filename, jsonb_array_length(pending_payload->'transactions'),
                           (SELECT count(*) FROM import_instrument_match m
                            WHERE m.import_id=b.id AND m.resolved_id IS NULL)
                    FROM import_batch b WHERE portfolio_id=? AND status='PENDING' ORDER BY received_at
                    """)) {
                statement.setString(1, portfolio);
                try (var row = statement.executeQuery()) {
                    var items = new ArrayList<PendingSummary>();
                    while (row.next()) items.add(new PendingSummary(row.getObject(1, UUID.class), row.getString(2),
                            row.getInt(3), row.getInt(4)));
                    return items;
                }
            }
        });
    }

    ImportInput load(Connection connection, String portfolio, UUID id) throws SQLException {
        ImportInput input;
        try (var statement = connection.prepareStatement("SELECT pending_payload FROM import_batch WHERE id=? AND portfolio_id=? AND status='PENDING' FOR UPDATE")) {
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
        try (var statement = connection.prepareStatement("SELECT broker_id,resolved_id FROM import_instrument_match WHERE import_id=? AND resolved_id IS NOT NULL")) {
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

}
