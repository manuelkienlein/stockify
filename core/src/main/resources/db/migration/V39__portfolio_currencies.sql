-- Preserve every booked amount and historical settlement in its original denomination.
DROP TRIGGER validate_currency ON ledger_entry;
DROP TRIGGER validate_currency ON portfolio;
DROP TRIGGER foreign_currency ON ledger_entry;
DROP TRIGGER foreign_currency ON fx_rate;
DROP FUNCTION require_foreign_currency();

ALTER TABLE ledger_entry RENAME COLUMN eur_per_unit TO exchange_rate;
ALTER TABLE ledger_entry ADD CONSTRAINT distinct_settlement_currency
    CHECK (original_currency_id IS NULL OR original_currency_id <> currency_id);
ALTER TABLE portfolio ADD UNIQUE (id, base_currency_id);
ALTER TABLE ledger_entry ADD CONSTRAINT ledger_portfolio_currency
    FOREIGN KEY (portfolio_id, currency_id) REFERENCES portfolio(id, base_currency_id);

CREATE TRIGGER validate_currency BEFORE INSERT OR UPDATE OF base_currency_id ON portfolio
    FOR EACH ROW EXECUTE FUNCTION validate_currency_reference('ISO');
ALTER TABLE "user" ADD COLUMN display_currency_id bigint REFERENCES currency;

-- A rate means quote units per one base unit. Historical rows already use EUR as quote.
DROP VIEW eur_instrument_price;
ALTER TABLE fx_rate RENAME COLUMN currency_id TO base_currency_id;
ALTER TABLE fx_rate RENAME COLUMN eur_per_unit TO rate;
ALTER TABLE fx_rate ADD COLUMN quote_currency_id bigint REFERENCES currency;
UPDATE fx_rate SET quote_currency_id = resolve_currency('EUR');
ALTER TABLE fx_rate ALTER COLUMN quote_currency_id SET NOT NULL,
    DROP CONSTRAINT fx_rate_pkey,
    ADD PRIMARY KEY(base_currency_id, quote_currency_id, rate_date, source_id),
    ADD CHECK (base_currency_id <> quote_currency_id);

-- Resolve the newest observation up to the valuation day in either direction.
CREATE FUNCTION fx_leg(src text, dst text, as_of date)
RETURNS TABLE(rate numeric, rate_date date, source text)
LANGUAGE sql STABLE STRICT AS $$
    SELECT CASE WHEN b.code=src THEN r.rate ELSE round(1.0 / r.rate, 18) END,
           r.rate_date, s.source::text
    FROM currency b CROSS JOIN currency q
    CROSS JOIN LATERAL (
        -- Use the pair/date index and compare sources only on the latest day.
        SELECT obs.rate, obs.rate_date, obs.source_id FROM fx_rate obs
        WHERE obs.base_currency_id=b.id AND obs.quote_currency_id=q.id AND obs.rate_date<=as_of
        ORDER BY obs.rate_date DESC FETCH FIRST ROW WITH TIES
    ) r
    JOIN source_catalog s ON s.id=r.source_id
    WHERE src<>dst AND ((b.code=src AND q.code=dst) OR (b.code=dst AND q.code=src))
    ORDER BY r.rate_date DESC, (s.source='MANUAL') DESC, (b.code=src) DESC, s.source
    LIMIT 1
$$;

-- Prefer a direct pair on ties. The older leg determines the age of a cross rate.
CREATE FUNCTION fx_conversion(src text, dst text, as_of date)
RETURNS TABLE(rate numeric, rate_date date, source text)
LANGUAGE sql STABLE STRICT AS $$
    SELECT candidate.rate, candidate.rate_date, candidate.source
    FROM (
        SELECT l.*, 0 AS priority FROM fx_leg(src,dst,as_of) l
        UNION ALL
        SELECT round(a.rate*b.rate,18), least(a.rate_date,b.rate_date),
               a.source || ' / ' || b.source || ' via ' || pivot.code, pivot.priority
        FROM (VALUES ('EUR',1),('USD',2)) pivot(code,priority)
        CROSS JOIN LATERAL fx_leg(src,pivot.code,as_of) a
        CROSS JOIN LATERAL fx_leg(pivot.code,dst,as_of) b
        WHERE src<>dst AND pivot.code NOT IN (src,dst)
    ) candidate
    WHERE candidate.rate>0
    ORDER BY candidate.rate_date DESC, candidate.priority LIMIT 1
$$;
