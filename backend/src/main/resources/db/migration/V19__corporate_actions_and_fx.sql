-- An instrument has a single split ratio per ex-date, irrespective of how
-- many providers report it. Both forward and reverse splits use new / old.
CREATE TABLE corporate_action (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    instrument_id varchar(96) NOT NULL REFERENCES instrument,
    ex_date date NOT NULL CHECK (ex_date BETWEEN DATE '1900-01-01' AND DATE '2100-12-31'),
    kind varchar(20) NOT NULL DEFAULT 'SPLIT' CHECK (kind='SPLIT'),
    new_units integer NOT NULL CHECK (new_units>0),
    old_units integer NOT NULL CHECK (old_units>0 AND old_units<>new_units),
    source_id bigint NOT NULL REFERENCES data_source,
    recorded_by uuid NOT NULL REFERENCES "user",
    recorded_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(instrument_id,ex_date),
    UNIQUE(id,instrument_id,ex_date)
);

-- Market conversion and settlement are independent. Changing a market FX
-- observation must never change historical cash flows or FIFO acquisition costs.
CREATE TABLE fx_rate (
    currency_id bigint NOT NULL REFERENCES currency,
    rate_date date NOT NULL CHECK (rate_date BETWEEN DATE '1900-01-01' AND DATE '2100-12-31'),
    source_id bigint NOT NULL REFERENCES data_source,
    eur_per_unit numeric(38,18) NOT NULL CHECK (eur_per_unit>0 AND eur_per_unit<'Infinity'::numeric),
    recorded_by uuid NOT NULL REFERENCES "user",
    recorded_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (currency_id,rate_date,source_id)
);

CREATE FUNCTION require_foreign_currency() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE denomination bigint;
BEGIN
    IF TG_TABLE_NAME='fx_rate' THEN denomination:=NEW.currency_id;
    ELSE denomination:=NEW.original_currency_id;
    END IF;
    IF currency_code(denomination)='EUR' THEN
        RAISE EXCEPTION 'Expected a foreign currency' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER foreign_currency BEFORE INSERT OR UPDATE OF currency_id ON fx_rate
    FOR EACH ROW EXECUTE FUNCTION require_foreign_currency();

ALTER TABLE ledger_entry
    ADD COLUMN corporate_action_id uuid,
    ADD FOREIGN KEY (corporate_action_id,instrument_id,booking_date)
        REFERENCES corporate_action(id,instrument_id,ex_date),
    ADD CHECK (corporate_action_id IS NULL OR type='SPLIT'),
    ADD COLUMN original_currency_id bigint REFERENCES currency,
    ADD COLUMN original_amount numeric(38,18),
    ADD COLUMN original_fee numeric(38,18),
    ADD COLUMN original_unit_price numeric(38,18),
    ADD COLUMN eur_per_unit numeric(38,18),
    ADD CONSTRAINT settlement_amounts CHECK (
        num_nonnulls(original_currency_id,original_amount,original_fee,original_unit_price,eur_per_unit)=0
        OR (type<>'SPLIT' AND original_currency_id IS NOT NULL
            AND original_amount IS NOT NULL AND original_amount>0 AND original_amount<'Infinity'::numeric
            AND original_fee IS NOT NULL AND original_fee>=0 AND original_fee<'Infinity'::numeric
            AND eur_per_unit IS NOT NULL AND eur_per_unit>0 AND eur_per_unit<'Infinity'::numeric
            AND amount=round(original_amount*eur_per_unit,2)
            AND fee=round(original_fee*eur_per_unit,2)
            AND (original_unit_price IS NULL OR (original_unit_price>0 AND original_unit_price<'Infinity'::numeric))
            AND (original_unit_price IS NULL)=(unit_price IS NULL)
            AND unit_price IS NOT DISTINCT FROM round(original_unit_price*eur_per_unit,18))
    );
CREATE TRIGGER foreign_currency BEFORE INSERT OR UPDATE OF original_currency_id ON ledger_entry
    FOR EACH ROW WHEN (NEW.original_currency_id IS NOT NULL) EXECUTE FUNCTION require_foreign_currency();
