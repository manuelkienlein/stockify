package de.stockify.exchange;

import de.stockify.shared.ApiProblem;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Set;
import java.util.UUID;

import static de.stockify.exchange.CatalogExchangeData.*;
import static de.stockify.shared.Jdbc.query;

final class CatalogExchangeMerge {
    private CatalogExchangeMerge() {}

    static CatalogExchange.Result apply(Statement st, Set<CatalogExchangeData> parts, UUID actor) throws SQLException {
        boolean hasCatalog = parts.contains(CATALOG);
        validateSources(st, parts);
        mergeCatalog(st);
        mapReferences(st, hasCatalog);
        int prices = parts.contains(PRICES) ? PriceMerge.apply(st, hasCatalog) : 0;
        int splits = mergeSplits(st, actor);
        int rates = mergeRates(st, actor);
        int reports = mergeReports(st);
        reject(st, """
                SELECT 1 FROM exchange_valuations WHERE pe_ttm IS NULL
                    OR as_of_date NOT BETWEEN DATE '1900-01-01' AND DATE '2100-12-31'
                UNION ALL SELECT 1 FROM exchange_valuations GROUP BY instrument_id,as_of_date,source
                HAVING count(DISTINCT pe_ttm)>1
                """, "Ungültige oder widersprüchliche Bewertungen.");
        int valuations = st.executeUpdate("""
                INSERT INTO instrument_valuation(instrument_id,source_id,as_of_date,pe_ttm)
                SELECT x.local_id,resolve_source(v.source),v.as_of_date,v.pe_ttm FROM exchange_valuations v JOIN exchange_ids x ON x.incoming=v.instrument_id
                ON CONFLICT DO NOTHING
                """);
        int newIds = count(st, "SELECT count(*) FROM exchange_ids WHERE NOT known");
        return new CatalogExchange.Result(counts(st,CATALOG,newIds), counts(st,PRICES,prices),
                counts(st,REPORTS,reports), counts(st,VALUATIONS,valuations), counts(st,SPLITS,splits), counts(st,FX_RATES,rates));
    }

    private static void validateSources(Statement st, Set<CatalogExchangeData> parts) throws SQLException {
        for (var part : parts) {
            if (part == CATALOG) continue;
            reject(st, "SELECT 1 FROM " + part.table + " WHERE source IS NULL OR source !~ '^[A-Z0-9][A-Z0-9._-]{0,63}$'",
                    "Ungültige Datenquelle in " + part.filename + ". Bitte Großbuchstaben, Zahlen, Punkt, Bindestrich oder Unterstrich verwenden.");
        }
    }

