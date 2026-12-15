package de.stockify.exchange;

import de.stockify.shared.ApiProblem;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.*;

import static de.stockify.exchange.CatalogExchangeData.*;
import static de.stockify.shared.Jdbc.query;

/** Merge in dependency order, regardless of ZIP order. Only newer provider revisions can correct observations. */
final class CatalogExchangeMerge {
    private CatalogExchangeMerge() {}

    static List<CatalogExchange.DatasetSummary> apply(Statement st, Set<CatalogExchangeData> parts, UUID actor, boolean remote)
            throws SQLException {
        var summary = new ArrayList<CatalogExchange.DatasetSummary>();
        var db = st.getConnection();
        if (parts.contains(INSTRUMENTS)) {
            reject(st,"""
                    SELECT 1 FROM exchange_instruments p GROUP BY %s HAVING count(*)>1
                    """.formatted(MarketIdentity.KEY), "Doppelte ISIN oder mehrfaches Symbol ohne ISIN in instruments.csv.");
            st.execute("LOCK TABLE instrument IN SHARE ROW EXCLUSIVE MODE");
        }
        for (var part : EnumSet.copyOf(parts)) {
            if (part == FX_RATES || part.columns.contains("currency")) validateCurrencies(st,part);
            if (part.isMasterData()) {
                summary.add(ExchangeRows.merge(db,part));
                continue;
            }
            int rows = count(st,"SELECT count(*) FROM " + part.table);
            if (rows == 0) continue;
            if (part != PRICES) st.executeUpdate("UPDATE " + part.table + " SET source='CSV' WHERE source IS NULL");
            reject(st, "SELECT 1 FROM " + part.table + " WHERE source !~ '^[A-Z0-9][A-Z0-9._-]{0,63}$'",
                    "Ungültige Quelle in " + part.filename + ". Bitte einen Anbietercode wie EODHD oder CSV verwenden.");
            if (part != FX_RATES) MarketIdentity.resolve(st,part,remote);
            if (part == PRICES) {
                summary.add(PriceMerge.apply(st,parts.contains(EXCHANGES),rows));
                continue;
            }
            if (part == FX_RATES) {
                summary.add(mergeRates(st,actor,rows));
                continue;
            }
            int added = switch (part) {
                case VALUATIONS -> mergeValuations(st);
                case SPLITS -> mergeSplits(st,actor);
                case REPORTS -> ReportMerge.apply(st, remote);
                default -> throw new IllegalStateException(part.name());
            };
            summary.add(new CatalogExchange.DatasetSummary(part,added,0,rows-added));
        }
        return summary;
    }

    private static void validateCurrencies(Statement st, CatalogExchangeData part) throws SQLException {
        String codes = part == FX_RATES
                ? "SELECT base_currency FROM exchange_fx_rates UNION ALL SELECT quote_currency FROM exchange_fx_rates"
                : "SELECT currency FROM " + part.table;
        try (var rows = st.executeQuery("SELECT x.code FROM (" + codes + ") x(code) "
                + "WHERE NOT EXISTS (SELECT FROM currency c WHERE c.code=x.code) LIMIT 1")) {
            if (rows.next()) {
                String code = rows.getString(1);
                throw ApiProblem.badRequest("Unbekannte oder fehlende Währung in " + part.filename
                        + (code == null || code.isBlank() ? "" : ": " + code) + ". Bitte currencies.csv mitliefern.");
            }
        }
    }

    private static int mergeValuations(Statement st) throws SQLException {
        reject(st, """
                SELECT 1 FROM exchange_valuations WHERE pe_ttm IS NULL OR pe_ttm<=0
                    OR as_of_date IS NULL OR as_of_date NOT BETWEEN DATE '1900-01-01' AND DATE '2100-12-31'
                UNION ALL SELECT 1 FROM exchange_valuations GROUP BY instrument_id,as_of_date,source
                HAVING count(DISTINCT pe_ttm)>1
                """, "Ungültige oder widersprüchliche Bewertungen.");
        return st.executeUpdate("""
                INSERT INTO instrument_valuation(instrument_id,source_id,as_of_date,pe_ttm)
                SELECT instrument_id,resolve_source(source),as_of_date,pe_ttm FROM exchange_valuations
                ON CONFLICT DO NOTHING
                """);
    }

