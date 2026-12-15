package jobs

import (
	"context"
	"errors"
	"log/slog"
	"sync"
	"time"

	"stockify/market-data/internal/market"
)

// There is at most one queued or running job per scope in PostgreSQL.
// The in-process guard only bounds goroutines while a worker claims its job.
func (a Service) Work(ctx context.Context) {
	ticks := time.NewTicker(time.Second)
	defer ticks.Stop()
	var workers sync.WaitGroup
	defer workers.Wait()
	var active sync.Map
	for {
		pending, err := a.Store.Jobs(ctx, 0, "queued", 4, 0)
		if err != nil && ctx.Err() == nil {
			slog.Error("read job queue", "error", err)
		}
		for _, job := range pending {
			scope := job.Request.Scope()
			if _, busy := active.LoadOrStore(scope, true); busy {
				continue
			}
			workers.Go(func() {
				defer active.Delete(scope)
				if err := a.Execute(ctx, job); err != nil && !errors.Is(err, market.ErrBusy) {
					slog.Error("API sync", "job", job.ID, "error", err)
				}
			})
		}
		select {
		case <-ctx.Done():
			return
		case <-ticks.C:
		}
	}
}
