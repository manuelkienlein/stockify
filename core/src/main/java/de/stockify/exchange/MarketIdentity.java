package de.stockify.exchange;

import de.stockify.shared.ApiProblem;
import java.sql.SQLException;
import java.sql.Statement;

import static de.stockify.exchange.CatalogExchangeData.*;

/** Resolve each distinct ISIN or ticker once, including for multi-file quote batches. */
final class MarketIdentity {
    private MarketIdentity() {}

    static final String KEY = "coalesce('I:' || upper(trim(p.isin)), 'S:' || upper(trim(p.symbol)))";

    static void resolve(Statement st, CatalogExchangeData part, boolean remote) throws SQLException {
        String keys = part.table + "_keys";
        String filter = part == REPORTS ? " WHERE p.isin IS NOT NULL OR p.symbol IS NOT NULL" : "";
        st.execute("""
                CREATE TEMP TABLE %s ON COMMIT DROP AS
                WITH requested AS (SELECT DISTINCT %s ref FROM %s p %s),
                     available AS (
                        SELECT 'I:' || isin ref,id FROM instrument WHERE isin IS NOT NULL
                        UNION ALL SELECT 'S:' || upper(trim(symbol)),id FROM instrument %s
                     )
                SELECT r.ref,min(a.id) instrument_id,count(a.id) matches
                FROM requested r LEFT JOIN available a ON a.ref=r.ref GROUP BY r.ref
                """.formatted(keys,KEY,part.table,filter,remote ? "WHERE kind='CRYPTO' AND isin IS NULL" : ""));
        try (var rows = st.executeQuery("SELECT substring(ref FROM 3),matches FROM " + keys + " WHERE matches<>1 LIMIT 1")) {
            if (rows.next()) {
                String ref = rows.getString(1);
                if (ref == null || ref.isBlank()) throw ApiProblem.badRequest(part.filename + " benötigt eine ISIN oder ein Symbol.");
                if (rows.getInt(2)>1) throw ApiProblem.conflict("Mehrdeutiges Symbol " + ref + " in " + part.filename + ". Bitte ISIN angeben.");
                throw ApiProblem.conflict("Unbekanntes Instrument " + ref + " in " + part.filename + ". Bitte instruments.csv mitliefern.");
            }
        }
        // Keep the large price table append-only. PriceMerge joins the small lookup by key.
        if (part != PRICES) {
            st.execute("ALTER TABLE " + part.table + " ADD COLUMN instrument_id varchar(96)");
            st.executeUpdate("UPDATE " + part.table + " p SET instrument_id=k.instrument_id FROM " + keys
                    + " k WHERE k.ref=" + KEY);
        }
    }
}
