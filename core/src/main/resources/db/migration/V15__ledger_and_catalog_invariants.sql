-- Refuse ambiguous history. Never remove previously booked cash or positions during an upgrade.
DO $$
BEGIN
    IF EXISTS (SELECT FROM ledger_entry e JOIN import_batch b ON e.import_batch_id=b.id WHERE e.source<>b.source) THEN
        RAISE EXCEPTION 'Ledger and upload disagree on source. Reconcile V14 check 07 before retrying.';
    END IF;
    IF EXISTS (SELECT FROM ledger_entry WHERE voided_at IS NULL AND source<>'MANUAL'
        AND (external_reference LIKE 'tr:%' OR external_reference LIKE 'stockify:%')
        GROUP BY portfolio_id,external_reference HAVING count(*)>1) THEN
        RAISE EXCEPTION 'Duplicate active broker references. Review V14 check 08 before retrying.';
    END IF;
END $$;

ALTER TABLE import_batch ADD UNIQUE(portfolio_id,id,source);
ALTER TABLE ledger_entry DROP CONSTRAINT ledger_entry_import_batch_fk,
    ADD FOREIGN KEY (portfolio_id,import_batch_id,source) REFERENCES import_batch(portfolio_id,id,source),
    ADD COLUMN voided_by uuid REFERENCES "user"(id),
    ADD COLUMN void_reason varchar(500),
    ADD CHECK (voided_at IS NOT NULL OR (voided_by IS NULL AND void_reason IS NULL));
ALTER TABLE import_batch DROP CONSTRAINT import_batch_portfolio_id_id_key;
CREATE UNIQUE INDEX ledger_active_portable_reference ON ledger_entry(portfolio_id,external_reference)
    WHERE voided_at IS NULL AND source<>'MANUAL'
      AND (external_reference LIKE 'tr:%' OR external_reference LIKE 'stockify:%');
CREATE INDEX ledger_import_idx ON ledger_entry(import_batch_id) WHERE import_batch_id IS NOT NULL;
-- Historical unclaimed installations can still be recovered by assigning an owner.
ALTER TABLE portfolio ADD CONSTRAINT portfolio_owner_required CHECK (owner_id IS NOT NULL) NOT VALID;

-- Keep the existing reclassification trigger (including empty fund cleanup).
-- Lock the referenced kind for concurrent fund/valuation writes.
CREATE OR REPLACE FUNCTION enforce_instrument_kind() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM 1 FROM instrument WHERE id=NEW.instrument_id AND kind=ANY(TG_ARGV) FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Instrument type incompatible with %', TG_TABLE_NAME USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;

-- Keep free-form historical references usable. New currencies must be approved
-- in the reference table before they can be used in a market or report import.
CREATE OR REPLACE FUNCTION resolve_currency(value varchar) RETURNS bigint LANGUAGE plpgsql STABLE STRICT AS $$
DECLARE result bigint;
BEGIN
    SELECT id INTO result FROM currency WHERE code=value;
    IF result IS NULL THEN
        RAISE EXCEPTION 'Unknown currency %',value USING ERRCODE='23514';
    END IF;
    RETURN result;
END $$;
CREATE OR REPLACE FUNCTION resolve_country(value varchar) RETURNS bigint LANGUAGE plpgsql STABLE STRICT AS $$
DECLARE result bigint;
BEGIN
    IF lower(value) IN ('united states','united states of america','vereinigte staaten','vereinigte staaten von amerika','usa') THEN
        value := 'US';
    END IF;
    SELECT id INTO result FROM country WHERE code=upper(value);
    IF result IS NULL THEN SELECT id INTO result FROM country WHERE name=value; END IF;
    IF result IS NULL THEN
        RAISE EXCEPTION 'Unknown country %',value USING ERRCODE='23514';
    END IF;
    RETURN result;
END $$;

CREATE VIEW catalog_review AS
    SELECT 'country' AS category,id,name FROM country WHERE code IS NULL
    UNION ALL SELECT 'industry',id,name FROM industry WHERE sector_id IS NULL
    UNION ALL SELECT 'sector',id,name FROM sector WHERE left(code,7)='CUSTOM_';
INSERT INTO currency(code,name,symbol) VALUES('GBX','Britischer Penny','p') ON CONFLICT(code) DO NOTHING;
