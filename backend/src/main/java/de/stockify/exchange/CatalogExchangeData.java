package de.stockify.exchange;

import de.stockify.shared.ApiProblem;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public enum CatalogExchangeData {
    CATALOG("catalog", "id,name,kind,symbol,currency", """
        SELECT i.id,i.name,i.kind,i.symbol,denomination.code AS currency,i.isin,dom.code::text country,
               CASE WHEN left(sct.code,7)<>'CUSTOM_' THEN sct.code END sector,i.description,
               o.name issuer,CASE WHEN left(b.code,7)<>'CUSTOM_' THEN b.code END industry,
               oc.code::text issuer_country,o.description company_description,o.sec_cik,
               f.benchmark,f.expense_ratio_pct,f.distribution,f.replication,o.public_id AS issuer_uid,
               CASE WHEN left(sct.code,7)='CUSTOM_' THEN sct.name END sector_name,
               CASE WHEN left(b.code,7)='CUSTOM_' THEN b.name END industry_name,
               CASE WHEN dom.code IS NULL THEN dom.name END country_name,
               CASE WHEN oc.code IS NULL THEN oc.name END issuer_country_name
        FROM instrument i JOIN currency denomination ON denomination.id=i.currency_id
        JOIN exchange_selection s ON s.id=i.id
        LEFT JOIN organization_profile o ON o.id=i.issuer_id LEFT JOIN country dom ON dom.id=i.country_id
        LEFT JOIN sector sct ON sct.id=i.sector_id LEFT JOIN industry b ON b.id=o.industry_id
        LEFT JOIN country oc ON oc.id=o.country_id LEFT JOIN fund_profile f ON f.instrument_id=i.id
        """, "id,name,kind,symbol,currency,isin,country,sector,description,issuer,industry,issuer_country,company_description,sec_cik,benchmark,expense_ratio_pct,distribution,replication,issuer_uid,sector_name,industry_name,country_name,issuer_country_name"),
    PRICES("prices", "currency,source,quote_date,close_price", """
        SELECT l.instrument_id,e.code AS venue,l.symbol,denomination.code AS currency,d.source,p.quote_date,p.open_price,p.high_price,
               p.low_price,p.close_price,p.adjusted_close,p.volume,p.recorded_at,i.isin
        FROM market_listing l JOIN exchange e ON e.id=l.exchange_id JOIN currency denomination ON denomination.id=l.currency_id
        JOIN exchange_selection s ON s.id=l.instrument_id JOIN instrument i ON i.id=s.id
        JOIN market_price_feed f ON f.listing_id=l.id JOIN source_catalog d ON d.id=f.source_id JOIN market_price p ON p.feed_id=f.id
        """, "instrument_id,venue,symbol,currency,source,quote_date,open_price,high_price,low_price,close_price,adjusted_close,volume,recorded_at,isin"),
    REPORTS("reports", "fiscal_year,fiscal_period,source,currency,period_end", """
        SELECT r.instrument_id,o.name issuer,r.fiscal_year,r.fiscal_period,r.source,denomination.code AS currency,r.period_end,r.published_on,
               r.revenue,r.operating_income,r.net_income,r.total_assets,r.free_cash_flow,r.eps,r.pe,r.book_value_per_share,
               r.dividend_per_share,r.revenue_growth,r.operating_margin,r.net_margin,r.free_cash_flow_margin,r.price_book,r.dividend_yield,p.period_start,o.public_id AS issuer_uid
        FROM financial_report_export r JOIN currency denomination ON denomination.id=r.currency_id
        LEFT JOIN organization o ON o.id=r.organization_id
        LEFT JOIN instrument asset ON asset.id=r.instrument_id
        JOIN report_period p ON (p.fiscal_year,p.fiscal_period,p.period_end)=(r.fiscal_year,r.fiscal_period,r.period_end)
            AND p.archived_at IS NULL AND (p.unassigned_instrument_id=r.instrument_id
                OR p.organization_id=coalesce(r.organization_id,CASE WHEN asset.kind='STOCK' THEN asset.issuer_id END))
        WHERE EXISTS (SELECT 1 FROM exchange_selection s JOIN instrument i ON i.id=s.id
                      WHERE i.id=r.instrument_id OR i.issuer_id=r.organization_id)
        """, "instrument_id,issuer,fiscal_year,fiscal_period,source,currency,period_end,published_on,revenue,operating_income,net_income,total_assets,free_cash_flow,eps,pe,book_value_per_share,dividend_per_share,revenue_growth,operating_margin,net_margin,free_cash_flow_margin,price_book,dividend_yield,period_start,issuer_uid"),
    VALUATIONS("valuations", "instrument_id,source,as_of_date,pe_ttm", """
        SELECT v.instrument_id,v.source,v.as_of_date,v.pe_ttm FROM valuation_data v
        JOIN exchange_selection s ON s.id=v.instrument_id
        """, "instrument_id,source,as_of_date,pe_ttm"),
    SPLITS("splits", "instrument_id,ex_date,new_units,old_units,source", """
        SELECT a.instrument_id,a.ex_date,a.new_units,a.old_units,d.source
        FROM corporate_action a JOIN source_catalog d ON d.id=a.source_id
        JOIN exchange_selection s ON s.id=a.instrument_id
        """, "instrument_id,ex_date,new_units,old_units,source"),
    FX_RATES("fx_rates", "currency,rate_date,eur_per_unit,source", """
        SELECT c.code AS currency,r.rate_date,r.eur_per_unit,d.source
        FROM fx_rate r JOIN currency c ON c.id=r.currency_id JOIN source_catalog d ON d.id=r.source_id
        """, "currency,rate_date,eur_per_unit,source");

    static final String DIRECTORY = "stockify-data/";
    final String table;
    final String filename;
    final String query;
    final List<String> columns;
    private final List<String> required;

    CatalogExchangeData(String name, String required, String query, String columns) {
        this.table = "exchange_" + name;
        this.filename = name + ".csv";
        this.query = query;
        this.columns = List.of(columns.split(","));
        this.required = List.of(required.split(","));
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
        for (var part : values()) if (fields.containsAll(part.required)) return part;
        throw ApiProblem.badRequest("CSV-Inhalt unbekannt. Für Brokerdaten bitte den Import unter Transaktionen verwenden.");
    }

    String importColumns(List<String> fields) {
        if (!columns.containsAll(fields) || !fields.containsAll(required) || Set.copyOf(fields).size() != fields.size())
            throw ApiProblem.badRequest("Ungültige Spalten in " + filename + ". Pflichtspalten: " + String.join(", ", required));
        if (this == PRICES && !fields.contains("instrument_id") && !fields.contains("isin"))
            throw ApiProblem.badRequest("Kurse benötigen instrument_id oder isin.");
        if (this == REPORTS && !fields.contains("instrument_id") && !fields.contains("issuer"))
            throw ApiProblem.badRequest("Berichte benötigen instrument_id oder issuer.");
        // Only names from this dataset's fixed allowlist reach the COPY statement.
        return String.join(",", fields);
    }
}
