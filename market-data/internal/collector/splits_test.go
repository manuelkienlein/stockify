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
	mu                                                     sync.Mutex
	feeds                                                  []market.Feed
	priceCalls, splitCalls, saved, advances, invalidations int
	received                                               bool
	splitErr                                               error
	failHistory                                            bool
	partial                                                bool
	first, last, splitsThrough                             time.Time
}

func (s *splitFixture) Feeds(context.Context, string) ([]market.Feed, error) { return s.feeds, nil }
func (s *splitFixture) Plan(context.Context, int) error                      { return nil }
func (s *splitFixture) Start(_ context.Context, id int64) (int64, error)     { return id, nil }
func (s *splitFixture) FinishPrice(_ context.Context, _ int64, _ int, _ error, received bool) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.received = received
	return nil
}
func (s *splitFixture) Save(context.Context, int64, []market.Price) (int, error) { return 1, nil }
func (s *splitFixture) Splits(_ context.Context, symbol, isin string, through time.Time) ([]market.Split, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.splitCalls++
	s.splitsThrough = through
	if s.splitErr != nil {
		return nil, s.splitErr
	}
	if symbol != "AAPL.US" || isin != "US0378331005" {
		return nil, errors.New("unexpected split symbol")
	}
	return []market.Split{{ISIN: isin, ExDate: "2020-08-31", NewUnits: 4, OldUnits: 1, Source: "EODHD"}}, nil
}
func (s *splitFixture) SaveSplitCheck(_ context.Context, _ string, _ time.Time, rows []market.Split) (int, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.saved += len(rows)
	return len(rows), nil
}
func (s *splitFixture) Prices(_ context.Context, _ string, from, to time.Time) ([]market.Price, error) {
	s.mu.Lock()
	s.priceCalls++
	s.mu.Unlock()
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

func (s *splitFixture) StartSplit(_ context.Context, id int64) (int64, error) { return id, nil }
func (s *splitFixture) InvalidateSplitCheck(context.Context, string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.invalidations++
	return nil
}

func TestSplitIntervalAndEarlyChecks(t *testing.T) {
	today := time.Now().UTC().Truncate(24 * time.Hour)
	yesterday := today.AddDate(0, 0, -1)
	weekAgo := today.AddDate(0, 0, -7)
	for _, tc := range []struct {
		name         string
		checked      *time.Time
		close        string
		calls, early int
		splitErr     error
	}{
		{"initial", nil, "100", 1, 0, nil},
		{"within interval", &yesterday, "100", 0, 0, nil},
		{"weekly", &weekAgo, "100", 1, 0, nil},
		{"large drop", &yesterday, "200", 1, 1, nil},
		{"large rise", &yesterday, "50", 1, 1, nil},
		{"retry early on quota", &yesterday, "200", 1, 1, market.ErrDailyLimit},
	} {
		t.Run(tc.name, func(t *testing.T) {
			s := &splitFixture{splitErr: tc.splitErr, feeds: []market.Feed{{ID: 1, Symbol: "AAPL.US", ISIN: "US0378331005", Last: &yesterday, LastClose: tc.close, SplitChecked: tc.checked}}}
			c := Collector{Provider: s, Splits: s, Store: s, Schedule: config.Schedule{Concurrency: 1, Splits: true, SplitIntervalDays: 7}}
			if err := c.Sync(t.Context(), Request{To: today}); !errors.Is(err, tc.splitErr) ||
				!s.received || s.priceCalls != 1 || s.splitCalls != tc.calls ||
				s.invalidations != tc.early || tc.splitErr != nil && s.saved != 0 {
				t.Fatal(err, s)
			}
		})
	}
}

func TestSplitOnlyNeverDownloadsPrices(t *testing.T) {
	s := &splitFixture{feeds: []market.Feed{
		{ID: 1, Symbol: "AAPL.US", ISIN: "US0378331005", SplitOnly: true},
		{ID: 2, Symbol: "APC.F", ISIN: "US0378331005", SplitOnly: true},
	}}
	c := Collector{Provider: s, Splits: s, Store: s, Schedule: config.Schedule{Concurrency: 2, Splits: true, SplitIntervalDays: 7}}
	if err := c.Sync(t.Context(), Request{}); err != nil || s.priceCalls != 0 || s.splitCalls != 1 || s.saved != 1 {
		t.Fatal(err, s)
	}
}

func TestLargeMoveOnlyForNewTradingDays(t *testing.T) {
	last, _ := market.Date("2026-01-02")
	f := market.Feed{Last: &last, LastClose: "100"}
	for _, tc := range []struct {
		rows []market.Price
		want bool
	}{
		{[]market.Price{{Date: "2026-01-03", Close: "70"}}, true},
		{[]market.Price{{Date: "2026-01-03", Close: "130"}}, true},
		{[]market.Price{{Date: "2026-01-01", Close: "300"}, {Date: "2026-01-02", Close: "100"}, {Date: "2026-01-03", Close: "70.01"}}, false},
		{[]market.Price{{Date: "2026-01-04", Close: "140"}, {Date: "2026-01-03", Close: "120"}}, false},
		{[]market.Price{{Date: "2026-01-04", Close: "100"}, {Date: "2026-01-03", Close: "75"}}, true},
	} {
		if largeMove(f, tc.rows) != tc.want {
			t.Fatal(tc.rows)
		}
	}
}

func TestQuotaBeforePriceLeavesAttemptUntouched(t *testing.T) {
	last := time.Now().UTC().AddDate(0, 0, -1)
	s := &splitFixture{splitErr: market.ErrDailyLimit, feeds: []market.Feed{
		{ID: 1, Symbol: "AAPL.US", ISIN: "US0378331005", Last: &last},
	}}
	c := Collector{Provider: s, Splits: s, Store: s, Schedule: config.Schedule{Concurrency: 1, Splits: true, SplitIntervalDays: 7}}
	if err := c.Sync(t.Context(), Request{}); !errors.Is(err, market.ErrDailyLimit) || s.received || s.priceCalls != 0 || s.saved != 0 {
		t.Fatal(err, s)
	}
}

// Simulate the persisted checkpoints across process restarts with a single
// daily credit. A refused attempt does not advance either checkpoint.
type dailyBudget struct {
	*splitFixture
	credit bool
	calls  string
}

func (s *dailyBudget) Prices(_ context.Context, _ string, _, to time.Time) ([]market.Price, error) {
	if !s.credit {
		return nil, market.ErrDailyLimit
	}
	s.credit = false
	s.calls += "P"
	return []market.Price{{Date: to.Format(time.DateOnly), Close: "100"}}, nil
}

func (s *dailyBudget) Splits(context.Context, string, string, time.Time) ([]market.Split, error) {
	if !s.credit {
		return nil, market.ErrDailyLimit
	}
	s.credit = false
	s.calls += "S"
	return nil, nil
}

func TestDailySplitAndPriceTakeTurns(t *testing.T) {
	start := time.Date(2026, 1, 1, 0, 0, 0, 0, time.UTC)
	f := market.Feed{ID: 1, Symbol: "AAPL.US", ISIN: "US0378331005", Last: &start, LastAttempt: &start, SplitChecked: &start}
	s := &dailyBudget{splitFixture: &splitFixture{}}
	c := Collector{Store: s, Provider: s, Splits: s, Schedule: config.Schedule{Splits: true, SplitIntervalDays: 1, Overlap: 14}}
	for day := 1; day <= 6; day++ {
		today := start.AddDate(0, 0, day)
		s.credit = true
		_, actions := c.plan([]market.Feed{f}, today)
		err := c.run(t.Context(), f, Request{To: today}, actions[f.ISIN])
		if !errors.Is(err, market.ErrDailyLimit) {
			t.Fatal(err)
		}
		if s.received {
			f.LastAttempt = &today
			f.Last = &today
		} else {
			f.SplitChecked = &today
		}
	}
	if s.calls != "SPSPSP" {
		t.Fatal(s.calls)
	}
}

func TestOnePriorityCorrectionBeforeNewPrices(t *testing.T) {
	today := time.Now().UTC().Truncate(24 * time.Hour)
	s := &dailyBudget{splitFixture: &splitFixture{first: today.AddDate(-5, 0, 0), last: today.AddDate(-2, 0, 0)}, credit: true}
	c := Collector{Store: s, Provider: s, Schedule: config.Schedule{Overlap: 14}}
	f := market.Feed{ID: 1, Symbol: "AAPL.US", ISIN: "US0378331005", Last: &today, RefreshFirst: true}
	if err := c.run(t.Context(), f, Request{}, nil); !errors.Is(err, market.ErrDailyLimit) || s.advances != 1 || s.received {
		t.Fatal("expected one checkpoint before the regular price request", err, s.advances, s.received)
	}
	s.credit = true
	if err := c.run(t.Context(), f, Request{From: today, To: today}, nil); err != nil || s.advances != 1 || !s.received {
		t.Fatal("explicit window must not be displaced", err, s.advances, s.received)
	}
}
