package main

import (
	"context"
	"errors"
	"testing"
	"time"

	"stockify/market-data/internal/collector"
	"stockify/market-data/internal/config"
	"stockify/market-data/internal/market"
)

func TestFundamentalsOptions(t *testing.T) {
	c, err := config.Load("testdata/feeds.yaml")
	if err != nil {
		t.Fatal(err)
	}
	o, err := parseArgs([]string{"sync", "--only", "fundamentals", "--provider", "eodhd", "--symbol", "AAPL.US"})
	if err != nil {
		t.Fatal(err)
	}
	if j, err := o.jobs(c); err != nil || j != (jobs{fundamentals: true}) {
		t.Fatal(err, j)
	}
	c.Sync.Fundamentals.Enabled = true
	if j, err := (options{command: "serve"}).jobs(c); err != nil || !j.fundamentals {
		t.Fatal(err, j)
	}
	for _, args := range [][]string{{"sync", "--provider", "eodhd"}, {"sync", "--only", "fundamentals", "--provider", "nope"}, {"sync", "--only", "fundamentals", "--from", "2020-01-01"}, {"export", "--dataset", "reports", "--format", "csv", "--currency", "USD"}} {
		if _, err := parseArgs(args); err == nil {
			t.Error("accepted", args)
		}
	}
	o, err = parseArgs([]string{"export", "--dataset", "reports", "--format", "csv", "--isin", "US0378331005"})
	if err != nil || o.filename != "reports.csv" {
		t.Fatal(o, err)
	}
}

type fakeFundamentals struct {
	calls int
	data  market.Fundamentals
}

func (f *fakeFundamentals) Fundamentals(_ context.Context, i market.Subscription, _ time.Time, _ int) (market.Fundamentals, error) {
	f.calls++
	if i.ProviderSymbol != "AMZN.US" {
		return market.Fundamentals{}, errors.New("unexpected symbol")
	}
	return f.data, nil
}

func TestFundamentalsReconciliation(t *testing.T) {
	ctx := t.Context()
	s := isolated(t)
	initial := testInstruments()
	initial[1].Name = ""
	i := initial[1]
	initialize(t, s, initial)
	company := market.Organization{Name: "Test issuer", SECCIK: "0001018724", IndustryName: "Retail"}
	f := &fakeFundamentals{data: market.Fundamentals{
		Profile: market.Profile{Name: "Discovered name", SectorCode: "TECHNOLOGY", Organization: company},
		Reports: []market.Report{{Source: "SEC.0001018724", FiscalYear: 2025, FiscalPeriod: "FY", PeriodEnd: "2025-12-31", Currency: "CAD", Revenue: "123.45", NetIncome: "-20"}},
	}}
	job := collector.Fundamentals{Store: s, Source: "sec", Years: 5, Provider: f}
	for range 2 {
		if err := job.Sync(ctx, "AMZN.US", time.Now()); err != nil {
			t.Fatal(err)
		}
	}
	if rows, err := s.Currencies(ctx, "CAD"); err != nil || len(rows) != 1 || rows[0].FXEnabled {
		t.Fatal(rows, err)
	}
	if err := s.DeleteCurrency(ctx, "CAD"); !errors.Is(err, market.ErrConflict) {
		t.Fatal(err)
	}
	if f.calls != 2 {
		t.Fatal(f.calls)
	}
	if feeds, err := s.Feeds(ctx, ""); err != nil || len(feeds) != 2 {
		t.Fatal(feeds, err)
	}
	var total int
	if err := s.QueryRow("SELECT sum(rows_written) FROM sync_run WHERE dataset='sec' AND status='ok'").Scan(&total); err != nil || total != 1 {
		t.Fatal(total, err)
	}
	check := func(name, industry string) {
		t.Helper()
		rows, err := s.Instruments(ctx, i.ISIN, 0)
		if err != nil || len(rows) != 1 || rows[0].Name != name || rows[0].Organization.IndustryName != industry || rows[0].SectorCode != "TECHNOLOGY" {
			t.Fatal(rows, err)
		}
	}
	check("Discovered name", "Retail")
	stored, err := s.Instruments(ctx, i.ISIN, 0)
	if err != nil || len(stored) != 1 {
		t.Fatal(stored, err)
	}
	manual := market.InstrumentInput{ISIN: i.ISIN, Kind: i.Kind, Name: "My name", OrganizationID: stored[0].Organization.ID}
	company.IndustryName = "Custom"
	if _, err := s.SaveInstrument(ctx, stored[0].ID, manual); err != nil {
		t.Fatal(err)
	}
	if _, err := s.SaveOrganization(ctx, manual.OrganizationID, company); err != nil {
		t.Fatal(err)
	}
	if err := job.Sync(ctx, "AMZN.US", time.Now()); err != nil {
		t.Fatal(err)
	}
	check("My name", "Custom")
	company.IndustryName = ""
	if _, err := s.SaveOrganization(ctx, manual.OrganizationID, company); err != nil {
		t.Fatal(err)
	}
	check("My name", "Retail")
	filter := market.Filter{From: "2025-12-31", To: "2025-12-31"}
	var reports []market.Report
	if err := s.Reports(ctx, filter, func(r market.Report) error { reports = append(reports, r); return nil }); err != nil || len(reports) != 1 || reports[0].NetIncome != "-20" || reports[0].ISIN != i.ISIN {
		t.Fatal(reports, err)
	}
	var items []market.Subscription
	if err := s.Catalog(ctx, filter, func(row market.Subscription) error { items = append(items, row); return nil }); err != nil || len(items) != 1 || items[0].ProviderSymbol != "AMZN.US" {
		t.Fatal(items, err)
	}
	// A broken report must roll back the cache and the profile together.
	f.data.Profile.Name = "Bad update"
	f.data.Reports[0].TotalAssets = "-1"
	if _, err := s.SaveFundamentals(ctx, i, "sec", f.data); err == nil {
		t.Fatal("accepted negative assets")
	}
	check("My name", "Retail")
	var name string
	if err := s.QueryRow("SELECT profile->>'name' FROM provider_profile WHERE instrument_id=$1", stored[0].ID).Scan(&name); err != nil || name != "Discovered name" {
		t.Fatal(name, err)
	}
}

func TestSharedEODHDCredits(t *testing.T) {
	ctx := t.Context()
	s := isolated(t)
	for _, cost := range []int{1, 10} {
		if delay, err := s.Reserve(ctx, 20, 2, cost); err != nil || delay != 0 {
			t.Fatal(delay, err)
		}
	}
	if _, err := s.Reserve(ctx, 20, 2, 10); !errors.Is(err, market.ErrDailyLimit) {
		t.Fatal(err)
	}
	if delay, err := s.Reserve(ctx, 20, 2, 1); delay <= 0 || err != nil {
		t.Fatal(delay, err)
	}
}
