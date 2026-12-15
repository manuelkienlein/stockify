-- +goose Up
CREATE TABLE sync_job (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    scope text NOT NULL CHECK (scope IN ('prices','fx','sec','eodhd')),
    origin text NOT NULL CHECK (origin IN ('api','cli','cron')),
    request jsonb NOT NULL,
    status text NOT NULL CHECK (status IN ('queued','running','ok','failed','deferred')),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    started_at timestamptz,
    finished_at timestamptz,
    error_code text
);
CREATE UNIQUE INDEX sync_job_active ON sync_job(scope) WHERE status IN ('queued','running');
CREATE INDEX sync_job_history ON sync_job(scope,id DESC);
ALTER TABLE sync_run ADD COLUMN job_id bigint REFERENCES sync_job;
CREATE INDEX sync_run_job ON sync_run(job_id,id);
CREATE INDEX sync_job_queue ON sync_job(id) WHERE status='queued';
CREATE INDEX daily_price_date ON daily_price(trading_date);
CREATE INDEX exchange_rate_date ON exchange_rate(rate_date);
