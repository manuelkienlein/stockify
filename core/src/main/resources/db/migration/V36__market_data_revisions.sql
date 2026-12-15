-- Only rows imported with a source revision participate in corrections.
-- Local edits and historical CSV imports have no comparable revision.
ALTER TABLE market_price ADD COLUMN source_updated_at timestamptz;
ALTER TABLE fx_rate ADD COLUMN source_updated_at timestamptz;
