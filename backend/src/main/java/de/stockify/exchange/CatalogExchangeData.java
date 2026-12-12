package de.stockify.exchange;

import de.stockify.shared.ApiProblem;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

public enum CatalogExchangeData {
    CATALOG("catalog", """
        SELECT i.id,i.name,i.kind,i.symbol,denomination.code AS currency,i.isin,coalesce(dom.code,dom.name) country,
               CASE WHEN sct.code LIKE 'CUSTOM!_%' ESCAPE '!' THEN sct.name ELSE sct.code END sector,i.description,
               o.name issuer,CASE WHEN b.code LIKE 'CUSTOM!_%' ESCAPE '!' THEN b.name ELSE b.code END industry,coalesce(oc.code,oc.name) issuer_country,o.description company_description,o.sec_cik,
               f.benchmark,f.expense_ratio_pct,f.distribution,f.replication,o.public_id AS issuer_uid
        FROM instrument i JOIN currency denomination ON denomination.id=i.currency_id
        JOIN exchange_selection s ON s.id=i.id
        LEFT JOIN organization_profile o ON o.id=i.issuer_id LEFT JOIN country dom ON dom.id=i.country_id
        LEFT JOIN sector sct ON sct.id=i.sector_id LEFT JOIN industry b ON b.id=o.industry_id
        LEFT JOIN country oc ON oc.id=o.country_id LEFT JOIN fund_profile f ON f.instrument_id=i.id
        """, "id,name,kind,symbol,currency,isin,country,sector,description,issuer,industry,issuer_country,company_description,sec_cik,benchmark,expense_ratio_pct,distribution,replication,issuer_uid"),
    PRICES("prices", """
        SELECT l.instrument_id,e.code AS venue,l.symbol,denomination.code AS currency,d.source,p.quote_date,p.open_price,p.high_price,
               p.low_price,p.close_price,p.adjusted_close,p.volume,p.recorded_at
        FROM market_listing l JOIN exchange e ON e.id=l.exchange_id JOIN currency denomination ON denomination.id=l.currency_id
        JOIN exchange_selection s ON s.id=l.instrument_id
        JOIN market_price_feed f ON f.listing_id=l.id JOIN source_catalog d ON d.id=f.source_id JOIN market_price p ON p.feed_id=f.id
        """, "instrument_id,venue,symbol,currency,source,quote_date,open_price,high_price,low_price,close_price,adjusted_close,volume,recorded_at"),
    REPORTS("reports", """
        SELECT r.instrument_id,o.name issuer,r.fiscal_year,r.fiscal_period,r.source,denomination.code AS currency,r.period_end,r.published_on,
               r.revenue,r.operating_income,r.net_income,r.total_assets,r.free_cash_flow,r.eps,r.pe,r.book_value_per_share,
               r.dividend_per_share,r.revenue_growth,r.operating_margin,r.net_margin,r.free_cash_flow_margin,r.price_book,r.dividend_yield,o.public_id AS issuer_uid
        FROM financial_report_export r JOIN currency denomination ON denomination.id=r.currency_id
        LEFT JOIN organization o ON o.id=r.organization_id
        WHERE EXISTS (SELECT 1 FROM exchange_selection s JOIN instrument i ON i.id=s.id
                      WHERE i.id=r.instrument_id OR i.issuer_id=r.organization_id)
        """, "instrument_id,issuer,fiscal_year,fiscal_period,source,currency,period_end,published_on,revenue,operating_income,net_income,total_assets,free_cash_flow,eps,pe,book_value_per_share,dividend_per_share,revenue_growth,operating_margin,net_margin,free_cash_flow_margin,price_book,dividend_yield,issuer_uid"),
    VALUATIONS("valuations", """
        SELECT v.instrument_id,v.source,v.as_of_date,v.pe_ttm FROM valuation_data v
        JOIN exchange_selection s ON s.id=v.instrument_id
        """, "instrument_id,source,as_of_date,pe_ttm");

    final String table;
    final String entry;
    final String query;
    final List<String> columns;
    CatalogExchangeData(String name, String query, String columns) {
        this.table = "exchange_" + name;
        this.entry = "stockify-v1/" + name + ".csv";
        this.query = query;
        this.columns = List.of(columns.split(","));
    }

    static CatalogExchangeData forFile(String filename) {
        if (filename.matches("prices-[0-9]{4}\\.csv")) return PRICES;
        for (var part : values()) if (part.entry.equals("stockify-v1/" + filename)) return part;
        throw ApiProblem.badRequest("Unbekannte Datei im Stockify-ZIP: " + filename);
    }

    String importColumns(String header, char delimiter) {
        var fields = Arrays.stream(header.replaceFirst("^\uFEFF", "").split(String.valueOf(delimiter), -1))
                .map(String::strip).toList();
        var required = this == CATALOG ? List.of("id", "name", "kind", "symbol", "currency")
                : columns.stream().filter(name -> !name.equals("issuer_uid")).toList();
        if (!columns.containsAll(fields) || !fields.containsAll(required) || Set.copyOf(fields).size() != fields.size())
            throw ApiProblem.badRequest("Ungültige Spalten in " + entry + ". Pflichtspalten: " + String.join(", ", required));
        return String.join(",", fields);
    }
}
