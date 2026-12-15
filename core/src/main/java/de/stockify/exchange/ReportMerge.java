package de.stockify.exchange;

import java.sql.SQLException;
import java.sql.Statement;

import static de.stockify.exchange.CatalogExchangeMerge.*;

/** Flat reports use the same component writer as manual input and provider sync. */
final class ReportMerge {
    private ReportMerge() {}

    static int apply(Statement st, boolean remote) throws SQLException {
        reject(st, """
                SELECT 1 FROM exchange_reports WHERE NOT isfinite(published_on) OR NOT isfinite(period_start)
                    OR (sec_cik IS NOT NULL AND (sec_cik !~ '^[0-9]{1,10}$' OR sec_cik ~ '^0+$'))
                    OR (instrument_id IS NULL AND organization_name IS NULL)
                """, "Ungültiges Berichtsdatum, fehlende Zuordnung oder ungültige SEC-CIK.");
        st.execute("""
                CREATE TEMP TABLE incoming_reports ON COMMIT DROP AS
                SELECT r.*,i.issuer_id,find_organization(NULL,r.organization_name,lpad(r.sec_cik,10,'0')) organization_id
                FROM exchange_reports r LEFT JOIN instrument i ON i.id=r.instrument_id
                """);
        reject(st, """
                SELECT 1 FROM incoming_reports r LEFT JOIN organization_profile o ON o.id=r.organization_id
                WHERE (r.instrument_id IS NULL AND r.organization_id IS NULL)
                   OR (r.instrument_id IS NOT NULL AND (r.organization_name IS NOT NULL OR r.sec_cik IS NOT NULL)
                       AND (r.organization_id IS NULL OR r.issuer_id IS DISTINCT FROM r.organization_id))
                   OR (r.sec_cik IS NOT NULL AND lpad(r.sec_cik,10,'0')<>o.sec_cik)
                """, "Unbekanntes oder widersprüchliches Unternehmen in reports.csv. Bitte die Stammdaten prüfen.");
        reject(st, """
                SELECT 1 FROM incoming_reports
                GROUP BY instrument_id,CASE WHEN instrument_id IS NULL THEN organization_id END,fiscal_year,fiscal_period,source,currency
                HAVING count(*)>1
                """, "Mehrere Berichte für denselben Zeitraum, dieselbe Quelle und dasselbe Instrument oder Unternehmen.");
        // Different share classes may repeat the same company figures. Never let file order decide between conflicting values.
        reject(st, """
                SELECT 1 FROM incoming_reports WHERE coalesce(issuer_id,organization_id) IS NOT NULL
                    AND num_nonnulls(revenue,operating_income,net_income,total_assets,free_cash_flow)>0
                GROUP BY coalesce(issuer_id,organization_id),fiscal_year,fiscal_period,source,currency
                HAVING count(DISTINCT (revenue,operating_income,net_income,total_assets,free_cash_flow))>1
                """, "Widersprüchliche Unternehmenszahlen für mehrere Aktienklassen.");
        return count(st,"""
                SELECT count(*) FROM incoming_reports r WHERE
                    record_report(instrument_id,CASE WHEN instrument_id IS NULL THEN organization_id END,
                        fiscal_year::integer,fiscal_period,period_end,published_on,source,currency,to_jsonb(r),'%s')
                """.formatted(remote ? "PROVIDER" : "ZIP"));
    }
}
