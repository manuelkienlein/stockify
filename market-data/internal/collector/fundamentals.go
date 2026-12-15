package collector

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"time"

	"stockify/market-data/internal/market"
)

type FundamentalsProvider interface {
	Fundamentals(context.Context, market.Subscription, time.Time, int) (market.Fundamentals, error)
}

type Fundamentals struct {
	Store    FundamentalsStore
	Provider FundamentalsProvider
	Source   string
	Years    int
}

// Run each instrument once per provider. A source outage never rolls back
// completed instruments, and a quota failure leaves untried symbols first.
func (f Fundamentals) Sync(ctx context.Context, req Request, today time.Time) error {
	targets, err := f.Store.Targets(ctx, f.Source, req.Symbol, req.ISIN)
	if err != nil {
		return err
	}
	if len(targets) == 0 && (req.Symbol != "" || req.ISIN != "") {
		return fmt.Errorf("no eligible %s stock for %s", f.Source, req.Symbol+req.ISIN)
	}
	if err := f.Store.Plan(ctx, len(targets)); err != nil {
		return err
	}
	var failures []error
	for _, t := range targets {
		if ctx.Err() != nil {
			return ctx.Err()
		}
		i := t.Item
		run, err := f.Store.StartFundamentals(ctx, t.InstrumentID, f.Source)
		if err != nil {
			return err
		}
		data, err := f.Provider.Fundamentals(ctx, i, today, f.Years)
		count := 0
		if err == nil {
			count, err = f.Store.SaveFundamentals(ctx, i, f.Source, data)
		}
		finish, cancel := context.WithTimeout(context.WithoutCancel(ctx), 5*time.Second)
		done := f.Store.Finish(finish, run, count, err)
		cancel()
		if done != nil {
			return done
		}
		if err != nil {
			failures = append(failures, fmt.Errorf("%s %s: %w", f.Source, i.ISIN, err))
			if errors.Is(err, market.ErrBlocked) || errors.Is(err, market.ErrDailyLimit) || errors.Is(err, market.ErrLimited) || errors.Is(err, market.ErrCredentials) {
				break
			}
			continue
		}
		slog.Info("fundamentals synced", "provider", f.Source, "isin", i.ISIN, "reportsChanged", count)
	}
	return errors.Join(failures...)
}
