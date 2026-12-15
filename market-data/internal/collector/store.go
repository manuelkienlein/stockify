package collector

import (
	"context"
	"time"

	"stockify/market-data/internal/market"
)

type RunStore interface {
	Plan(context.Context, int) error
	Finish(context.Context, int64, int, error) error
}

type PriceStore interface {
	RunStore
	Feeds(context.Context, string) ([]market.Feed, error)
	Start(context.Context, int64) (int64, error)
	Save(context.Context, int64, []market.Price) (int, error)
	SaveSplits(context.Context, []market.Split) (int, error)
	RefreshWindow(context.Context, int64, time.Time) ([]time.Time, error)
	AdvanceRefresh(context.Context, int64, time.Time, bool) error
}

type RateStore interface {
	RunStore
	Currencies(context.Context, string) ([]market.Currency, error)
	LastRates(context.Context) (map[string]time.Time, error)
	SaveRates(context.Context, []market.Rate) (int, error)
	StartFX(context.Context) (int64, error)
}

type FundamentalsStore interface {
	RunStore
	Targets(context.Context, string, string, string) ([]market.Target, error)
	StartFundamentals(context.Context, int64, string) (int64, error)
	SaveFundamentals(context.Context, market.Subscription, string, market.Fundamentals) (int, error)
}
