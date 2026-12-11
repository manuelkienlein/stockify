package de.stockify.market;

import de.stockify.shared.ApiProblem;

import java.sql.SQLException;
import java.sql.Statement;
import java.util.stream.Collectors;

import static de.stockify.market.CatalogExchangeData.*;

final class CatalogExchangeMerge {
    private CatalogExchangeMerge() {}

    static CatalogExchange.Result apply(Statement st, boolean hasCatalog) throws SQLException {
        st.executeUpdate("UPDATE exchange_catalog SET isin=upper(nullif(trim(isin),'')), currency=upper(trim(currency)), kind=upper(trim(kind))");
        reject(st, "SELECT id FROM exchange_catalog GROUP BY id HAVING count(*)>1",
                "Die CSV enthält dieselbe Instrumenten-ID mehrfach.");
        reject(st, "SELECT isin FROM exchange_catalog WHERE isin IS NOT NULL GROUP BY isin HAVING count(*)>1",
                "Die CSV enthält dieselbe ISIN mehrfach.");
        reject(st, """
                SELECT 1 FROM exchange_catalog c LEFT JOIN instrument a ON a.id=c.id LEFT JOIN instrument b ON b.isin=c.isin
                WHERE c.id IS NULL OR c.id !~ '^[a-z0-9][a-z0-9._-]{0,95}$'
                   OR a.kind<>c.kind OR b.kind<>c.kind OR a.isin<>c.isin OR a.id<>b.id
                   OR (a.id IS NOT NULL AND (a.isin IS NULL OR c.isin IS NULL) AND (a.symbol<>c.symbol OR a.currency<>c.currency))
                """, "Die Instrumenten-ID ist ungültig oder kollidiert mit einer anderen ISIN, einem Typ oder einem Symbol.");
        st.execute("""
                CREATE TEMP TABLE exchange_ids ON COMMIT DROP AS
                SELECT c.id incoming,coalesce(b.id,c.id) local_id,(a.id IS NOT NULL OR b.id IS NOT NULL) known
                FROM exchange_catalog c LEFT JOIN instrument a ON a.id=c.id LEFT JOIN instrument b ON b.isin=c.isin
                """);
        st.execute("CREATE UNIQUE INDEX ON exchange_ids(incoming)");
        st.execute("CREATE UNIQUE INDEX ON exchange_ids(local_id)");
        reject(st, """
                SELECT 1 FROM exchange_catalog c JOIN exchange_ids x ON x.incoming=c.id JOIN instrument i ON i.id=x.local_id
                JOIN organization o ON o.id=i.issuer_id WHERE o.name<>c.issuer
                """, "Die Emittentenzuordnung widerspricht einem vorhandenen Instrument.");
        reject(st, """
                SELECT 1 FROM exchange_catalog c JOIN organization o ON o.name=c.issuer WHERE o.sec_cik<>c.sec_cik
                UNION ALL SELECT 1 FROM exchange_catalog WHERE issuer IS NOT NULL GROUP BY issuer
                HAVING count(DISTINCT sec_cik)>1 OR count(DISTINCT industry)>1 OR count(DISTINCT issuer_country)>1
                    OR count(DISTINCT company_description)>1
                """, "Die Unternehmensprofile enthalten widersprüchliche Angaben zum selben Emittenten.");
        reject(st, """
                SELECT 1 FROM exchange_catalog WHERE issuer IS NULL AND num_nonnulls(industry,issuer_country,company_description,sec_cik)>0
                """, "Für das Unternehmensprofil fehlt der Emittentenname.");
        st.executeUpdate("INSERT INTO industry(name) SELECT DISTINCT industry FROM exchange_catalog WHERE industry IS NOT NULL ON CONFLICT DO NOTHING");
        st.executeUpdate("""
                INSERT INTO organization(name,industry_name,country,description,sec_cik)
                SELECT issuer,max(industry),max(issuer_country),max(company_description),max(sec_cik)
                FROM exchange_catalog WHERE issuer IS NOT NULL GROUP BY issuer
                ON CONFLICT(name) DO UPDATE SET industry_name=coalesce(organization.industry_name,excluded.industry_name),
                  country=coalesce(organization.country,excluded.country),description=coalesce(organization.description,excluded.description),
                  sec_cik=coalesce(organization.sec_cik,excluded.sec_cik)
                """);
        st.executeUpdate("""
                INSERT INTO instrument(id,name,kind,symbol,currency,isin,country,sector,description,issuer_id)
                SELECT x.local_id,c.name,c.kind,c.symbol,c.currency,c.isin,c.country,c.sector,c.description,o.id
                FROM exchange_catalog c JOIN exchange_ids x ON x.incoming=c.id LEFT JOIN organization o ON o.name=c.issuer
                ON CONFLICT(id) DO UPDATE SET isin=coalesce(instrument.isin,excluded.isin),
                  country=coalesce(instrument.country,excluded.country), sector=coalesce(instrument.sector,excluded.sector),
                  description=coalesce(instrument.description,excluded.description),issuer_id=coalesce(instrument.issuer_id,excluded.issuer_id)
                """);
        st.executeUpdate("""
                INSERT INTO fund_profile(instrument_id,benchmark,expense_ratio_pct,distribution,replication)
                SELECT x.local_id,c.benchmark,c.expense_ratio_pct,c.distribution,c.replication FROM exchange_catalog c
                JOIN exchange_ids x ON x.incoming=c.id WHERE num_nonnulls(c.benchmark,c.expense_ratio_pct,c.distribution,c.replication)>0
                ON CONFLICT(instrument_id) DO UPDATE SET benchmark=coalesce(fund_profile.benchmark,excluded.benchmark),
                  expense_ratio_pct=coalesce(fund_profile.expense_ratio_pct,excluded.expense_ratio_pct),
                  distribution=coalesce(fund_profile.distribution,excluded.distribution),replication=coalesce(fund_profile.replication,excluded.replication)
                """);
        if (!hasCatalog) {
            st.executeUpdate("""
                    INSERT INTO exchange_ids(incoming,local_id,known)
                    SELECT i.id,i.id,true FROM instrument i JOIN (
                        SELECT instrument_id FROM exchange_prices UNION SELECT instrument_id FROM exchange_reports
                        UNION SELECT instrument_id FROM exchange_valuations
                    ) refs ON refs.instrument_id=i.id
                    """);
        }
        reject(st, """
                SELECT 1 FROM exchange_prices p LEFT JOIN exchange_ids x ON x.incoming=p.instrument_id WHERE x.incoming IS NULL
                UNION ALL SELECT 1 FROM exchange_valuations v LEFT JOIN exchange_ids x ON x.incoming=v.instrument_id WHERE x.incoming IS NULL
                UNION ALL SELECT 1 FROM exchange_reports r LEFT JOIN exchange_ids x ON x.incoming=r.instrument_id
                WHERE num_nonnulls(r.instrument_id,r.issuer)<>1 OR (r.instrument_id IS NOT NULL AND x.incoming IS NULL)
                   OR (r.issuer IS NOT NULL AND NOT EXISTS(SELECT 1 FROM %s))
                """.formatted(hasCatalog ? "exchange_catalog c WHERE c.issuer=r.issuer" : "organization o WHERE o.name=r.issuer"),
                "Unbekanntes Instrument oder Unternehmen. Bitte den zugehörigen Katalog mitliefern.");
        st.executeUpdate("""
                INSERT INTO market_listing(instrument_id,venue,symbol,currency)
                SELECT DISTINCT x.local_id,p.venue,p.symbol,p.currency FROM exchange_prices p JOIN exchange_ids x ON x.incoming=p.instrument_id
                ON CONFLICT DO NOTHING
                """);
        String listing = """
                 FROM exchange_prices p JOIN exchange_ids x ON x.incoming=p.instrument_id
                 JOIN market_listing l ON l.instrument_id=x.local_id AND (l.venue,l.symbol,l.currency)=(p.venue,p.symbol,p.currency)
                """;
        st.executeUpdate("INSERT INTO market_price_feed(listing_id,source) SELECT DISTINCT l.id,p.source" + listing + " ON CONFLICT DO NOTHING");
        int prices = st.executeUpdate("""
                INSERT INTO market_price(feed_id,quote_date,open_price,high_price,low_price,close_price,adjusted_close,volume,recorded_at)
                SELECT f.id,p.quote_date,p.open_price,p.high_price,p.low_price,p.close_price,p.adjusted_close,p.volume,p.recorded_at
                """ + listing + " JOIN market_price_feed f ON f.listing_id=l.id AND f.source=p.source ON CONFLICT DO NOTHING");
        normalizeReportOwners(st);
        var metrics = REPORTS.columns.subList(2, REPORTS.columns.size());
        int reports = st.executeUpdate("INSERT INTO financial_report(instrument_id,organization_id," + String.join(",", metrics)
                + ") SELECT x.local_id,o.id," + metrics.stream().map(col -> "r." + col).collect(Collectors.joining(",")) + """
                 FROM exchange_reports r LEFT JOIN exchange_ids x ON x.incoming=r.instrument_id
                 LEFT JOIN organization o ON o.name=r.issuer ON CONFLICT DO NOTHING
                """);
        int valuations = st.executeUpdate("""
                INSERT INTO instrument_valuation(instrument_id,source,as_of_date,pe_ttm)
                SELECT x.local_id,v.source,v.as_of_date,v.pe_ttm FROM exchange_valuations v JOIN exchange_ids x ON x.incoming=v.instrument_id
                ON CONFLICT DO NOTHING
                """);
        int newIds = count(st, "SELECT count(*) FROM exchange_ids WHERE NOT known");
        return new CatalogExchange.Result(counts(st,CATALOG,newIds), counts(st,PRICES,prices),
                counts(st,REPORTS,reports), counts(st,VALUATIONS,valuations));
    }

