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
	Prices(context.Context, string, time.Time, time.Time) ([]market.Price, []byte, error)
}

type Collector struct {
	Store    PriceStore
	Provider Provider
	Schedule config.Schedule
	Raw      func(context.Context, string, []byte) error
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
				if err := c.run(ctx, feed, req); err != nil {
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

func (c Collector) run(ctx context.Context, f market.Feed, r Request) (cause error) {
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
	for !from.After(to) {
		end := from.AddDate(0, 0, 729)
		if end.After(to) {
			end = to
		}
		rows, raw, err := c.Provider.Prices(ctx, f.Symbol, from, end)
		if err != nil {
			return err
		}
		n, err := c.Store.Save(ctx, f.ID, rows)
		if err != nil {
			return err
		}
		count += n
		if c.Raw != nil {
			if err := c.Raw(ctx, f.Symbol, raw); err != nil {
				return fmt.Errorf("%w: prices saved but raw archive failed: %w", market.ErrArchive, err)
			}
		}
		from = end.AddDate(0, 0, 1)
	}
	return nil
}
