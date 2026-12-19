package scheduler

import (
	"context"
	"log/slog"
	"time"

	"github.com/robfig/cron/v3"

	"stockify/market-data/internal/collector"
	"stockify/market-data/internal/jobs"
)

type Scheduler struct {
	*cron.Cron
	entries map[string]cron.EntryID
}

// Use the running scheduler's clock and time zone, including DST changes.
func (s *Scheduler) Schedule(scope string) (bool, *time.Time) {
	id, ok := s.entries[scope]
	if !ok {
		return false, nil
	}
	next := s.Entry(id).Next.UTC()
	if next.IsZero() {
		return true, nil
	}
	return true, &next
}

func New(ctx context.Context, a jobs.Service, selected jobs.Selection) (*Scheduler, error) {
	zone, err := time.LoadLocation(a.Config.Scheduler.Timezone)
	if err != nil {
		return nil, err
	}
	scheduler := &Scheduler{
		Cron:    cron.New(cron.WithLocation(zone), cron.WithChain(cron.SkipIfStillRunning(cron.DefaultLogger))),
		entries: make(map[string]cron.EntryID),
	}
	for _, j := range a.Requests(selected, collector.Request{}, "cron") {
		spec := a.Config.Sync.Fundamentals.Cron
		switch j.Request.Dataset {
		case "metadata":
			spec = a.Config.Sync.Metadata.Cron
		case "fx":
			spec = a.Config.Sync.FX.Cron
		case "prices":
			spec = a.Config.Sync.Prices.Cron
		}
		id, err := scheduler.AddFunc(spec, func() {
			if err := a.Execute(ctx, j); err != nil {
				slog.Error("scheduled sync", "scope", j.Request.Scope(), "error", err)
			}
		})
		if err != nil {
			return nil, err
		}
		scheduler.entries[j.Request.Scope()] = id
	}

	if _, err := scheduler.AddFunc("17 3 * * *", func() {
		if err := a.Store.Prune(ctx, a.Config.Retention.Runs, a.Config.Retention.Jobs); err != nil {
			slog.Error("prune sync history", "error", err)
		}
	}); err != nil {
		return nil, err
	}
	return scheduler, nil
}
