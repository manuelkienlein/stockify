package main

import (
	"compress/gzip"
	"context"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/stdlib"

	"stockify/market-data/internal/archive"
	"stockify/market-data/internal/collector"
	"stockify/market-data/internal/config"
	"stockify/market-data/internal/jobs"
	"stockify/market-data/internal/market"
	"stockify/market-data/internal/postgres"
)

type fakeProvider struct {
	close string
	calls int
}

func (p *fakeProvider) Prices(ctx context.Context, symbol string, from, to time.Time) ([]market.Price, []byte, error) {
	p.calls++
	return []market.Price{{Date: "2026-01-02", Open: "91", High: "100", Low: "90", Close: p.close, Volume: "0", AdjustedClose: "92.75"}}, []byte("[]"), nil
}

// Use an ephemeral schema and a dedicated test database, never DATABASE_URL.
func isolated(t *testing.T) *postgres.Store {
	t.Helper()
	dsn := os.Getenv("TEST_DATABASE_URL")
	if dsn == "" {
		t.Skip("set TEST_DATABASE_URL to run PostgreSQL integration tests")
	}
	ctx := t.Context()
	cfg, err := pgx.ParseConfig(dsn)
	if err != nil {
		t.Fatal("invalid TEST_DATABASE_URL")
	}
	schema := fmt.Sprintf("market_test_%d", time.Now().UnixNano())
	admin := stdlib.OpenDB(*cfg)
	t.Cleanup(func() { admin.Close() })
	if _, err := admin.ExecContext(ctx, "CREATE SCHEMA "+schema); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() {
		if _, err := admin.Exec("DROP SCHEMA " + schema + " CASCADE"); err != nil {
			t.Error(err)
		}
	})
	db := stdlib.OpenDB(*cfg, stdlib.OptionAfterConnect(func(ctx context.Context, c *pgx.Conn) error {
		_, err := c.Exec(ctx, "SET search_path TO "+schema+"; SET TIME ZONE 'UTC'")
		return err
	}))
	t.Cleanup(func() { db.Close() })
	s := postgres.NewStore(db)
	if err := s.Exclusive(ctx, func() error { return s.Migrate(ctx) }); err != nil {
		t.Fatal(err)
	}
	if err := s.Migrate(ctx); err != nil {
		t.Fatal(err)
	}
	return s
}

func testInstruments() []market.Subscription {
	return []market.Subscription{
		{ISIN: "US0378331005", Name: "Apple", Kind: "STOCK", Symbol: "AAPL", Exchange: "XNAS", Currency: "USD", Provider: "eodhd", ProviderSymbol: "AAPL.US"},
		{ISIN: "US0231351067", Name: "Amazon", Kind: "STOCK", Symbol: "AMZN", Exchange: "XNAS", Currency: "USD", Provider: "eodhd", ProviderSymbol: "AMZN.US"},
	}
}

func initialize(t *testing.T, db *postgres.Store, items []market.Subscription) {
	t.Helper()
	err := db.Initialize(t.Context(), func(empty bool) (market.Seed, error) {
		if !empty {
			t.Fatal("expected an empty catalog")
		}
		return market.Seed{Instruments: items, Currencies: []market.Currency{{Code: "USD", FXEnabled: true}}}, nil
	})
	if err != nil {
		t.Fatal(err)
	}
}

func listingInput(l market.Listing) market.ListingInput {
	return market.ListingInput{InstrumentID: l.InstrumentID, Symbol: l.Symbol, Exchange: l.Exchange, Currency: l.Currency, ProviderSymbol: l.Feeds[0].ProviderSymbol, Enabled: new(l.Feeds[0].Enabled)}
}

