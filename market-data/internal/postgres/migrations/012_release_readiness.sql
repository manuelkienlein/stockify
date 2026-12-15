-- +goose Up
-- Existing feeds keep their activation and start on the daily cadence.
ALTER TABLE price_feed
    ADD COLUMN sync_interval text NOT NULL DEFAULT 'DAILY'
        CHECK (sync_interval IN ('DAILY','WEEKLY','MONTHLY','MANUAL')),
    ADD COLUMN last_attempt_at timestamptz,
    ADD COLUMN last_success_at timestamptz,
    ADD COLUMN next_sync_at timestamptz,
    ADD COLUMN consecutive_failures integer NOT NULL DEFAULT 0;

-- Operational writes must not mark the entire catalog as changed every day.
DROP TRIGGER feed_status ON price_feed;
CREATE TRIGGER feed_status AFTER UPDATE OF enabled,provider_symbol ON price_feed FOR EACH ROW
    WHEN ((OLD.enabled,OLD.provider_symbol) IS DISTINCT FROM (NEW.enabled,NEW.provider_symbol))
    EXECUTE FUNCTION stamp_listing_change();
UPDATE price_feed f SET last_attempt_at=a.attempt,last_success_at=a.success
FROM (SELECT feed_id,max(started_at) FILTER(WHERE status<>'deferred') attempt,
             max(finished_at) FILTER(WHERE status='ok') success
      FROM sync_run WHERE dataset='prices' GROUP BY feed_id) a WHERE a.feed_id=f.id;
CREATE INDEX price_feed_due ON price_feed(next_sync_at,last_attempt_at,id)
    WHERE provider='EODHD' AND enabled AND sync_interval<>'MANUAL';

ALTER TABLE sync_job DROP CONSTRAINT sync_job_status_check;
ALTER TABLE sync_job
    ADD CONSTRAINT sync_job_status_check CHECK (status IN ('queued','running','ok','failed','partial','cancelled','deferred')),
    ADD COLUMN cancel_requested boolean NOT NULL DEFAULT false,
    ADD COLUMN planned integer NOT NULL DEFAULT 0,
    ADD COLUMN archived_runs integer NOT NULL DEFAULT 0,
    ADD COLUMN archived_failed integer NOT NULL DEFAULT 0,
    ADD COLUMN archived_rows bigint NOT NULL DEFAULT 0,
    ADD COLUMN archive_failed boolean NOT NULL DEFAULT false;
CREATE INDEX sync_job_finished ON sync_job(finished_at) WHERE finished_at IS NOT NULL;
CREATE INDEX sync_run_finished ON sync_run(finished_at) WHERE finished_at IS NOT NULL;

ALTER TABLE provider_usage ADD COLUMN remote_daily integer,
    ADD COLUMN remote_checked_at timestamptz,
    ADD COLUMN price_units integer NOT NULL DEFAULT 0,
    ADD COLUMN fundamental_units integer NOT NULL DEFAULT 0;
