package main

import (
	"context"
	"errors"
	"time"

	"stockify/market-data/internal/collector"
	"stockify/market-data/internal/sec"
)

func (a application) fundamentals(ctx context.Context, req collector.Request) error {
	var failures []error
	f := a.cfg.Sync.Fundamentals
	today := time.Now().UTC().Truncate(24 * time.Hour)
	for _, source := range f.Providers {
		var provider collector.FundamentalsProvider = a.eodhd
		if source == "sec" {
			var err error
			provider, err = sec.New(a.contact)
			if err != nil {
				return err
			}
		}
		job := collector.Fundamentals{Store: a.store, Provider: provider, Source: source, Years: f.HistoryYears}
		if err := job.Sync(ctx, req, today); err != nil {
			failures = append(failures, err)
		}
	}
	return errors.Join(failures...)
}
