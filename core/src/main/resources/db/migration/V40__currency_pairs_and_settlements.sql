-- A single source cannot publish both directions of the same pair on one day.
-- Build this before reorienting historical ECB rows so ambiguity stops the upgrade.
CREATE UNIQUE INDEX fx_rate_pair_day ON fx_rate
    (least(base_currency_id,quote_currency_id),greatest(base_currency_id,quote_currency_id),rate_date,source_id);
CREATE INDEX fx_rate_quote ON fx_rate(quote_currency_id,rate_date DESC);
CREATE INDEX fx_rate_source ON fx_rate(source_id);
ALTER TABLE fx_rate RENAME CONSTRAINT fx_rate_eur_per_unit_check TO fx_rate_rate_check;
ALTER TABLE fx_rate ADD CONSTRAINT fx_rate_representable CHECK (rate<1e18);

-- Earlier Stockify exports inverted ECB observations. Preserve the revision
-- and local ownership. Market Data 013 republishes the exact native value.
UPDATE fx_rate r SET base_currency_id=r.quote_currency_id,quote_currency_id=r.base_currency_id,
    rate=round(1::numeric(58,38)/r.rate,18)
FROM source_catalog s WHERE s.id=r.source_id AND s.source='ECB'
    AND r.quote_currency_id=resolve_currency('EUR');

ALTER FUNCTION fx_conversion(text,text,date) ROWS 1;
ALTER FUNCTION fx_leg(text,text,date) ROWS 1;

CREATE OR REPLACE FUNCTION validate_currency_reference() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE denomination bigint;
BEGIN
    IF TG_TABLE_NAME='portfolio' THEN denomination:=NEW.base_currency_id;
    ELSE denomination:=NEW.currency_id;
    END IF;
    IF currency_code(denomination) !~ '^[A-Z]{3}$' THEN
        RAISE EXCEPTION 'Invalid currency for %',TG_TABLE_NAME USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;

-- Snapshot the cash scale on each conversion. Replaying a dump must not
-- reinterpret past settlements when a currency's minor unit changes.
ALTER TABLE ledger_entry ADD COLUMN settlement_scale smallint;
UPDATE ledger_entry SET settlement_scale=2 WHERE original_currency_id IS NOT NULL;
ALTER TABLE ledger_entry DROP CONSTRAINT settlement_amounts,
    ADD CONSTRAINT settlement_amounts CHECK (
        num_nonnulls(original_currency_id,original_amount,original_fee,original_unit_price,exchange_rate,settlement_scale)=0
        OR (type<>'SPLIT' AND original_currency_id IS NOT NULL
            AND settlement_scale IS NOT NULL AND settlement_scale BETWEEN 0 AND 4
            AND original_amount IS NOT NULL AND original_amount>0 AND original_amount<'Infinity'::numeric
            AND original_fee IS NOT NULL AND original_fee>=0 AND original_fee<'Infinity'::numeric
            AND exchange_rate IS NOT NULL AND exchange_rate>0 AND exchange_rate<'Infinity'::numeric
            AND amount=round(original_amount*exchange_rate,settlement_scale)
            AND fee=round(original_fee*exchange_rate,settlement_scale)
            AND (original_unit_price IS NULL OR (original_unit_price>0 AND original_unit_price<'Infinity'::numeric))
            AND (original_unit_price IS NULL)=(unit_price IS NULL)
            AND unit_price IS NOT DISTINCT FROM round(original_unit_price*exchange_rate,18))
    );
