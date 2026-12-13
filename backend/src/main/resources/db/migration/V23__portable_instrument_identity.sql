-- A public UUID can follow an instrument between installations even without an ISIN.
ALTER TABLE instrument ADD COLUMN public_id uuid NOT NULL UNIQUE DEFAULT gen_random_uuid();

-- Two installations may have independently registered the same security.
-- Remember confirmed identities without rewriting local ledger references.
CREATE TABLE instrument_alias (
    public_id uuid PRIMARY KEY,
    instrument_id varchar(96) NOT NULL REFERENCES instrument(id) ON DELETE CASCADE
);
CREATE INDEX instrument_alias_owner ON instrument_alias(instrument_id);
