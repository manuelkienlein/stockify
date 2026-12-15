package de.stockify.exchange;

import de.stockify.shared.ApiProblem;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Each CSV is a standalone public projection. The same columns drive templates, COPY and validation. */
public enum CatalogExchangeData {
    COUNTRIES("countries", "country_code,country_name", """
        SELECT c.code country_code,c.name country_name FROM country c
        JOIN exchange_scope s ON s.kind='countries' AND s.ref=c.id
        """, "country_code,country_name"),
    CURRENCIES("currencies", "currency_code,currency_name", """
        SELECT c.code currency_code,c.name currency_name,c.symbol FROM currency c
        JOIN exchange_scope s ON s.kind='currencies' AND s.ref=c.id
        """, "currency_code,currency_name,symbol"),
    SECTORS("sectors", "sector_code,sector_name", """
        SELECT CASE WHEN left(c.code,7)<>'CUSTOM_' THEN c.code END sector_code,c.name sector_name
        FROM sector c JOIN exchange_scope s ON s.kind='sectors' AND s.ref=c.id
        """, "sector_code,sector_name"),
    INDUSTRIES("industries", "industry_name", """
        SELECT CASE WHEN left(b.code,7)<>'CUSTOM_' THEN b.code END industry_code,b.name industry_name,
               CASE WHEN left(c.code,7)<>'CUSTOM_' THEN c.code END sector_code,c.name sector_name
        FROM industry b JOIN exchange_scope s ON s.kind='industries' AND s.ref=b.id
        LEFT JOIN sector c ON c.id=b.sector_id
        ORDER BY c.name NULLS LAST,b.name
        """, "industry_code,industry_name,sector_code,sector_name"),
    EXCHANGES("exchanges", "venue,venue_name", """
        SELECT e.code venue,e.name venue_name,e.mic FROM exchange e
        JOIN exchange_scope s ON s.kind='exchanges' AND s.ref=e.id
        """, "venue,venue_name,mic"),
    PROVIDERS("providers", "provider_code,provider_name", """
        SELECT d.code provider_code,d.name provider_name FROM data_provider d
        JOIN exchange_scope s ON s.kind='providers' AND s.ref=d.id
        """, "provider_code,provider_name"),
    ORGANIZATIONS("organizations", "organization_name", """
        SELECT o.name organization_name,o.sec_cik,c.code country_code,
               CASE WHEN left(b.code,7)<>'CUSTOM_' THEN b.code END industry_code,o.description,
               CASE WHEN c.code IS NULL THEN c.name END country_name,
               CASE WHEN left(b.code,7)='CUSTOM_' THEN b.name END industry_name
        FROM organization_profile o JOIN exchange_scope s ON s.kind='organizations' AND s.ref=o.id
        LEFT JOIN country c ON c.id=o.country_id LEFT JOIN industry b ON b.id=o.industry_id
        """, "organization_name,sec_cik,country_code,industry_code,description,country_name,industry_name"),
    INSTRUMENTS("instruments", "symbol,name,kind,currency", """
        SELECT i.isin,i.symbol,i.name,i.kind,c.code currency,o.name organization_name,o.sec_cik,
               dom.code country_code,CASE WHEN left(sct.code,7)<>'CUSTOM_' THEN sct.code END sector_code,
               i.description,f.benchmark,f.expense_ratio_pct,f.distribution,f.replication,
               CASE WHEN dom.code IS NULL THEN dom.name END country_name,
               CASE WHEN left(sct.code,7)='CUSTOM_' THEN sct.name END sector_name,
               src.external_key eodhd_symbol,currency_code(l.currency_id) eodhd_currency
        FROM instrument i JOIN currency c ON c.id=i.currency_id JOIN exchange_selection s ON s.id=i.id
        LEFT JOIN organization_profile o ON o.id=i.issuer_id LEFT JOIN country dom ON dom.id=i.country_id
        LEFT JOIN sector sct ON sct.id=i.sector_id LEFT JOIN fund_profile f ON f.instrument_id=i.id
        LEFT JOIN api_eodhd_feed cfg ON cfg.instrument_id=i.id
        LEFT JOIN market_price_feed feed ON feed.id=cfg.feed_id
        LEFT JOIN source_catalog src ON src.id=feed.source_id
        LEFT JOIN market_listing l ON l.id=feed.listing_id
        """, "isin,symbol,name,kind,currency,organization_name,sec_cik,country_code,sector_code,description,benchmark,expense_ratio_pct,distribution,replication,country_name,sector_name,eodhd_symbol,eodhd_currency"),
    PRICES("prices", "quote_date,currency,close_price", """
        SELECT i.isin,i.symbol,p.quote_date,c.code currency,p.close_price,d.source,
               nullif(e.code,'UNSPECIFIED') venue, nullif(l.symbol,i.id) listing_symbol,
               p.open_price,p.high_price,p.low_price,p.adjusted_close,p.volume,p.recorded_at,p.source_updated_at
        FROM market_listing l JOIN exchange e ON e.id=l.exchange_id JOIN currency c ON c.id=l.currency_id
        JOIN exchange_selection s ON s.id=l.instrument_id JOIN instrument i ON i.id=s.id
        JOIN market_price_feed f ON f.listing_id=l.id JOIN source_catalog d ON d.id=f.source_id
        JOIN market_price p ON p.feed_id=f.id
        """, "isin,symbol,quote_date,currency,close_price,source,venue,listing_symbol,open_price,high_price,low_price,adjusted_close,volume,recorded_at,source_updated_at"),
    REPORTS("reports", "fiscal_year,fiscal_period,currency,period_end", """
        WITH reports AS (
            SELECT r.instrument_id,r.organization_id,r.period_id,r.source,r.currency,r.published_on,r.data
            FROM instrument_report r JOIN exchange_selection s ON s.id=r.instrument_id
            UNION ALL
            SELECT NULL,p.organization_id,p.id,d.source,c.code,r.published_on,r.metrics
            FROM current_report r JOIN report_period p ON p.id=r.period_id
            JOIN exchange_scope s ON s.kind='organizations' AND s.ref=p.organization_id
            JOIN source_catalog d ON d.id=r.source_id JOIN currency c ON c.id=r.currency_id
            WHERE p.archived_at IS NULL AND r.instrument_id IS NULL
              AND NOT EXISTS (SELECT FROM instrument WHERE kind='STOCK' AND issuer_id=p.organization_id)
        )
        SELECT i.isin,i.symbol,o.name organization_name,o.sec_cik,p.fiscal_year,p.fiscal_period,
               p.period_start,p.period_end,r.published_on,r.currency,r.source,
               b.revenue,b.operating_income,b.net_income,b.total_assets,b.free_cash_flow,
               a.eps,a.pe,a.book_value_per_share,a.dividend_per_share,a.revenue_growth,
               a.operating_margin,a.net_margin,a.free_cash_flow_margin,a.price_book,a.dividend_yield
        FROM reports r JOIN report_period p ON p.id=r.period_id
        LEFT JOIN instrument i ON i.id=r.instrument_id
        LEFT JOIN organization_profile o ON o.id=coalesce(r.organization_id,i.issuer_id)
        CROSS JOIN LATERAL jsonb_populate_record(NULL::company_figures,r.data) b
        CROSS JOIN LATERAL jsonb_populate_record(NULL::share_figures,r.data) a
        """, "isin,symbol,organization_name,sec_cik,fiscal_year,fiscal_period,period_start,period_end,published_on,currency,source,revenue,operating_income,net_income,total_assets,free_cash_flow,eps,pe,book_value_per_share,dividend_per_share,revenue_growth,operating_margin,net_margin,free_cash_flow_margin,price_book,dividend_yield"),
    VALUATIONS("valuations", "as_of_date,pe_ttm", """
        SELECT i.isin,i.symbol,v.as_of_date,v.pe_ttm,v.source FROM valuation_data v
        JOIN exchange_selection s ON s.id=v.instrument_id JOIN instrument i ON i.id=s.id
        """, "isin,symbol,as_of_date,pe_ttm,source"),
    SPLITS("splits", "ex_date,new_units,old_units", """
        SELECT i.isin,i.symbol,a.ex_date,a.new_units,a.old_units,d.source
        FROM corporate_action a JOIN source_catalog d ON d.id=a.source_id
        JOIN exchange_selection s ON s.id=a.instrument_id JOIN instrument i ON i.id=s.id
        """, "isin,symbol,ex_date,new_units,old_units,source"),
    FX_RATES("fx_rates", "base_currency,quote_currency,rate_date,rate", """
        SELECT b.code AS base_currency,q.code AS quote_currency,r.rate_date,r.rate,d.source,r.source_updated_at
        FROM fx_rate r JOIN currency b ON b.id=r.base_currency_id JOIN currency q ON q.id=r.quote_currency_id
        JOIN source_catalog d ON d.id=r.source_id
        """, "base_currency,quote_currency,rate_date,rate,source,source_updated_at");

