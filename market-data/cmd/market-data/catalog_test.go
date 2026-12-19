package main

import (
	"context"
	"errors"
	"slices"
	"testing"
	"time"

	"stockify/market-data/internal/collector"
	"stockify/market-data/internal/config"
	"stockify/market-data/internal/jobs"
	"stockify/market-data/internal/market"
)

func TestSeedOnce(t *testing.T) {
	ctx := t.Context()
	db := isolated(t)
	// A failure after the first write rolls back both the data and the marker.
	err := db.Initialize(ctx, func(bool) (market.Seed, error) {
		return market.Seed{Currencies: []market.Currency{{Code: "USD"}, {Code: "EUR", FXEnabled: true}}}, nil
	})
	if err == nil {
		t.Fatal("invalid seed accepted")
	}
	if items, err := db.Currencies(ctx, "USD"); err != nil || len(items) != 0 {
		t.Fatal("partial seed", items, err)
	}
	initialize(t, db, testInstruments()[:1])
	listings, err := db.Listings(ctx, market.CatalogFilter{})
	if err != nil || len(listings) != 1 {
		t.Fatal(listings, err)
	}
	l := listings[0]
	if err := db.DeleteListing(ctx, l.ID); err != nil {
		t.Fatal(err)
	}
	if err := db.DeleteInstrument(ctx, l.InstrumentID); err != nil {
		t.Fatal(err)
	}
	if err := db.DeleteCurrency(ctx, "USD"); err != nil {
		t.Fatal(err)
	}
	if err := db.Migrate(ctx); err != nil {
		t.Fatal(err)
	}
	if err := db.Initialize(ctx, func(bool) (market.Seed, error) {
		return market.Seed{}, errors.New("read the seed files after initialization")
	}); err != nil {
		t.Fatal(err)
	}
	if rows, err := db.Instruments(ctx, market.CatalogFilter{}); err != nil || len(rows) != 0 {
		t.Fatal(rows, err)
	}
	if rows, err := db.Currencies(ctx, "USD"); err != nil || len(rows) != 0 {
		t.Fatal(rows, err)
	}
}

func TestScheduledPricesIncludeSeededCoins(t *testing.T) {
	ctx := t.Context()
	db := isolated(t)
	if err := db.Initialize(ctx, func(include bool) (market.Seed, error) {
		return config.LoadSeed("../../init", include)
	}); err != nil {
		t.Fatal(err)
	}
	app := jobs.Service{
		Store: db,
		Prices: collector.Collector{
			Provider: &fakeProvider{close: "93"},
			Schedule: config.Schedule{Concurrency: 1},
		},
	}
	day, _ := market.Date("2026-01-02")
	job := app.Requests(jobs.Selection{Prices: true}, collector.Request{From: day, To: day}, "cron")[0]
	if err := app.Execute(ctx, job); err != nil {
		t.Fatal(err)
	}
	for _, code := range []string{"BTC", "ETH"} {
		var quotes []market.Quote
		err := db.Quotes(ctx, market.Filter{AssetCode: code}, func(q market.Quote) error {
			quotes = append(quotes, q)
			return nil
		})
		if err != nil || len(quotes) != 1 || quotes[0].Source != "EODHD."+code+"-USD.CC" || quotes[0].Currency != "USD" {
			t.Fatal(code, quotes, err)
		}
	}
}

func TestSeedPreservesExistingInstruments(t *testing.T) {
	ctx := t.Context()
	db := isolated(t)
	if _, err := db.ExecContext(ctx, "INSERT INTO instrument(isin,name) VALUES('US0231351067','Edited')"); err != nil {
		t.Fatal(err)
	}
	err := db.Initialize(ctx, func(include bool) (market.Seed, error) {
		if include {
			t.Fatal("requested instruments for an existing database")
		}
		return market.Seed{Currencies: []market.Currency{{Code: "CHF", FXEnabled: true}}}, nil
	})
	if err != nil {
		t.Fatal(err)
	}
	if rows, err := db.Instruments(ctx, market.CatalogFilter{}); err != nil || len(rows) != 1 || rows[0].Name != "Edited" {
		t.Fatal(rows, err)
	}
	if rows, err := db.Currencies(ctx, "CHF"); err != nil || len(rows) != 1 || !rows[0].FXEnabled {
		t.Fatal(rows, err)
	}
}

