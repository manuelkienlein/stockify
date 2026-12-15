-- +goose Up
-- A successful empty history is a check too. Keep this operational state
-- separate from the instrument so it does not invalidate catalog exports.
CREATE TABLE split_check (
    instrument_id bigint PRIMARY KEY REFERENCES instrument ON DELETE CASCADE,
    checked_on date NOT NULL
);

-- A monthly listing can have a weekly split check without a price request.
ALTER TABLE sync_run DROP CONSTRAINT sync_run_dataset;
ALTER TABLE sync_run ADD CONSTRAINT sync_run_dataset CHECK (
    (dataset IN ('prices', 'splits') AND feed_id IS NOT NULL AND instrument_id IS NULL) OR
    (dataset IN ('sec', 'eodhd') AND instrument_id IS NOT NULL) OR
    (dataset = 'fx' AND feed_id IS NULL AND instrument_id IS NULL)
);

CREATE INDEX sync_run_success_by_dataset ON sync_run (dataset, finished_at DESC) WHERE status = 'ok';
CREATE INDEX sync_run_failed_by_dataset ON sync_run (dataset) WHERE status = 'failed';
