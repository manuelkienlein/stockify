package main

import (
	"archive/zip"
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"io"
	"maps"
	"net/http"
	"net/http/httptest"
	"strconv"
	"strings"
	"testing"
	"time"

	"stockify/market-data/internal/api"
	"stockify/market-data/internal/collector"
	"stockify/market-data/internal/config"
	"stockify/market-data/internal/export"
	"stockify/market-data/internal/importcsv"
	"stockify/market-data/internal/jobs"
	"stockify/market-data/internal/market"
	"stockify/market-data/internal/postgres"
)

func TestImportCommand(t *testing.T) {
	o, err := parseArgs([]string{"import", "--input", "/tmp/prices.csv", "--preview"})
	if err != nil || o.dataset != "prices" || !o.preview {
		t.Fatal(o, err)
	}
	if tasks, err := o.jobs(config.Config{}); err != nil || tasks != (jobs.Selection{}) {
		t.Fatal(tasks, err)
	}
	for _, args := range [][]string{{"import"}, {"import", "--input", "-"}, {"import", "--input", "x", "--symbol", "EX.US"}} {
		if _, err := parseArgs(args); err == nil {
			t.Error("accepted", args)
		}
	}
	app := jobs.Service{Contact: "qa@example.test"}
	if err := app.Available(market.SyncRequest{Provider: "sec"}); err != nil {
		t.Fatal(err)
	}
	for _, provider := range []string{"ecb", "eodhd"} {
		if !errors.Is(app.Available(market.SyncRequest{Provider: provider}), market.ErrInvalid) {
			t.Error(provider)
		}
	}
}

func TestNativeCoinAndPairIntegration(t *testing.T) {
	ctx := t.Context()
	db := isolated(t)
	initialize(t, db, nil)
	for _, file := range []struct{ dataset, input string }{
		{"instruments", "isin,name,kind,symbol,exchange,currency,provider,provider_symbol,price_interval\n,Bitcoin,CRYPTO,BTC,XOFF,USD,eodhd,BTC-USD.CC,DISABLED\n,Ether,CRYPTO,ETH,XOFF,USD,eodhd,ETH-USD.CC,DISABLED"},
		{"prices", "asset_code,quote_date,currency,close_price\nBTC,2025-01-02,USD,90000\nETH,2025-01-02,USD,3000"},
		{"fx_rates", "base_currency,quote_currency,rate_date,rate\nCHF,USD,2025-01-02,1.123456789012345678"},
	} {
		batch, err := importcsv.Read(file.dataset, strings.NewReader(file.input))
		if err != nil {
			t.Fatal(err)
		}
		for _, replay := range []bool{false, true} {
			result, err := db.Import(ctx, batch, false)
			if err != nil || (result.Changes == 0) != replay {
				t.Fatal(file.dataset, result, err)
			}
		}
	}
	if feeds, err := db.Feeds(ctx, ""); err != nil || len(feeds) != 0 {
		t.Fatal(feeds, err)
	}
	for code, close := range map[string]string{"BTC": "90000", "ETH": "3000"} {
		var quotes []market.Quote
		err := db.Quotes(ctx, market.Filter{AssetCode: code}, func(q market.Quote) error { quotes = append(quotes, q); return nil })
		if err != nil || len(quotes) != 1 || quotes[0].AssetCode != code || quotes[0].ISIN != "" || quotes[0].Close != close {
			t.Fatal(quotes, err)
		}
	}
	var rates []market.Rate
	err := db.Rates(ctx, market.Filter{BaseCurrency: "CHF", QuoteCurrency: "USD"}, func(r market.Rate) error { rates = append(rates, r); return nil })
	if err != nil || len(rates) != 1 || rates[0].Rate != "1.123456789012345678" {
		t.Fatal(rates, err)
	}
}