type currencyRecorder struct{ requests [][]string }

func (p *currencyRecorder) Rates(_ context.Context, codes []string, _, _ time.Time) ([]market.Rate, error) {
	p.requests = append(p.requests, codes)
	return nil, nil
}

func TestCatalogChangesAffectNextSync(t *testing.T) {
	ctx := t.Context()
	db := isolated(t)
	initialize(t, db, nil)
	recorder := new(currencyRecorder)
	fx := collector.FX{Store: db, Provider: recorder, Schedule: config.FXSchedule{InitialDays: 1}}
	if err := fx.Sync(ctx, collector.Request{}); err != nil {
		t.Fatal(err)
	}
	if err := db.SaveCurrency(ctx, false, market.Currency{Code: "USD"}); err != nil {
		t.Fatal(err)
	}
	if err := fx.Sync(ctx, collector.Request{}); err != nil {
		t.Fatal(err)
	}
	if err := db.SaveCurrency(ctx, true, market.Currency{Code: "CAD", FXEnabled: true}); err != nil {
		t.Fatal(err)
	}
	if err := fx.Sync(ctx, collector.Request{}); err != nil {
		t.Fatal(err)
	}
	if len(recorder.requests) != 2 || !slices.Equal(recorder.requests[0], []string{"USD"}) || !slices.Equal(recorder.requests[1], []string{"CAD"}) {
		t.Fatal(recorder.requests)
	}

	org, err := db.SaveOrganization(ctx, 0, market.Organization{Name: "Issuer"})
	if err != nil {
		t.Fatal(err)
	}
	if rows, err := db.Organizations(ctx, market.CatalogFilter{ID: org}); err != nil || len(rows) != 1 {
		t.Fatal(rows, err)
	}
	input := market.InstrumentInput{ISIN: "US0231351067", Name: "Amazon", Kind: "STOCK", OrganizationID: org}
	id, err := db.SaveInstrument(ctx, 0, input)
	if err != nil {
		t.Fatal(err)
	}
	listing := market.ListingInput{InstrumentID: id, Symbol: "AMZN", Exchange: "XNAS", Currency: "USD"}
	lid, err := db.CreateListing(ctx, listing)
	if err != nil {
		t.Fatal(err)
	}
	if err := db.DeleteOrganization(ctx, org); !errors.Is(err, market.ErrConflict) {
		t.Fatal(err)
	}
	if _, err := db.SavePriceSource(ctx, lid, "eodhd", market.SourceInput{ProviderSymbol: "AMZN.US"}); err != nil {
		t.Fatal(err)
	}
	if err := db.DeleteCurrency(ctx, "USD"); !errors.Is(err, market.ErrConflict) {
		t.Fatal(err)
	}
	if err := db.DeleteInstrument(ctx, id); !errors.Is(err, market.ErrConflict) {
		t.Fatal(err)
	}
	if err := db.Exclusive(ctx, func() error { return db.DeleteListing(ctx, lid) }); !errors.Is(err, market.ErrBusy) {
		t.Fatal(err)
	}
	if targets, err := db.Targets(ctx, "sec", "AMZN.US", ""); err != nil || len(targets) != 1 || targets[0].Item.ISIN != input.ISIN {
		t.Fatal(targets, err)
	}
	provider := &fakeProvider{close: "93"}
	prices := collector.Collector{Store: db, Provider: provider, Schedule: config.Schedule{InitialDays: 1, Concurrency: 1}}
	if err := prices.Sync(ctx, collector.Request{Symbol: "AMZN.US"}); err != nil || provider.calls != 1 {
		t.Fatal(err)
	}
	if _, err := db.SavePriceSource(ctx, lid, "eodhd", market.SourceInput{ProviderSymbol: "AMZN.US", Interval: "DISABLED"}); err != nil {
		t.Fatal(err)
	}
	if err := prices.Sync(ctx, collector.Request{}); err != nil || provider.calls != 1 {
		t.Fatal(err)
	}
	if targets, err := db.Targets(ctx, "sec", "AMZN.US", ""); err != nil || len(targets) != 0 {
		t.Fatal(targets, err)
	}
}

