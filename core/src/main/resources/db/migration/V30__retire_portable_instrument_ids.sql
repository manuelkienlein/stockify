-- The CSV catalog uses ISIN and symbol. Retain any real cross-installation
-- links for review instead of discarding user data during an upgrade.
LOCK TABLE instrument, instrument_alias IN ACCESS EXCLUSIVE MODE;
DO $$
BEGIN
    IF EXISTS (SELECT FROM instrument_alias) THEN
        RAISE WARNING 'Keeping instrument_alias and instrument.public_id because imported mappings exist.';
    ELSE
        DROP TABLE instrument_alias;
        ALTER TABLE instrument DROP COLUMN public_id;
    END IF;
END $$;