func TestManualImportIntegration(t *testing.T) {
	ctx := t.Context()
	db := isolated(t)
	initialize(t, db, nil)
	load := func(dataset, body string, preview bool) market.ImportResult {
		t.Helper()
		b, err := importcsv.Read(dataset, strings.NewReader(body))
		if err != nil {
			t.Fatal(err)
		}
		res, err := db.Import(ctx, b, preview)
		if err != nil {
			t.Fatal(dataset, err)
		}
		return res
	}
	const asset = "isin,name,kind,symbol,exchange,currency,organization_name\nUS0231351067,Example,STOCK,EX,XNAS,USD,Issuer"
	const price = "isin,quote_date,currency,close_price,volume\nUS0231351067,2025-01-03,USD,10.5,0"
	if result := load("fx_rates", "base_currency,quote_currency,rate_date,rate\n", false); result.Rows != 0 || result.Changes != 0 {
		t.Fatal("empty file changed the database", result)
	}
	if result := load("splits", "isin,ex_date,new_units,old_units\n", false); result.Rows != 0 || result.Changes != 0 {
		t.Fatal("empty split import", result)
	}
	if result := load("instruments", asset, true); result.Changes == 0 {
		t.Fatal(result)
	}
	if list, err := db.Listings(ctx, market.CatalogFilter{}); err != nil || len(list) != 0 {
		t.Fatal("preview was persisted", list, err)
	}
	for _, item := range []struct{ dataset, data string }{
		{"instruments", asset},
		{"organizations", "organization_name,sec_cik\nIssuer,1018724"},
		{"currencies", "code,name,fx_enabled\nJPY,Yen,false"},
		{"prices", price},
		{"splits", "isin,ex_date,new_units,old_units\nUS0231351067,2025-01-03,1,5"},
		{"reports", "isin,fiscal_year,fiscal_period,period_end,currency,revenue,eps\nUS0231351067,2025,FY,2025-12-31,CAD,125,-1"},
		{"fx_rates", "base_currency,quote_currency,rate_date,rate\nJPY,EUR,2025-01-03,0.812345678901234567"},
	} {
		for _, preview := range []bool{true, false} {
			if result := load(item.dataset, item.data, preview); result.Changes == 0 || result.Rows != 1 {
				t.Fatal(result)
			}
		}
		if result := load(item.dataset, item.data, false); result.Changes != 0 {
			t.Fatal("replay", result)
		}
	}
	if rows, err := db.Feeds(ctx, ""); err != nil || len(rows) != 0 {
		t.Fatal("manual prices enabled provider", rows, err)
	}
	if rows, err := db.LastRates(ctx); err != nil || len(rows) != 0 {
		t.Fatal("manual rates affected ECB", rows, err)
	}
	if result := load("prices", strings.ReplaceAll(price, "10.5", "11.5"), false); result.Changes != 1 {
		t.Fatal(result)
	}
	var out bytes.Buffer
	if err := export.Write(ctx, &out, db, market.Filter{}, "market-data.zip"); err != nil {
		t.Fatal(err)
	}
	z, err := zip.NewReader(bytes.NewReader(out.Bytes()), int64(out.Len()))
	if err != nil {
		t.Fatal(err)
	}
	for part, want := range map[string]string{"splits": "US0231351067,2025-01-03,1,5,MANUAL\n", "prices": "11.5,MANUAL,XNAS,EX,,,,,0,,\n", "reports": "CAD,MANUAL,125", "fx_rates": "0.812345678901234567,MANUAL,\n"} {
		f, err := z.Open("stockify-data/" + part + ".csv")
		if err != nil {
			t.Fatal(err)
		}
		contents, err := io.ReadAll(f)
		f.Close()
		if err != nil || !strings.Contains(string(contents), want) {
			t.Fatal(part, string(contents), err)
		}
	}
	load("instruments", strings.ReplaceAll(asset, "XNAS", "XNYS"), false)
	ambiguous, err := importcsv.Read("prices", strings.NewReader(price))
	if err != nil {
		t.Fatal(err)
	}
	if _, err := db.Import(ctx, ambiguous, false); !errors.Is(err, market.ErrConflict) {
		t.Fatal("ambiguous listing", err)
	}
	conflict, err := importcsv.Read("organizations", strings.NewReader("organization_name,sec_cik\nOther,123\nIssuer,321"))
	if err != nil {
		t.Fatal(err)
	}
	if _, err := db.Import(ctx, conflict, false); !errors.Is(err, market.ErrConflict) {
		t.Fatal(err)
	}
	if issuers, err := db.Organizations(ctx, market.CatalogFilter{}); err != nil || len(issuers) != 1 {
		t.Fatal("partial import", issuers, err)
	}
}

