package de.stockify.catalog;

import de.stockify.shared.ApiProblem;
import java.sql.Connection;
import java.sql.SQLException;

import static de.stockify.shared.Jdbc.query;

final class CatalogWrites {
    private CatalogWrites() {}

    static String required(String value, int max) {
        String text = CatalogService.clean(value, max);
        if (text == null) throw ApiProblem.badRequest("A name is required.");
        return text;
    }

    static Long reference(Connection db, String sql, String code) throws SQLException {
        if (code == null) return null;
        try (var statement = query(db, sql, code); var row = statement.executeQuery()) {
            if (!row.next()) throw ApiProblem.badRequest("Unknown reference code.");
            return row.getLong(1);
        }
    }

    static void change(Connection db, String sql, Object... args) throws SQLException {
        try (var statement = query(db, sql, args)) {
            if (statement.executeUpdate() == 0) throw ApiProblem.notFound("Catalog entry not found.");
        }
    }

    static RuntimeException failure(SQLException error) {
        return switch (String.valueOf(error.getSQLState())) {
            case "23505" -> ApiProblem.conflict("A catalog entry with this code, name or identifier already exists.");
            case "23503", "P0001" -> ApiProblem.conflict("This catalog entry is still referenced by other data.");
            case "23514", "23502", "22001" -> ApiProblem.badRequest("Invalid catalog details.");
            default -> new IllegalStateException("Cannot change catalog entry.", error);
        };
    }
}