CREATE UNIQUE INDEX one_active_action_per_portfolio ON ledger_entry(portfolio_id,corporate_action_id)
    WHERE voided_at IS NULL AND corporate_action_id IS NOT NULL;

-- Only earlier holdings participate. Unknown opening balances, fractional
-- entitlements that cannot be represented exactly, and broker splits are never guessed.
CREATE FUNCTION portfolio_splits(book_id varchar)
RETURNS TABLE(action_id uuid, instrument_id varchar, ex_date date, new_units integer, old_units integer,
              provider_source varchar, before_units numeric, after_units numeric, state text, entry_id uuid)
LANGUAGE sql STABLE AS $$
    WITH candidates AS (
    SELECT a.id,a.instrument_id,a.ex_date,a.new_units,a.old_units,d.source,
           h.units,round(h.units*a.new_units/a.old_units,18) AS resulting_units,
           CASE WHEN booked.corporate_action_id IS NOT NULL THEN 'APPLIED'
                WHEN booked.id IS NOT NULL THEN 'BOOKED'
                WHEN a.ex_date>current_date THEN 'UPCOMING'
                WHEN h.uncertain OR h.units<=0 OR
                     mod(h.units*a.new_units*1000000000000000000::numeric,a.old_units)<>0 OR
                     h.units*a.new_units/a.old_units>=1e20 OR
                     EXISTS (SELECT FROM ledger_entry later WHERE later.portfolio_id=book_id
                         AND later.instrument_id=a.instrument_id AND later.booking_date>a.ex_date
                         AND later.corporate_action_id IS NOT NULL AND later.voided_at IS NULL)
                    THEN 'REVIEW'
                ELSE 'AVAILABLE' END AS status,
           booked.id AS booking
    FROM corporate_action a JOIN source_catalog d ON d.id=a.source_id
    JOIN LATERAL (
        SELECT coalesce(sum(delta),0) units, bool_or(balance<0 OR (t='SPLIT' AND (balance<=0 OR balance<=delta))) uncertain
        FROM (
            SELECT type t, CASE WHEN type='SELL' THEN -quantity ELSE quantity END AS delta,
                sum(CASE WHEN type='SELL' THEN -quantity ELSE quantity END)
                OVER (ORDER BY booking_date,corporate_action_id IS NULL,booked_at NULLS LAST,sequence) AS balance
            FROM ledger_entry WHERE portfolio_id=book_id AND instrument_id=a.instrument_id
                AND booking_date<a.ex_date AND voided_at IS NULL AND type IN ('BUY','SELL','SPLIT')
        ) running
    ) h ON true
    LEFT JOIN LATERAL (
        SELECT l.id,l.corporate_action_id FROM ledger_entry l WHERE l.portfolio_id=book_id
            AND l.instrument_id=a.instrument_id AND l.booking_date=a.ex_date
            AND l.type='SPLIT' AND l.voided_at IS NULL ORDER BY l.sequence LIMIT 1
    ) booked ON true
    WHERE h.units>0 OR h.uncertain OR booked.id IS NOT NULL
    )
    SELECT id,instrument_id,ex_date,new_units,old_units,source,units,resulting_units,
           CASE WHEN status='AVAILABLE' AND bool_or(status IN ('AVAILABLE','REVIEW')) OVER (
                     PARTITION BY instrument_id ORDER BY ex_date ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING
                ) THEN 'WAITING' ELSE status END,booking
    FROM candidates
$$;

