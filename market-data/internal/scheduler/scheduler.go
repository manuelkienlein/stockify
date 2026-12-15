package scheduler

import (
	"context"
	"log/slog"
	"time"

	"github.com/robfig/cron/v3"

	"stockify/market-data/internal/collector"
	"stockify/market-data/internal/jobs"
)

func New(ctx context.Context, a jobs.Service, selected jobs.Selection) (*cron.Cron, error) {
	zone, err := time.LoadLocation(a.Config.Scheduler.Timezone)
	if err != nil {
		return nil, err
	}
	scheduler := cron.New(cron.WithLocation(zone), cron.WithChain(cron.SkipIfStillRunning(cron.DefaultLogger)))
	for _, j := range a.Requests(selected, collector.Request{}, "cron") {
		spec := a.Config.Sync.Fundamentals.Cron
		switch j.Request.Dataset {
		case "fx":
			spec = a.Config.Sync.FX.Cron
		case "prices":
			spec = a.Config.Sync.Prices.Cron
		}
		if _, err := scheduler.AddFunc(spec, func() {
			if err := a.Execute(ctx, j); err != nil {
				slog.Error("scheduled sync", "scope", j.Request.Scope(), "error", err)
			}
		}); err != nil {
			return nil, err
		}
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
