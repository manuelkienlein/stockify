package de.stockify.ledger;

import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static de.stockify.ledger.LedgerModels.*;

@ApplicationScoped
class ImportBatchRepository {
    UUID createBatch(Connection c, String portfolio, Source source, String filename, byte[] original) throws SQLException {
        UUID id = UUID.randomUUID();
        try (var stmt = c.prepareStatement("""
                INSERT INTO import_batch(id,portfolio_id,source,filename,original_csv,status,inserted_count,duplicate_count,conflict_count)
                VALUES (?,?,?,?,?,'UPLOADED',0,0,0)
                """)) {
            stmt.setObject(1,id);
            stmt.setString(2,portfolio);
            stmt.setString(3,source.name());
            stmt.setString(4,filename);
            stmt.setBytes(5,original);
            stmt.executeUpdate();
        }
        return id;
    }

    void finishBatch(Connection c, String portfolio, UUID id, Source source, ImportResult result) throws SQLException {
        try (var stmt = c.prepareStatement("""
                UPDATE import_batch SET source=?, status=?, inserted_count=inserted_count+?,
                    duplicate_count=duplicate_count+?, conflict_count=conflict_count+?,
                    pending_payload=CASE WHEN ? THEN pending_payload ELSE NULL END WHERE portfolio_id=? AND id=?
                """)) {
            stmt.setString(1,source.name());
            stmt.setString(2,result.pending()>0 ? "PENDING" : "COMPLETED");
            stmt.setInt(3,result.added());
            stmt.setInt(4,result.duplicates());
            stmt.setInt(5,result.conflicts());
            stmt.setBoolean(6,result.pending()>0);
            stmt.setString(7,portfolio);
            stmt.setObject(8,id);
            stmt.executeUpdate();
        }
    }

    void claimUpload(Connection c, String portfolio, UUID id, String filename) throws SQLException {
        try (var stmt = c.prepareStatement("""
                SELECT id FROM import_batch WHERE portfolio_id=? AND id=? AND filename=? AND status='UPLOADED' FOR UPDATE
                """)) {
            stmt.setString(1,portfolio);
            stmt.setObject(2,id);
            stmt.setString(3,filename);
            try (var row=stmt.executeQuery()) {
                if (!row.next()) throw de.stockify.shared.ApiProblem.conflict("Upload unbekannt oder bereits verarbeitet.");
            }
        }
    }

    List<ImportBatch> batches(Connection connection, String portfolioId, int limit, int offset) throws SQLException {
        try (var statement = connection.prepareStatement("""
            SELECT id, portfolio_id, source, filename, received_at, inserted_count, duplicate_count, conflict_count, status, original_csv IS NOT NULL AS has_original
            FROM import_batch WHERE portfolio_id = ? ORDER BY received_at DESC, id LIMIT ? OFFSET ?
            """)) {
            statement.setString(1, portfolioId);
            statement.setInt(2, limit);
            statement.setInt(3, offset);
            try (var rows = statement.executeQuery()) {
                List<ImportBatch> result = new ArrayList<>();
                while (rows.next()) {
                    result.add(new ImportBatch(rows.getObject("id", UUID.class), rows.getString("portfolio_id"),
                        Source.valueOf(rows.getString("source")), rows.getString("filename"),
                        rows.getObject("received_at", OffsetDateTime.class), rows.getInt("inserted_count"),
                        rows.getInt("duplicate_count"), rows.getInt("conflict_count"), rows.getString("status"), rows.getBoolean("has_original")));
                }
                return List.copyOf(result);
            }
        }
    }

}
