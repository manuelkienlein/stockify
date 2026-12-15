package jobs

import (
	"context"
	"errors"
	"fmt"
	"slices"
	"time"

	"stockify/market-data/internal/archive"
	"stockify/market-data/internal/collector"
	"stockify/market-data/internal/config"
	"stockify/market-data/internal/eodhd"
	"stockify/market-data/internal/market"
	"stockify/market-data/internal/postgres"
	"stockify/market-data/internal/sec"
)

type Service struct {
	Config   config.Config
	Store    *postgres.Store
	Prices   collector.Collector
	EODHD    *eodhd.Client
	Contact  string
	HasToken bool
	FX       collector.FX
	Archive  *archive.Writer
}

type Selection struct{ Prices, FX, Fundamentals bool }

func (a Service) Available(r market.SyncRequest) error {
	switch r.Provider {
	case "ecb":
		if a.Config.Sync.FX.Enabled {
			return nil
		}
	case "eodhd":
		if a.Config.Providers.EODHD.Enabled && a.HasToken && (r.Dataset != "fundamentals" || slices.Contains(a.Config.Sync.Fundamentals.Providers, "eodhd")) {
			return nil
		}
	case "sec":
		if _, err := sec.New(a.Contact); err == nil {
			return nil
		}
	}
	return fmt.Errorf("%w: %s is disabled or missing credentials", market.ErrInvalid, r.Provider)
}

func (a Service) Requests(selected Selection, req collector.Request, origin string) []market.Job {
	var list []market.Job
	add := func(dataset, provider string) {
		r := market.SyncRequest{Dataset: dataset, Provider: provider, Symbol: req.Symbol, ISIN: req.ISIN}
		if !req.From.IsZero() {
			r.From = req.From.Format(time.DateOnly)
		}
		if !req.To.IsZero() {
			r.To = req.To.Format(time.DateOnly)
		}
		list = append(list, market.Job{Request: r, Origin: origin})
	}
	if selected.FX {
		add("fx", "ecb")
	}
	if selected.Prices {
		add("prices", "eodhd")
	}
	if selected.Fundamentals {
		for _, p := range a.Config.Sync.Fundamentals.Providers {
			add("fundamentals", p)
		}
	}
	return list
}

func (a Service) Sync(ctx context.Context, selected Selection, req collector.Request) error {
	var err error
	for _, job := range a.Requests(selected, req, "cli") {
		err = errors.Join(err, a.Execute(ctx, job))
	}
	return err
}

func (a Service) Execute(ctx context.Context, j market.Job) error {
	r := j.Request
	return a.Store.RunJob(ctx, j, func(ctx context.Context, store *postgres.Store) error {
		// A queued request can outlive a change of configuration.
		if j.Origin == "api" {
			if err := a.Available(r); err != nil {
				return err
			}
		}
		a.Store = store
		a.Prices.Store = store
		a.FX.Store = store
		req := collector.Request{ISIN: r.ISIN, Symbol: r.Symbol}
		if r.From != "" {
			req.From, _ = market.Date(r.From)
		}
		if r.To != "" {
			req.To, _ = market.Date(r.To)
		}
		var err error
		switch r.Dataset {
		case "fundamentals":
			return a.fundamentals(ctx, r.Provider, req)
		case "fx":
			err = a.FX.Sync(ctx, req)
		case "prices":
			if a.Config.Providers.EODHD.CheckUsage {
				if err := a.EODHD.Reconcile(ctx, store); err != nil {
					return err
				}
			}
			err = a.Prices.Sync(ctx, req)
		default:
			return market.ErrInvalid
		}
		if a.Archive != nil {
			if ctx.Err() == nil {
				if failure := a.Archive.RefreshDataset(ctx, r.Dataset, false); failure != nil {
					err = errors.Join(err, fmt.Errorf("%w: %w", market.ErrArchive, failure))
				}
			}
		}
		return err
	})
}

func (a Service) fundamentals(ctx context.Context, source string, req collector.Request) error {
	var provider collector.FundamentalsProvider = a.EODHD
	if source == "sec" {
		client, err := sec.New(a.Contact)
		if err != nil {
			return err
		}
		provider = client
	}
	job := collector.Fundamentals{Store: a.Store, Provider: provider, Source: source, Years: a.Config.Sync.Fundamentals.HistoryYears}
	return job.Sync(ctx, req, time.Now().UTC().Truncate(24*time.Hour))
}
