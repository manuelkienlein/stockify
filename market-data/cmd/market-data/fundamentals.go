package main

import (
	"context"
	"time"

	"stockify/market-data/internal/collector"
	"stockify/market-data/internal/sec"
)

func (a application) fundamentals(ctx context.Context, source string, req collector.Request) error {
	var provider collector.FundamentalsProvider = a.eodhd
	if source == "sec" {
		client, err := sec.New(a.contact)
		if err != nil {
			return err
		}
		provider = client
	}
	job := collector.Fundamentals{Store: a.store, Provider: provider, Source: source, Years: a.cfg.Sync.Fundamentals.HistoryYears}
	return job.Sync(ctx, req, time.Now().UTC().Truncate(24*time.Hour))
}
