package de.stockify.portfolio;

import de.stockify.ledger.LedgerModels.BookingType;
import de.stockify.shared.ApiProblem;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;

import static de.stockify.portfolio.PortfolioEngine.Entry;
import static de.stockify.portfolio.PortfolioEngine.Instrument;
import static de.stockify.portfolio.PortfolioViews.Valuation;

@ApplicationScoped
class PortfolioRepository {
    private static final String ENTRIES = """
            SELECT l.id, l.sequence, l.booking_date, l.booked_at, l.type, l.amount, l.fee,
                   l.quantity, l.unit_price, l.source, l.corporate_action_id IS NOT NULL AS opening_split,
                   i.id AS instrument_id, i.symbol, i.name, i.kind
              FROM ledger_entry l
              LEFT JOIN instrument i ON i.id = l.instrument_id
             WHERE l.portfolio_id = ? AND l.booking_date <= ? AND l.voided_at IS NULL
             ORDER BY l.booking_date, l.corporate_action_id IS NULL, l.booked_at NULLS LAST, l.sequence
            """;

    private static final String PRICE_SCOPE = """
              FROM eur_instrument_price p
              LEFT JOIN instrument_price_preference choice ON choice.instrument_id=p.instrument_id
             WHERE p.quote_date <= ?
               AND EXISTS (
                   SELECT 1 FROM ledger_entry l
                    WHERE l.portfolio_id = ? AND l.instrument_id = p.instrument_id
                      AND l.booking_date <= ? AND l.voided_at IS NULL
               )
            """;
    private static final String PRICE_PREFERENCE = """
            CASE WHEN choice.feed_id IS NOT NULL THEN p.priority END,
            (p.original_currency = 'EUR') DESC, p.priority, p.feed_id
            """;
    private static final String PRICES = """
            SELECT DISTINCT ON (p.instrument_id) p.instrument_id, p.quote_date, p.source, p.close_price,
                   p.original_currency, p.original_price, p.eur_per_unit, p.rate_date, p.fx_source
            """ + PRICE_SCOPE + "ORDER BY p.instrument_id, p.quote_date DESC, " + PRICE_PREFERENCE;
    private static final String DAILY_PRICES = """
            SELECT DISTINCT ON (p.instrument_id, p.quote_date) p.instrument_id, p.quote_date, p.source, p.close_price,
                   p.original_currency, p.original_price, p.eur_per_unit, p.rate_date, p.fx_source
            """ + PRICE_SCOPE + "AND p.quote_date >= ? ORDER BY p.instrument_id, p.quote_date, " + PRICE_PREFERENCE;

    @Inject DataSource dataSource;

    record Snapshot(String currency, List<Entry> entries, Map<String, Valuation> prices) {}
    record HistorySnapshot(List<Entry> entries, List<PortfolioHistory.Quote> quotes) {}

    @FunctionalInterface
    private interface SnapshotQuery<T> {
        T load(Connection connection, String currency) throws SQLException;
    }

    Snapshot load(String portfolioId, LocalDate through, boolean includePrices) {
        return readSnapshot(portfolioId, (connection, currency) -> new Snapshot(currency,
                entries(connection, portfolioId, through),
                includePrices ? prices(connection, portfolioId, through, through) : Map.of()));
    }

    HistorySnapshot history(String portfolioId, LocalDate from, LocalDate to) {
        return readSnapshot(portfolioId, (connection, currency) -> new HistorySnapshot(entries(connection, portfolioId, to),
                dailyPrices(connection, portfolioId, from, to)));
    }

    HistorySnapshot annualHistory(String portfolioId, LocalDate to) {
        return readSnapshot(portfolioId, (connection, currency) -> {
            var ledger = entries(connection, portfolioId, to);
            if (ledger.isEmpty()) return new HistorySnapshot(ledger, List.of());
            var start = PortfolioAnnualComparison.openingDate(ledger.getFirst().date().getYear());
            return new HistorySnapshot(ledger, dailyPrices(connection, portfolioId, start, to));
        });
    }