-- All application writes lock the portfolio. Preserve an applied split's
-- opening balance until it is explicitly voided and recalculated.
CREATE FUNCTION protect_split_booking() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='UPDATE' AND OLD.voided_at IS NOT NULL AND NEW.voided_at IS NOT NULL THEN RETURN NEW; END IF;
    IF NEW.type NOT IN ('BUY','SELL','SPLIT') THEN RETURN NEW; END IF;
    PERFORM 1 FROM portfolio WHERE id=NEW.portfolio_id FOR UPDATE;
    IF EXISTS (SELECT FROM ledger_entry l WHERE l.portfolio_id=NEW.portfolio_id
            AND l.instrument_id=NEW.instrument_id AND l.voided_at IS NULL
            AND l.corporate_action_id IS NOT NULL AND l.id<>NEW.id AND
            (l.booking_date>NEW.booking_date OR (l.booking_date=NEW.booking_date AND NEW.type='SPLIT'))) THEN
        RAISE EXCEPTION 'Existing split would be invalidated' USING ERRCODE='P6001';
    END IF;
    IF NEW.corporate_action_id IS NOT NULL AND NEW.voided_at IS NULL AND NOT EXISTS (
        SELECT FROM portfolio_splits(NEW.portfolio_id) s WHERE s.action_id=NEW.corporate_action_id
            AND s.state='AVAILABLE' AND s.after_units-s.before_units=NEW.quantity
    ) THEN
        RAISE EXCEPTION 'Invalid split entitlement' USING ERRCODE='P6001';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER check_split_booking BEFORE INSERT OR UPDATE OF voided_at,portfolio_id,instrument_id,type,quantity,
    booking_date,booked_at,corporate_action_id ON ledger_entry
    FOR EACH ROW EXECUTE FUNCTION protect_split_booking();

-- Corrections to the basis of an applied action must use the void-and-rebook path.
CREATE FUNCTION protect_split_history() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_TABLE_NAME='corporate_action' THEN
        IF EXISTS (SELECT FROM ledger_entry WHERE corporate_action_id=OLD.id) THEN
            RAISE EXCEPTION 'Cannot change a referenced split' USING ERRCODE='P6001';
        END IF;
    ELSIF OLD.corporate_action_id IS NOT NULL OR
          (OLD.voided_at IS NULL AND OLD.type IN ('BUY','SELL','SPLIT') AND EXISTS (
              SELECT FROM ledger_entry l WHERE l.portfolio_id=OLD.portfolio_id AND l.instrument_id=OLD.instrument_id
                AND l.corporate_action_id IS NOT NULL AND l.voided_at IS NULL AND l.booking_date>OLD.booking_date
          )) THEN
        RAISE EXCEPTION 'Cannot rewrite split history' USING ERRCODE='P6001';
    END IF;
    IF TG_OP='DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER protect_action BEFORE UPDATE ON corporate_action
    FOR EACH ROW EXECUTE FUNCTION protect_split_history();
CREATE TRIGGER protect_action_basis BEFORE DELETE OR UPDATE OF portfolio_id,instrument_id,type,quantity,
    booking_date,booked_at,corporate_action_id ON ledger_entry
    FOR EACH ROW EXECUTE FUNCTION protect_split_history();

-- Use rates available on the quote date only. Allow four calendar days for
-- weekends and holidays. GBP and GBX each have their own explicit unit.
CREATE VIEW eur_instrument_price AS
SELECT p.instrument_id,p.quote_date,p.source,p.feed_id,p.priority,
       CASE WHEN p.currency='EUR' THEN p.close_price ELSE p.close_price*f.eur_per_unit END AS close_price,
       p.currency AS original_currency,p.close_price AS original_price,
       f.eur_per_unit,f.rate_date,f.source AS fx_source
FROM instrument_price p
LEFT JOIN LATERAL (
    SELECT r.eur_per_unit,r.rate_date,d.source FROM fx_rate r
    JOIN currency c ON c.id=r.currency_id JOIN source_catalog d ON d.id=r.source_id
    WHERE p.currency<>'EUR' AND c.code=p.currency AND r.rate_date BETWEEN p.quote_date-4 AND p.quote_date
    ORDER BY r.rate_date DESC,(d.source='MANUAL') DESC,d.source LIMIT 1
) f ON true
WHERE p.currency='EUR' OR f.eur_per_unit IS NOT NULL;