func TestManualValuesCoexistWithProviderData(t *testing.T) {
	ctx := t.Context()
	db := isolated(t)
	items := testInstruments()[:1]
	initialize(t, db, items)
	feeds, err := db.Feeds(ctx, "AAPL.US")
	if err != nil || len(feeds) != 1 {
		t.Fatal(feeds, err)
	}
	const day = "2025-01-03"
	if _, err := db.Save(ctx, feeds[0].ID, []market.Price{{Date: day, Close: "100"}}); err != nil {
		t.Fatal(err)
	}
	if _, err := db.SaveRates(ctx, []market.Rate{{Base: "EUR", Quote: "USD", Date: day, Rate: "1.25", Source: "ECB"}}); err != nil {
		t.Fatal(err)
	}
	report := market.Report{Source: "SEC.0000320193", FiscalYear: 2025, FiscalPeriod: "FY", PeriodEnd: "2025-12-31", Currency: "USD", Revenue: "300"}
	if _, err := db.SaveFundamentals(ctx, items[0], "sec", market.Fundamentals{Reports: []market.Report{report}}); err != nil {
		t.Fatal(err)
	}
	for dataset, body := range map[string]string{
		"prices":   "isin,quote_date,currency,close_price\nUS0378331005,2025-01-03,USD,101",
		"fx_rates": "base_currency,quote_currency,rate_date,rate\nUSD,EUR,2025-01-03,0.5",
		"reports":  "isin,fiscal_year,fiscal_period,period_end,currency,revenue\nUS0378331005,2025,FY,2025-12-31,USD,301",
	} {
		batch, err := importcsv.Read(dataset, strings.NewReader(body))
		if err != nil {
			t.Fatal(err)
		}
		if got, err := db.Import(ctx, batch, false); err != nil || got.Changes != 1 {
			t.Fatal(got, err)
		}
	}
	reader := reads(t, db)
	listings, err := db.Listings(ctx, market.CatalogFilter{Key: items[0].ISIN})
	if err != nil || len(listings) != 1 {
		t.Fatal(listings, err)
	}
	path := "listings/" + strconv.FormatInt(listings[0].ID, 10) + "/prices"
	manual := reader.one(path + "?provider=MANUAL")
	if _, present := manual["providerSymbol"]; present || manual["provider"] != "MANUAL" || manual["close"] != "101" {
		t.Fatal(manual)
	}
	for _, tc := range []struct{ filter, close string }{{"", "101"}, {"?provider=EODHD&providerSymbol=AAPL.US", "100"}} {
		var price map[string]any
		if err := json.Unmarshal(reader.get(path+"/latest"+tc.filter, 200).Body.Bytes(), &price); err != nil || price["close"] != tc.close {
			t.Fatal(price, err)
		}
	}
	prices, rates, reports := map[string]string{}, map[string]string{}, map[string]string{}
	if err := db.Quotes(ctx, market.Filter{}, func(q market.Quote) error {
		prices[q.Source] = q.Close
		return nil
	}); err != nil || !maps.Equal(prices, map[string]string{"EODHD.AAPL.US": "100", "MANUAL": "101"}) {
		t.Fatal(prices, err)
	}
	var latest []market.Quote
	if err := db.Quotes(ctx, market.Filter{ISIN: items[0].ISIN, Latest: true, To: day}, func(q market.Quote) error {
		latest = append(latest, q)
		return nil
	}); err != nil || len(latest) != 1 || latest[0].Source != "MANUAL" || latest[0].Close != "101" {
		t.Fatal(latest, err)
	}
	if err := db.Rates(ctx, market.Filter{}, func(r market.Rate) error {
		rates[r.Source] = r.Rate
		return nil
	}); err != nil || !maps.Equal(rates, map[string]string{"ECB": "1.25", "MANUAL": "0.5"}) {
		t.Fatal(rates, err)
	}
	if err := db.Reports(ctx, market.Filter{}, func(r market.Report) error {
		reports[r.Source] = r.Revenue
		return nil
	}); err != nil || !maps.Equal(reports, map[string]string{report.Source: "300", "MANUAL": "301"}) {
		t.Fatal(reports, err)
	}
	if got, err := db.Feeds(ctx, ""); err != nil || len(got) != 1 || got[0].ID != feeds[0].ID {
		t.Fatal("manual import changed active provider feeds", got, err)
	}
}

