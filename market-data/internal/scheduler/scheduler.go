package scheduler

import (
	"context"
	"errors"
	"log/slog"
	"sync"
	"time"

	"github.com/robfig/cron/v3"

	"stockify/market-data/internal/collector"
	"stockify/market-data/internal/jobs"
	"stockify/market-data/internal/market"
	"stockify/market-data/internal/observability"
)

type Scheduler struct {
	*cron.Cron
	entries map[string]cron.EntryID
	missed  []func()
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
		Cron:    cron.New(cron.WithLocation(zone)),
		entries: make(map[string]cron.EntryID),
	}
	definitions := map[string]string{}
	scheduled := a.Requests(selected, collector.Request{}, "cron")
	for _, j := range scheduled {
		spec := a.Config.Sync.Fundamentals.Cron
		switch j.Request.Dataset {
		case "metadata":
			spec = a.Config.Sync.Metadata.Cron
		case "fx":
			spec = a.Config.Sync.FX.Cron
		case "prices":
			spec = a.Config.Sync.Prices.Cron
		}
		scope := j.Request.Scope()
		observability.InitSchedule(scope)
		definitions[scope] = zone.String() + " " + spec + " " + j.Request.Mode
		id, err := scheduler.AddFunc(spec, func() {
			entry := scheduler.Entry(scheduler.entries[scope])
			jcopy := j
			jcopy.ScheduledFor = entry.Prev.UTC()
			runSlot(ctx, a.Execute, jcopy, entry.Next, a.Config.Scheduler.CatchUpMaxAge)
		})
		if err != nil {
			return nil, err
		}
		scheduler.entries[scope] = id
	}
	if a.Store != nil {
		init, cancel := context.WithTimeout(ctx, 5*time.Second)
		defer cancel()
		slots, err := a.Store.ConfigureSchedules(init, definitions)
		if err != nil {
			return nil, err
		}
		if a.Config.Scheduler.CatchUpOnStartup {
			now := time.Now().In(zone)
			for _, j := range scheduled {
				scope := j.Request.Scope()
				schedule := scheduler.Entry(scheduler.entries[scope]).Schedule
				slot := lastMissed(schedule, slots[scope], now, a.Config.Scheduler.CatchUpMaxAge)
				if slot.IsZero() {
					continue
				}
				j.ScheduledFor = slot.UTC()
				scheduler.missed = append(scheduler.missed, func() {
					observability.ScheduleEvent(scope, "catch_up")
					slog.Info("catching up scheduled sync", "scope", scope, "scheduled_for", j.ScheduledFor)
					runSlot(ctx, a.Execute, j, schedule.Next(now), a.Config.Scheduler.CatchUpMaxAge)
				})
			}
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

// CatchUp runs alongside the regular scheduler and shares worker shutdown.
func (s *Scheduler) CatchUp() {
	var wg sync.WaitGroup
	for _, run := range s.missed {
		wg.Go(run)
	}
	wg.Wait()
}

// Only coalesce occurrences in the configured time zone and lookback.
// Five-field schedules and the seven-day limit bound the number of steps.
func lastMissed(schedule cron.Schedule, after, now time.Time, age time.Duration) time.Time {
	from := now.Add(-age).Add(-time.Nanosecond)
	if after.After(from) {
		from = after.In(now.Location())
	}
	var last time.Time
	for t := schedule.Next(from); !t.IsZero() && !t.After(now); t = schedule.Next(t) {
		last = t
	}
	return last
}

// Wait only when the job could not be claimed. The next tick supersedes
// a waiting slot. Provider failures or quota exhaustion are never retried here.
func runSlot(ctx context.Context, execute func(context.Context, market.Job) error, j market.Job, next time.Time, age time.Duration) {
	until := j.ScheduledFor.Add(age)
	if !next.IsZero() && next.Before(until) {
		until = next
	}
	log := slog.With("scope", j.Request.Scope(), "scheduled_for", j.ScheduledFor)
	waiting := false
	for ctx.Err() == nil {
		if !time.Now().Before(until) {
			observability.ScheduleEvent(j.Request.Scope(), "expired")
			log.Warn("scheduled sync expired")
			return
		}
		err := execute(ctx, j)
		switch {
		case err == nil, errors.Is(err, market.ErrAlreadyScheduled), ctx.Err() != nil:
			return
		case !errors.Is(err, market.ErrBusy):
			log.Error("scheduled sync failed", "error", err)
			return
		}
		if !waiting {
			observability.ScheduleEvent(j.Request.Scope(), "busy")
			log.Info("scheduled sync waiting for busy scope")
			waiting = true
		}
		select {
		case <-ctx.Done():
			return
		case <-time.After(min(5*time.Second, time.Until(until))):
		}
	}
}
