package postgres

import (
	"context"
	"database/sql"
	"errors"
	"log/slog"
	"time"

	"stockify/market-data/internal/market"
)

func (s *Store) Plan(ctx context.Context, n int) error {
	if s.jobID == 0 {
		return nil
	}
	_, err := s.ExecContext(ctx, "UPDATE sync_job SET planned=$2 WHERE id=$1", s.jobID, n)
	return err
}

// Cancellation works across CLI, cron and API processes. The row update races
// safely with the queued -> running claim and with finalization.
func (s *Store) CancelJob(ctx context.Context, id int64) error {
	var found int64
	err := s.QueryRowContext(ctx, `UPDATE sync_job SET cancel_requested=true,
 status=CASE WHEN status='queued' THEN 'cancelled' ELSE status END,
 finished_at=CASE WHEN status='queued' THEN now() ELSE finished_at END
 WHERE id=$1 AND status IN ('queued','running') RETURNING id`, id).Scan(&found)
	if errors.Is(err, sql.ErrNoRows) {
		err = s.QueryRowContext(ctx, "SELECT id FROM sync_job WHERE id=$1", id).Scan(&found)
		if errors.Is(err, sql.ErrNoRows) {
			return market.ErrNotFound
		}
		if err == nil {
			return market.ErrConflict
		}
	}
	return err
}

func (s *Store) runCancellable(parent context.Context, run func(context.Context, *Store) error) error {
	ctx, cancel := context.WithCancel(parent)
	done := make(chan struct{})
	defer func() { cancel(); <-done }()
	go func() {
		defer close(done)
		ticks := time.NewTicker(time.Second)
		defer ticks.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticks.C:
				var stop bool
				if err := s.QueryRowContext(ctx, "SELECT cancel_requested FROM sync_job WHERE id=$1", s.jobID).Scan(&stop); err != nil {
					if ctx.Err() == nil {
						slog.Warn("job cancellation check failed", "job", s.jobID)
					}
					continue
				}
				if stop {
					cancel()
					return
				}
			}
		}
	}()
	return run(ctx, s)
}

// Prune only finished jobs. Roll up observations in the same statement that
// removes them, keeping progress and totals intact until the job itself expires.
func (s *Store) Prune(ctx context.Context, runDays, jobDays int) error {
	for {
		var n int
		err := s.QueryRowContext(ctx, `WITH batch AS (
     SELECT r.id FROM sync_run r LEFT JOIN sync_job j ON j.id=r.job_id
     WHERE r.finished_at IS NOT NULL AND coalesce(j.finished_at,r.finished_at)<now()-make_interval(days=>$1)
       AND (r.job_id IS NULL OR j.finished_at IS NOT NULL)
     ORDER BY r.finished_at LIMIT 5000 FOR UPDATE OF r SKIP LOCKED
   ), deleted AS (
     DELETE FROM sync_run r USING batch b WHERE r.id=b.id RETURNING job_id,status,rows_written
   ), totals AS (
     SELECT job_id,count(*) runs,count(*) FILTER(WHERE status='failed') failed,sum(rows_written) written
     FROM deleted GROUP BY job_id
   ), rolled AS (
     UPDATE sync_job j SET pruned_runs=j.pruned_runs+t.runs,
       pruned_failed_runs=j.pruned_failed_runs+t.failed, pruned_rows_written=j.pruned_rows_written+t.written
     FROM totals t WHERE j.id=t.job_id
   ) SELECT count(*) FROM deleted`, runDays).Scan(&n)
		if err != nil {
			return err
		}
		if n < 5000 {
			break
		}
	}
	_, err := s.ExecContext(ctx, `DELETE FROM sync_job j WHERE finished_at<now()-make_interval(days=>$1)
   AND NOT EXISTS(SELECT FROM sync_run r WHERE r.job_id=j.id)`, jobDays)
	return err
}
