package collector

import (
	"context"
	"errors"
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

type testPriceStore struct {
	PriceStore
	feeds                     []market.Feed
	planned, completed, calls int
	providerErr               error
}

func (s *testPriceStore) Feeds(context.Context, string) ([]market.Feed, error) {
	return s.feeds, nil
}

func (s *testPriceStore) Plan(_ context.Context, n int) error { s.planned = n; return nil }

func (*testPriceStore) Start(_ context.Context, id int64) (int64, error) { return id, nil }

func (*testPriceStore) Save(_ context.Context, _ int64, rows []market.Price) (int, error) {
	return len(rows), nil
}

func (s *testPriceStore) FinishPrice(context.Context, int64, int, error, bool) error {
	s.completed++
	return nil
}

func (s *testPriceStore) Prices(context.Context, string, time.Time, time.Time) ([]market.Price, error) {
	s.calls++
	return nil, s.providerErr
}

func TestPriceRunProgress(t *testing.T) {
	day, _ := market.Date("2026-01-03")
	later := day.AddDate(0, 0, 1)
	for _, tc := range []struct {
		name             string
		cause            error
		calls, completed int
	}{
		{"rejected credentials", market.ErrCredentials, 1, 1},
		{"exhausted quota", market.ErrDailyLimit, 1, 1},
		{"symbol failure", errors.New("symbol unavailable"), 2, 3},
		{"includes empty window", nil, 2, 3},
	} {
		t.Run(tc.name, func(t *testing.T) {
			s := &testPriceStore{providerErr: tc.cause, feeds: []market.Feed{{ID: 1}, {ID: 2}, {ID: 3, Last: &later}}}
			c := Collector{Store: s, Provider: s, Schedule: config.Schedule{InitialDays: 1, Concurrency: 1}}
			err := c.Sync(t.Context(), Request{To: day})
			if !errors.Is(err, tc.cause) || s.planned != 3 || s.completed != tc.completed || s.calls != tc.calls {
				t.Fatal(err, s)
			}
		})
	}
}
