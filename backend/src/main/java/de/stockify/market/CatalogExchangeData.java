package de.stockify.market;

import de.stockify.shared.ApiProblem;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

public enum CatalogExchangeData {
    CATALOG("catalog", """
        SELECT i.id,i.name,i.kind,i.symbol,i.currency,i.isin,i.country,i.sector,i.description,
               o.name issuer,o.industry_name industry,o.country issuer_country,o.description company_description,o.sec_cik,
               f.benchmark,f.expense_ratio_pct,f.distribution,f.replication
        FROM instrument i JOIN exchange_selection s ON s.id=i.id
        LEFT JOIN organization o ON o.id=i.issuer_id LEFT JOIN fund_profile f ON f.instrument_id=i.id
        """, "id,name,kind,symbol,currency,isin,country,sector,description,issuer,industry,issuer_country,company_description,sec_cik,benchmark,expense_ratio_pct,distribution,replication"),
    PRICES("prices", """
        SELECT l.instrument_id,l.venue,l.symbol,l.currency,f.source,p.quote_date,p.open_price,p.high_price,
               p.low_price,p.close_price,p.adjusted_close,p.volume,p.recorded_at
        FROM market_listing l JOIN exchange_selection s ON s.id=l.instrument_id
        JOIN market_price_feed f ON f.listing_id=l.id JOIN market_price p ON p.feed_id=f.id
        """, "instrument_id,venue,symbol,currency,source,quote_date,open_price,high_price,low_price,close_price,adjusted_close,volume,recorded_at"),
    REPORTS("reports", """
        SELECT r.instrument_id,o.name issuer,r.fiscal_year,r.fiscal_period,r.source,r.currency,r.period_end,r.published_on,
               r.revenue,r.operating_income,r.net_income,r.total_assets,r.free_cash_flow,r.eps,r.pe,r.book_value_per_share,
               r.dividend_per_share,r.revenue_growth,r.operating_margin,r.net_margin,r.free_cash_flow_margin,r.price_book,r.dividend_yield
        FROM financial_report r LEFT JOIN organization o ON o.id=r.organization_id
        WHERE EXISTS (SELECT 1 FROM exchange_selection s JOIN instrument i ON i.id=s.id
                      WHERE i.id=r.instrument_id OR i.issuer_id=r.organization_id)
        """, "instrument_id,issuer,fiscal_year,fiscal_period,source,currency,period_end,published_on,revenue,operating_income,net_income,total_assets,free_cash_flow,eps,pe,book_value_per_share,dividend_per_share,revenue_growth,operating_margin,net_margin,free_cash_flow_margin,price_book,dividend_yield"),
    VALUATIONS("valuations", """
        SELECT v.instrument_id,v.source,v.as_of_date,v.pe_ttm FROM instrument_valuation v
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
        var required = this == CATALOG ? List.of("id", "name", "kind", "symbol", "currency") : columns;
        if (!columns.containsAll(fields) || !fields.containsAll(required) || Set.copyOf(fields).size() != fields.size())
            throw ApiProblem.badRequest("Ungültige Spalten in " + entry + ". Pflichtspalten: " + String.join(", ", required));
        return String.join(",", fields);
    }
}
