CREATE TABLE market_sync_run (
    id uuid PRIMARY KEY,
    mode text NOT NULL CHECK (mode IN ('PRICES', 'EODHD_REPORTS', 'SEC_REPORTS')),
    scheduled boolean NOT NULL,
    state text NOT NULL DEFAULT 'RUNNING' CHECK (state IN ('RUNNING', 'FINISHED', 'STOPPED')),
    started_at timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz,
    stop_reason text,
    waiting_until timestamptz,
    lease_id uuid,
    lease_until timestamptz,
    CHECK ((state = 'RUNNING') = (finished_at IS NULL)),
    CHECK ((state = 'STOPPED') = (stop_reason IS NOT NULL)),
    CHECK ((lease_id IS NULL) = (lease_until IS NULL)),
    CHECK (state = 'RUNNING' OR (lease_id IS NULL AND waiting_until IS NULL))
);
CREATE UNIQUE INDEX one_active_market_sync ON market_sync_run(state) WHERE state = 'RUNNING';
CREATE INDEX market_sync_recent ON market_sync_run(started_at DESC, id);

-- The original catalogue key is historical evidence. Deleting a catalogue entry must
-- neither erase the result nor cause a pending item to target a different listing.
CREATE TABLE market_sync_item (
    run_id uuid NOT NULL REFERENCES market_sync_run ON DELETE CASCADE,
    position integer NOT NULL CHECK (position >= 0),
    instrument_id varchar(96) NOT NULL,
    mapping_hash char(64) NOT NULL,
    state text CHECK (state IN ('SAVED', 'NO_DATA', 'FAILED')),
    saved integer NOT NULL DEFAULT 0 CHECK (saved >= 0),
    message text,
    prices_checkpoint integer CHECK (prices_checkpoint >= 0),
    interruptions integer NOT NULL DEFAULT 0 CHECK (interruptions >= 0),
    PRIMARY KEY (run_id, position),
    UNIQUE (run_id, instrument_id),
    CHECK (saved = 0 OR (state IS NOT NULL AND state <> 'NO_DATA'))
);
CREATE INDEX market_sync_failures ON market_sync_item(run_id) WHERE state = 'FAILED';
CREATE INDEX market_sync_pending ON market_sync_item(run_id, position) WHERE state IS NULL;

-- The synchronous instrument endpoint exposes just its last execution.
CREATE TABLE instrument_sync_status (
    instrument_id varchar(96) PRIMARY KEY REFERENCES instrument(id) ON DELETE CASCADE,
    execution_id uuid NOT NULL,
    state text NOT NULL CHECK (state IN ('RUNNING', 'SUCCESS', 'PARTIAL', 'FAILED', 'NO_DATA')),
    from_date date NOT NULL,
    to_date date NOT NULL CHECK (to_date >= from_date),
    started_at timestamptz NOT NULL,
    finished_at timestamptz,
    prices_upserted integer NOT NULL DEFAULT 0 CHECK (prices_upserted >= 0),
    fundamentals_upserted integer NOT NULL DEFAULT 0 CHECK (fundamentals_upserted >= 0),
    failure_stage text,
    failure_code text,
    failure_message text,
    CHECK ((state = 'RUNNING') = (finished_at IS NULL))
);
