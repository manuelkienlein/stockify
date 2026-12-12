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
import org.eclipse.microprofile.openapi.annotations.media.Schema;

import static de.stockify.marketdata.MarketModels.*;
import static de.stockify.shared.Jdbc.*;

@ApplicationScoped
public class FeedRepository {
    private final DataSource db;

    @Inject
    public FeedRepository(DataSource db) {
        this.db = db;
    }

    public record MarketData(
            String id,
            String name,
            String symbol,
            @Schema(nullable = true) String isin,
            InstrumentKind kind,
            @Schema(nullable = true) String providerSymbol,
            @Schema(nullable = true) String providerCurrency,
            boolean scheduled,
            @Schema(nullable = true) Quote latestQuote,
            @Schema(nullable = true) LocalDate latestProviderQuote,
            @Schema(nullable = true) LocalDate latestAnnualReport,
            @Schema(nullable = true) LocalDate latestQuarterlyReport,
            @Schema(nullable = true) String secCik,
            boolean ambiguousSecCik,
            @Schema(nullable = true) String pendingSecCik,
            @Schema(nullable = true) Instant lastReportImport) {}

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
        return rows(db, """
            SELECT i.id,i.name,i.symbol,i.isin,i.kind,series.external_key provider_symbol,currency_code(l.currency_id) provider_currency,s.enabled,
                   (SELECT max(last_imported_at) FROM api_report_sync WHERE instrument_id=i.id) last_import,
                   o.sec_cik,o.pending_sec_cik,latest.quote_date,latest.close_price,latest.currency quote_currency,latest.source quote_source,
                   mapped.quote_date provider_date,reports.annual,reports.quarterly,reports.sec_count,reports.sec_source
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
                       count(DISTINCT source) FILTER (WHERE source ~ '^SEC[.][0-9]{10}$') sec_count,
                       min(source) FILTER (WHERE source ~ '^SEC[.][0-9]{10}$') sec_source
                FROM reported_fundamentals WHERE instrument_id=i.id AND i.kind='STOCK'
            ) reports ON true
            ORDER BY lower(i.name),i.id
            """, row -> {
            var date = row.getObject("quote_date", LocalDate.class);
            var quote = date == null ? null : new Quote(date, MarketJdbc.decimalText(row.getBigDecimal("close_price")),
                    row.getString("quote_currency"), row.getString("quote_source"));
            long secCount = row.getLong("sec_count");
            String pendingCik = row.getString("pending_sec_cik");
            String cik = row.getString("sec_cik");
            // A historical SEC source is not independent evidence for a disputed legacy CIK.
            if (cik == null && pendingCik == null && secCount == 1) cik = row.getString("sec_source").substring(4);
            return new MarketData(row.getString("id"), row.getString("name"), row.getString("symbol"), row.getString("isin"),
                    InstrumentKind.valueOf(row.getString("kind")), row.getString("provider_symbol"), row.getString("provider_currency"),
                    row.getBoolean("enabled"), quote, row.getObject("provider_date", LocalDate.class),
                    row.getObject("annual", LocalDate.class), row.getObject("quarterly", LocalDate.class),
                    cik, pendingCik != null || (cik == null && secCount > 1), pendingCik,
                    row.getTimestamp("last_import") == null ? null : row.getTimestamp("last_import").toInstant());
        });
    }

    @Transactional
    public void seedMappings(Map<String, FeedMapping> defaults) {
        try (var connection = db.getConnection()) {
            for (var entry : defaults.entrySet()) {
                var m = entry.getValue();
                update(connection, """
                    INSERT INTO api_eodhd_feed
                    SELECT id,ensure_price_feed(id,?,?),true,? FROM instrument WHERE id=?
                    AND NOT EXISTS (SELECT 1 FROM api_eodhd_feed WHERE instrument_id=instrument.id)
                    ON CONFLICT DO NOTHING
                    """, m.source(), m.currency(), m.fundamentals(), entry.getKey());
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot initialize market feeds", e);
        }
    }

    public Map<String, FeedMapping> activeMappings() {
        var result = new LinkedHashMap<String, FeedMapping>();
        var mappings = rows(db, """
            SELECT s.instrument_id,series.external_key,currency_code(l.currency_id),s.fundamentals
            FROM api_eodhd_feed s JOIN market_price_feed f ON f.id=s.feed_id JOIN source_catalog series ON series.id=f.source_id JOIN market_listing l ON l.id=f.listing_id WHERE s.enabled ORDER BY s.instrument_id
            """, row -> Map.entry(row.getString(1), new FeedMapping(row.getString(2), row.getString(3), row.getBoolean(4))));
        mappings.forEach(entry -> result.put(entry.getKey(), entry.getValue()));
        return result;
    }

}
