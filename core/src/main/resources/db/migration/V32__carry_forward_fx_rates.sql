-- Use only rates known by the day of the security quote. Older rates are
-- flagged by the portfolio engine and remain usable for EUR valuations.
CREATE OR REPLACE VIEW eur_instrument_price AS
SELECT p.instrument_id,p.quote_date,p.source,p.feed_id,p.priority,
       CASE WHEN p.currency='EUR' THEN p.close_price ELSE p.close_price*f.eur_per_unit END AS close_price,
       p.currency AS original_currency,p.close_price AS original_price,
       f.eur_per_unit,f.rate_date,f.source AS fx_source
FROM instrument_price p
LEFT JOIN LATERAL (
    SELECT r.eur_per_unit,r.rate_date,d.source FROM fx_rate r
    JOIN currency c ON c.id=r.currency_id JOIN source_catalog d ON d.id=r.source_id
    WHERE p.currency<>'EUR' AND c.code=p.currency AND r.rate_date<=p.quote_date
    ORDER BY r.rate_date DESC,(d.source='MANUAL') DESC,d.source LIMIT 1
) f ON true
WHERE p.currency='EUR' OR f.eur_per_unit IS NOT NULL;
