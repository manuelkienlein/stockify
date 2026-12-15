-- A full run skips the incremental filter but retains the last committed checkpoint on failure.
ALTER TABLE market_data_pull
    ADD COLUMN full_sync boolean NOT NULL DEFAULT false,
    ADD COLUMN stage text CHECK (stage IN ('DOWNLOADING', 'IMPORTING'));

UPDATE market_data_pull SET full_sync=true WHERE watermark IS NULL;
