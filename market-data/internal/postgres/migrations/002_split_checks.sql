-- +goose Up
-- A successful empty history is a check too. Keep this operational state
-- separate from the instrument so it does not invalidate catalog exports.
CREATE TABLE IF NOT EXISTS split_check (
    instrument_id bigint PRIMARY KEY REFERENCES instrument ON DELETE CASCADE,
    checked_on date NOT NULL
);

-- Recreating the catalog can leave split_check without its foreign key or
-- a version 2 entry. Reuse its primary key for ON CONFLICT and restore the
-- reference to the current instrument table in the same transaction.
-- +goose StatementBegin
DO $$
DECLARE
    key_column smallint;
BEGIN
    SELECT id.attnum INTO key_column
    FROM pg_attribute id
    JOIN pg_attribute checked ON checked.attrelid=id.attrelid
    JOIN pg_constraint pk ON pk.conrelid=id.attrelid AND pk.contype='p'
    WHERE id.attrelid='split_check'::regclass
      AND id.attname='instrument_id' AND id.atttypid='bigint'::regtype
      AND checked.attname='checked_on' AND checked.atttypid='date'::regtype AND checked.attnotnull
      AND pk.conkey=ARRAY[id.attnum];

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Incompatible split_check table. Expected instrument_id bigint PRIMARY KEY and checked_on date NOT NULL.';
    END IF;

    IF NOT EXISTS (
        SELECT FROM pg_constraint
        WHERE conrelid='split_check'::regclass AND contype='f' AND conkey=ARRAY[key_column]
          AND confrelid='instrument'::regclass AND confdeltype='c'
    ) THEN
        ALTER TABLE split_check ADD FOREIGN KEY (instrument_id) REFERENCES instrument(id) ON DELETE CASCADE;
    END IF;
END $$;
-- +goose StatementEnd

-- A monthly listing can have a weekly split check without a price request.
ALTER TABLE sync_run DROP CONSTRAINT IF EXISTS sync_run_dataset;
ALTER TABLE sync_run ADD CONSTRAINT sync_run_dataset CHECK (
    (dataset IN ('prices', 'splits') AND feed_id IS NOT NULL AND instrument_id IS NULL) OR
    (dataset IN ('sec', 'eodhd') AND instrument_id IS NOT NULL) OR
    (dataset = 'fx' AND feed_id IS NULL AND instrument_id IS NULL)
);

CREATE INDEX IF NOT EXISTS sync_run_success_by_dataset ON sync_run (dataset, finished_at DESC) WHERE status = 'ok';
CREATE INDEX IF NOT EXISTS sync_run_failed_by_dataset ON sync_run (dataset) WHERE status = 'failed';
