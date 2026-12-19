-- +goose Up
-- One watermark per active cron definition, independent of job retention.
CREATE TABLE sync_schedule (
    scope text PRIMARY KEY,
    definition text NOT NULL,
    last_slot timestamptz NOT NULL
);
