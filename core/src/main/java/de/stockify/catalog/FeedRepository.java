package de.stockify.catalog;

import de.stockify.marketdata.MarketJdbc;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.sql.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import javax.sql.DataSource;

import static de.stockify.marketdata.MarketModels.*;
import static de.stockify.shared.Jdbc.*;

@ApplicationScoped
public class FeedRepository {
    private final DataSource db;

    @Inject
    public FeedRepository(DataSource db) {
        this.db = db;
    }

    public record PriceFeed(String id, String venue, String mic, String symbol, String currency,
                            String provider, String providerSymbol, LocalDate latestQuoteDate, boolean preferred) {}

    public List<PriceFeed> priceFeeds(String id) {
        try (var connection = db.getConnection()) {
            MarketJdbc.requireInstrument(connection, id);
            try (var ps = query(connection, """
                    SELECT f.id,nullif(e.code,'UNSPECIFIED') venue,e.mic,nullif(l.symbol,l.instrument_id) symbol,
                           currency_code(l.currency_id) currency,s.provider,s.external_key,
                           (SELECT max(quote_date) FROM market_price p WHERE p.feed_id=f.id AND quote_date<=current_date) latest,
                           pref.feed_id IS NOT NULL preferred
                    FROM market_listing l JOIN exchange e ON e.id=l.exchange_id
                    JOIN market_price_feed f ON f.listing_id=l.id JOIN source_catalog s ON s.id=f.source_id
                    LEFT JOIN instrument_price_preference pref ON pref.instrument_id=l.instrument_id AND pref.feed_id=f.id
                    WHERE l.instrument_id=?
                    ORDER BY venue NULLS LAST,l.symbol,currency,s.provider,s.external_key,f.id
                    """, id); var row = ps.executeQuery()) {
                var feeds = new ArrayList<PriceFeed>();
                while (row.next()) {
                    feeds.add(new PriceFeed(row.getString("id"), row.getString("venue"), row.getString("mic"),
                            row.getString("symbol"), row.getString("currency"), row.getString("provider"),
                            row.getString("external_key"), row.getObject("latest", LocalDate.class), row.getBoolean("preferred")));
                }
                return feeds;
            }
        } catch (SQLException e) {
            throw MarketJdbc.databaseError(e);
        }
    }

    @Transactional
    public void prefer(String id, Long feedId) {
        try (var connection = db.getConnection()) {
            MarketJdbc.requireInstrument(connection, id);
            if (feedId == null) {
                update(connection, "DELETE FROM instrument_price_preference WHERE instrument_id=?", id);
                return;
            }
            CatalogWrites.change(connection, """
                    INSERT INTO instrument_price_preference(instrument_id,feed_id)
                    SELECT l.instrument_id,f.id FROM market_listing l JOIN market_price_feed f ON f.listing_id=l.id
                    WHERE l.instrument_id=? AND f.id=?
                    ON CONFLICT(instrument_id) DO UPDATE SET feed_id=excluded.feed_id
                    """, id, feedId);
        } catch (SQLException e) {
            throw CatalogWrites.failure(e);
        }
    }

    public record MarketData(
            String id,
            String name,
            String symbol,
            String isin,
            InstrumentKind kind,
            String providerSymbol,
            String providerCurrency,
            boolean scheduled,
            Quote latestQuote,
            LocalDate latestProviderQuote,
            LocalDate latestAnnualReport,
            LocalDate latestQuarterlyReport,
            String secCik,
            boolean ambiguousSecCik,
            Instant lastReportImport) {}

    public record Quote(LocalDate date, String close, String currency, String source) {}

    public List<String> dueSecReports() {
        return rows(db, """
            SELECT i.id FROM instrument i JOIN organization_profile o ON o.id=i.issuer_id
            LEFT JOIN api_report_sync r ON r.instrument_id=i.id AND r.source_id=(SELECT id FROM source_catalog WHERE provider='SEC' AND external_key=o.sec_cik)
            WHERE i.kind='STOCK' AND o.sec_cik IS NOT NULL
              AND (r.last_imported_at IS NULL OR r.last_imported_at < now() - interval '7 days')
            ORDER BY r.last_imported_at NULLS FIRST, i.id
            """, row -> row.getString(1));
    }

    public List<MarketData> marketData() {
        return marketData(null);
    }

    public Optional<MarketData> findMarketData(String id) {
        return marketData(id).stream().findFirst();
    }

