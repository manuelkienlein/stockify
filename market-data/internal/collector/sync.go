package collector

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"sync"
	"time"

	"stockify/market-data/internal/config"
	"stockify/market-data/internal/market"
)

type Provider interface {
	Prices(context.Context, string, time.Time, time.Time) ([]market.Price, error)
}

type SplitProvider interface {
	Splits(context.Context, string, string, time.Time) ([]market.Split, error)
}

type Collector struct {
	Splits   SplitProvider
	Store    PriceStore
	Provider Provider
	Schedule config.Schedule
}

type Request struct {
	Symbol, ISIN string
	From, To     time.Time
}

// Sync holds the price scope. Process older attempts
// first so a daily quota smaller than the watchlist rotates fairly.
func (c Collector) Sync(ctx context.Context, req Request) error {
	feeds, err := c.Store.Feeds(ctx, req.Symbol)
	if err != nil {
		return err
	}
	if req.Symbol != "" && len(feeds) == 0 {
		return fmt.Errorf("unknown enabled feed %s", req.Symbol)
	}
	if err := c.Store.Plan(ctx, len(feeds)); err != nil {
		return err
	}
	// Gate the refresh of other venues until the shared actions have committed.
	actions := make(map[string]*splitRun)
	if c.Schedule.Splits && c.Splits != nil {
		for _, f := range feeds {
			if f.ISIN != "" && actions[f.ISIN] == nil {
				actions[f.ISIN] = &splitRun{symbol: f.Symbol}
			}
		}
	}
	var mu sync.Mutex
	var failures []error
	var wg sync.WaitGroup
	halted := false
	for range min(c.Schedule.Concurrency, len(feeds)) {
		wg.Go(func() {
			for {
				mu.Lock()
				if halted || len(feeds) == 0 || ctx.Err() != nil {
					mu.Unlock()
					return
				}
				feed := feeds[0]
				feeds = feeds[1:]
				mu.Unlock()
				if err := c.run(ctx, feed, req, actions[feed.ISIN]); err != nil {
					mu.Lock()
					failures = append(failures, fmt.Errorf("%s: %w", feed.Symbol, err))
					if errors.Is(err, market.ErrCredentials) || errors.Is(err, market.ErrDailyLimit) || errors.Is(err, market.ErrBlocked) {
						halted = true
					}
					mu.Unlock()
				}
			}
		})
	}
	wg.Wait()
	return errors.Join(append(failures, ctx.Err())...)
}

func (c Collector) bounds(feed market.Feed, r Request) (time.Time, time.Time) {
	to := r.To
	if to.IsZero() {
		to = time.Now().UTC().Truncate(24 * time.Hour)
	}
	from := r.From
	if from.IsZero() {
		from = to.AddDate(0, 0, 1-c.Schedule.InitialDays)
		if feed.Last != nil {
			from = feed.Last.UTC().AddDate(0, 0, -c.Schedule.Overlap)
		}
	}
	return from, to
}

func (c Collector) run(ctx context.Context, f market.Feed, r Request, actions *splitRun) (cause error) {
	from, to := c.bounds(f, r)
	id, err := c.Store.Start(ctx, f.ID)
	if err != nil {
		return err
	}
	count := 0
	defer func() {
		finish, cancel := context.WithTimeout(context.WithoutCancel(ctx), 5*time.Second)
		defer cancel()
		cause = errors.Join(cause, c.Store.Finish(finish, id, count, cause))
		slog.Info("sync finished", "symbol", f.Symbol, "changed", count, "error", cause)
	}()
	// A successful HTTP response may omit a previously stored trading day.
	// Only skip dates actually received when processing a pending restatement.
	var fresh map[string]bool
	if f.ISIN != "" && r.To.IsZero() {
		fresh = make(map[string]bool)
	}
	for !from.After(to) {
		end := from.AddDate(0, 0, 729)
		if end.After(to) {
			end = to
		}
		n, err := c.download(ctx, f, from, end, nil, fresh)
		count += n
		if err != nil {
			return err
		}
		from = end.AddDate(0, 0, 1)
	}
	if actions != nil {
		actions.once.Do(func() {
			var n int
			// Even a backfill ending years ago needs all subsequent splits.
			today := time.Now().UTC().Truncate(24 * time.Hour)
			n, actions.err = c.syncSplits(ctx, actions.symbol, f.ISIN, today)
			count += n
		})
		if actions.err != nil {
			return fmt.Errorf("splits: %w", actions.err)
		}
	}
	// Keep explicitly bounded runs in their window. A later regular run
	// will pick up pending revisions outside it.
	if fresh == nil {
		return nil
	}
	return c.refreshHistory(ctx, f, to.AddDate(0, 0, 1), fresh, &count)
}

// Work backwards from the last affected bar, excluding the fresh tail.
// Checkpoint only after every previously known trading day has been returned.
func (c Collector) refreshHistory(ctx context.Context, f market.Feed, before time.Time, fresh map[string]bool, count *int) error {
	for {
		days, err := c.Store.RefreshWindow(ctx, f.ID, before)
		if err != nil {
			return err
		}
		if len(days) == 0 {
			return c.Store.AdvanceRefresh(ctx, f.ID, before, true)
		}
		if fresh[days[0].Format(time.DateOnly)] {
			// Requery below the confirmed prefix to preserve the store's
			// look-ahead even when the entire page is already current.
			for _, day := range days {
				if !fresh[day.Format(time.DateOnly)] {
					break
				}
				before = day
			}
			continue
		}
		end := days[0]
		earliest := end.AddDate(0, 0, -729)
		size := 1
		for size < len(days) && !days[size].Before(earliest) {
			size++
		}
		begin := days[size-1]
		n, err := c.download(ctx, f, begin, end, days[:size], nil)
		*count += n
		if err != nil {
			return err
		}
		done := size == len(days)
		if err := c.Store.AdvanceRefresh(ctx, f.ID, begin, done); err != nil {
			return err
		}
		if done {
			return nil
		}
		before = begin
	}
}

type splitRun struct {
	once   sync.Once
	symbol string
	err    error
}

func (c Collector) syncSplits(ctx context.Context, symbol, isin string, to time.Time) (int, error) {
	rows, err := c.Splits.Splits(ctx, symbol, isin, to)
	if err != nil {
		return 0, err
	}
	return c.Store.SaveSplits(ctx, rows)
}

func (c Collector) download(ctx context.Context, f market.Feed, from, to time.Time, expected []time.Time, fresh map[string]bool) (int, error) {
	rows, err := c.Provider.Prices(ctx, f.Symbol, from, to)
	if err != nil {
		return 0, err
	}
	if fresh != nil || len(expected) > 0 {
		if fresh == nil {
			fresh = make(map[string]bool, len(rows))
		}
		for _, row := range rows {
			fresh[row.Date] = true
		}
		for _, day := range expected {
			date := day.Format(time.DateOnly)
			if !fresh[date] {
				return 0, fmt.Errorf("incomplete price refresh: missing %s", date)
			}
		}
	}
	return c.Store.Save(ctx, f.ID, rows)
}
