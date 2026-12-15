package de.stockify.exchange;

import java.sql.SQLException;
import java.sql.Statement;
import java.util.EnumSet;
import java.util.Set;

import static de.stockify.exchange.CatalogExchangeData.*;

/** Resolve dependencies separately from the rows in scope. Automatically added files
 * include only references used by the requested instruments and time series. */
record ExportPlan(Set<CatalogExchangeData> requested, Set<CatalogExchangeData> files) {
    static ExportPlan of(Set<CatalogExchangeData> requested, boolean dependencies) {
        var files = EnumSet.copyOf(requested);
        if (dependencies) {
            if (files.contains(PRICES)) files.add(EXCHANGES);
            if (files.contains(FX_RATES)) files.addAll(EnumSet.of(CURRENCIES, PROVIDERS));
            if (files.stream().anyMatch(EnumSet.of(PRICES, REPORTS, VALUATIONS, SPLITS)::contains))
                files.addAll(EnumSet.of(INSTRUMENTS, PROVIDERS));
            if (files.contains(INSTRUMENTS)) files.addAll(EnumSet.of(ORGANIZATIONS, CURRENCIES, COUNTRIES, SECTORS));
            if (files.contains(ORGANIZATIONS)) files.addAll(EnumSet.of(INDUSTRIES, COUNTRIES));
            if (files.contains(INDUSTRIES)) files.add(SECTORS);
        }
        return new ExportPlan(Set.copyOf(requested), files);
    }

    private static void include(Statement st, CatalogExchangeData part, String query) throws SQLException {
        st.executeUpdate("INSERT INTO exchange_scope(kind,ref) SELECT '" + part.key
                + "',q.id FROM (" + query + ") q(id) WHERE q.id IS NOT NULL ON CONFLICT DO NOTHING");
    }

    void select(Statement st, boolean filtered) throws SQLException {
        if (!filtered) {
            for (var part : requested) {
                String table = switch (part) {
                    case COUNTRIES -> "country";
                    case CURRENCIES -> "currency";
                    case SECTORS -> "sector";
                    case INDUSTRIES -> "industry";
                    case EXCHANGES -> "exchange";
                    case PROVIDERS -> "data_provider";
                    case ORGANIZATIONS -> "organization";
                    default -> null;
                };
                if (table != null) include(st, part, "SELECT id FROM " + table);
            }
        }
        String assets = " FROM instrument i JOIN exchange_selection s ON s.id=i.id";
        if (files.contains(INSTRUMENTS) || files.contains(ORGANIZATIONS) || files.contains(REPORTS) || filtered) {
            include(st, ORGANIZATIONS, !filtered && files.contains(REPORTS)
                    ? "SELECT id FROM organization" : "SELECT i.issuer_id" + assets);
            include(st, COUNTRIES, "SELECT i.country_id" + assets);
            include(st, CURRENCIES, "SELECT i.currency_id" + assets);
            include(st, SECTORS, "SELECT i.sector_id" + assets);
        }
        if (files.contains(INSTRUMENTS)) {
            include(st, CURRENCIES, """
                    SELECT l.currency_id FROM api_eodhd_feed cfg
                    JOIN exchange_selection s ON s.id=cfg.instrument_id
                    JOIN market_price_feed f ON f.id=cfg.feed_id
                    JOIN market_listing l ON l.id=f.listing_id
                    """);
        }
        String orgs = " FROM organization o JOIN exchange_scope s ON s.kind='organizations' AND s.ref=o.id";
        include(st, INDUSTRIES, "SELECT o.industry_id" + orgs);
        include(st, COUNTRIES, "SELECT o.country_id" + orgs);
        include(st, SECTORS, "SELECT b.sector_id FROM industry b JOIN exchange_scope s ON s.kind='industries' AND s.ref=b.id");

        if (files.contains(PRICES) || filtered && (requested.contains(EXCHANGES) || requested.contains(PROVIDERS))) {
            String listings = " FROM market_listing l JOIN exchange_selection s ON s.id=l.instrument_id";
            include(st, EXCHANGES, "SELECT l.exchange_id" + listings);
            include(st, CURRENCIES, "SELECT l.currency_id" + listings);
            include(st, PROVIDERS, "SELECT d.provider_id" + listings
                    + " JOIN market_price_feed f ON f.listing_id=l.id JOIN data_source d ON d.id=f.source_id");
        }
        if (files.contains(REPORTS) || filtered && requested.contains(PROVIDERS)) {
            String reports = """
                     FROM report_series r JOIN report_period p ON p.id=r.period_id
                     JOIN data_source d ON d.id=r.source_id
                     WHERE p.archived_at IS NULL AND (r.instrument_id IN (SELECT id FROM exchange_selection)
                       OR (r.instrument_id IS NULL AND (p.organization_id IN (SELECT ref FROM exchange_scope WHERE kind='organizations')
                           OR p.unassigned_instrument_id IN (SELECT id FROM exchange_selection))))
                    """;
            include(st, CURRENCIES, "SELECT r.currency_id " + reports);
            include(st, PROVIDERS, "SELECT d.provider_id " + reports);
        }
        if (files.contains(FX_RATES)) {
            include(st, CURRENCIES, "SELECT base_currency_id FROM fx_rate UNION SELECT quote_currency_id FROM fx_rate");
            include(st, PROVIDERS, "SELECT DISTINCT d.provider_id FROM fx_rate r JOIN data_source d ON d.id=r.source_id");
        }
        for (var part : EnumSet.of(VALUATIONS, SPLITS)) {
            if (files.contains(part) || filtered && requested.contains(PROVIDERS)) {
                String table = part == VALUATIONS ? "instrument_valuation" : "corporate_action";
                include(st, PROVIDERS, "SELECT DISTINCT d.provider_id FROM " + table
                        + " r JOIN data_source d ON d.id=r.source_id JOIN exchange_selection s ON s.id=r.instrument_id");
            }
        }
    }
}
