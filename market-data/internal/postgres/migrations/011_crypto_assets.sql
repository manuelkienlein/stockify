-- +goose Up
-- Coins have their own identifier namespace. Keep all existing ISIN references.
ALTER TABLE instrument ALTER COLUMN isin DROP NOT NULL,
    ADD COLUMN asset_code text;
ALTER TABLE instrument ADD CONSTRAINT instrument_identity CHECK (
    (isin IS NOT NULL AND asset_code IS NULL) OR
    (isin IS NULL AND kind='CRYPTO' AND asset_code IS NOT NULL AND asset_code ~ '^[A-Z0-9][A-Z0-9.-]{0,15}$')
);
-- The existing BEFORE UPDATE trigger compares complete rows. Keep this key
-- in an expression index so that all row fields are available before writes.
CREATE FUNCTION instrument_key(isin text, asset_code text) RETURNS text
    LANGUAGE sql IMMUTABLE PARALLEL SAFE
    RETURN coalesce(isin,'crypto:' || asset_code);
CREATE UNIQUE INDEX instrument_key_idx ON instrument (instrument_key(isin,asset_code));
