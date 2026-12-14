-- Compare the two most recent available trading days in one currency.
-- A split between unadjusted closes would otherwise appear as a gain or loss.
CREATE OR REPLACE VIEW instrument_catalog AS
SELECT i.id,i.isin,i.symbol,i.name,i.kind,denomination.code AS currency,coalesce(parent.name,explicit_sector.name) sector,
       domicile.name AS country,i.created_at,i.description,v.pe_ttm,q.close_price,q.quote_date,q.currency quote_currency,q.source quote_source,
       CASE WHEN NOT EXISTS (
           SELECT FROM corporate_action a WHERE a.instrument_id=i.id
               AND a.ex_date>prev.quote_date AND a.ex_date<=q.quote_date
       ) THEN (q.close_price-prev.close_price)*100/prev.close_price END AS daily_change_pct
FROM instrument i JOIN currency denomination ON denomination.id=i.currency_id LEFT JOIN organization o ON o.id=i.issuer_id
LEFT JOIN country domicile ON domicile.id=i.country_id
LEFT JOIN industry branch ON branch.id=o.industry_id
LEFT JOIN sector parent ON parent.id=branch.sector_id
LEFT JOIN sector explicit_sector ON explicit_sector.id=i.sector_id
LEFT JOIN LATERAL (
    SELECT pe_ttm FROM valuation_data
    WHERE instrument_id=i.id AND as_of_date<=current_date ORDER BY as_of_date DESC,source LIMIT 1
) v ON true
LEFT JOIN LATERAL (
    SELECT p.close_price,p.quote_date,p.currency,p.source FROM instrument_price p
    WHERE p.instrument_id=i.id AND p.quote_date<=current_date
    ORDER BY p.quote_date DESC,p.priority,p.feed_id LIMIT 1
) q ON true
LEFT JOIN LATERAL (
    SELECT p.quote_date,p.close_price FROM instrument_price p
    WHERE p.instrument_id=i.id AND p.currency=q.currency AND p.quote_date<q.quote_date
    ORDER BY p.quote_date DESC,p.priority,p.feed_id LIMIT 1
) prev ON true;