func TestCatalogDeltaWithoutPrices(t *testing.T) {
	ctx := t.Context()
	db := isolated(t)
	items := testInstruments()
	company := market.Organization{Name: "Shared issuer"}
	for i := range items {
		items[i].Organization = company
	}
	initialize(t, db, items)
	instruments, err := db.Instruments(ctx, market.CatalogFilter{Key: items[0].ISIN})
	if err != nil || len(instruments) != 1 {
		t.Fatal(instruments, err)
	}
	stock := instruments[0]
	var since time.Time
	checkpoint := func() {
		t.Helper()
		if err := db.QueryRow("SELECT clock_timestamp()").Scan(&since); err != nil {
			t.Fatal(err)
		}
	}
	check := func(want int) {
		t.Helper()
		var got []market.Subscription
		if err := db.Catalog(ctx, market.Filter{UpdatedSince: &since}, func(i market.Subscription) error { got = append(got, i); return nil }); err != nil || len(got) != want {
			t.Fatal(got, err)
		}
		checkpoint()
	}
	checkpoint()
	check(0)
	if _, err := db.SaveInstrument(ctx, stock.ID, market.InstrumentInput{ISIN: stock.ISIN, Name: "Edited", Kind: "STOCK", OrganizationID: stock.Organization.ID}); err != nil {
		t.Fatal(err)
	}
	check(1)
	company.Description = "New issuer profile"
	if _, err := db.SaveOrganization(ctx, stock.Organization.ID, company); err != nil {
		t.Fatal(err)
	}
	check(2)
	d := market.Fundamentals{Profile: market.Profile{Organization: market.Organization{Name: company.Name, IndustryName: "Retail"}}}
	for _, want := range []int{2, 0} {
		if _, err := db.SaveMetadata(ctx, items[0].ISIN, d.Profile, market.FillMissing); err != nil {
			t.Fatal(err)
		}
		check(want)
	}
	listings, err := db.Listings(ctx, market.CatalogFilter{Key: stock.ISIN})
	if err != nil || len(listings) != 1 {
		t.Fatal(listings, err)
	}
	if _, err := db.SavePriceSource(ctx, listings[0].ID, "eodhd", market.SourceInput{ProviderSymbol: "NEW.US", Interval: "DAILY"}); err != nil {
		t.Fatal(err)
	}
	check(1)
}

func TestCryptoFeedAndPriceIntegrity(t *testing.T) {
	ctx := t.Context()
	db := isolated(t)
	initialize(t, db, []market.Subscription{{AssetCode: "BTC", Name: "Bitcoin", Kind: "CRYPTO", Symbol: "BTC", Exchange: "XOFF", Currency: "USD", Provider: "eodhd", ProviderSymbol: "BTC-USD.CC"}})
	listings, err := db.Listings(ctx, market.CatalogFilter{Key: "crypto:BTC"})
	if err != nil || len(listings) != 1 {
		t.Fatal(listings, err)
	}
	for _, symbol := range []string{"BTC-EUR.CC", "ETH-USD.CC", "BTC.US"} {
		_, err := db.SavePriceSource(ctx, listings[0].ID, "eodhd", market.SourceInput{ProviderSymbol: symbol})
		if !errors.Is(err, market.ErrInvalid) {
			t.Fatal(symbol, err)
		}
	}
	if _, err := db.ExecContext(ctx, `INSERT INTO price_feed(listing_id,provider,provider_symbol)
        VALUES($1,'EODHD','OTHER.US')`, listings[0].ID); err == nil {
		t.Fatal("duplicate active provider accepted")
	}
	for _, value := range []string{"NaN", "Infinity", "1e20", "0.0000000000000000001"} {
		if _, err := db.ExecContext(ctx, `INSERT INTO daily_price(feed_id,trading_date,close)
            SELECT id,'2025-01-03',$1::text::numeric FROM price_feed`, value); err == nil {
			t.Fatal(value)
		}
	}
	if _, err := db.ExecContext(ctx, `INSERT INTO daily_price(feed_id,trading_date,close)
        SELECT id,'2025-01-03',0.000000000000000001 FROM price_feed`); err != nil {
		t.Fatal(err)
	}
}

