package scheduler

import (
	"context"
	"testing"
	"testing/synctest"
	"time"

	"github.com/robfig/cron/v3"

	"stockify/market-data/internal/jobs"
	"stockify/market-data/internal/market"
)

func TestSchedules(t *testing.T) {
	var app jobs.Service
	app.Config.Scheduler.Timezone = "UTC"
	app.Config.Sync.Prices.Cron = "30 22 * * *"
	app.Config.Sync.FX.Cron = "15 16 * * 1-5"
	app.Config.Sync.Fundamentals.Providers = []string{"sec"}
	app.Config.Sync.Fundamentals.Cron = "0 5 * * 0"
	start := time.Date(2026, 1, 5, 0, 0, 0, 0, time.UTC)
	for _, tc := range []struct {
		selected jobs.Selection
		times    map[string]bool
	}{
		{jobs.Selection{}, map[string]bool{"Mon 03:17": true}},
		{jobs.Selection{FX: true, Prices: true, Fundamentals: true}, map[string]bool{"Mon 03:17": true, "Mon 22:30": true, "Mon 16:15": true, "Sun 05:00": true}},
	} {
		c, err := New(t.Context(), app, tc.selected)
		if err != nil {
			t.Fatal(err)
		}
		c.Start()
		defer c.Stop()
		for scope, want := range map[string]bool{"prices": tc.selected.Prices, "sec": tc.selected.Fundamentals, "fx": tc.selected.FX, "eodhd": false} {
			enabled, next := c.Schedule(scope)
			if enabled != want || (next != nil) != want || next != nil && next.Location() != time.UTC {
				t.Errorf("%s unexpected next run %v", scope, next)
			}
		}
		for _, entry := range c.Entries() {
			next := entry.Schedule.Next(start).Format("Mon 15:04")
			if !tc.times[next] {
				t.Errorf("unexpected job at %s", next)
			}
			delete(tc.times, next)
		}
		if len(tc.times) > 0 {
			t.Fatal("missing jobs", tc.times)
		}
	}
}

func TestMetadataSchedule(t *testing.T) {
	var app jobs.Service
	app.Config.Scheduler.Timezone = "Europe/Berlin"
	m := &app.Config.Sync.Metadata
	m.Providers = []string{"sec", "eodhd"}
	m.Cron = "0 3 1 * *"
	m.Mode = "overwrite"
	selected := jobs.Selection{Metadata: true}
	c, err := New(t.Context(), app, selected)
	if err != nil {
		t.Fatal(err)
	}
	start := time.Date(2026, 1, 7, 12, 0, 0, 0, time.UTC)
	for _, scope := range []string{"metadata_eodhd", "metadata_sec"} {
		id, ok := c.entries[scope]
		if !ok {
			t.Fatal(scope)
		}
		entry := c.Entry(id)
		next := entry.Schedule.Next(start.In(c.Location()))
		if !next.Equal(time.Date(2026, 2, 1, 2, 0, 0, 0, time.UTC)) {
			t.Fatal(next)
		}
	}
	if enabled, _ := c.Schedule("eodhd"); enabled {
		t.Fatal("unexpected fundamentals schedule")
	}
}

func TestLastMissedSlot(t *testing.T) {
	zone, err := time.LoadLocation("Europe/Berlin")
	if err != nil {
		t.Fatal(err)
	}
	daily, err := cron.ParseStandard("30 22 * * *")
	if err != nil {
		t.Fatal(err)
	}
	now := time.Date(2026, 1, 5, 22, 35, 0, 0, zone)
	slot := now.Add(-5 * time.Minute)
	for _, tc := range []struct {
		name  string
		after time.Time
		age   time.Duration
		want  time.Time
	}{
		{"downtime", now.Add(-10 * time.Minute), time.Hour, slot},
		{"coalesce", now.AddDate(0, 0, -6), 7 * 24 * time.Hour, slot},
		{"new schedule", now, time.Hour, time.Time{}},
		{"claimed", slot, time.Hour, time.Time{}},
		{"expired", now.Add(-time.Hour), 4 * time.Minute, time.Time{}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			if got := lastMissed(daily, tc.after.UTC(), now, tc.age); !got.Equal(tc.want) {
				t.Fatalf("got %s, want %s", got, tc.want)
			}
		})
	}
	// Local 02:30 does not occur during the spring transition.
	early, _ := cron.ParseStandard("30 2 * * *")
	after := time.Date(2026, 3, 29, 1, 0, 0, 0, zone)
	if got := lastMissed(early, after, after.Add(3*time.Hour), 24*time.Hour); !got.IsZero() {
		t.Fatal(got)
	}
}

func TestBusySlotRetry(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		j := market.Job{ScheduledFor: time.Now(), Request: market.SyncRequest{Dataset: "prices"}}
		calls := 0
		runSlot(t.Context(), func(_ context.Context, job market.Job) error {
			if job.ScheduledFor != j.ScheduledFor {
				t.Fatal("slot changed")
			}
			calls++
			if calls == 1 {
				return market.ErrBusy
			}
			return market.ErrDailyLimit
		}, j, j.ScheduledFor.Add(time.Minute), time.Hour)
		if calls != 2 || time.Since(j.ScheduledFor) != 5*time.Second {
			t.Fatal(calls)
		}
		calls = 0
		runSlot(t.Context(), func(context.Context, market.Job) error { calls++; return market.ErrBusy }, j, time.Now().Add(time.Second), time.Hour)
		if calls != 1 {
			t.Fatal("retried superseded slot", calls)
		}
	})
}
