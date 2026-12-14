package de.stockify.watchlist;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;

import static de.stockify.marketdata.MarketJdbc.*;

@ApplicationScoped
public class WatchlistRepository {
    private final DataSource dataSource;

    @Inject
    public WatchlistRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public List<String> watchlist(String portfolioId) {
        String sql = "SELECT instrument_id FROM watchlist_entry WHERE portfolio_id = ? ORDER BY created_at, instrument_id";
        try (Connection connection = dataSource.getConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            requirePortfolio(connection, portfolioId);
            statement.setString(1, portfolioId);
            try (ResultSet result = statement.executeQuery()) {
                List<String> instruments = new ArrayList<>();
                while (result.next()) {
                    instruments.add(result.getString("instrument_id"));
                }
                return instruments;
            }
        } catch (SQLException exception) {
            throw databaseError(exception);
        }
    }

    @Transactional
    public void addToWatchlist(String portfolioId, String instrumentId) {
        String sql = "INSERT INTO watchlist_entry (portfolio_id, instrument_id) VALUES (?, ?) ON CONFLICT DO NOTHING";
        try (Connection connection = dataSource.getConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            requirePortfolio(connection, portfolioId);
            requireInstrument(connection, instrumentId);
            statement.setString(1, portfolioId);
            statement.setString(2, instrumentId);
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw databaseError(exception);
        }
    }

    @Transactional
    public void removeFromWatchlist(String portfolioId, String instrumentId) {
        String sql = "DELETE FROM watchlist_entry WHERE portfolio_id = ? AND instrument_id = ?";
        try (Connection connection = dataSource.getConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            requirePortfolio(connection, portfolioId);
            statement.setString(1, portfolioId);
            statement.setString(2, instrumentId);
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw databaseError(exception);
        }
    }

    private static void requirePortfolio(Connection connection, String id) throws SQLException {
        requireEntity(connection, "SELECT 1 FROM portfolio WHERE id = ?", id, "Portfolio does not exist.");
    }

}
