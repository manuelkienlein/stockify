package postgres

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"log/slog"
	"time"

	"stockify/market-data/internal/market"
	"stockify/market-data/internal/observability"
)

// Distinct histories, shared provider locks. Catalog edits and a second job
// must not race a provider's active metadata or report download.
var scopeKeys = map[string]int64{
	"prices": writerLock + 1, "fx": writerLock + 2,
	"sec": writerLock + 3, "metadata_sec": writerLock + 3,
	"eodhd": writerLock + 4, "metadata_eodhd": writerLock + 4,
}

func (s *Store) WithScope(ctx context.Context, scope string, fn func() error) error {
	key, ok := scopeKeys[scope]
	if !ok {
		return market.ErrInvalid
	}
	return s.lock(ctx, key, fn)
}

// Only the owner of the corresponding session lock may declare a previous
// worker interrupted. Never replay a possibly billable request automatically.
func (s *Store) recoverScope(ctx context.Context, scope string) error {
	_, err := s.ExecContext(ctx, `WITH interrupted AS (
        UPDATE sync_run SET status='failed',finished_at=now()
        WHERE (dataset=$1 OR ($1='prices' AND dataset='splits')) AND status='running')
        UPDATE sync_job SET status=CASE WHEN cancel_requested THEN 'cancelled' ELSE 'failed' END,finished_at=now(),error_code=CASE WHEN NOT cancel_requested THEN 'interrupted' END
        WHERE scope=$1 AND status='running'`, scope)
	return err
}

func (s *Store) Recover(ctx context.Context) error {
	for scope := range scopeKeys {
		err := s.WithScope(ctx, scope, func() error { return s.recoverScope(ctx, scope) })
		if err != nil && !errors.Is(err, market.ErrBusy) {
			return err
		}
	}
	return nil
}

// Claim a scheduled slot and create its job atomically. A busy queue rolls
// back the claim. Any committed attempt counts, including interrupted jobs.
func (s *Store) createJob(ctx context.Context, j market.Job, status string) (market.Job, error) {
	j.Status = status
	r := j.Request
	query := s.QueryRowContext
	var tx *sql.Tx
	if !j.ScheduledFor.IsZero() {
		var err error
		tx, err = s.BeginTx(ctx, nil)
		if err != nil {
			return j, err
		}
		defer tx.Rollback()
		var claimed string
		err = tx.QueryRowContext(ctx, `UPDATE sync_schedule SET last_slot=$2
            WHERE scope=$1 AND last_slot<$2 RETURNING scope`, r.Scope(), j.ScheduledFor).Scan(&claimed)
		if errors.Is(err, sql.ErrNoRows) {
			return j, market.ErrAlreadyScheduled
		}
		if err != nil {
			return j, err
		}
		query = tx.QueryRowContext
	}
	data, err := json.Marshal(r)
	if err != nil {
		return j, err
	}
	err = query(ctx, `INSERT INTO sync_job(scope,request,origin,status,started_at)
        VALUES($1,$2,$3,$4,CASE WHEN $4='running' THEN clock_timestamp() END)
        ON CONFLICT DO NOTHING RETURNING id,created_at,started_at`, r.Scope(), string(data), j.Origin, status).Scan(&j.ID, &j.Created, &j.Started)
	if errors.Is(err, sql.ErrNoRows) {
		err = market.ErrBusy
	}
	if err == nil && tx != nil {
		err = tx.Commit()
	}
	return j, err
}

func (s *Store) Enqueue(ctx context.Context, r market.SyncRequest) (market.Job, error) {
	var job market.Job
	err := s.WithScope(ctx, r.Scope(), func() error {
		if err := s.recoverScope(ctx, r.Scope()); err != nil {
			return err
		}
		var err error
		job, err = s.createJob(ctx, market.Job{Request: r, Origin: "api"}, "queued")
		return err
	})
	return job, err
}

func limited(err error) bool {
	// A joined limit and a real failure must never be reported as a pure deferral.
	if group, ok := err.(interface{ Unwrap() []error }); ok {
		for _, e := range group.Unwrap() {
			if !limited(e) {
				return false
			}
		}
		return true
	}
	if next := errors.Unwrap(err); next != nil {
		return limited(next)
	}
	return err == market.ErrDailyLimit || err == market.ErrBlocked || err == market.ErrLimited
}

// Store only public error codes on jobs. Provider and database errors belong
// in the service logs and must not be copied to the read API.
func outcome(err error) (string, string) {
	switch {
	case err == nil:
		return "ok", ""
	case errors.Is(err, market.ErrCredentials):
		return "failed", "provider_auth"
	case limited(err):
		return "deferred", "provider_limit"
	case errors.Is(err, context.Canceled):
		return "failed", "interrupted"
	case errors.Is(err, context.DeadlineExceeded):
		return "failed", "timeout"
	case errors.Is(err, market.ErrInvalid):
		return "failed", "unavailable_source"
	default:
		return "failed", "sync_failed"
	}
}

