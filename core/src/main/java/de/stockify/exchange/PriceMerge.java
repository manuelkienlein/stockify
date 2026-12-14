package de.stockify.exchange;

import java.sql.SQLException;
import java.sql.Statement;

import static de.stockify.exchange.CatalogExchangeMerge.reject;

/** Resolve each distinct listing once, then insert the whole batch by feed. */
final class PriceMerge {
    private PriceMerge() {}

    static int apply(Statement st, boolean hasVenues) throws SQLException {
        reject(st, """
                SELECT 1 FROM exchange_prices
                WHERE venue !~ '^[A-Z0-9][A-Z0-9._-]{0,63}$' OR btrim(listing_symbol)=''
                   OR (recorded_at IS NOT NULL AND source IS DISTINCT FROM 'MANUAL')
                   OR close_price IS NULL OR quote_date IS NULL OR NOT isfinite(recorded_at)
                """, "Ungültige Kursdaten. Bitte Handelsplatz, Datum, Schlusskurs und Zeitstempel prüfen.");
        st.execute("ANALYZE exchange_prices");
        st.execute("""
                CREATE TEMP TABLE incoming_listings ON COMMIT DROP AS
                SELECT DISTINCT k.ref,k.instrument_id,coalesce(p.venue,'') venue,coalesce(p.listing_symbol,'') ticker,
                       p.currency,coalesce(p.source,'CSV') source
                FROM exchange_prices p JOIN exchange_prices_keys k ON k.ref=
                """ + MarketIdentity.KEY);
        // UNSPECIFIED listings use the local key internally. It never leaves the database.
        String exchange = hasVenues
                ? "(SELECT e.id FROM exchange_exchanges x JOIN exchange e USING(mic) WHERE x.venue=k.venue)"
                : "NULL::bigint";
        st.execute("""
                CREATE TEMP TABLE incoming_feeds ON COMMIT DROP AS
                SELECT k.*,coalesce(%s,resolve_exchange(coalesce(nullif(venue,''),'UNSPECIFIED')::varchar)) exchange_id,
                       coalesce(nullif(ticker,''),CASE WHEN venue='' THEN k.instrument_id ELSE i.symbol END) listing_symbol,
                       resolve_currency(currency) currency_id,resolve_source(source) source_id
                FROM incoming_listings k JOIN instrument i ON i.id=k.instrument_id
                """.formatted(exchange));
        // A direct provider setup can precede the first import with an actual venue.
        // Fill only an unambiguous placeholder, preserving the feed ID and its price history.
        st.executeUpdate("""
                WITH venues AS (
                    SELECT instrument_id,currency_id,listing_symbol,source_id,min(exchange_id) exchange_id
                    FROM incoming_feeds WHERE source LIKE 'EODHD.%'
                    GROUP BY instrument_id,currency_id,listing_symbol,source_id
                    HAVING count(DISTINCT exchange_id)=1 AND bool_and(venue<>'')
                )
                UPDATE market_listing l SET exchange_id=v.exchange_id
                FROM venues v JOIN market_price_feed f ON f.source_id=v.source_id
                WHERE f.listing_id=l.id AND l.exchange_id=(SELECT id FROM exchange WHERE code='UNSPECIFIED')
                  AND (l.instrument_id,l.currency_id,l.symbol)=(v.instrument_id,v.currency_id,v.listing_symbol)
                  AND NOT EXISTS (SELECT FROM market_price_feed other WHERE other.listing_id=l.id AND other.id<>f.id)
                  AND NOT EXISTS (SELECT FROM market_listing target WHERE
                      (target.instrument_id,target.exchange_id,target.symbol,target.currency_id)=
                      (l.instrument_id,v.exchange_id,l.symbol,l.currency_id))
                """);
        st.executeUpdate("""
                INSERT INTO market_listing(instrument_id,exchange_id,symbol,currency_id)
                SELECT DISTINCT instrument_id,exchange_id,listing_symbol,currency_id FROM incoming_feeds
                ON CONFLICT DO NOTHING
                """);
        st.execute("ANALYZE incoming_feeds");
        String listing = """
                FROM incoming_feeds k JOIN market_listing l ON
                  (l.instrument_id,l.exchange_id,l.symbol,l.currency_id)=(k.instrument_id,k.exchange_id,k.listing_symbol,k.currency_id)
                """;
        st.executeUpdate("INSERT INTO market_price_feed(listing_id,source_id) SELECT DISTINCT l.id,k.source_id "
                + listing + " ON CONFLICT DO NOTHING");
        st.execute("""
                CREATE TEMP TABLE incoming_quotes ON COMMIT DROP AS
                SELECT f.id feed_id,p.quote_date,p.open_price,p.high_price,p.low_price,p.close_price,p.adjusted_close,p.volume,p.recorded_at
                """ + listing + """
                JOIN market_price_feed f ON f.listing_id=l.id AND f.source_id=k.source_id
                JOIN exchange_prices p ON (k.ref,k.venue,k.ticker,k.currency,k.source)=
                   (%s,coalesce(p.venue,''),coalesce(p.listing_symbol,''),p.currency,coalesce(p.source,'CSV'))
                """.formatted(MarketIdentity.KEY));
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
