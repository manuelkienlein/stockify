package collector

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"time"

	"stockify/market-data/internal/config"
	"stockify/market-data/internal/market"
)

type RateProvider interface {
	Rates(context.Context, []string, time.Time, time.Time) ([]market.Rate, []byte, error)
}

type FX struct {
	Store    RateStore
	Provider RateProvider
	Schedule config.FXSchedule
	Raw      func(context.Context, []byte) error
}

// Request the earliest missing window once for all currencies. Adding a new
// currency does not cause a separate request per existing series.
func (c FX) bounds(codes []string, last map[string]time.Time, req Request) (time.Time, time.Time) {
	to := req.To
	if to.IsZero() {
		to = time.Now().UTC().Truncate(24 * time.Hour)
	}
	if !req.From.IsZero() {
		return req.From, to
	}
	var from time.Time
	for _, code := range codes {
		start := to.AddDate(0, 0, 1-c.Schedule.InitialDays)
		if t, ok := last[code]; ok {
			start = t.UTC().AddDate(0, 0, -c.Schedule.Overlap)
		}
		if from.IsZero() || start.Before(from) {
			from = start
		}
	}
	return from, to
}

func (c FX) Sync(ctx context.Context, req Request) (cause error) {
	currencies, err := c.Store.Currencies(ctx, "")
	if err != nil {
		return err
	}
	var codes []string
	for _, currency := range currencies {
		if currency.FXEnabled {
			codes = append(codes, currency.Code)
		}
	}
	if len(codes) == 0 {
		return nil
	}
	if err := c.Store.Plan(ctx, 1); err != nil {
		return err
	}
	id, err := c.Store.StartFX(ctx)
	if err != nil {
		return err
	}
	changed := 0
	defer func() {
		finish, cancel := context.WithTimeout(context.WithoutCancel(ctx), 5*time.Second)
		defer cancel()
		cause = errors.Join(cause, c.Store.Finish(finish, id, changed, cause))
		slog.Info("ECB sync finished", "changed", changed, "error", cause)
	}()
	last, err := c.Store.LastRates(ctx)
	if err != nil {
		return err
	}
	from, to := c.bounds(codes, last, req)
	for !from.After(to) {
		end := from.AddDate(0, 0, 365)
		if end.After(to) {
			end = to
		}
		rates, raw, err := c.Provider.Rates(ctx, codes, from, end)
		if err != nil {
			return err
		}
		n, err := c.Store.SaveRates(ctx, rates)
		if err != nil {
			return err
		}
		changed += n
		if c.Raw != nil && len(raw) > 0 {
			if err := c.Raw(ctx, raw); err != nil {
				return fmt.Errorf("%w: FX rates saved but raw archive failed: %w", market.ErrArchive, err)
			}
		}
		from = end.AddDate(0, 0, 1)
	}
	return nil
}
