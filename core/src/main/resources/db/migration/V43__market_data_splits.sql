-- Service imports have no human operator. A catalog event never creates a ledger entry.
ALTER TABLE corporate_action ALTER COLUMN recorded_by DROP NOT NULL;
COMMENT ON COLUMN corporate_action.recorded_by IS 'NULL for automatic provider and Market Data imports';

-- Multiply integer numerators and denominators before division. Rounding each
-- split separately would distort reverse splits and successive fractional ratios.
CREATE AGGREGATE split_product(numeric) (SFUNC=numeric_mul, STYPE=numeric, INITCOND='1');

ALTER TABLE instrument_sync_status ADD COLUMN splits_upserted integer NOT NULL DEFAULT 0 CHECK (splits_upserted >= 0);
