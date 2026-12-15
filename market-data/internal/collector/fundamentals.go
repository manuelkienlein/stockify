package collector

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"time"

	"stockify/market-data/internal/market"
	"stockify/market-data/internal/postgres"
	"stockify/market-data/internal/sec"
)

type FundamentalsProvider interface {
	Fundamentals(context.Context, market.Subscription, time.Time, int) (market.Fundamentals, error)
}
type Fundamentals struct {
	Store    *postgres.Store
	Provider FundamentalsProvider
	Source   string
	Years    int
}

// Limit work to one listing per instrument. A source outage never rolls back
// completed instruments, and a quota failure leaves untried symbols first.
func (f Fundamentals) Sync(ctx context.Context, symbol string, today time.Time) error {
	targets, err := f.Store.Targets(ctx, f.Source, symbol)
	if err != nil {
		return err
	}
	if len(targets) == 0 && symbol != "" {
		return fmt.Errorf("no eligible %s stock for %s", f.Source, symbol)
	}
	var failures []error
	for _, t := range targets {
		i := t.Item
		run, err := f.Store.StartFundamentals(ctx, t.FeedID, f.Source)
		if err != nil {
			return err
		}
		data, err := f.Provider.Fundamentals(ctx, i, today, f.Years)
		count := 0
		if err == nil {
			count, err = f.Store.SaveFundamentals(ctx, i, f.Source, data)
		}
		if done := f.Store.Finish(ctx, run, count, err); done != nil {
			return done
		}
		if err != nil {
			failures = append(failures, fmt.Errorf("%s %s: %w", f.Source, i.ProviderSymbol, err))
			if errors.Is(err, market.ErrBlocked) || errors.Is(err, market.ErrDailyLimit) || errors.Is(err, sec.ErrLimited) {
				break
			}
			continue
		}
		slog.Info("fundamentals synced", "provider", f.Source, "symbol", i.ProviderSymbol, "reportsChanged", count)
	}
	return errors.Join(failures...)
}
