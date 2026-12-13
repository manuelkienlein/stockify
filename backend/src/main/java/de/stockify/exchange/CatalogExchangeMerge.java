package de.stockify.exchange;

import de.stockify.shared.ApiProblem;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.*;

import static de.stockify.exchange.CatalogExchangeData.*;
import static de.stockify.shared.Jdbc.query;

/** Merge in dependency order, regardless of ZIP order. Never overwrite an existing observation. */
final class CatalogExchangeMerge {
    private CatalogExchangeMerge() {}

    static List<CatalogExchange.DatasetSummary> apply(Statement st, Set<CatalogExchangeData> parts, UUID actor)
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
            if (part.columns.contains("currency")) validateCurrencies(st,part);
            if (part.isMasterData()) {
                summary.add(ExchangeRows.merge(db,part));
                continue;
            }
            int rows = count(st,"SELECT count(*) FROM " + part.table);
            if (rows == 0) continue;
            if (part != PRICES) st.executeUpdate("UPDATE " + part.table + " SET source='CSV' WHERE source IS NULL");
            reject(st, "SELECT 1 FROM " + part.table + " WHERE source !~ '^[A-Z0-9][A-Z0-9._-]{0,63}$'",
                    "Ungültige Quelle in " + part.filename + ". Bitte einen Anbietercode wie EODHD oder CSV verwenden.");
            if (part != FX_RATES) MarketIdentity.resolve(st,part);
            int added = switch (part) {
                case PRICES -> PriceMerge.apply(st,parts.contains(EXCHANGES));
                case VALUATIONS -> mergeValuations(st);
                case FX_RATES -> mergeRates(st,actor);
                case SPLITS -> mergeSplits(st,actor);
                case REPORTS -> ReportMerge.apply(st);
                default -> throw new IllegalStateException(part.name());
            };
            summary.add(new CatalogExchange.DatasetSummary(part,added,0,rows-added));
        }
        return summary;
    }

    private static void validateCurrencies(Statement st, CatalogExchangeData part) throws SQLException {
        try (var rows = st.executeQuery("SELECT x.currency FROM " + part.table
                + " x LEFT JOIN currency c ON c.code=x.currency WHERE c.id IS NULL LIMIT 1")) {
            if (rows.next()) throw ApiProblem.badRequest("Unbekannte oder fehlende Währung in " + part.filename
                    + ": " + rows.getString(1) + ". Bitte currencies.csv mitliefern.");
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

    private static int mergeRates(Statement st, UUID actor) throws SQLException {
        reject(st, """
                SELECT 1 FROM exchange_fx_rates GROUP BY currency,rate_date,source HAVING count(DISTINCT eur_per_unit)>1
                """, "Die Datei enthält widersprüchliche Wechselkurse.");
        try (var insert = query(st.getConnection(), """
                INSERT INTO fx_rate(currency_id,rate_date,eur_per_unit,source_id,recorded_by)
                SELECT resolve_currency(currency),rate_date,eur_per_unit,resolve_source(source),?
                FROM exchange_fx_rates ON CONFLICT DO NOTHING
                """,actor)) {
            return insert.executeUpdate();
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
