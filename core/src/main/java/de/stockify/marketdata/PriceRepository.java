package de.stockify.marketdata;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;

import static de.stockify.marketdata.MarketJdbc.*;
import static de.stockify.marketdata.MarketModels.Page;
import static de.stockify.marketdata.MarketModels.Price;
import static de.stockify.marketdata.MarketModels.PriceBatchInput;
import static de.stockify.marketdata.MarketModels.PriceBatchResult;
import static de.stockify.marketdata.MarketModels.PriceInput;

@ApplicationScoped
public class PriceRepository {
    private final DataSource dataSource;

    @Inject
    public PriceRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public Page<Price> prices(String id, LocalDate from, LocalDate to, String source, String currency, int offset, int limit, boolean preferred) {
        String sql = """
                WITH filtered AS (
                    SELECT instrument_id, quote_date, source, currency, open_price, high_price, low_price, close_price,
                           volume, recorded_at, feed_id, adjusted_close
                    FROM %s
                    WHERE instrument_id = ? AND quote_date BETWEEN coalesce(?, '-infinity'::date) AND coalesce(?, 'infinity'::date)
                      AND source = coalesce(?, source) AND currency = coalesce(?, currency)
                ), filtered_page AS (
                    SELECT * FROM filtered ORDER BY quote_date, source, currency, feed_id LIMIT ? OFFSET ?
                )
                SELECT filtered_page.*, totals.total,
                       split_adjusted_price(filtered_page.instrument_id, filtered_page.quote_date,
                                            filtered_page.close_price) AS split_adjusted_close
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

    public LocalDate latestPriceDate(String id, String source, String currency, LocalDate through) {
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
        return store(id, batch, null, false);
    }

    @Transactional
    public PriceBatchResult importRevisions(String id, PriceBatchInput batch, Map<LocalDate, Instant> revisions) {
        if (!batch.source().startsWith("EODHD.") || revisions == null
                || batch.prices().stream().anyMatch(price -> revisions.get(price.date()) == null)) {
            throw new IllegalArgumentException("Expected versioned provider prices");
        }
        return store(id, batch, revisions, false);
    }

    // A direct observation must not turn a versioned feed into an unversioned local override.
    @Transactional
    public PriceBatchResult importDirect(String id, PriceBatchInput batch) {
        return store(id, batch, null, true);
    }

    private PriceBatchResult store(String id, PriceBatchInput batch, Map<LocalDate, Instant> revisions, boolean direct) {
        String sql = """
                INSERT INTO market_price (feed_id, quote_date, open_price, high_price, low_price,
                                          close_price, volume, recorded_at, adjusted_close, source_updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (feed_id, quote_date) DO UPDATE
                SET open_price = EXCLUDED.open_price, high_price = EXCLUDED.high_price, low_price = EXCLUDED.low_price,
                    close_price = EXCLUDED.close_price, volume = EXCLUDED.volume, recorded_at = EXCLUDED.recorded_at,
                    adjusted_close = EXCLUDED.adjusted_close, source_updated_at = EXCLUDED.source_updated_at
                WHERE (EXCLUDED.source_updated_at IS NULL OR EXCLUDED.source_updated_at > market_price.source_updated_at)
                """;
        if (direct) sql += """
                AND (market_price.open_price, market_price.high_price, market_price.low_price,
                     market_price.close_price, market_price.volume, market_price.adjusted_close)
                    IS DISTINCT FROM
                    (EXCLUDED.open_price, EXCLUDED.high_price, EXCLUDED.low_price,
                     EXCLUDED.close_price, EXCLUDED.volume, EXCLUDED.adjusted_close)
                """;
        var observedAt = direct ? OffsetDateTime.now(ZoneOffset.UTC) : null;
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
                statement.setObject(10, revisions == null ? observedAt : revisions.get(price.date()).atOffset(ZoneOffset.UTC));
                statement.addBatch();
            }
            int changed = 0;
            for (int rows : statement.executeBatch()) if (rows != 0) changed++;
            return new PriceBatchResult(changed);
        } catch (SQLException exception) {
            throw databaseError(exception);
        }
    }

    private Price mapPrice(ResultSet result) throws SQLException {
        OffsetDateTime recordedAt = result.getObject("recorded_at", OffsetDateTime.class);
        return new Price(
                result.getString("instrument_id"), result.getObject("quote_date", LocalDate.class),
                result.getString("source"), result.getString("currency"),
                decimalText(result.getBigDecimal("open_price")), decimalText(result.getBigDecimal("high_price")),
                decimalText(result.getBigDecimal("low_price")), decimalText(result.getBigDecimal("close_price")),
                decimalText(result.getBigDecimal("split_adjusted_close")), decimalText(result.getBigDecimal("adjusted_close")),
                decimalText(result.getBigDecimal("volume")), recordedAt == null ? null : recordedAt.toInstant()
        );
    }

}
