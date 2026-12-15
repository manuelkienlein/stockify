package collector

import (
	"testing"
	"time"

	"stockify/market-data/internal/config"
	"stockify/market-data/internal/market"
)

func TestHistoryAndCatchUp(t *testing.T) {
	c := Collector{Schedule: config.Schedule{InitialDays: 365, Overlap: 14}}
	day, _ := market.Date("2026-12-31")
	last, _ := market.Date("2026-06-18")
	for _, sample := range []struct {
		last  *time.Time
		start time.Time
		want  string
	}{
		{nil, time.Time{}, "2026-01-01"},
		{&last, time.Time{}, "2026-06-04"},
		{&last, day, "2026-12-31"},
	} {
		from, to := c.bounds(market.Feed{Last: sample.last}, Request{From: sample.start, To: day})
		if !to.Equal(day) || from.Format(time.DateOnly) != sample.want {
			t.Fatal(from, to)
		}
	}
}

func TestFXHistoryForNewCurrency(t *testing.T) {
	c := FX{Schedule: config.FXSchedule{InitialDays: 365, Overlap: 14}}
	day, _ := market.Date("2026-12-31")
	last, _ := market.Date("2026-12-30")
	dates := map[string]time.Time{"USD": last}
	start, _ := c.bounds([]string{"USD", "GBP"}, dates, Request{To: day})
	if start.Format(time.DateOnly) != "2026-01-01" {
		t.Fatal(start)
	}
	dates["GBP"] = last
	start, _ = c.bounds([]string{"USD", "GBP"}, dates, Request{To: day})
	if start.Format(time.DateOnly) != "2026-12-16" {
		t.Fatal(start)
	}
}