func TestScopedJobsAndRecovery(t *testing.T) {
	ctx := t.Context()
	db := isolated(t)
	initialize(t, db, testInstruments())
	request := market.SyncRequest{Dataset: "prices", Provider: "eodhd", Symbol: "AMZN.US"}
	j, err := db.Enqueue(ctx, request)
	if err != nil || j.Status != "queued" {
		t.Fatal(j, err)
	}
	if _, err := db.Enqueue(ctx, request); !errors.Is(err, market.ErrBusy) {
		t.Fatal("duplicate job", err)
	}
	if err := db.Recover(ctx); err != nil {
		t.Fatal(err)
	}
	queued, err := db.Jobs(ctx, 0, "queued", 4, 0)
	if err != nil || len(queued) != 1 || queued[0].Request != request {
		t.Fatal(queued, err)
	}
	err = db.RunJob(ctx, queued[0], func(ctx context.Context, local *postgres.Store) error {
		if _, err := db.Enqueue(ctx, request); !errors.Is(err, market.ErrBusy) {
			t.Fatal("simultaneous jobs", err)
		}
		if err := db.WithScope(ctx, "fx", func() error { return nil }); err != nil {
			t.Fatal("independent scope blocked", err)
		}
		if err := db.SaveCurrency(ctx, true, market.Currency{Code: "JPY"}); err != nil {
			t.Fatal("disjoint CRUD blocked", err)
		}
		if _, err := db.CreateListing(ctx, market.ListingInput{}); !errors.Is(err, market.ErrBusy) {
			t.Fatal("conflicting write", err)
		}
		if _, err := db.Import(ctx, market.Import{Dataset: "prices"}, true); !errors.Is(err, market.ErrBusy) {
			t.Fatal("conflicting preview", err)
		}
		feeds, err := local.Feeds(ctx, "AMZN.US")
		if err != nil || len(feeds) != 1 {
			t.Fatal(feeds, err)
		}
		run, err := local.Start(ctx, feeds[0].ID)
		if err != nil {
			return err
		}
		if err := db.Recover(ctx); err != nil {
			return err
		}
		active, err := db.Jobs(ctx, j.ID, "running", 1, 0)
		if err != nil || len(active) != 1 {
			t.Fatal("recovered a live job", active, err)
		}
		if err := local.Finish(ctx, run, 3, market.ErrDailyLimit); err != nil {
			return err
		}
		return market.ErrDailyLimit
	})
	if !errors.Is(err, market.ErrDailyLimit) {
		t.Fatal(err)
	}
	got, err := db.Jobs(ctx, j.ID, "", 1, 0)
	if err != nil || len(got) != 1 || got[0].Rows != 3 || got[0].Status != "partial" || got[0].Error != "provider_limit" {
		t.Fatal(got, err)
	}
	runs, err := db.Runs(ctx, j.ID, 10, 0)
	if err != nil || len(runs) != 1 || runs[0].Symbol != "AMZN.US" || runs[0].Status != "deferred" {
		t.Fatal(runs, err)
	}
	if err := db.RunJob(ctx, j, func(context.Context, *postgres.Store) error { t.Fatal("claimed twice"); return nil }); !errors.Is(err, market.ErrBusy) {
		t.Fatal(err)
	}
	if _, err := db.Exec(`INSERT INTO sync_job(scope,request,origin,status) VALUES('fx','{"dataset":"fx"}','cli','running')`); err != nil {
		t.Fatal(err)
	}
	if err := db.Recover(ctx); err != nil {
		t.Fatal(err)
	}
	if jobs, err := db.Jobs(ctx, 0, "failed", 10, 0); err != nil || len(jobs) != 1 || jobs[0].Error != "interrupted" {
		t.Fatal(jobs, err)
	}
	v, err := db.Status(ctx)
	if err != nil || v.Instruments != 2 || v.ActiveFeeds != 2 || len(v.Sync) != 4 {
		t.Fatal(v, err)
	}
}

func TestPersistentAPIWorker(t *testing.T) {
	db := isolated(t)
	initialize(t, db, nil)
	ctx, cancel := context.WithTimeout(t.Context(), 8*time.Second)
	defer cancel()
	app := jobs.Service{Store: db, FX: collector.FX{Provider: &fakeFX{rate: "1.25"}}}
	app.Config.Sync.FX.Enabled = true
	handler := api.New(db, "read", "admin", api.Options{Check: app.Available})
	const path = "/api/sync-jobs"
	req := httptest.NewRequestWithContext(ctx, http.MethodPost, path, strings.NewReader(`{"dataset":"fx","from":"2026-01-02","to":"2026-01-02"}`))
	req.Header.Set("Authorization", "Bearer admin")
	req.Header.Set("Content-Type", "application/json")
	w := httptest.NewRecorder()
	handler.ServeHTTP(w, req)
	var j market.Job
	if w.Code != http.StatusAccepted || json.Unmarshal(w.Body.Bytes(), &j) != nil || j.ID == 0 || j.Status != "queued" || j.Request.Provider != "ecb" {
		t.Fatal(w.Code, w.Body.String())
	}
	if got := w.Header().Get("Location"); got != path+"/"+strconv.FormatInt(j.ID, 10) {
		t.Fatal("invalid job location", got)
	}
	done := make(chan struct{})
	go func() { defer close(done); app.Work(ctx) }()
	defer func() { cancel(); <-done }()
	for {
		jobs, err := db.Jobs(ctx, j.ID, "", 1, 0)
		if err != nil || len(jobs) != 1 {
			t.Fatal(jobs, err)
		}
		if jobs[0].Finished != nil {
			if jobs[0].Status != "ok" || jobs[0].Rows != 1 || jobs[0].Runs != 1 {
				t.Fatal(jobs)
			}
			status, err := db.Status(ctx)
			if err != nil || status.LatestFX != "2026-01-02" {
				t.Fatal(status, err)
			}
			for _, scope := range status.Sync {
				if scope.Dataset == "fx" && scope.Provider == "ecb" && scope.Succeeded == 1 && scope.LastSuccess != nil && scope.Queued == 0 && scope.Running == 0 {
					return
				}
			}
			t.Fatal("completed job missing from status", status.Sync)
			return
		}
		select {
		case <-ctx.Done():
			t.Fatal(ctx.Err())
		case <-time.After(25 * time.Millisecond):
		}
	}
}

