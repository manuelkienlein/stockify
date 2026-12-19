package main

import (
	"context"
	"errors"
	"testing"
	"time"

	"stockify/market-data/internal/collector"
	"stockify/market-data/internal/config"
	"stockify/market-data/internal/jobs"
	"stockify/market-data/internal/market"
)

func TestFundamentalsOptions(t *testing.T) {
	var c config.Config
	o, err := parseArgs([]string{"sync", "--only", "fundamentals", "--provider", "eodhd", "--symbol", "AAPL.US"})
	if err != nil {
		t.Fatal(err)
	}
	if j, err := o.jobs(c); err != nil || j != (jobs.Selection{Fundamentals: true}) {
		t.Fatal(err, j)
	}
	target, err := parseArgs([]string{"sync", "--only", "fundamentals", "--provider", "sec", "--isin", "US0231351067"})
	if err != nil || target.request().ISIN != "US0231351067" || target.symbol != "" {
		t.Fatal(target, err)
	}
	delta, err := parseArgs([]string{"export", "--updated-since", "2026-03-01T10:00:00Z"})
	if err != nil || delta.filter.UpdatedSince == nil || delta.filter.UpdatedSince.Hour() != 10 {
		t.Fatal(delta, err)
	}
	for _, args := range [][]string{{"sync", "--isin", "US0231351067"}, {"sync", "--only", "fundamentals", "--isin", "US0231351067", "--symbol", "AMZN.US"}, {"export", "--updated-since", "bad"}} {
		if _, err := parseArgs(args); err == nil {
			t.Error("accepted", args)
		}
	}
	c.Sync.Fundamentals.Enabled = true
	if j, err := (options{command: "serve"}).jobs(c); err != nil || !j.Fundamentals {
		t.Fatal(err, j)
	}
	for _, args := range [][]string{{"sync", "--provider", "eodhd"}, {"sync", "--only", "fundamentals", "--provider", "nope"}, {"sync", "--only", "fundamentals", "--from", "2020-01-01"}, {"export", "--dataset", "reports", "--format", "csv", "--base-currency", "USD"}} {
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
	byCIK bool
	data  market.Fundamentals
}

func (f *fakeFundamentals) Fundamentals(_ context.Context, i market.Subscription, _ time.Time, _ int) (market.Fundamentals, error) {
	f.calls++
	if f.byCIK {
		if i.ProviderSymbol != "" || i.Organization.SECCIK != "0001018724" {
			return market.Fundamentals{}, errors.New("expected only CIK")
		}
	} else if i.ProviderSymbol != "AMZN.US" {
		return market.Fundamentals{}, errors.New("unexpected symbol")
	}
	return f.data, nil
}

func (f *fakeFundamentals) Metadata(context.Context, market.Subscription) (market.Profile, error) {
	return f.data.Profile, nil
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
		if err := job.Sync(ctx, collector.Request{Symbol: "AMZN.US"}, time.Now()); err != nil {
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
		rows, err := s.Instruments(ctx, market.CatalogFilter{Key: i.ISIN})
		if err != nil || len(rows) != 1 || rows[0].Name != name || rows[0].Organization.IndustryName != industry || rows[0].SectorCode != "TECHNOLOGY" {
			t.Fatal(rows, err)
		}
	}
	var before string
	if err := s.QueryRow("SELECT name FROM instrument WHERE isin=$1", i.ISIN).Scan(&before); err != nil || before != "" {
		t.Fatal("report sync changed metadata", before, err)
	}
	job.Mode = market.FillMissing
	if err := job.Sync(ctx, collector.Request{ISIN: i.ISIN}, time.Now()); err != nil {
		t.Fatal(err)
	}
	check("Discovered name", "Retail")
	stored, err := s.Instruments(ctx, market.CatalogFilter{Key: i.ISIN})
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
	if err := job.Sync(ctx, collector.Request{Symbol: "AMZN.US"}, time.Now()); err != nil {
		t.Fatal(err)
	}
	check("My name", "Custom")
	company.IndustryName = ""
	if _, err := s.SaveOrganization(ctx, manual.OrganizationID, company); err != nil {
		t.Fatal(err)
	}
	check("My name", "")
	if _, err := s.SaveMetadata(ctx, i.ISIN, f.data.Profile, market.Overwrite); err != nil {
		t.Fatal(err)
	}
	check("Discovered name", "Retail")
	filter := market.Filter{From: "2025-12-31", To: "2025-12-31"}
	var reports []market.Report
	if err := s.Reports(ctx, filter, func(r market.Report) error { reports = append(reports, r); return nil }); err != nil || len(reports) != 1 || reports[0].NetIncome != "-20" || reports[0].ISIN != i.ISIN {
		t.Fatal(reports, err)
	}
	var items []market.Subscription
	if err := s.Catalog(ctx, filter, func(row market.Subscription) error { items = append(items, row); return nil }); err != nil || len(items) != 1 || items[0].ProviderSymbol != "AMZN.US" {
		t.Fatal(items, err)
	}
	f.data.Reports[0].TotalAssets = "-1"
	if _, err := s.SaveReports(ctx, i.ISIN, f.data.Reports); err == nil {
		t.Fatal("accepted negative assets")
	}
	check("Discovered name", "Retail")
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

func TestIndependentSources(t *testing.T) {
	ctx := t.Context()
	db := isolated(t)
	company := market.Organization{Name: "Test issuer", SECCIK: "0001018724"}
	stock := market.Subscription{ISIN: "US0231351067", Name: "Test stock", Kind: "STOCK", Metadata: market.Metadata{Organization: company}}
	fund := market.Subscription{ISIN: "DE0000000123", Kind: "ETF", Name: "Test fund", Symbol: "FND", Exchange: "XETR", Currency: "EUR", Metadata: stock.Metadata}
	initialize(t, db, []market.Subscription{stock, fund})
	listings, err := db.Listings(ctx, market.CatalogFilter{})
	if err != nil || len(listings) != 1 || listings[0].Feeds == nil || len(listings[0].Feeds) > 0 {
		t.Fatal(listings, err)
	}
	if targets, err := db.Targets(ctx, "sec", "", ""); err != nil || len(targets) != 1 || targets[0].Item.ISIN != stock.ISIN {
		t.Fatal(targets, err)
	}
	f := &fakeFundamentals{byCIK: true, data: market.Fundamentals{
		Profile: market.Profile{Organization: company},
		Reports: []market.Report{{Source: "SEC.0001018724", FiscalYear: 2025, FiscalPeriod: "FY", PeriodEnd: "2025-12-31", Currency: "CAD", Revenue: "2"}},
	}}
	job := collector.Fundamentals{Store: db, Provider: f, Source: "sec", Years: 5}
	if err := job.Sync(ctx, collector.Request{ISIN: stock.ISIN}, time.Now()); err != nil || f.calls != 1 {
		t.Fatal(err, f.calls)
	}
	var id int64
	if err := db.QueryRow("SELECT instrument_id FROM sync_run WHERE dataset='sec' AND feed_id IS NULL AND status='ok'").Scan(&id); err != nil {
		t.Fatal(err)
	}
	var catalog []market.Subscription
	err = db.Catalog(ctx, market.Filter{}, func(i market.Subscription) error { catalog = append(catalog, i); return nil })
	if err != nil || len(catalog) != 2 || catalog[1].Symbol != stock.ISIN || catalog[1].Currency != "CAD" || catalog[1].ProviderSymbol != "" {
		t.Fatal(catalog, err)
	}
	source := market.SourceInput{ProviderSymbol: "AMZN.US", Enabled: new(true)}
	if _, err := db.SaveFundamentalsSource(ctx, id, "eodhd", source); err != nil {
		t.Fatal(err)
	}
	if targets, err := db.Targets(ctx, "eodhd", "", ""); err != nil || len(targets) != 1 || targets[0].Item.ProviderSymbol != "AMZN.US" {
		t.Fatal(targets, err)
	}
	if feeds, err := db.Feeds(ctx, ""); err != nil || len(feeds) != 0 {
		t.Fatal(feeds, err)
	}
	listing, err := db.CreateListing(ctx, market.ListingInput{InstrumentID: id, Symbol: "AMZN", Exchange: "XNAS", Currency: "USD"})
	if err != nil {
		t.Fatal(err)
	}
	source.Enabled = new(false)
	if _, err := db.SaveFundamentalsSource(ctx, id, "eodhd", source); err != nil {
		t.Fatal(err)
	}
	price := market.SourceInput{ProviderSymbol: "AMZN.US", Interval: "DAILY"}
	if _, err := db.SavePriceSource(ctx, listing, "eodhd", price); err != nil {
		t.Fatal(err)
	}
	if targets, err := db.Targets(ctx, "eodhd", "", ""); err != nil || len(targets) != 0 {
		t.Fatal(targets, err)
	}
	if feeds, err := db.Feeds(ctx, ""); err != nil || len(feeds) != 1 {
		t.Fatal(feeds, err)
	}
	price.Interval = "DISABLED"
	if _, err := db.SavePriceSource(ctx, listing, "eodhd", price); err != nil {
		t.Fatal(err)
	}
	if targets, err := db.Targets(ctx, "sec", "", stock.ISIN); err != nil || len(targets) != 1 || targets[0].Item.ProviderSymbol != "" {
		t.Fatal(targets, err)
	}
	if rows, err := db.Instruments(ctx, market.CatalogFilter{ID: id}); err != nil || len(rows) != 1 || len(rows[0].Fundamentals) != 1 || rows[0].Fundamentals[0].Enabled {
		t.Fatal(rows, err)
	}
}

func TestMetadataCompletenessByProvider(t *testing.T) {
	db := isolated(t)
	stock := testInstruments()[0]
	stock.CountryCode = "US"
	stock.Organization = market.Organization{Name: "Example", CountryCode: "US", IndustryName: "Retail", SECCIK: "0000320193"}
	initialize(t, db, []market.Subscription{stock})
	check := func(scope string, want bool) {
		t.Helper()
		targets, err := db.Targets(t.Context(), scope, "", stock.ISIN)
		if err != nil || len(targets) != 1 || targets[0].MetadataComplete != want {
			t.Fatalf("%s: want complete=%t, targets=%+v err=%v", scope, want, targets, err)
		}
	}
	check("metadata_sec", true)
	check("metadata_eodhd", false)
	p := market.Profile{Name: stock.Name, SectorCode: "TECHNOLOGY", Organization: market.Organization{Name: "Example", Description: "text", Website: "https://example.org"}}
	if _, err := db.SaveMetadata(t.Context(), stock.ISIN, p, market.FillMissing); err != nil {
		t.Fatal(err)
	}
	check("metadata_eodhd", true)
	check("metadata_sec", true)
}
