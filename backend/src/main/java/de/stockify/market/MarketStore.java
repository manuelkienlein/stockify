package de.stockify.market;

import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static de.stockify.market.MarketModels.Instrument;
import static de.stockify.market.MarketModels.InstrumentInput;
import static de.stockify.market.MarketModels.InstrumentKind;
import static de.stockify.market.MarketModels.Page;
import static de.stockify.market.MarketModels.Price;
import static de.stockify.market.MarketModels.PriceBatchInput;
import static de.stockify.market.MarketModels.PriceBatchResult;
import static de.stockify.market.MarketModels.PriceInput;

@ApplicationScoped
public class MarketStore {
    private final DataSource dataSource;

    @Inject
    public MarketStore(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public Page<Instrument> instruments(String query, int offset, int limit) {
        String sql = """
                WITH filtered AS (
                    SELECT * FROM instrument_catalog
                    WHERE strpos(lower(name), ?) > 0 OR strpos(lower(symbol), ?) > 0
                       OR strpos(lower(coalesce(isin, '')), ?) > 0 OR strpos(lower(id), ?) > 0
                ), filtered_page AS (
                    SELECT * FROM filtered ORDER BY lower(name), id LIMIT ? OFFSET ?
                )
                SELECT filtered_page.*, totals.total
                FROM (SELECT count(*) AS total FROM filtered) totals LEFT JOIN filtered_page ON true
                ORDER BY lower(filtered_page.name), filtered_page.id
                """;
        try (Connection connection = dataSource.getConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int parameter = 1; parameter <= 4; parameter++) {
                statement.setString(parameter, query);
            }
            statement.setInt(5, limit);
            statement.setInt(6, offset);
            try (ResultSet result = statement.executeQuery()) {
                return page(result, "id", this::mapInstrument, offset, limit);
            }
        } catch (SQLException exception) {
            throw databaseError(exception);
        }
    }

    public Instrument instrument(String id) {
        try (Connection connection = dataSource.getConnection()) {
            return instrument(connection, id);
        } catch (SQLException exception) {
            throw databaseError(exception);
        }
    }

