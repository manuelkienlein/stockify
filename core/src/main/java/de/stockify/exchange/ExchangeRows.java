package de.stockify.exchange;

import de.stockify.shared.ApiProblem;
import java.sql.*;
import java.util.*;
import static de.stockify.shared.Jdbc.query;

/** JDBC helpers for bounded batches of catalog rows. Time series stay in PostgreSQL. */
final class ExchangeRows {
    private ExchangeRows() {}

    enum Change { ADDED, UPDATED, SKIPPED }

    static CatalogExchange.DatasetSummary merge(Connection db, CatalogExchangeData part) throws SQLException {
        int added = 0, updated = 0, skipped = 0;
        try (var ps = db.prepareStatement("SELECT * FROM " + part.table)) {
            ps.setFetchSize(512);
            try (var rows = ps.executeQuery()) {
                while (rows.next()) {
                    Change change = switch (part) {
                        case INSTRUMENTS -> InstrumentMerge.merge(db,rows);
                        case ORGANIZATIONS -> OrganizationMerge.merge(db,rows);
                        default -> ReferenceMerge.merge(db,part,rows);
                    };
                    switch (change) {
                        case ADDED -> added++;
                        case UPDATED -> updated++;
                        case SKIPPED -> skipped++;
                    }
                }
            }
        }
        return new CatalogExchange.DatasetSummary(part,added,updated,skipped);
    }

    static <T> T one(Connection db, String sql, de.stockify.shared.Jdbc.Read<T> read, Object... args) throws SQLException {
        try (var ps = query(db, sql, args); var rs = ps.executeQuery()) {
            if (!rs.next()) return null;
            T result = read.read(rs);
            if (rs.next()) throw ApiProblem.conflict("Mehrere lokale Treffer. Bitte die Kennungen in der Datei prüfen.");
            return result;
        }
    }

    static String text(ResultSet row, String column) throws SQLException {
        String value = row.getString(column);
        return value == null || value.isBlank() ? null : value.strip();
    }

    static String required(ResultSet row, String column) throws SQLException {
        var value = text(row,column);
        if (value == null) throw ApiProblem.badRequest("Pflichtfeld fehlt: " + column);
        return value;
    }

    static String upper(String value) { return value == null ? null : value.toUpperCase(Locale.ROOT); }

}
