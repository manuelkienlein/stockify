package de.stockify.exchange;

import java.sql.SQLException;
import java.sql.Statement;

import static de.stockify.exchange.CatalogExchangeMerge.reject;

/** Resolve each distinct listing once, then insert the whole batch by feed. */
final class PriceMerge {
    private PriceMerge() {}

    static int apply(Statement st, boolean hasCatalog) throws SQLException {
        reject(st, """
                SELECT 1 FROM exchange_prices
                WHERE (instrument_id IS NULL AND isin IS NULL)
                   OR instrument_id !~ '^[a-z0-9][a-z0-9._-]{0,95}$'
                   OR currency IS NULL OR currency !~ '^[A-Z]{3}$'
                   OR btrim(venue)='' OR btrim(symbol)='' OR (venue IS NULL)<>(symbol IS NULL)
                   OR (recorded_at IS NOT NULL AND source<>'MANUAL')
                   OR close_price IS NULL OR quote_date IS NULL
                   OR NOT isfinite(recorded_at)
                """, "Ungültige Kursdaten. Kennung, Währung, Datum und Schlusskurs sowie ggf. Handelsplatz und Symbol prüfen.");
        st.execute("ANALYZE exchange_prices");
        // Prefer an explicit catalog remap. For a standalone batch the ISIN can resolve a foreign ID.
        st.execute("""
                CREATE TEMP TABLE incoming_listings ON COMMIT DROP AS
                SELECT k.*,coalesce(by_id.id,by_isin.id) local_id,by_id.id id_match,by_isin.id isin_match
                FROM (
                    SELECT DISTINCT coalesce(instrument_id,'') asset,coalesce(isin,'') isin,
                           coalesce(venue,'') venue,coalesce(symbol,'') symbol,currency,source
                    FROM exchange_prices
                ) k
                LEFT JOIN exchange_ids x ON x.incoming=k.asset
                LEFT JOIN instrument by_id ON by_id.id=%s
                LEFT JOIN instrument by_isin ON by_isin.isin=upper(k.isin)
                """.formatted(hasCatalog ? "x.local_id" : "k.asset"));
        reject(st, """
                SELECT 1 FROM incoming_listings k WHERE local_id IS NULL
                    OR (isin<>'' AND isin_match IS DISTINCT FROM local_id)
                    OR (asset<>'' AND id_match IS NULL AND %s)
                """.formatted(hasCatalog), "Unbekanntes Instrument oder widersprüchliche ISIN. Bitte den zugehörigen Katalog mitliefern.");

        st.execute("""
                CREATE TEMP TABLE incoming_feeds ON COMMIT DROP AS
                SELECT k.*,resolve_exchange(coalesce(nullif(venue,''),'UNSPECIFIED')::varchar) exchange_id,
                       coalesce(nullif(symbol,''),local_id) listing_symbol,
                       resolve_currency(currency) currency_id,resolve_source(source) source_id
                FROM incoming_listings k
                """);
        st.executeUpdate("""
                INSERT INTO market_listing(instrument_id,exchange_id,symbol,currency_id)
                SELECT DISTINCT local_id,exchange_id,listing_symbol,currency_id FROM incoming_feeds ON CONFLICT DO NOTHING
                """);
        st.execute("ANALYZE incoming_feeds");
        String listing = """
                FROM incoming_feeds k JOIN market_listing l ON
                  (l.instrument_id,l.exchange_id,l.symbol,l.currency_id)=(k.local_id,k.exchange_id,k.listing_symbol,k.currency_id)
                """;
        st.executeUpdate("INSERT INTO market_price_feed(listing_id,source_id) SELECT DISTINCT l.id,k.source_id "
                + listing + " ON CONFLICT DO NOTHING");
        st.execute("""
                CREATE TEMP TABLE incoming_quotes ON COMMIT DROP AS
                SELECT f.id feed_id,p.quote_date,p.open_price,p.high_price,p.low_price,p.close_price,p.adjusted_close,p.volume,p.recorded_at
                """ + listing + """
                JOIN market_price_feed f ON f.listing_id=l.id AND f.source_id=k.source_id
                JOIN exchange_prices p ON (k.asset,k.isin,k.venue,k.symbol,k.currency,k.source)=
                   (coalesce(p.instrument_id,''),coalesce(p.isin,''),coalesce(p.venue,''),coalesce(p.symbol,''),p.currency,p.source)
                """);
        reject(st, """
                SELECT 1 FROM incoming_quotes GROUP BY feed_id,quote_date
                HAVING count(DISTINCT (open_price,high_price,low_price,close_price,adjusted_close,volume,recorded_at))>1
                """, "Widersprüchliche Kurse für denselben Handelstag und dieselbe Kursreihe.");
        return st.executeUpdate("""
                INSERT INTO market_price(feed_id,quote_date,open_price,high_price,low_price,close_price,adjusted_close,volume,recorded_at)
                SELECT * FROM incoming_quotes ON CONFLICT(feed_id,quote_date) DO NOTHING
                """);
    }
}