    private List<MarketData> marketData(String id) {
        return rows(db, """
            SELECT i.id,i.name,i.symbol,i.isin,i.kind,series.external_key provider_symbol,currency_code(l.currency_id) provider_currency,s.enabled,
                   (SELECT max(last_imported_at) FROM api_report_sync WHERE instrument_id=i.id) last_import,
                   coalesce(o.sec_cik,CASE WHEN reports.sec_count=1 THEN sec_source_cik(i.issuer_id,reports.sec_source_id) END) sec_cik,
                   latest.quote_date,latest.close_price,latest.currency quote_currency,latest.source quote_source,
                   mapped.quote_date provider_date,reports.annual,reports.quarterly,reports.sec_count
            FROM instrument i LEFT JOIN organization_profile o ON o.id=i.issuer_id
            LEFT JOIN api_eodhd_feed s ON s.instrument_id=i.id
            LEFT JOIN market_price_feed feed ON feed.id=s.feed_id LEFT JOIN source_catalog series ON series.id=feed.source_id LEFT JOIN market_listing l ON l.id=feed.listing_id
            LEFT JOIN LATERAL (
                SELECT quote_date,close_price,currency,source FROM instrument_price
                WHERE instrument_id=i.id AND quote_date<=current_date
                ORDER BY quote_date DESC,priority,feed_id LIMIT 1
            ) latest ON true
            LEFT JOIN LATERAL (
                SELECT quote_date FROM market_price WHERE feed_id=s.feed_id AND quote_date<=current_date
                ORDER BY quote_date DESC LIMIT 1
            ) mapped ON true
            LEFT JOIN LATERAL (
                SELECT max(period_end) FILTER (WHERE fiscal_period='FY') annual,
                       max(period_end) FILTER (WHERE fiscal_period<>'FY') quarterly,
                       count(DISTINCT source_id) FILTER (WHERE source ~ '^SEC[.][0-9]{10}$') sec_count,
                       min(source_id) FILTER (WHERE source ~ '^SEC[.][0-9]{10}$') sec_source_id
                FROM instrument_report WHERE instrument_id=i.id AND i.kind='STOCK'
            ) reports ON true
            WHERE (?::text IS NULL OR i.id = ?)
            ORDER BY lower(i.name),i.id
            """, row -> {
            var date = row.getObject("quote_date", LocalDate.class);
            var quote = date == null ? null : new Quote(date, MarketJdbc.decimalText(row.getBigDecimal("close_price")),
                    row.getString("quote_currency"), row.getString("quote_source"));
            String cik = row.getString("sec_cik");
            return new MarketData(row.getString("id"), row.getString("name"), row.getString("symbol"), row.getString("isin"),
                    InstrumentKind.valueOf(row.getString("kind")), row.getString("provider_symbol"), row.getString("provider_currency"),
                    row.getBoolean("enabled"), quote, row.getObject("provider_date", LocalDate.class),
                    row.getObject("annual", LocalDate.class), row.getObject("quarterly", LocalDate.class),
                    cik, cik == null && row.getLong("sec_count") > 0,
                    row.getTimestamp("last_import") == null ? null : row.getTimestamp("last_import").toInstant());
        }, id, id);
    }

    public boolean schedulePrices(String id, boolean enabled) {
        return !rows(db, """
                UPDATE api_eodhd_feed SET enabled=? WHERE instrument_id=? AND feed_id IS NOT NULL
                RETURNING instrument_id
                """, row -> row.getString(1), enabled, id).isEmpty();
    }

    public FeedMapping mapping(String id, boolean scheduledOnly) {
        var mappings = rows(db, """
            SELECT series.external_key, currency_code(l.currency_id), s.fundamentals
            FROM api_eodhd_feed s JOIN market_price_feed f ON f.id = s.feed_id
            JOIN source_catalog series ON series.id = f.source_id JOIN market_listing l ON l.id = f.listing_id
            WHERE (s.enabled OR NOT ?) AND s.instrument_id = ?
            """, row -> new FeedMapping(row.getString(1), row.getString(2), row.getBoolean(3)), scheduledOnly, id);
        return mappings.isEmpty() ? null : mappings.getFirst();
    }

    public boolean reportsDue(String id, String source) {
        return rows(db, """
            SELECT NOT EXISTS (SELECT FROM api_report_sync r JOIN source_catalog s ON s.id = r.source_id
                WHERE r.instrument_id = ? AND s.source = ? AND r.last_imported_at >= now() - interval '7 days')
            """, row -> row.getBoolean(1), id, source).getFirst();
    }
}