    private Instrument instrument(Connection connection, String id) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT * FROM instrument_catalog WHERE id=?")) {
            statement.setString(1, id);
            try (var result = statement.executeQuery()) {
                if (!result.next()) throw ApiProblem.notFound("Instrument does not exist.");
                return mapInstrument(result);
            }
        }
    }

    @Transactional
    public Instrument createInstrument(InstrumentInput input) {
        String sql = """
                INSERT INTO instrument (id, isin, symbol, name, kind, currency_id, sector_id, country_id)
                VALUES (?, ?, ?, ?, ?, resolve_currency(?), resolve_sector(?), resolve_country(?))
                ON CONFLICT DO NOTHING
                """;
        try (Connection connection = dataSource.getConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, input.id());
            statement.setString(2, input.isin());
            statement.setString(3, input.symbol());
            statement.setString(4, input.name());
            statement.setString(5, input.kind().name());
            statement.setString(6, input.currency());
            statement.setString(7, input.sector());
            statement.setString(8, input.country());
            if (statement.executeUpdate() == 0) {
                throw ApiProblem.conflict("An instrument with this ID or ISIN already exists.");
            }
            return instrument(connection, input.id());
        } catch (SQLException exception) {
            throw databaseError(exception);
        }
    }

    public Page<Price> prices(String id, LocalDate from, LocalDate to, String source, String currency, int offset, int limit, boolean preferred) {
        String sql = """
                WITH filtered AS (
                    SELECT instrument_id, quote_date, source, currency, open_price, high_price, low_price, close_price,
                           volume, recorded_at, feed_id
                    FROM %s
                    WHERE instrument_id = ? AND quote_date BETWEEN coalesce(?, '-infinity'::date) AND coalesce(?, 'infinity'::date)
                      AND source = coalesce(?, source) AND currency = coalesce(?, currency)
                ), filtered_page AS (
                    SELECT * FROM filtered ORDER BY quote_date, source, currency, feed_id LIMIT ? OFFSET ?
                )
                SELECT filtered_page.*, totals.total
                FROM (SELECT count(*) AS total FROM filtered) totals LEFT JOIN filtered_page ON true
                ORDER BY filtered_page.quote_date, filtered_page.source, filtered_page.currency, filtered_page.feed_id
                """.formatted(preferred ? "preferred_instrument_price" : "instrument_price");
        try (Connection connection = dataSource.getConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            requireInstrument(connection, id);
            statement.setString(1, id);
            statement.setObject(2, from, Types.DATE);
            statement.setObject(3, to, Types.DATE);
            statement.setString(4, source);
            statement.setString(5, currency);
            statement.setInt(6, limit);
            statement.setInt(7, offset);
            try (ResultSet result = statement.executeQuery()) {
                return page(result, "instrument_id", this::mapPrice, offset, limit);
            }
        } catch (SQLException exception) {
            throw databaseError(exception);
        }
    }

    LocalDate latestPriceDate(String id, String source, String currency, LocalDate through) {
        String sql = """
                SELECT max(quote_date) FROM instrument_price
                WHERE instrument_id = ? AND source = ? AND currency = ? AND quote_date <= ?
                """;
        try (Connection connection = dataSource.getConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, id);
            statement.setString(2, source);
            statement.setString(3, currency);
            statement.setObject(4, through);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getObject(1, LocalDate.class) : null;
            }
        } catch (SQLException exception) {
            throw databaseError(exception);
        }
    }

    @Transactional
    public PriceBatchResult upsertPrices(String id, PriceBatchInput batch) {
        String sql = """
                INSERT INTO market_price (feed_id, quote_date, open_price, high_price, low_price,
                                          close_price, volume, recorded_at, adjusted_close)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (feed_id, quote_date) DO UPDATE
                SET open_price = EXCLUDED.open_price, high_price = EXCLUDED.high_price, low_price = EXCLUDED.low_price,
                    close_price = EXCLUDED.close_price, volume = EXCLUDED.volume, recorded_at = EXCLUDED.recorded_at,
                    adjusted_close = EXCLUDED.adjusted_close
                """;
        try (Connection connection = dataSource.getConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            requireInstrument(connection, id);
            long feed;
            try (var lookup = connection.prepareStatement("SELECT ensure_price_feed(?,?,?)")) {
                lookup.setString(1, id);
                lookup.setString(2, batch.source());
                lookup.setString(3, batch.currency());
                try (var row = lookup.executeQuery()) { row.next(); feed = row.getLong(1); }
            }
            // Consistent ordering avoids inverted lock acquisition when two batches overlap.
            List<PriceInput> ordered = batch.prices().stream().sorted(Comparator.comparing(PriceInput::date)).toList();
            for (PriceInput price : ordered) {
                statement.setLong(1, feed);
                statement.setObject(2, price.date());
                statement.setBigDecimal(3, price.open());
                statement.setBigDecimal(4, price.high());
                statement.setBigDecimal(5, price.low());
                statement.setBigDecimal(6, price.close());
                statement.setBigDecimal(7, price.volume());
                statement.setObject(8, price.recordedAt());
                statement.setBigDecimal(9, price.adjustedClose());
                statement.addBatch();
            }
            statement.executeBatch();
            return new PriceBatchResult(ordered.size());
        } catch (SQLException exception) {
            throw databaseError(exception);
        }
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

    static void requireInstrument(Connection connection, String id) throws SQLException {
        requireEntity(connection, "SELECT 1 FROM instrument WHERE id = ?", id, "Instrument does not exist.");
    }

    private static void requireEntity(Connection connection, String sql, String id, String error) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, id);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    throw ApiProblem.notFound(error);
                }
            }
        }
    }

    private Instrument mapInstrument(ResultSet result) throws SQLException {
        return new Instrument(
                result.getString("id"), result.getString("isin"), result.getString("symbol"), result.getString("name"),
                InstrumentKind.valueOf(result.getString("kind")), result.getString("currency"), result.getString("sector"),
                result.getString("country"), result.getObject("created_at", OffsetDateTime.class).toInstant(),
                result.getString("description"),result.getBigDecimal("pe_ttm"),result.getBigDecimal("close_price"),
                result.getObject("quote_date",LocalDate.class),result.getString("quote_currency"), result.getString("quote_source")
        );
    }

    private Price mapPrice(ResultSet result) throws SQLException {
        OffsetDateTime recordedAt = result.getObject("recorded_at", OffsetDateTime.class);
        return new Price(
                result.getString("instrument_id"), result.getObject("quote_date", LocalDate.class),
                result.getString("source"), result.getString("currency"),
                decimalText(result.getBigDecimal("open_price")), decimalText(result.getBigDecimal("high_price")),
                decimalText(result.getBigDecimal("low_price")), decimalText(result.getBigDecimal("close_price")),
                decimalText(result.getBigDecimal("volume")), recordedAt == null ? null : recordedAt.toInstant()
        );
    }

    static String decimalText(BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros().toPlainString();
    }

    static <T> Page<T> page(ResultSet result, String idColumn, RowReader<T> reader, int offset, int limit) throws SQLException {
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

    private static RuntimeException databaseError(SQLException exception) {
        if ("23514".equals(exception.getSQLState())) return ApiProblem.badRequest("Unbekanntes Land, unbekannte Währung oder ungültiger Marktwert.");
        return new IllegalStateException("Market data operation failed.", exception);
    }

    @FunctionalInterface
    interface RowReader<T> {
        T read(ResultSet result) throws SQLException;
    }
}
