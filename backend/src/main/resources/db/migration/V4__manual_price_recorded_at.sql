ALTER TABLE market_price
    ADD COLUMN recorded_at timestamptz,
    ADD CONSTRAINT market_price_recorded_at_manual CHECK (recorded_at IS NULL OR source = 'MANUAL');
