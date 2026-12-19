-- Keep the resolved route across restarts. Old runs did not record their source.
ALTER TABLE market_sync_run ADD COLUMN sync_source text CHECK (sync_source IN ('MARKET_DATA','DIRECT'));
ALTER TABLE market_sync_item ADD COLUMN latest_price_date date;
ALTER TABLE instrument_sync_status ADD COLUMN latest_price_date date;

-- Connected schedules use market_data_pull. Only direct schedules entered this queue.
UPDATE market_sync_run SET sync_source = 'DIRECT' WHERE scheduled;
