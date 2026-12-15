package jobs

import (
	"testing"

	"stockify/market-data/internal/market"
)

func TestFundamentalsRequireOptIn(t *testing.T) {
	s := Service{HasToken: true, Contact: "qa@example.test"}
	s.Config.Providers.EODHD.Enabled = true
	s.Config.Sync.Fundamentals.Providers = []string{"sec"}
	if err := s.Available(market.SyncRequest{Dataset: "prices", Provider: "eodhd"}); err != nil {
		t.Fatal(err)
	}
	if err := s.Available(market.SyncRequest{Dataset: "fundamentals", Provider: "sec"}); err != nil {
		t.Fatal(err)
	}
	if err := s.Available(market.SyncRequest{Dataset: "fundamentals", Provider: "eodhd"}); err == nil {
		t.Fatal("unexpected billable operation")
	}
}