    // A report written before the sender assigned an issuer may contain both company
    // and share-class figures. Keep the receiver's ownership model when an issuer exists.
    private static void normalizeReportOwners(Statement st) throws SQLException {
        st.execute("""
                CREATE TEMP TABLE exchange_shared ON COMMIT DROP AS
                SELECT r.*,o.name local_issuer FROM exchange_reports r
                JOIN exchange_ids x ON x.incoming=r.instrument_id JOIN instrument i ON i.id=x.local_id
                JOIN organization o ON o.id=i.issuer_id
                WHERE i.kind='STOCK' AND num_nonnulls(r.revenue,r.operating_income,r.net_income,r.total_assets,r.free_cash_flow)>0
                """);
        st.executeUpdate("""
                INSERT INTO exchange_reports(issuer,fiscal_year,fiscal_period,source,currency,period_end,published_on,
                    revenue,operating_income,net_income,total_assets,free_cash_flow)
                SELECT DISTINCT local_issuer,fiscal_year,fiscal_period,source,currency,period_end,published_on,
                    revenue,operating_income,net_income,total_assets,free_cash_flow FROM exchange_shared
                """);
        st.executeUpdate("""
                UPDATE exchange_reports r SET revenue=NULL,operating_income=NULL,net_income=NULL,total_assets=NULL,free_cash_flow=NULL
                FROM exchange_shared s WHERE (s.instrument_id,s.fiscal_year,s.fiscal_period,s.source,s.currency)
                    =(r.instrument_id,r.fiscal_year,r.fiscal_period,r.source,r.currency)
                """);
        st.executeUpdate("""
                DELETE FROM exchange_reports r USING exchange_shared s
                WHERE (s.instrument_id,s.fiscal_year,s.fiscal_period,s.source,s.currency)
                    =(r.instrument_id,r.fiscal_year,r.fiscal_period,r.source,r.currency)
                  AND num_nonnulls(r.eps,r.pe,r.book_value_per_share,r.dividend_per_share,r.revenue_growth,
                      r.operating_margin,r.net_margin,r.free_cash_flow_margin,r.price_book,r.dividend_yield)=0
                """);
        reject(st, """
                SELECT 1 FROM exchange_reports GROUP BY instrument_id,issuer,fiscal_year,fiscal_period,source,currency
                HAVING count(*)>1
                """, "Die Datei enthält mehrere Berichte für denselben Eigentümer, Zeitraum und dieselbe Quelle.");
    }

    private static CatalogExchange.Counts counts(Statement st, CatalogExchangeData part, int added) throws SQLException {
        return new CatalogExchange.Counts(added, count(st, "SELECT count(*) FROM " + part.table) - added);
    }

    private static int count(Statement st, String sql) throws SQLException {
        try (var rows = st.executeQuery(sql)) { rows.next(); return rows.getInt(1); }
    }

    private static void reject(Statement st, String query, String message) throws SQLException {
        try (var rows = st.executeQuery(query + " LIMIT 1")) {
            if (rows.next()) throw ApiProblem.conflict(message);
        }
    }
}