func TestPriceSyncCorrectionsAndArchive(t *testing.T) {
	db := isolated(t)
	ctx := t.Context()

	initialize(t, db, testInstruments())
	listings, err := db.Listings(ctx, market.CatalogFilter{})
	if err != nil || len(listings) != 2 {
		t.Fatal(err, listings)
	}
	wrong := listingInput(listings[0])
	wrong.Exchange = "XTST"
	if _, err := db.SaveListing(ctx, 0, wrong); !errors.Is(err, market.ErrConflict) {
		t.Fatal("provider symbol moved between listings", err)
	}
	feeds, err := db.Feeds(ctx, "")
	if err != nil || len(feeds) != 2 {
		t.Fatal(feeds, err)
	}
	provider := &fakeProvider{close: "93.233456789012345678"}
	dir := t.TempDir()
	target, err := archive.Open(ctx, config.Archive{Storage: "filesystem", Path: dir})
	if err != nil {
		t.Fatal(err)
	}
	app := jobs.Service{
		Store:   db,
		Prices:  collector.Collector{Provider: provider, Store: db, Schedule: config.Schedule{Concurrency: 2}},
		Archive: &archive.Writer{Target: target, Store: db},
	}
	day, _ := market.Date("2026-01-02")
	req := collector.Request{Symbol: "AAPL.US", From: day, To: day}
	for _, expected := range []int{1, 0, 1} {
		if provider.calls == 2 {
			provider.close = "94.25"
		}
		if err := app.Sync(ctx, jobs.Selection{Prices: true}, req); err != nil {
			t.Fatal(err)
		}
		var changed int
		if err := db.QueryRow("SELECT rows_written FROM sync_run WHERE status='ok' ORDER BY id DESC LIMIT 1").Scan(&changed); err != nil || changed != expected {
			t.Fatal(err, changed)
		}
	}
	for _, l := range listings {
		if l.Symbol == "AAPL" {
			if err := db.DeleteListing(ctx, l.ID); !errors.Is(err, market.ErrConflict) {
				t.Fatal("deleted used listing", err)
			}
		}
		input := listingInput(l)
		input.Enabled = new(false)
		if _, err := db.SaveListing(ctx, l.ID, input); err != nil {
			t.Fatal(err)
		}
	}
	remaining, err := db.Feeds(ctx, "")
	if err != nil || len(remaining) > 0 {
		t.Fatal(err, remaining)
	}
	rows := []market.Quote{}
	err = db.Quotes(ctx, market.Filter{ISIN: "US0378331005", From: "2026-01-02", To: "2026-01-02"}, func(q market.Quote) error { rows = append(rows, q); return nil })
	if err != nil || len(rows) != 1 || rows[0].Close != "94.25" || rows[0].Volume != "0" || rows[0].AdjustedClose != "92.75" {
		t.Fatal(rows, err)
	}
	// Historical prices still need an instrument after its feed was disabled.
	since := rows[0].Updated.Add(time.Second)
	for _, tc := range []struct {
		filter market.Filter
		want   int
	}{
		{market.Filter{}, 2},
		{market.Filter{From: "2026-01-02", To: "2026-01-02"}, 1},
		{market.Filter{To: "2026-01-01"}, 0},
		{market.Filter{UpdatedSince: &since}, 0},
	} {
		count := 0
		err := db.Catalog(ctx, tc.filter, func(i market.Subscription) error {
			count++
			if (i.ISIN != rows[0].ISIN && i.Symbol != "AMZN") || i.Kind != "STOCK" || i.ProviderSymbol != "" || i.Currency != "USD" {
				t.Error(i)
			}
			return nil
		})
		if err != nil || count != tc.want {
			t.Error(tc.filter, count, err)
		}
	}
	file, err := os.Open(filepath.Join(dir, "prices", "EODHD.AAPL.US", "2026.csv.gz"))
	if err != nil {
		t.Fatal(err)
	}
	defer file.Close()
	rdr, err := gzip.NewReader(file)
	if err != nil {
		t.Fatal(err)
	}
	defer rdr.Close()
	b, err := io.ReadAll(rdr)
	if err != nil || !strings.Contains(string(b), "94.25,EODHD.AAPL.US") {
		t.Fatal(err, string(b))
	}
}

func TestQuota(t *testing.T) {
	store := isolated(t)
	ctx := t.Context()
	if d, err := store.Reserve(ctx, 2, 1, 1); d != 0 || err != nil {
		t.Fatal(d, err)
	}
	if d, err := store.Reserve(ctx, 2, 1, 1); d <= 0 || err != nil {
		t.Fatal(d, err)
	}
	if _, err := store.Reserve(ctx, 1, 1, 1); !errors.Is(err, market.ErrDailyLimit) {
		t.Fatal(err)
	}
	if err := store.Block(ctx, time.Now().Add(time.Hour)); err != nil {
		t.Fatal(err)
	}
	if _, err := store.Reserve(ctx, 5, 10, 1); !errors.Is(err, market.ErrBlocked) {
		t.Fatal(err)
	}
}

type failedArchive struct{}

func (failedArchive) Put(context.Context, string, []byte) error { return errors.New("unavailable") }

