package de.stockify.marketdata;

import de.stockify.shared.ApiProblem;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static de.stockify.marketdata.MarketModels.Page;

public final class MarketJdbc {
    private MarketJdbc() {}

    public static void requireInstrument(Connection connection, String id) throws SQLException {
        requireEntity(connection, "SELECT 1 FROM instrument WHERE id = ?", id, "Instrument does not exist.");
    }

    public static void requireEntity(Connection connection, String sql, String id, String error) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, id);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    throw ApiProblem.notFound(error);
                }
            }
        }
    }

    public static String decimalText(BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros().toPlainString();
    }

    public static <T> Page<T> page(ResultSet result, String idColumn, RowReader<T> reader, int offset, int limit) throws SQLException {
        long total = 0;
        List<T> items = new ArrayList<>();
        while (result.next()) {
            total = result.getLong("total");
            if (result.getString(idColumn) != null) {
                items.add(reader.read(result));
            }
        }
        return new Page<>(items, total, offset, limit);
    }

    public static RuntimeException databaseError(SQLException exception) {
        if ("21000".equals(exception.getSQLState())) return ApiProblem.conflict("Mehrere Notierungen für dieses Anbietersymbol und diese Währung.");
        if ("23514".equals(exception.getSQLState())) return ApiProblem.badRequest("Unbekanntes Land, unbekannte Währung oder ungültiger Marktwert.");
        return new IllegalStateException("Market data operation failed.", exception);
    }

    @FunctionalInterface
    public interface RowReader<T> {
        T read(ResultSet result) throws SQLException;
    }
}