    private static void mergeCatalog(Statement st) throws SQLException {
        reject(st, """
                SELECT 1 FROM exchange_catalog
                WHERE num_nonnulls(sector,sector_name)>1 OR num_nonnulls(industry,industry_name)>1
                   OR num_nonnulls(country,country_name)>1 OR num_nonnulls(issuer_country,issuer_country_name)>1
                """, "Für Sektor, Branche und Länder jeweils nur den Code oder den Namen angeben.");
        st.executeUpdate("""
                UPDATE exchange_catalog SET isin=upper(nullif(trim(isin),'')), currency=upper(trim(currency)),
                    kind=upper(trim(kind)), sector=coalesce(sector,sector_name), industry=coalesce(industry,industry_name),
                    country=coalesce(country,country_name), issuer_country=coalesce(issuer_country,issuer_country_name)
                """);
        reject(st, "SELECT id FROM exchange_catalog GROUP BY id HAVING count(*)>1",
                "Die CSV enthält dieselbe Instrumenten-ID mehrfach.");
        reject(st, "SELECT isin FROM exchange_catalog WHERE isin IS NOT NULL GROUP BY isin HAVING count(*)>1",
                "Die CSV enthält dieselbe ISIN mehrfach.");
        reject(st, """
                SELECT 1 FROM exchange_catalog c LEFT JOIN instrument a ON a.id=c.id LEFT JOIN instrument b ON b.isin=c.isin
                WHERE c.id IS NULL OR c.id !~ '^[a-z0-9][a-z0-9._-]{0,95}$'
                   OR a.kind<>c.kind OR b.kind<>c.kind OR a.isin<>c.isin OR a.id<>b.id
                   OR (a.id IS NOT NULL AND (a.isin IS NULL OR c.isin IS NULL) AND (a.symbol<>c.symbol OR currency_code(a.currency_id)<>c.currency))
                """, "Ungültige Stammdaten. Bitte Instrumenten-ID, ISIN, Typ und Symbol prüfen.");
        st.execute("""
                CREATE TEMP TABLE exchange_ids ON COMMIT DROP AS
                SELECT c.id incoming,coalesce(b.id,c.id) local_id,(a.id IS NOT NULL OR b.id IS NOT NULL) known
                FROM exchange_catalog c LEFT JOIN instrument a ON a.id=c.id LEFT JOIN instrument b ON b.isin=c.isin
                """);
        st.execute("CREATE UNIQUE INDEX ON exchange_ids(incoming)");
        st.execute("CREATE UNIQUE INDEX ON exchange_ids(local_id)");
        mergeOrganizations(st);
        reject(st, """
                SELECT 1 FROM exchange_catalog c JOIN exchange_ids x ON x.incoming=c.id JOIN instrument i ON i.id=x.local_id
                JOIN exchange_issuers o ON o.issuer=c.issuer WHERE o.local_id<>i.issuer_id
                """, "Die Emittentenzuordnung widerspricht einem vorhandenen Instrument.");
        st.executeUpdate("""
                INSERT INTO instrument(id,name,kind,symbol,currency_id,isin,country_id,sector_id,description,issuer_id)
                SELECT x.local_id,c.name,c.kind,c.symbol,resolve_currency(c.currency),c.isin,resolve_country(c.country::varchar),resolve_sector(c.sector::varchar),c.description,o.local_id
                FROM exchange_catalog c JOIN exchange_ids x ON x.incoming=c.id LEFT JOIN exchange_issuers o ON o.issuer=c.issuer
                ON CONFLICT(id) DO UPDATE SET isin=coalesce(instrument.isin,excluded.isin),
                  country_id=coalesce(instrument.country_id,excluded.country_id), sector_id=coalesce(instrument.sector_id,excluded.sector_id),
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
    }

    private static void mapReferences(Statement st, boolean hasCatalog) throws SQLException {
        if (!hasCatalog) {
            st.executeUpdate("""
                    INSERT INTO exchange_ids(incoming,local_id,known)
                    SELECT i.id,i.id,true FROM instrument i JOIN (
                        SELECT instrument_id FROM exchange_splits UNION SELECT instrument_id FROM exchange_reports
                        UNION SELECT instrument_id FROM exchange_valuations
                    ) refs ON refs.instrument_id=i.id
                    """);
        }
        reject(st, """
                SELECT 1 FROM exchange_splits p LEFT JOIN exchange_ids x ON x.incoming=p.instrument_id WHERE x.incoming IS NULL
                UNION ALL SELECT 1 FROM exchange_valuations v LEFT JOIN exchange_ids x ON x.incoming=v.instrument_id WHERE x.incoming IS NULL
                UNION ALL SELECT 1 FROM exchange_reports r LEFT JOIN exchange_ids x ON x.incoming=r.instrument_id
                WHERE num_nonnulls(r.instrument_id,r.issuer)<>1 OR (r.issuer IS NULL AND r.issuer_uid IS NOT NULL) OR (r.instrument_id IS NOT NULL AND x.incoming IS NULL)
                   OR (r.issuer IS NOT NULL AND NOT EXISTS(SELECT 1 FROM %s))
                """.formatted(hasCatalog ? "exchange_issuers c WHERE c.issuer=r.issuer AND (r.issuer_uid IS NULL OR r.issuer_uid=c.issuer_uid OR r.issuer_uid=c.local_uid)"
                        : "organization o WHERE o.id=find_organization(r.issuer_uid,r.issuer,NULL)"),
                "Unbekanntes Instrument oder Unternehmen. Bitte den zugehörigen Katalog mitliefern.");
    }

    private static int mergeSplits(Statement st, UUID actor) throws SQLException {
        try (var insert = query(st.getConnection(), """
                INSERT INTO corporate_action(instrument_id,ex_date,new_units,old_units,source_id,recorded_by)
                SELECT x.local_id,s.ex_date,s.new_units,s.old_units,resolve_source(s.source),?
                FROM exchange_splits s JOIN exchange_ids x ON x.incoming=s.instrument_id
                ON CONFLICT(instrument_id,ex_date) DO NOTHING
                """, actor)) {
            int added = insert.executeUpdate();
            reject(st, """
                    SELECT 1 FROM exchange_splits s JOIN exchange_ids x ON x.incoming=s.instrument_id
                    JOIN corporate_action a ON a.instrument_id=x.local_id AND a.ex_date=s.ex_date
                    WHERE a.new_units::bigint*s.old_units<>a.old_units::bigint*s.new_units
                    """, "Widersprüchliche Splitverhältnisse für dasselbe Instrument am selben Ex-Tag.");
            return added;
        }
    }

    private static int mergeRates(Statement st, UUID actor) throws SQLException {
        reject(st, """
                SELECT 1 FROM exchange_fx_rates GROUP BY currency,rate_date,source HAVING count(DISTINCT eur_per_unit)>1
                """, "Die Datei enthält widersprüchliche Wechselkurse.");
        try (var insert = query(st.getConnection(), """
                INSERT INTO fx_rate(currency_id,rate_date,eur_per_unit,source_id,recorded_by)
                SELECT resolve_currency(currency),rate_date,eur_per_unit,resolve_source(source),?
                FROM exchange_fx_rates ON CONFLICT DO NOTHING
                """, actor)) {
            return insert.executeUpdate();
        }
    }

    private static int mergeReports(Statement st) throws SQLException {
        reject(st, """
                SELECT 1 FROM exchange_reports WHERE NOT isfinite(published_on) OR NOT isfinite(period_start)
                """, "Ungültiges Datum im Finanzbericht.");
        normalizeReportOwners(st);
        return count(st, """
                SELECT count(*) FROM exchange_reports r LEFT JOIN exchange_ids x ON x.incoming=r.instrument_id
                LEFT JOIN exchange_issuers o ON o.issuer=r.issuer
                WHERE record_report(x.local_id,coalesce(o.local_id,find_organization(r.issuer_uid,r.issuer,NULL)),
                    r.fiscal_year::integer,r.fiscal_period,r.period_end,r.published_on,r.source,r.currency,to_jsonb(r),'ZIP')
                """);
    }

    private static void mergeOrganizations(Statement st) throws SQLException {
        reject(st, """
                SELECT 1 FROM exchange_catalog WHERE issuer IS NULL AND
                    num_nonnulls(industry,issuer_country,company_description,sec_cik,issuer_uid)>0
                UNION ALL SELECT 1 FROM exchange_catalog WHERE issuer IS NOT NULL GROUP BY issuer
                HAVING count(DISTINCT issuer_uid)>1 OR count(DISTINCT sec_cik)>1
                    OR count(DISTINCT resolve_industry(industry::varchar))>1
                    OR count(DISTINCT resolve_country(issuer_country::varchar))>1
                    OR count(DISTINCT company_description)>1
                """, "Der Emittent fehlt oder die Unternehmensprofile widersprechen sich.");
        st.execute("""
                CREATE TEMP TABLE exchange_issuers ON COMMIT DROP AS
                WITH incoming AS (
                    SELECT issuer,max(issuer_uid::text)::uuid issuer_uid,max(sec_cik) cik,
                           resolve_industry(max(industry)::varchar) industry_id,
                           resolve_country(max(issuer_country)::varchar) country_id,max(company_description) description
                    FROM exchange_catalog WHERE issuer IS NOT NULL GROUP BY issuer
                )
                SELECT i.*,o.id local_id,coalesce(o.public_id,i.issuer_uid,gen_random_uuid()) local_uid,o.sec_cik old_cik
                FROM incoming i LEFT JOIN organization_profile o ON o.id=find_organization(i.issuer_uid,i.issuer,i.cik)
                """);
        reject(st, """
                SELECT 1 FROM exchange_issuers WHERE old_cik<>cik
                UNION ALL SELECT 1 FROM exchange_issuers GROUP BY local_uid HAVING count(*)>1
                UNION ALL SELECT 1 FROM exchange_issuers WHERE cik IS NOT NULL GROUP BY cik HAVING count(*)>1
                ""","Widersprüchliche Zuordnung von Gesellschaft und SEC-CIK.");
        st.executeUpdate("""
                INSERT INTO organization(public_id,name,industry_id,country_id,description)
                SELECT local_uid,issuer,industry_id,country_id,description FROM exchange_issuers WHERE local_id IS NULL
                """);
        st.executeUpdate("""
                UPDATE organization o SET industry_id=coalesce(o.industry_id,i.industry_id),
                    country_id=coalesce(o.country_id,i.country_id),description=coalesce(o.description,i.description)
                FROM exchange_issuers i WHERE o.id=i.local_id
                """);
        st.executeUpdate("UPDATE exchange_issuers i SET local_id=o.id FROM organization o WHERE o.public_id=i.local_uid");
        st.executeUpdate("""
                INSERT INTO organization_identifier(organization_id,scheme,identifier)
                SELECT local_id,'SEC_CIK',cik FROM exchange_issuers WHERE old_cik IS NULL AND cik IS NOT NULL
                """);
        st.executeUpdate("""
                INSERT INTO organization_identifier(organization_id,scheme,identifier)
                SELECT local_id,'STOCKIFY_UUID',issuer_uid::text FROM exchange_issuers WHERE issuer_uid<>local_uid
                ON CONFLICT(scheme,identifier) DO NOTHING
                """);
        st.execute("CREATE UNIQUE INDEX ON exchange_issuers(issuer)");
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
                INSERT INTO exchange_reports(issuer,fiscal_year,fiscal_period,source,currency,period_start,period_end,published_on,
                    revenue,operating_income,net_income,total_assets,free_cash_flow)
                SELECT DISTINCT local_issuer,fiscal_year,fiscal_period,source,currency,period_start,period_end,published_on,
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

    static void reject(Statement st, String query, String message) throws SQLException {
        try (var rows = st.executeQuery(query + " LIMIT 1")) {
            if (rows.next()) throw ApiProblem.conflict(message);
        }
    }
}
