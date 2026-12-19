package scheduler

import (
	"testing"
	"time"

	"stockify/market-data/internal/jobs"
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