    static final String DIRECTORY = "stockify-data/";
    final String key;
    final String table;
    final String filename;
    final String query;
    final List<String> columns;
    private final List<String> required;

    CatalogExchangeData(String name, String required, String query, String columns) {
        this.key = name;
        this.table = "exchange_" + name;
        this.filename = name + ".csv";
        this.query = query;
        this.columns = List.of(columns.split(","));
        this.required = List.of(required.split(","));
    }

    boolean isMasterData() {
        return switch (this) {
            case COUNTRIES, CURRENCIES, SECTORS, INDUSTRIES, EXCHANGES, PROVIDERS, ORGANIZATIONS, INSTRUMENTS -> true;
            case PRICES, REPORTS, VALUATIONS, SPLITS, FX_RATES -> false;
        };
    }

    static CatalogExchangeData forFile(String filename) {
        if (filename.matches("prices-[0-9]{4}\\.csv")) return PRICES;
        for (var part : values()) if (part.filename.equals(filename)) return part;
        throw ApiProblem.badRequest("Unbekannte Datei im Stockify-ZIP: " + filename);
    }

    static List<String> fields(String header, char delimiter) {
        return Arrays.stream(header.replaceFirst("^\uFEFF", "").split(String.valueOf(delimiter), -1))
                .map(String::strip).map(s -> s.replaceFirst("^\"([a-zA-Z0-9_]+)\"$", "$1"))
                .map(s -> s.toLowerCase(Locale.ROOT)).toList();
    }

