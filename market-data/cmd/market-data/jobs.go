package main

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"sync"
	"time"

	"stockify/market-data/internal/collector"
	"stockify/market-data/internal/market"
	"stockify/market-data/internal/postgres"
	"stockify/market-data/internal/sec"
)

func (a application) available(r market.SyncRequest) error {
	switch r.Provider {
	case "ecb":
		if a.cfg.Sync.FX.Enabled {
			return nil
		}
	case "eodhd":
		if a.cfg.Providers.EODHD.Enabled && a.hasToken {
			return nil
		}
	case "sec":
		if _, err := sec.New(a.contact); err == nil {
			return nil
		}
	}
	return fmt.Errorf("%w: %s is disabled or missing credentials", market.ErrInvalid, r.Provider)
}

func (a application) requests(selected jobs, req collector.Request, origin string) []market.Job {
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
	if selected.fx {
		add("fx", "ecb")
	}
	if selected.prices {
		add("prices", "eodhd")
	}
	if selected.fundamentals {
		for _, p := range a.cfg.Sync.Fundamentals.Providers {
			add("fundamentals", p)
		}
	}
	return list
}

func (a application) sync(ctx context.Context, selected jobs, req collector.Request) error {
	var err error
	for _, job := range a.requests(selected, req, "cli") {
		err = errors.Join(err, a.execute(ctx, job))
	}
	return err
}

func (a application) execute(ctx context.Context, j market.Job) error {
	r := j.Request
	return a.store.RunJob(ctx, j, func(store *postgres.Store) error {
		// A queued request can outlive a change of configuration.
		if j.Origin == "api" {
			if err := a.available(r); err != nil {
				return err
			}
		}
		a.store = store
		a.collector.Store = store
		a.fx.Store = store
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
			err = a.fx.Sync(ctx, req)
		case "prices":
			err = a.collector.Sync(ctx, req)
		default:
			return market.ErrInvalid
		}
		if a.archive != nil {
			err = errors.Join(err, a.archive.RefreshDataset(ctx, r.Dataset, false))
		}
		return err
	})
}

// There is at most one queued or running job per scope in PostgreSQL.
// The in-process guard only bounds goroutines while a worker claims its job.
func (a application) work(ctx context.Context) {
	ticks := time.NewTicker(time.Second)
	defer ticks.Stop()
	var workers sync.WaitGroup
	defer workers.Wait()
	var active sync.Map
	for {
		pending, err := a.store.Jobs(ctx, 0, "queued", 4, 0)
		if err != nil && ctx.Err() == nil {
			slog.Error("read job queue", "error", err)
		}
		for _, job := range pending {
			scope := job.Request.Scope()
			if _, busy := active.LoadOrStore(scope, true); busy {
				continue
			}
			workers.Go(func() {
				defer active.Delete(scope)
				if err := a.execute(ctx, job); err != nil && !errors.Is(err, market.ErrBusy) {
					slog.Error("API sync", "job", job.ID, "error", err)
				}
			})
		}
		select {
		case <-ctx.Done():
			return
		case <-ticks.C:
		}
	}
}
