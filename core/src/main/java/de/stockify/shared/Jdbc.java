package de.stockify.shared;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;

public final class Jdbc {
    private Jdbc() {}

    public static PreparedStatement query(Connection connection, String sql, Object... args) throws SQLException {
        var statement = connection.prepareStatement(sql);
        for (int i = 0; i < args.length; i++) statement.setObject(i + 1, args[i]);
        return statement;
    }

    public static void update(Connection connection, String sql, Object... args) throws SQLException {
        try (var statement = query(connection, sql, args)) {
            statement.executeUpdate();
        }
    }

    @FunctionalInterface
    public interface Read<T> {
        T read(ResultSet row) throws SQLException;
    }

    public static <T> List<T> rows(DataSource db, String sql, Read<T> read, Object... args) {
        try (var connection = db.getConnection();
            var statement = query(connection, sql, args);
            var row = statement.executeQuery()) {
            var result = new ArrayList<T>();
            while (row.next()) result.add(read.read(row));
            return result;
        } catch (SQLException e) {
            throw new IllegalStateException("Database query failed", e);
        }
    }
}