    static CatalogExchangeData detect(List<String> fields) {
        if (legacyRates(fields)) return FX_RATES;
        for (var part : values())
            if (fields.containsAll(part.required) && part.columns.containsAll(fields)) return part;
        throw ApiProblem.badRequest("Unbekannte CSV-Spalten. Bitte die Vorlage prüfen. Brokerdaten unter Transaktionen importieren.");
    }

    private static boolean legacyRates(List<String> fields) {
        return fields.containsAll(List.of("currency","rate_date","eur_per_unit"))
                && List.of("currency","rate_date","eur_per_unit","source","source_updated_at").containsAll(fields);
    }

    String importColumns(List<String> fields) {
        if (this == FX_RATES && legacyRates(fields)) {
            fields = fields.stream().map(field -> switch (field) {
                case "currency" -> "base_currency";
                case "eur_per_unit" -> "rate";
                default -> field;
            }).toList();
            if (Set.copyOf(fields).size()==fields.size()) return String.join(",",fields);
        }
        if (!columns.containsAll(fields) || !fields.containsAll(required) || Set.copyOf(fields).size() != fields.size())
            throw ApiProblem.badRequest("Ungültige Spalten in " + filename + ". Pflichtspalten: " + String.join(", ", required));
        if (columns.contains("isin") && !fields.contains("isin") && !fields.contains("symbol")
                && !(this == REPORTS && fields.contains("organization_name")))
            throw ApiProblem.badRequest(filename + " benötigt isin oder symbol.");
        // Only names from this dataset's fixed allowlist reach the COPY statement.
        return String.join(",", fields);
    }
}