    private <T> T readSnapshot(String portfolioId, SnapshotQuery<T> query) {
        try (Connection connection = dataSource.getConnection()) {
            // All catalogue, ledger and price rows are read from one database snapshot.
            connection.setReadOnly(true);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            try {
                var result = query.load(connection, currency(connection, portfolioId));
                connection.commit();
                return result;
            } catch (SQLException | RuntimeException error) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackError) {
                    error.addSuppressed(rollbackError);
                }
                throw error;
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not read portfolio data", exception);
        }
    }

    private String currency(Connection connection, String portfolioId) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT currency_code(base_currency_id) AS base_currency FROM portfolio WHERE id = ?")) {
            statement.setString(1, portfolioId);
            try (var result = statement.executeQuery()) {
                if (!result.next()) throw ApiProblem.notFound("Portfolio not found.");
                return result.getString("base_currency");
            }
        }
    }

    private List<Entry> entries(Connection connection, String portfolioId, LocalDate through) throws SQLException {
        var entries = new ArrayList<Entry>();
        try (var statement = connection.prepareStatement(ENTRIES)) {
            statement.setString(1, portfolioId);
            statement.setObject(2, through);
            try (var result = statement.executeQuery()) {
                while (result.next()) {
                    String instrumentId = result.getString("instrument_id");
                    Instrument instrument = instrumentId == null ? null : new Instrument(instrumentId,
                            result.getString("symbol"), result.getString("name"), result.getString("kind"));
                    entries.add(new Entry(result.getObject("id", UUID.class), result.getLong("sequence"),
                            result.getObject("booking_date", LocalDate.class), result.getObject("booked_at", OffsetDateTime.class),
                            BookingType.valueOf(result.getString("type")), result.getBigDecimal("amount"), result.getBigDecimal("fee"),
                            result.getBigDecimal("quantity"), result.getBigDecimal("unit_price"), result.getString("source"), instrument,
                            result.getBoolean("opening_split")));
                }
            }
        }
        return entries;
    }

    private Map<String, Valuation> prices(Connection connection, String portfolioId, LocalDate quoteThrough,
                                          LocalDate ledgerThrough) throws SQLException {
        var prices = new HashMap<String, Valuation>();
        try (var statement = connection.prepareStatement(PRICES)) {
            bindPrices(statement, portfolioId, quoteThrough, ledgerThrough);
            try (var result = statement.executeQuery()) {
                while (result.next()) {
                    prices.put(result.getString("instrument_id"), marketPrice(result));
                }
            }
        }
        return prices;
    }

    private List<PortfolioHistory.Quote> dailyPrices(Connection connection, String portfolioId,
                                                     LocalDate from, LocalDate to) throws SQLException {
        var quotes = new ArrayList<PortfolioHistory.Quote>();
        // Seed each instrument with just its most recent earlier quote, including instruments
        // first bought during this range. Both reads share the same database snapshot.
        prices(connection, portfolioId, from.minusDays(1), to)
                .forEach((id, mark) -> quotes.add(new PortfolioHistory.Quote(id, mark)));
        try (var statement = connection.prepareStatement(DAILY_PRICES)) {
            bindPrices(statement, portfolioId, to, to);
            statement.setObject(4, from);
            try (var result = statement.executeQuery()) {
                while (result.next()) quotes.add(new PortfolioHistory.Quote(result.getString("instrument_id"), marketPrice(result)));
            }
        }
        return quotes;
    }

    private static void bindPrices(PreparedStatement statement, String portfolioId, LocalDate quoteThrough,
                                   LocalDate ledgerThrough) throws SQLException {
        statement.setObject(1, quoteThrough);
        statement.setString(2, portfolioId);
        statement.setObject(3, ledgerThrough);
    }

    private static Valuation marketPrice(ResultSet result) throws SQLException {
        var rate = result.getBigDecimal("eur_per_unit");
        var fx = rate == null ? null : new PortfolioViews.FxConversion(result.getString("original_currency"),
                result.getBigDecimal("original_price"), rate, result.getObject("rate_date", LocalDate.class),
                result.getString("fx_source"));
        return new Valuation(result.getBigDecimal("close_price"), result.getObject("quote_date", LocalDate.class),
                "MARKET", result.getString("source"), false, fx);
    }
}