func TestArchiveRetryAndQuotaRotation(t *testing.T) {
	db := isolated(t)
	ctx := t.Context()
	initialize(t, db, testInstruments())
	feeds, err := db.Feeds(ctx, "")
	if err != nil || len(feeds) != 2 {
		t.Fatal(feeds, err)
	}
	for n, feed := range feeds {
		id, err := db.Start(ctx, feed.ID)
		if err != nil {
			t.Fatal(err)
		}
		var cause error
		if n == 1 {
			cause = market.ErrDailyLimit
		}
		if err := db.Finish(ctx, id, 0, cause); err != nil {
			t.Fatal(err)
		}
	}
	reordered, err := db.Feeds(ctx, "")
	if err != nil || reordered[0] != feeds[1] {
		t.Fatal("skipped feed must be retried first", err)
	}
	writer := archive.Writer{Target: failedArchive{}, Store: db, Destination: "test"}
	if err := writer.Refresh(ctx, false); err != nil {
		t.Fatal(err)
	}
	if _, err := db.Save(ctx, feeds[0].ID, []market.Price{{Date: "2026-03-03", Close: "123.45"}}); err != nil {
		t.Fatal(err)
	}
	if err := writer.Refresh(ctx, false); err == nil {
		t.Fatal("failed archive reported success")
	}
	dir := t.TempDir()
	writer.Target, err = archive.Open(ctx, config.Archive{Storage: "filesystem", Path: dir})
	if err != nil {
		t.Fatal(err)
	}
	if err := writer.Refresh(ctx, false); err != nil {
		t.Fatal(err)
	}
	if _, err := os.Stat(filepath.Join(dir, "prices", "EODHD.AAPL.US", "2026.csv.gz")); err != nil {
		t.Fatal(err)
	}
}

type fakeFX struct{ rate string }

func (p *fakeFX) Rates(_ context.Context, _ []string, from, to time.Time) ([]market.Rate, []byte, error) {
	return []market.Rate{{Date: "2026-01-02", Base: "EUR", Quote: "USD", Rate: p.rate, Source: "ECB"}}, nil, nil
}

func TestFXIntegration(t *testing.T) {
	db := isolated(t)
	ctx := t.Context()
	initialize(t, db, nil)
	provider := &fakeFX{rate: "1.25"}
	dir := t.TempDir()
	target, err := archive.Open(ctx, config.Archive{Storage: "filesystem", Path: dir})
	if err != nil {
		t.Fatal(err)
	}
	app := jobs.Service{Store: db, FX: collector.FX{Store: db, Provider: provider, Schedule: config.FXSchedule{InitialDays: 365}}, Archive: &archive.Writer{Target: target, Store: db}}
	day, _ := market.Date("2026-01-02")
	req := collector.Request{From: day, To: day}
	for n, want := range []int{1, 0, 1} {
		if n == 2 {
			provider.rate = "1.5"
		}
		if err := app.Sync(ctx, jobs.Selection{FX: true}, req); err != nil {
			t.Fatal(err)
		}
		var count int
		if err := db.QueryRow("SELECT rows_written FROM sync_run WHERE dataset='fx' AND status='ok' AND feed_id IS NULL ORDER BY id DESC LIMIT 1").Scan(&count); err != nil || count != want {
			t.Fatal(count, err)
		}
	}
	last, err := db.LastRates(ctx)
	if err != nil || !last["USD"].Equal(day) {
		t.Fatal(last, err)
	}
	file, err := os.Open(filepath.Join(dir, "fx", "ECB", "2026.csv.gz"))
	if err != nil {
		t.Fatal(err)
	}
	defer file.Close()
	rdr, err := gzip.NewReader(file)
	if err != nil {
		t.Fatal(err)
	}
	defer rdr.Close()
	b, err := io.ReadAll(rdr)
	if err != nil {
		t.Fatal(err)
	}
	// The archive exports the corrected ECB rate as EUR per USD.
	const want = "base_currency,quote_currency,rate_date,rate,source\n" +
		"USD,EUR,2026-01-02,0.666666666666666667,ECB\n"
	if got := string(b); got != want {
		t.Fatalf("unexpected FX archive CSV\ngot:  %q\nwant: %q", got, want)
	}
	id, err := db.StartFX(ctx)
	if err != nil {
		t.Fatal(err)
	}
	if err := db.Recover(ctx); err != nil {
		t.Fatal(err)
	}
	var status string
	if err := db.QueryRow("SELECT status FROM sync_run WHERE id=$1", id).Scan(&status); err != nil || status != "failed" {
		t.Error(status, err)
	}
}

