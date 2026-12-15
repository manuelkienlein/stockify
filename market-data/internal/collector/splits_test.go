package collector

import (
	"context"
	"errors"
	"sync"
	"testing"
	"time"

	"stockify/market-data/internal/config"
	"stockify/market-data/internal/market"
)

type splitFixture struct {
	PriceStore
	mu                          sync.Mutex
	feeds                       []market.Feed
	splitCalls, saved, advances int
	failHistory                 bool
	partial                     bool
	first, last, splitsThrough  time.Time
}

func (s *splitFixture) Feeds(context.Context, string) ([]market.Feed, error)     { return s.feeds, nil }
func (s *splitFixture) Plan(context.Context, int) error                          { return nil }
func (s *splitFixture) Start(_ context.Context, id int64) (int64, error)         { return id, nil }
func (s *splitFixture) Finish(context.Context, int64, int, error) error          { return nil }
func (s *splitFixture) Save(context.Context, int64, []market.Price) (int, error) { return 1, nil }
func (s *splitFixture) Splits(_ context.Context, symbol, isin string, through time.Time) ([]market.Split, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.splitCalls++
	s.splitsThrough = through
	if symbol != "AAPL.US" || isin != "US0378331005" {
		return nil, errors.New("unexpected split symbol")
	}
	return []market.Split{{ISIN: isin, ExDate: "2020-08-31", NewUnits: 4, OldUnits: 1, Source: "EODHD"}}, nil
}
func (s *splitFixture) SaveSplits(_ context.Context, rows []market.Split) (int, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.saved += len(rows)
	return len(rows), nil
}
func (s *splitFixture) Prices(_ context.Context, _ string, from, to time.Time) ([]market.Price, error) {
	if s.failHistory && to.Equal(s.last) {
		return nil, market.ErrDailyLimit
	}
	if to.Sub(from) > 729*24*time.Hour {
		return nil, errors.New("oversized request")
	}
	return []market.Price{{Date: to.Format(time.DateOnly), Close: "100"}}, nil
}
func (s *splitFixture) RefreshWindow(_ context.Context, _ int64, before time.Time) ([]time.Time, error) {
	if s.last.IsZero() || !s.first.Before(before) {
		return nil, nil
	}
	if s.last.Before(before) {
		if s.partial {
			return []time.Time{s.last, s.last.AddDate(0, 0, -1), s.first}, nil
		}
		return []time.Time{s.last, s.first}, nil
	}
	return []time.Time{s.first}, nil
}
func (s *splitFixture) AdvanceRefresh(_ context.Context, _ int64, from time.Time, done bool) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.advances++

	return nil
}

func TestOneSplitRequestAcrossListings(t *testing.T) {
	s := &splitFixture{feeds: []market.Feed{
		{ID: 1, Symbol: "AAPL.US", ISIN: "US0378331005"},
		{ID: 2, Symbol: "APC.F", ISIN: "US0378331005"},
		{ID: 3, Symbol: "BTC-USD.CC"},
	}}
	c := Collector{Provider: s, Splits: s, Store: s, Schedule: config.Schedule{Splits: true, Concurrency: 3, InitialDays: 1}}
	if err := c.Sync(t.Context(), Request{}); err != nil || s.splitCalls != 1 || s.saved != 1 || s.advances != 2 {
		t.Fatal(err, s)
	}
	c.Schedule.Splits = false
	if err := c.Sync(t.Context(), Request{}); err != nil || s.splitCalls != 1 {
		t.Fatal(err, s)
	}
}

func TestHistoricalRefreshResumesAfterQuotaLimit(t *testing.T) {
	first, _ := market.Date("2018-01-01")
	last, _ := market.Date("2020-08-28")
	s := &splitFixture{first: first, last: last, failHistory: true, feeds: []market.Feed{{ID: 1, Symbol: "AAPL.US", ISIN: "US0378331005"}}}
	c := Collector{Provider: s, Store: s, Schedule: config.Schedule{Concurrency: 1, InitialDays: 1}}
	if err := c.Sync(t.Context(), Request{}); !errors.Is(err, market.ErrDailyLimit) || s.advances != 0 {
		t.Fatal(err, s)
	}
	s.failHistory = false
	s.partial = true
	if err := c.Sync(t.Context(), Request{}); err == nil || s.advances != 0 {
		t.Fatal("partial history was acknowledged", err, s)
	}
	s.partial = false
	if err := c.Sync(t.Context(), Request{}); err != nil || s.advances != 2 {
		t.Fatal(err, s)
	}
}

func TestBackfillRequestsSplitsThroughToday(t *testing.T) {
	before := time.Now().UTC().Truncate(24 * time.Hour)
	day, _ := market.Date("2018-01-02")
	s := &splitFixture{feeds: []market.Feed{{ID: 1, Symbol: "AAPL.US", ISIN: "US0378331005"}}}
	c := Collector{Provider: s, Splits: s, Store: s, Schedule: config.Schedule{Splits: true, Concurrency: 1}}
	if err := c.Sync(t.Context(), Request{From: day, To: day}); err != nil || s.splitsThrough.Before(before) || s.saved != 1 {
		t.Fatal(err, s)
	}
}

func TestIncompleteOverlapDoesNotClearSplitRefresh(t *testing.T) {
	// The provider returns only the latest day in the regular request.
	// An older known day inside the overlap must remain pending.
	today := time.Now().UTC().Truncate(24 * time.Hour)
	s := &splitFixture{
		feeds: []market.Feed{{ID: 1, Symbol: "AAPL.US", ISIN: "US0378331005", Last: &today}},
		last:  today.AddDate(0, 0, -1), first: today.AddDate(0, 0, -2), failHistory: true,
	}
	c := Collector{Provider: s, Store: s, Schedule: config.Schedule{Concurrency: 1, Overlap: 14}}
	if err := c.Sync(t.Context(), Request{}); !errors.Is(err, market.ErrDailyLimit) || s.advances != 0 {
		t.Fatalf("incomplete overlap acknowledged: advances=%d error=%v", s.advances, err)
	}
	// On retry the last day was already supplied. A second request for it
	// would still hit the quota, so only the remaining gap can be fetched.
	count := 0
	fresh := map[string]bool{s.last.Format(time.DateOnly): true}
	if err := c.refreshHistory(t.Context(), s.feeds[0], today, fresh, &count); err != nil || count != 1 || s.advances != 1 {
		t.Fatalf("expected one recovered day: changed=%d advances=%d error=%v", count, s.advances, err)
	}
}