func TestSourceResources(t *testing.T) {
	db := isolated(t)
	initialize(t, db, testInstruments()[:1])
	h := api.New(db, "read", "admin", api.Options{})
	call := func(method, path, body string, want int) *httptest.ResponseRecorder {
		t.Helper()
		req := httptest.NewRequestWithContext(t.Context(), method, "/api/"+path, strings.NewReader(body))
		key := "admin"
		if method == "GET" {
			key = "read"
		}
		req.Header.Set("Authorization", "Bearer "+key)
		req.Header.Set("Content-Type", "application/json")
		w := httptest.NewRecorder()
		h.ServeHTTP(w, req)
		if w.Code != want {
			t.Fatalf("%s %s: got %d, want %d: %s", method, path, w.Code, want, w.Body)
		}
		if want == 201 && w.Header().Get("Location") != req.URL.Path {
			t.Fatalf("invalid location: %s", w.Header().Get("Location"))
		}
		if (want == 201 || want == 204) && w.Body.Len() != 0 {
			t.Fatal("unexpected response body", w.Body)
		}
		return w
	}
	listings, err := db.Listings(t.Context(), market.CatalogFilter{})
	if err != nil || len(listings) != 1 {
		t.Fatal(listings, err)
	}
	listing := "listings/" + strconv.FormatInt(listings[0].ID, 10)
	primary := listing + "/feeds/eodhd/AAPL.US"
	alternate := listing + "/feeds/eodhd/OTHER.US"
	fundamentals := "instruments/" + strconv.FormatInt(listings[0].InstrumentID, 10) + "/fundamentals/eodhd"
	call("GET", "listings/999999/prices", "", 404)
	if w := call("GET", listing+"/prices", "", 200); strings.TrimSpace(w.Body.String()) != "[]" {
		t.Fatal(w.Body)
	}
	call("GET", listing+"/prices/latest", "", 404)
	call("GET", alternate, "", 404)
	call("PUT", alternate, `{"interval":"WEEKLY"}`, 201)
	call("PUT", alternate, `{"interval":"WEEKLY"}`, 204)
	for path, want := range map[string]string{primary: "DISABLED", alternate: "WEEKLY"} {
		var mapping market.ProviderMapping
		if err := json.Unmarshal(call("GET", path, "", 200).Body.Bytes(), &mapping); err != nil || mapping.Interval != want {
			t.Fatal(mapping, err)
		}
	}
	call("DELETE", primary, "", 204)
	call("DELETE", primary, "", 404)
	feeds, err := db.Feeds(t.Context(), "OTHER.US")
	if err != nil || len(feeds) != 1 {
		t.Fatal(feeds, err)
	}
	if _, err := db.Save(t.Context(), feeds[0].ID, []market.Price{{Date: "2025-01-03", Close: "125"}}); err != nil {
		t.Fatal(err)
	}
	call("DELETE", alternate, "", 409)
	call("PUT", alternate, `{"interval":"DISABLED"}`, 204)
	if w := call("GET", listing+"/prices/latest", "", 200); !strings.Contains(w.Body.String(), `"close":"125"`) {
		t.Fatal(w.Body)
	}
	call("GET", fundamentals, "", 404)
	call("PUT", fundamentals, `{"providerSymbol":"AAPL.US"}`, 201)
	call("PUT", fundamentals, `{"providerSymbol":"AAPL.US","enabled":false}`, 204)
	if w := call("GET", fundamentals, "", 200); !strings.Contains(w.Body.String(), `"enabled":false`) {
		t.Fatal(w.Body)
	}
	call("DELETE", fundamentals, "", 204)
	call("GET", fundamentals, "", 404)
	call("GET", alternate, "", 200)
}
