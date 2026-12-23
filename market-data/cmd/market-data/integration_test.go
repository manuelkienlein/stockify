package main

import (
	"context"
	"errors"
	"fmt"
	"os"
	"strings"
	"testing"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/stdlib"

	"stockify/market-data/internal/collector"
	"stockify/market-data/internal/config"
	"stockify/market-data/internal/export"
	"stockify/market-data/internal/jobs"
	"stockify/market-data/internal/market"
	"stockify/market-data/internal/postgres"
)

type fakeProvider struct {
	close string
	calls int
}

func (p *fakeProvider) Prices(ctx context.Context, symbol string, from, to time.Time) ([]market.Price, error) {
	p.calls++
	return []market.Price{{Date: "2026-01-02", Open: "91", High: "100", Low: "90", Close: p.close, Volume: "0", AdjustedClose: "92.75"}}, nil
}

// Use an ephemeral schema and a dedicated test database, never DATABASE_URL.
func emptySchema(t testing.TB) *postgres.Store {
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
	return postgres.NewStore(db)
}

func isolated(t testing.TB) *postgres.Store {
	t.Helper()
	s := emptySchema(t)
	ctx := t.Context()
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

func TestPriceSyncCorrections(t *testing.T) {
	db := isolated(t)
	ctx := t.Context()

	initialize(t, db, testInstruments())
	listings, err := db.Listings(ctx, market.CatalogFilter{})
	if err != nil || len(listings) != 2 {
		t.Fatal(err, listings)
	}
	// A symbol assigned to a different listing cannot be moved.
	if _, err := db.SavePriceSource(ctx, listings[1].ID, "eodhd", market.SourceInput{ProviderSymbol: listings[0].Feeds[0].ProviderSymbol}); !errors.Is(err, market.ErrConflict) {
		t.Fatal("provider symbol moved between listings", err)
	}
	if targets, err := db.Targets(ctx, "eodhd", "", ""); err != nil || len(targets) != 0 {
		t.Fatal("price mapping implicitly enabled fundamentals", targets, err)
	}
	feeds, err := db.Feeds(ctx, "")
	if err != nil || len(feeds) != 2 {
		t.Fatal(feeds, err)
	}
	provider := &fakeProvider{close: "93.233456789012345678"}
	app := jobs.Service{
		Store:  db,
		Prices: collector.Collector{Provider: provider, Store: db, Schedule: config.Schedule{Concurrency: 2}},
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
		if _, err := db.SavePriceSource(ctx, l.ID, "eodhd", market.SourceInput{ProviderSymbol: l.Feeds[0].ProviderSymbol, Interval: "DISABLED"}); err != nil {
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
	var prices strings.Builder
	if err := export.Write(ctx, &prices, db, market.Filter{}, "prices.csv"); err != nil || !strings.Contains(prices.String(), "94.25,EODHD.AAPL.US") {
		t.Fatal(err, prices.String())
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

func TestQuotaRotation(t *testing.T) {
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
	// An empty quote response used a credit before the split request hit the limit.
	id, err := db.Start(ctx, reordered[0].ID)
	if err != nil {
		t.Fatal(err)
	}
	if err := db.FinishPrice(ctx, id, 0, market.ErrDailyLimit, true); err != nil {
		t.Fatal(err)
	}
	retried, err := db.Feeds(ctx, "")
	if err != nil || retried[0].ID != feeds[0].ID || retried[1].LastAttempt == nil {
		t.Fatal("completed price did not rotate", err, retried)
	}
}

type fakeFX struct{ rate string }

func (p *fakeFX) Rates(_ context.Context, _ []string, from, to time.Time) ([]market.Rate, error) {
	return []market.Rate{{Date: "2026-01-02", Base: "EUR", Quote: "USD", Rate: p.rate, Source: "ECB"}}, nil
}

func TestFXIntegration(t *testing.T) {
	db := isolated(t)
	ctx := t.Context()
	initialize(t, db, nil)
	provider := &fakeFX{rate: "1.25"}
	app := jobs.Service{Store: db, FX: collector.FX{Store: db, Provider: provider, Schedule: config.FXSchedule{InitialDays: 365}}}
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
	var rates strings.Builder
	if err := export.Write(ctx, &rates, db, market.Filter{}, "fx-rates.csv"); err != nil {
		t.Fatal(err)
	}
	const want = "base_currency,quote_currency,rate_date,rate,source\n" +
		"EUR,USD,2026-01-02,1.5,ECB\n"
	if got := rates.String(); got != want {
		t.Fatalf("unexpected FX CSV\ngot:  %q\nwant: %q", got, want)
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
	// Only the other listing changes. A delta must keep the same reference
	// currency and provider symbol as the full instrument catalog.
	feeds, err := db.Feeds(ctx, listings[1].Feeds[0].ProviderSymbol)
	if err != nil || len(feeds) != 1 {
		t.Fatal(feeds, err)
	}
	var checkpoint time.Time
	if err := db.QueryRow("SELECT clock_timestamp()").Scan(&checkpoint); err != nil {
		t.Fatal(err)
	}
	const day = "2026-01-02"
	if _, err := db.Save(ctx, feeds[0].ID, []market.Price{{Date: day, Close: "101"}}); err != nil {
		t.Fatal(err)
	}
	for _, filter := range []market.Filter{{From: day, To: day}, {UpdatedSince: &checkpoint}} {
		var delta []market.Subscription
		err = db.Catalog(ctx, filter, func(item market.Subscription) error { delta = append(delta, item); return nil })
		if err != nil || len(delta) != 1 || delta[0].ProviderSymbol != catalog[0].ProviderSymbol || delta[0].Currency != catalog[0].Currency {
			t.Fatal(filter, delta, err)
		}
	}
}

func TestSyncCatalogQuotes(t *testing.T) {
	db := isolated(t)
	ctx := t.Context()
	items := testInstruments()
	items[0].Metadata = market.Metadata{InstrumentFields: market.InstrumentFields{WKN: "865985"}, Organization: market.Organization{Name: "Test issuer"}}
	extra := items[0]
	extra.Exchange, extra.Currency, extra.Symbol, extra.ProviderSymbol = "XETR", "EUR", "APC", "APC.XETRA"
	initialize(t, db, append(items, extra))
	if _, err := db.ExecContext(ctx, `
        UPDATE price_feed SET last_success_at='2025-01-05T13:00:00Z' WHERE provider_symbol='AAPL.US';
        INSERT INTO daily_price(feed_id,trading_date,close,updated_at)
        SELECT id,DATE '2025-01-02',230,timestamptz '2025-01-02T22:00:00Z' FROM price_feed WHERE provider_symbol='AAPL.US'
        UNION ALL SELECT id,'2025-01-03',219.12,'2025-01-03T19:00:00Z' FROM price_feed WHERE provider_symbol='APC.XETRA';
    `); err != nil {
		t.Fatal(err)
	}
	catalog, err := db.SyncCatalog(ctx)
	if err != nil || len(catalog.Instruments) != 2 {
		t.Fatal(catalog, err)
	}
	amazon, apple := catalog.Instruments[0], catalog.Instruments[1]
	if amazon.LatestQuote != nil || amazon.LastPriceSync != nil || amazon.ActiveFeeds != 1 {
		t.Fatal(amazon)
	}
	q := apple.LatestQuote
	if apple.OrganizationID == nil || apple.WKN != "865985" || apple.Currency != "USD" || apple.Exchange != "XNAS" || apple.ActiveFeeds != 2 ||
		apple.LastPriceSync == nil || apple.LastPriceSync.UTC().Format(time.RFC3339) != "2025-01-05T13:00:00Z" ||
		q == nil || q.Date != "2025-01-03" || q.Close != "219.12" || q.Currency != "EUR" || q.Exchange != "XETR" ||
		q.Source != "EODHD.APC.XETRA" || q.UpdatedAt.UTC().Format(time.RFC3339) != "2025-01-03T19:00:00Z" {
		t.Fatal(apple, q)
	}
	// An equally recent manual quote takes precedence but is not a target for provider jobs.
	if _, err := db.ExecContext(ctx, `
        WITH manual AS (
            INSERT INTO price_feed(listing_id,provider,provider_symbol)
            SELECT id,'MANUAL',id::text FROM listing WHERE symbol='AAPL' RETURNING id
        )
        INSERT INTO daily_price(feed_id,trading_date,close) SELECT id,'2025-01-03',233 FROM manual;
        UPDATE price_feed SET enabled=false WHERE provider_symbol='APC.XETRA'`); err != nil {
		t.Fatal(err)
	}
	catalog, err = db.SyncCatalog(ctx)
	if err != nil || len(catalog.Instruments) != 2 {
		t.Fatal(catalog, err)
	}
	apple = catalog.Instruments[1]
	if apple.ActiveFeeds != 1 || apple.LatestQuote == nil || apple.LatestQuote.Source != "MANUAL" || apple.LatestQuote.Close != "233" {
		t.Fatal(apple, apple.LatestQuote)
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
	if _, err := db.SavePriceSource(ctx, list[0].ID, "eodhd", market.SourceInput{ProviderSymbol: "NEW.US"}); err != nil {
		t.Fatal(err)
	}
	for _, interval := range []string{"DISABLED", ""} {
		if _, err := db.SavePriceSource(ctx, list[0].ID, "eodhd", market.SourceInput{ProviderSymbol: a.ProviderSymbol, Interval: interval}); err != nil {
			t.Fatal(err)
		}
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

func TestSplitsAndRefreshIntegration(t *testing.T) {
	ctx := t.Context()
	db := isolated(t)
	initialize(t, db, testInstruments())
	feeds, err := db.Feeds(ctx, "AAPL.US")
	if err != nil || len(feeds) != 1 || feeds[0].ISIN != "US0378331005" {
		t.Fatal(feeds, err)
	}
	feed := feeds[0]
	if _, err := db.Save(ctx, feed.ID, []market.Price{
		{Date: "2020-08-28", Close: "500", AdjustedClose: "110"},
		{Date: "2020-08-31", Close: "125"},
	}); err != nil {
		t.Fatal(err)
	}
	var checkpoint time.Time
	if err := db.QueryRowContext(ctx, "SELECT clock_timestamp()").Scan(&checkpoint); err != nil {
		t.Fatal(err)
	}
	split := market.Split{ISIN: feed.ISIN, ExDate: "2020-08-31", NewUnits: 4, OldUnits: 1, Source: "EODHD"}
	reverse := market.Split{ISIN: feed.ISIN, ExDate: "2021-01-01", NewUnits: 1, OldUnits: 2, Source: "EODHD"}
	future := market.Split{ISIN: feed.ISIN, ExDate: "2100-01-01", NewUnits: 3, OldUnits: 2, Source: "EODHD"}
	for _, want := range []int{3, 0} {
		if n, err := db.SaveSplitCheck(ctx, feed.ISIN, time.Now().UTC(), []market.Split{split, reverse, future}); err != nil || n != want {
			t.Fatal(n, err)
		}
	}
	conflict := split
	conflict.NewUnits = 3
	extra := split
	extra.ExDate = "2019-01-02"
	if _, err := db.SaveSplitCheck(ctx, feed.ISIN, time.Now().UTC(), []market.Split{extra, conflict}); !errors.Is(err, market.ErrConflict) {
		t.Fatal(err)
	}
	var rows []market.Quote
	if err := db.Quotes(ctx, market.Filter{ISIN: feed.ISIN}, func(q market.Quote) error { rows = append(rows, q); return nil }); err != nil || len(rows) != 2 ||
		rows[0].Close != "500" || rows[0].AdjustedClose != "110" || rows[0].SplitAdjustedClose != "250" || rows[1].SplitAdjustedClose != "250" {
		t.Fatal(rows, err)
	}
	var delta []market.Subscription
	if err := db.Catalog(ctx, market.Filter{UpdatedSince: &checkpoint}, func(i market.Subscription) error { delta = append(delta, i); return nil }); err != nil || len(delta) != 1 || delta[0].ISIN != feed.ISIN {
		t.Fatal(delta, err)
	}
	days, err := db.RefreshWindow(ctx, feed.ID, time.Now().UTC())
	if err != nil || len(days) != 2 || days[1].Format(time.DateOnly) != "2020-08-28" || days[0].Format(time.DateOnly) != "2020-08-31" {
		t.Fatal(days, err)
	}
	if err := db.AdvanceRefresh(ctx, feed.ID, days[1], true); err != nil {
		t.Fatal(err)
	}
	if pending, err := db.RefreshWindow(ctx, feed.ID, time.Now().UTC()); err != nil || len(pending) > 0 {
		t.Fatal("future event triggered refresh", pending, err)
	}
	// A dividend restatement in the overlap also invalidates older provider values.
	if _, err := db.Save(ctx, feed.ID, []market.Price{{Date: "2020-08-31", Close: "125", AdjustedClose: "110"}}); err != nil {
		t.Fatal(err)
	}
	if _, err := db.Save(ctx, feed.ID, []market.Price{{Date: "2020-08-31", Close: "125", AdjustedClose: "109"}}); err != nil {
		t.Fatal(err)
	}
	if pending, err := db.RefreshWindow(ctx, feed.ID, time.Now().UTC()); err != nil || len(pending) != 1 || pending[0].Format(time.DateOnly) != "2020-08-28" {
		t.Fatal("missing restatement", pending, err)
	}
	var splits strings.Builder
	if err := export.Write(ctx, &splits, db, market.Filter{ISIN: feed.ISIN, To: "2020-12-31"}, "splits.csv"); err != nil {
		t.Fatal(err)
	}
	if got := splits.String(); got != "isin,ex_date,new_units,old_units,source\nUS0378331005,2020-08-31,4,1,EODHD\n" {
		t.Fatal(got)
	}
}

func TestSplitChangesJSONDeltaWithoutRevisingRawPrices(t *testing.T) {
	ctx := t.Context()
	db := isolated(t)
	initialize(t, db, testInstruments())
	feeds, err := db.Feeds(ctx, "AAPL.US")
	if err != nil || len(feeds) != 1 {
		t.Fatal(feeds, err)
	}
	f := feeds[0]
	if _, err := db.Save(ctx, f.ID, []market.Price{
		{Date: "2020-08-28", Close: "500"}, {Date: "2020-08-31", Close: "125"},
	}); err != nil {
		t.Fatal(err)
	}
	if _, err := db.ExecContext(ctx, "UPDATE daily_price SET updated_at='2020-09-01T00:00:00Z'"); err != nil {
		t.Fatal(err)
	}
	if _, err := db.SaveSplitCheck(ctx, f.ISIN, time.Now().UTC(), []market.Split{
		{ISIN: f.ISIN, ExDate: "2020-08-31", NewUnits: 4, OldUnits: 1, Source: "MANUAL"},
		{ISIN: f.ISIN, ExDate: "2100-01-01", NewUnits: 2, OldUnits: 1, Source: "MANUAL"},
	}); err == nil {
		t.Fatal("provider path accepted manual splits")
	}
	events := []market.Split{
		{ISIN: f.ISIN, ExDate: "2020-08-31", NewUnits: 4, OldUnits: 1, Source: "EODHD"},
		{ISIN: f.ISIN, ExDate: "2100-01-01", NewUnits: 2, OldUnits: 1, Source: "EODHD"},
	}
	if n, err := db.SaveSplitCheck(ctx, f.ISIN, time.Now().UTC(), events); err != nil || n != 2 {
		t.Fatal(n, err)
	}
	since, _ := market.Date("2021-01-01")
	filter := market.Filter{ISIN: f.ISIN, UpdatedSince: &since}
	for _, latest := range []bool{false, true} {
		var got []market.Quote
		q := filter
		q.Latest = latest
		if err := db.Quotes(ctx, q, func(v market.Quote) error { got = append(got, v); return nil }); err != nil {
			t.Fatal(err)
		}
		if len(got) != 1 || got[0].Date != "2020-08-28" || got[0].Close != "500" || got[0].SplitAdjustedClose != "125" || got[0].Updated.Before(since) {
			t.Fatalf("latest=%v delta=%+v", latest, got)
		}
	}
	var raw strings.Builder
	if err := export.Write(ctx, &raw, db, filter, "prices.csv"); err != nil || strings.Count(raw.String(), "\n") != 1 {
		t.Fatalf("unexpected raw price revision: %s (%v)", raw.String(), err)
	}
	// An event entered ahead of time also takes effect on its ex-date at UTC midnight.
	if _, err := db.ExecContext(ctx, `UPDATE corporate_action SET ex_date=CURRENT_DATE,updated_at=CURRENT_DATE-10 WHERE ex_date='2100-01-01'`); err != nil {
		t.Fatal(err)
	}
	if _, err := db.ExecContext(ctx, "UPDATE corporate_action SET updated_at='2020-08-31' WHERE ex_date='2020-08-31'"); err != nil {
		t.Fatal(err)
	}
	if err := db.QueryRowContext(ctx, "SELECT CURRENT_DATE::timestamptz").Scan(&since); err != nil {
		t.Fatal(err)
	}
	var count int
	if err := db.Quotes(ctx, filter, func(v market.Quote) error {
		count++
		if !v.Updated.Equal(since) || v.SplitAdjustedClose != "62.5" {
			t.Errorf("ex-date revision: %+v", v)
		}
		return nil
	}); err != nil || count != 2 {
		t.Fatal(count, err)
	}
}
