package collector

import (
	"context"
	"errors"
	"fmt"
	"slices"
	"time"

	"stockify/market-data/internal/market"
	"stockify/market-data/internal/observability"
)

type FundamentalsProvider interface {
	Metadata(context.Context, market.Subscription) (market.Profile, error)
	Fundamentals(context.Context, market.Subscription, time.Time, int) (market.Fundamentals, error)
}

type Fundamentals struct {
	Store    FundamentalsStore
	Provider FundamentalsProvider
	Source   string
	Mode     string
	Years    int
}

// Run each instrument once per provider. A source outage never rolls back
// completed instruments, and a quota failure leaves untried symbols first.
func (f Fundamentals) Sync(ctx context.Context, req Request, today time.Time) error {
	scope := f.Source
	if f.Mode != "" {
		scope = "metadata_" + f.Source
	}
	targets, err := f.Store.Targets(ctx, scope, req.Symbol, req.ISIN)
	if err != nil {
		return err
	}
	if len(targets) == 0 && (req.Symbol != "" || req.ISIN != "") {
		return fmt.Errorf("no eligible %s stock for %s", f.Source, req.Symbol+req.ISIN)
	}
	// An explicit request for a complete stock succeeds with zero planned runs.
	if f.Mode == market.FillMissing {
		targets = slices.DeleteFunc(targets, func(t market.Target) bool { return t.MetadataComplete })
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
		run, err := f.Store.StartFundamentals(ctx, t.InstrumentID, scope)
		if err != nil {
			return err
		}
		count, err := f.syncStock(ctx, i, today)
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
		observability.Logger(ctx).Debug("stock synced", "run", run, "isin", i.ISIN, "changed", count)
	}
	return errors.Join(failures...)
}

func (f Fundamentals) syncStock(ctx context.Context, item market.Subscription, today time.Time) (int, error) {
	if f.Mode != "" {
		profile, err := f.Provider.Metadata(ctx, item)
		if err != nil {
			return 0, err
		}
		return f.Store.SaveMetadata(ctx, item.ISIN, profile, f.Mode)
	}
	data, err := f.Provider.Fundamentals(ctx, item, today, f.Years)
	if err != nil {
		return 0, err
	}
	return f.Store.SaveReports(ctx, item.ISIN, data.Reports)
}