func TestSeveralListings(t *testing.T) {
	db := isolated(t)
	ctx := t.Context()
	items := testInstruments()
	items[0].Kind = "ETF"
	extra := items[0]
	extra.Exchange, extra.Currency, extra.Symbol, extra.ProviderSymbol = "XETR", "EUR", "APC", "APC.XETRA"
	initialize(t, db, append(items, extra))
	listings, err := db.Listings(ctx, market.CatalogFilter{Key: items[0].ISIN})
	if err != nil || len(listings) != 2 || listings[0].InstrumentID != listings[1].InstrumentID {
		t.Fatal(listings, err)
	}
	// Multiple listings must export just one instrument before its first price.
	var catalog []market.Subscription
	err = db.Catalog(ctx, market.Filter{ISIN: items[0].ISIN}, func(i market.Subscription) error {
		catalog = append(catalog, i)
		return nil
	})
	if err != nil || len(catalog) != 1 || catalog[0].ISIN != items[0].ISIN || catalog[0].Kind != "ETF" || catalog[0].Symbol != listings[0].Symbol || catalog[0].Currency != listings[0].Currency {
		t.Fatal(catalog, err)
	}
}

func TestStoredProfiles(t *testing.T) {
	ctx := t.Context()
	db := isolated(t)
	items := testInstruments()
	a, b := items[0], items[1]
	a.Metadata = market.Metadata{InstrumentFields: market.InstrumentFields{CountryCode: "US", SectorCode: "TECHNOLOGY", Description: "Common stock"},
		Organization: market.Organization{Name: "Test issuer", SECCIK: "0000000123", IndustryName: "Software",
			CountryCode: "US", Description: "Company, Inc.", Website: "https://example.test/"}}
	b.Metadata = a.Metadata
	fund := market.Subscription{ISIN: "DE0000000123", Name: "Fund", Kind: "ETF", Exchange: "XETR", Symbol: "FND",
		Currency: "EUR", Provider: "eodhd", ProviderSymbol: "FND.XETRA",
		Metadata: market.Metadata{InstrumentFields: market.InstrumentFields{CountryCode: "DE", Benchmark: "World", ExpenseRatioPct: "0.12345", Distribution: "ACCUMULATING", Replication: "Physical"}}}
	initialize(t, db, []market.Subscription{a, b, fund})
	issuers, err := db.Organizations(ctx, market.CatalogFilter{})
	if err != nil || len(issuers) != 1 || issuers[0].ID == 0 {
		t.Fatal(issuers, err)
	}
	issuer := issuers[0]
	for _, i := range []market.Subscription{a, b} {
		rows, err := db.Instruments(ctx, market.CatalogFilter{Key: i.ISIN})
		if err != nil || len(rows) != 1 || rows[0].Organization != issuer || rows[0].Description != i.Description {
			t.Fatal(rows, err)
		}
	}
	rows, err := db.Instruments(ctx, market.CatalogFilter{Key: fund.ISIN})
	if err != nil || len(rows) != 1 || rows[0].Metadata != fund.Metadata {
		t.Fatal(rows, err)
	}
	// A conflicting CIK or name must leave the existing profile and feeds alone.
	for _, change := range []market.Organization{{Name: "Different issuer", SECCIK: issuer.SECCIK}, {Name: issuer.Name, SECCIK: "0000000456"}} {
		if _, err := db.SaveOrganization(ctx, 0, change); !errors.Is(err, market.ErrConflict) {
			t.Fatal("accepted conflicting issuer", err)
		}
	}
	if feeds, err := db.Feeds(ctx, ""); err != nil || len(feeds) != 3 {
		t.Fatal(feeds, err)
	}
	issuer.Description = "Updated profile"
	if _, err := db.SaveOrganization(ctx, issuer.ID, issuer); err != nil {
		t.Fatal(err)
	}
	list, err := db.Listings(ctx, market.CatalogFilter{Key: a.ISIN})
	if err != nil || len(list) != 1 {
		t.Fatal(list, err)
	}
	input := listingInput(list[0])
	input.ProviderSymbol = "NEW.US"
	if _, err := db.SaveListing(ctx, list[0].ID, input); err != nil {
		t.Fatal(err)
	}
	orgs, err := db.Organizations(ctx, market.CatalogFilter{Key: b.ISIN, ID: issuer.ID})
	if err != nil || len(orgs) != 1 || orgs[0].Description != issuer.Description {
		t.Fatal(orgs, err)
	}
	list, err = db.Listings(ctx, market.CatalogFilter{Key: a.ISIN})
	if err != nil || len(list) != 1 || len(list[0].Feeds) != 2 || list[0].Feeds[0].ProviderSymbol != "NEW.US" || !list[0].Feeds[0].Enabled || list[0].Feeds[1].Enabled {
		t.Fatal(list, err)
	}
}