// CLI and cron create jobs immediately. API jobs are durably queued before
// the response and claimed by ID so competing workers cannot execute twice.
func (s *Store) RunJob(ctx context.Context, j market.Job, run func(context.Context, *Store) error) error {
	scope := j.Request.Scope()
	return s.WithScope(ctx, scope, func() error {
		if err := s.recoverScope(ctx, scope); err != nil {
			return err
		}
		if j.ID != 0 {
			var id int64
			err := s.QueryRowContext(ctx, `UPDATE sync_job SET status='running',started_at=clock_timestamp()
                WHERE id=$1 AND scope=$2 AND status='queued' RETURNING id`, j.ID, scope).Scan(&id)
			if errors.Is(err, sql.ErrNoRows) {
				return market.ErrBusy
			}
			if err != nil {
				return err
			}
		} else {
			job, err := s.createJob(ctx, j, "running")
			if err != nil {
				return err
			}
			j = job
		}
		local := *s
		local.jobID = j.ID
		local.scheduled = j.Origin == "cron"
		local.historical = j.Request.To != ""
		start := time.Now()
		logger := slog.With("job", j.ID, "scope", scope, "origin", j.Origin)
		if !j.ScheduledFor.IsZero() {
			logger = logger.With("scheduled_for", j.ScheduledFor.UTC())
		}
		logger.Info("sync job started")
		cause := local.runCancellable(observability.WithLogger(ctx, logger), run)
		status, code := outcome(cause)
		finish, cancel := context.WithTimeout(context.WithoutCancel(ctx), 5*time.Second)
		defer cancel()
		err := s.QueryRowContext(finish, `UPDATE sync_job SET status=CASE
             WHEN cancel_requested THEN 'cancelled'
             WHEN $2 IN ('failed','deferred') AND $3<>'interrupted'
               AND EXISTS(SELECT FROM sync_run WHERE job_id=$1 AND (status='ok' OR rows_written>0))
             THEN 'partial' ELSE $2 END,
             error_code=CASE WHEN cancel_requested THEN NULL ELSE nullif($3,'') END,
             finished_at=clock_timestamp()
            WHERE id=$1 AND status='running' RETURNING status,coalesce(error_code,'')`, j.ID, status, code).Scan(&status, &code)
		if status == "cancelled" {
			cause = market.ErrCancelled
		}
		if err != nil {
			logger.Error("sync job finalization failed", "error", err)
		} else {
			logger.Info("sync job finished", "status", status, "errorCode", code, "duration_ms", time.Since(start).Milliseconds())
		}
		return errors.Join(cause, err)
	})
}

func (s *Store) Jobs(ctx context.Context, id int64, status string, limit, offset int) ([]market.Job, error) {
	rows, err := s.QueryContext(ctx, `SELECT j.id,j.request,j.origin,j.status,j.created_at,j.started_at,j.finished_at,
        coalesce(j.error_code,''),stats.runs+j.pruned_runs,stats.failed+j.pruned_failed_runs,
        stats.written+j.pruned_rows_written,j.planned,stats.completed+j.pruned_runs,j.cancel_requested
        FROM (SELECT * FROM sync_job WHERE ($1::bigint=0 OR id=$1) AND ($2='' OR status=$2)
              ORDER BY id DESC LIMIT $3 OFFSET $4) j
        CROSS JOIN LATERAL (SELECT count(*) runs,count(finished_at) completed,count(*) FILTER(WHERE status='failed') failed,
              coalesce(sum(rows_written),0) written FROM sync_run WHERE job_id=j.id) stats
        ORDER BY j.id DESC`, id, status, limit, offset)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	jobs := []market.Job{}
	for rows.Next() {
		var j market.Job
		var data []byte
		if err := rows.Scan(&j.ID, &data, &j.Origin, &j.Status, &j.Created, &j.Started, &j.Finished, &j.Error, &j.Runs, &j.Failed, &j.Rows, &j.Planned, &j.Completed, &j.CancelRequested); err != nil {
			return nil, err
		}
		if err := json.Unmarshal(data, &j.Request); err != nil {
			return nil, err
		}
		jobs = append(jobs, j)
	}
	return jobs, rows.Err()
}

func (s *Store) Runs(ctx context.Context, id int64, limit, offset int) ([]market.Run, error) {
	rows, err := s.QueryContext(ctx, `SELECT r.id,coalesce(i.isin,''),coalesce(f.provider_symbol,''),r.status,r.started_at,r.finished_at,r.rows_written
        FROM sync_run r LEFT JOIN price_feed f ON f.id=r.feed_id LEFT JOIN listing l ON l.id=f.listing_id
        LEFT JOIN instrument i ON i.id=coalesce(r.instrument_id,l.instrument_id)
        WHERE r.job_id=$1 ORDER BY r.id DESC LIMIT $2 OFFSET $3`, id, limit, offset)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	runs := []market.Run{}
	for rows.Next() {
		var r market.Run
		if err := rows.Scan(&r.ID, &r.ISIN, &r.Symbol, &r.Status, &r.Started, &r.Finished, &r.Rows); err != nil {
			return nil, err
		}
		runs = append(runs, r)
	}
	return runs, rows.Err()
}
