-- An automatic ECB import has a source revision, but no human operator.
ALTER TABLE fx_rate ALTER COLUMN recorded_by DROP NOT NULL;
ALTER TABLE fx_rate ADD CONSTRAINT fx_rate_origin
    CHECK (recorded_by IS NOT NULL OR source_updated_at IS NOT NULL);

-- A different service starts with a full snapshot. Keys never enter this table.
CREATE TABLE market_data_pull (
    endpoint text PRIMARY KEY,
    state text NOT NULL CHECK (state IN ('QUEUED','RUNNING','SUCCEEDED','FAILED')),
    requested_at timestamptz NOT NULL DEFAULT now(),
    started_at timestamptz,
    finished_at timestamptz,
    watermark timestamptz,
    lease uuid,
    lease_until timestamptz,
    changed bigint NOT NULL DEFAULT 0 CHECK (changed >= 0),
    error text,
    CHECK ((state='RUNNING')=(lease IS NOT NULL)),
    CHECK ((lease IS NULL)=(lease_until IS NULL)),
    CHECK ((state='FAILED')=(error IS NOT NULL)),
    CHECK ((state IN ('SUCCEEDED','FAILED'))=(finished_at IS NOT NULL))
);