    private static int mergeSplits(Statement st, UUID actor) throws SQLException {
        try (var insert = query(st.getConnection(), """
                INSERT INTO corporate_action(instrument_id,ex_date,new_units,old_units,source_id,recorded_by)
                SELECT instrument_id,ex_date,new_units,old_units,resolve_source(source),? FROM exchange_splits
                ON CONFLICT(instrument_id,ex_date) DO NOTHING
                """,actor)) {
            int added = insert.executeUpdate();
            reject(st,"""
                    SELECT 1 FROM exchange_splits s JOIN corporate_action a USING(instrument_id,ex_date)
                    WHERE a.new_units::bigint*s.old_units<>a.old_units::bigint*s.new_units
                    ""","Widersprüchliche Splitverhältnisse für dasselbe Instrument am selben Ex-Tag.");
            return added;
        }
    }

    private static CatalogExchange.DatasetSummary mergeRates(Statement st, UUID actor, int rows) throws SQLException {
        reject(st, """
                SELECT 1 FROM exchange_fx_rates
                WHERE base_currency=quote_currency OR base_currency !~ '^[A-Z]{3}$' OR quote_currency !~ '^[A-Z]{3}$'
                UNION ALL SELECT 1 FROM exchange_fx_rates WHERE source_updated_at IS NOT NULL
                    AND (source<>'ECB' OR NOT isfinite(source_updated_at))
                UNION ALL SELECT 1 FROM exchange_fx_rates
                    WHERE rate IS NULL OR rate<=0 OR rate>=1e18 OR (source='ECB' AND base_currency<>'EUR')
                UNION ALL SELECT 1 FROM exchange_fx_rates
                    GROUP BY least(base_currency,quote_currency),greatest(base_currency,quote_currency),rate_date,source
                    HAVING count(DISTINCT (base_currency,rate,source_updated_at))>1
                UNION ALL SELECT 1 FROM exchange_fx_rates x
                    JOIN currency b ON b.code=x.quote_currency JOIN currency q ON q.code=x.base_currency
                    JOIN source_catalog s ON s.source=x.source
                    JOIN fx_rate r ON (r.base_currency_id,r.quote_currency_id,r.rate_date,r.source_id)
                        =(b.id,q.id,x.rate_date,s.id)
                """, "Die Datei enthält ungültige oder widersprüchliche Wechselkurse.");
        try (var update = query(st.getConnection(), """
                UPDATE fx_rate r SET rate=x.rate,source_updated_at=x.source_updated_at,
                    recorded_by=?,recorded_at=now()
                FROM exchange_fx_rates x JOIN source_catalog s ON s.source=x.source JOIN currency c ON c.code=x.base_currency
                JOIN currency q ON q.code=x.quote_currency
                WHERE r.base_currency_id=c.id AND r.quote_currency_id=q.id AND r.rate_date=x.rate_date AND r.source_id=s.id
                    AND x.source_updated_at > r.source_updated_at
                """,actor);
             var insert = query(st.getConnection(), """
                INSERT INTO fx_rate(base_currency_id,quote_currency_id,rate_date,rate,source_id,recorded_by,source_updated_at)
                SELECT resolve_currency(base_currency),resolve_currency(quote_currency),rate_date,rate,resolve_source(source),?,source_updated_at
                FROM exchange_fx_rates ON CONFLICT(base_currency_id,quote_currency_id,rate_date,source_id) DO NOTHING
                """,actor)) {
            int updated = update.executeUpdate();
            int added = insert.executeUpdate();
            return new CatalogExchange.DatasetSummary(FX_RATES,added,updated,rows-added-updated);
        }
    }

    static int count(Statement st, String sql) throws SQLException {
        try (var rows = st.executeQuery(sql)) { rows.next(); return rows.getInt(1); }
    }

    static void reject(Statement st, String query, String message) throws SQLException {
        try (var rows = st.executeQuery(query + " LIMIT 1")) {
            if (rows.next()) throw ApiProblem.conflict(message);
        }
    }
}
