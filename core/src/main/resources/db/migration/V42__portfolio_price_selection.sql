-- Share ranking and source metadata between catalog and portfolio reads.
CREATE VIEW price_feed_details AS
SELECT l.instrument_id,c.code AS currency,s.source,f.id AS feed_id,cfg.feed_id AS preferred,
       CASE WHEN s.source='MANUAL' THEN CASE WHEN f.id=cfg.feed_id THEN -1 ELSE 0 END
            WHEN f.id=cfg.feed_id THEN 1 ELSE 2 END AS priority
FROM market_price_feed f JOIN market_listing l ON l.id=f.listing_id
JOIN source_catalog s ON s.id=f.source_id JOIN currency c ON c.id=l.currency_id
LEFT JOIN instrument_price_preference cfg ON cfg.instrument_id=l.instrument_id;

CREATE OR REPLACE VIEW instrument_price AS
SELECT f.instrument_id,f.currency,f.source,p.quote_date,p.open_price,p.high_price,p.low_price,
       p.close_price,p.volume,p.created_at,p.recorded_at,p.feed_id,p.adjusted_close,f.priority
FROM market_price p JOIN price_feed_details f ON f.feed_id=p.feed_id;

-- Without a lower bound only the last observation on each feed is needed.
-- All observations on one feed share a currency, and FX carries forward:
-- if there is no rate at the latest quote, earlier quotes lack one too.
CREATE FUNCTION portfolio_prices(book_id varchar, quote_through date, ledger_through date, quote_from date DEFAULT NULL)
RETURNS TABLE(instrument_id varchar, quote_date date, source text, close_price numeric,
              original_currency text, original_price numeric, exchange_rate numeric, rate_date date, fx_source text)
LANGUAGE sql STABLE AS $$
    WITH holdings AS (
        SELECT DISTINCT e.instrument_id FROM ledger_entry e
        WHERE e.portfolio_id=book_id AND e.instrument_id IS NOT NULL
          AND e.booking_date<=ledger_through AND e.voided_at IS NULL
    ), candidates AS MATERIALIZED (
        SELECT feed.*,p.quote_date,p.close_price,c.code AS base_currency
        FROM holdings h JOIN price_feed_details feed ON feed.instrument_id=h.instrument_id
        JOIN portfolio book ON book.id=book_id JOIN currency c ON c.id=book.base_currency_id
        CROSS JOIN LATERAL (
            SELECT q.quote_date,q.close_price FROM market_price q
            WHERE q.feed_id=feed.feed_id AND q.quote_date BETWEEN coalesce(quote_from,'-infinity'::date) AND quote_through
            ORDER BY q.quote_date DESC LIMIT CASE WHEN quote_from IS NULL THEN 1 END
        ) p
    ), rates AS MATERIALIZED (
        SELECT pair.*,fx.rate,fx.rate_date,fx.source
        FROM (SELECT DISTINCT currency,base_currency,quote_date FROM candidates WHERE currency<>base_currency) pair
        CROSS JOIN LATERAL fx_conversion(pair.currency,pair.base_currency,pair.quote_date) fx
    )
    SELECT DISTINCT ON (p.instrument_id,CASE WHEN quote_from IS NOT NULL THEN p.quote_date END)
        p.instrument_id,p.quote_date,p.source::text,p.close_price*coalesce(f.rate,1),
        p.currency::text,p.close_price,f.rate,f.rate_date,f.source
    FROM candidates p LEFT JOIN rates f USING(currency,base_currency,quote_date)
    WHERE p.currency=p.base_currency OR f.rate IS NOT NULL
    ORDER BY p.instrument_id,CASE WHEN quote_from IS NOT NULL THEN p.quote_date END,p.quote_date DESC,
        CASE WHEN p.preferred IS NOT NULL THEN p.priority END,
        (p.currency=p.base_currency) DESC,p.priority,p.feed_id
$$;