// Use -bench=CatalogDelta -benchtime=1x on the disposable integration DB.
// Loading one million daily observations is deliberately outside the timer.
func BenchmarkCatalogDelta(b *testing.B) {
	db := isolated(b)
	ctx := b.Context()
	if _, err := db.ExecContext(ctx, `
        INSERT INTO currency(code) VALUES('USD');
        INSERT INTO instrument(isin,name)
            SELECT 'US'||lpad(n::text,10,'0'),'Synthetic '||n FROM generate_series(1,10000) n;
        INSERT INTO listing(instrument_id,symbol,exchange_mic,currency)
            SELECT id,'TEST'||id,'XNAS','USD' FROM instrument;
        INSERT INTO price_feed(listing_id,provider,provider_symbol)
            SELECT id,'EODHD',symbol||'.US' FROM listing;
        INSERT INTO daily_price(feed_id,trading_date,close)
            SELECT id,DATE '2025-01-01'+day,100+day FROM price_feed CROSS JOIN generate_series(0,99) day;
        ANALYZE instrument; ANALYZE listing; ANALYZE price_feed; ANALYZE daily_price`); err != nil {
		b.Fatal(err)
	}
	var checkpoint time.Time
	if err := db.QueryRowContext(ctx, `UPDATE daily_price SET updated_at=clock_timestamp(),close=200
        WHERE feed_id=1 AND trading_date='2025-01-01' RETURNING updated_at`).Scan(&checkpoint); err != nil {
		b.Fatal(err)
	}
	for _, test := range []struct {
		name     string
		filter   market.Filter
		expected int
	}{
		{"Full", market.Filter{}, 10000},
		{"OneCorrection", market.Filter{UpdatedSince: &checkpoint}, 1},
	} {
		b.Run(test.name, func(b *testing.B) {
			for b.Loop() {
				rows := 0
				err := db.Catalog(ctx, test.filter, func(market.Subscription) error { rows++; return nil })
				if err != nil || rows != test.expected {
					b.Fatal(rows, err)
				}
			}
		})
	}
	if _, err := db.ExecContext(ctx, `
        INSERT INTO corporate_action(instrument_id,ex_date,new_units,old_units,source)
        VALUES(2,'2025-01-11',2,1,'EODHD')`); err != nil {
		b.Fatal(err)
	}
	for _, test := range []struct {
		name     string
		filter   market.Filter
		expected int
	}{
		{"JSONSplitDelta", market.Filter{UpdatedSince: &checkpoint, Limit: 1000}, 11},
		{"RawPriceDelta", market.Filter{UpdatedSince: &checkpoint, RawOnly: true}, 1},
		{"Latest", market.Filter{ListingID: 2, Latest: true}, 1},
	} {
		b.Run(test.name, func(b *testing.B) {
			for b.Loop() {
				rows := 0
				err := db.Quotes(ctx, test.filter, func(market.Quote) error { rows++; return nil })
				if err != nil || rows != test.expected {
					b.Fatal(rows, err)
				}
			}
		})
	}
}
