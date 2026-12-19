package main

import (
	"archive/zip"
	"bytes"
	"encoding/csv"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"slices"
	"strings"
	"testing"

	"stockify/market-data/internal/api"
	"stockify/market-data/internal/market"
	"stockify/market-data/internal/postgres"
)

type readAPI struct {
	t       *testing.T
	handler http.Handler
}

func reads(t *testing.T, db *postgres.Store) readAPI {
	return readAPI{t, api.New(db, "read", "admin", api.Options{})}
}

func (a readAPI) get(path string, status int) *httptest.ResponseRecorder {
	a.t.Helper()
	req := httptest.NewRequestWithContext(a.t.Context(), "GET", "/api/"+path, nil)
	req.Header.Set("Authorization", "Bearer read")
	w := httptest.NewRecorder()
	a.handler.ServeHTTP(w, req)
	if w.Code != status {
		a.t.Fatalf("%s: got %d instead of %d: %s", path, w.Code, status, w.Body)
	}
	return w
}

func (a readAPI) page(path string) ([]map[string]any, string) {
	a.t.Helper()
	w := a.get(path, 200)
	var rows []map[string]any
	if err := json.Unmarshal(w.Body.Bytes(), &rows); err != nil || rows == nil {
		a.t.Fatal(path, w.Body, err)
	}
	for _, row := range rows {
		if _, ok := row["source"]; ok {
			a.t.Fatal("unexpected composite source in API", row)
		}
	}
	link := w.Header().Get("Link")
	if link == "" {
		return rows, ""
	}
	next, ok := strings.CutPrefix(link, "</api/")
	next, end := strings.CutSuffix(next, `>; rel="next"`)
	if !ok || !end {
		a.t.Fatal("invalid next link", link)
	}
	return rows, next
}

func (a readAPI) one(path string) map[string]any {
	a.t.Helper()
	rows, next := a.page(path)
	if len(rows) != 1 || next != "" {
		a.t.Fatalf("%s: expected one row, got %v, next %s", path, rows, next)
	}
	return rows[0]
}

func TestListingAndProviderSelection(t *testing.T) {
	db := isolated(t)
	ctx := t.Context()
	items := append(testInstruments(), market.Subscription{AssetCode: "BTC", Name: "Bitcoin", Kind: "CRYPTO", Symbol: "BTC", Exchange: "XOFF", Currency: "USD", Provider: "eodhd", ProviderSymbol: "BTC-USD.CC"})
	initialize(t, db, items)
	a := reads(t, db)
	for _, path := range []string{"listings/999999/feeds", "instruments/999999/listings", "instruments/999999/splits", "instruments/999999/reports"} {
		a.get(path, 404)
	}
	for _, tc := range []struct{ key, query, symbol, exchange, usd, eur string }{
		{"US0378331005", "isin=US0378331005", "APC", "XETR", "AAPL.US", "APC.XETRA"},
		{"crypto:BTC", "assetCode=BTC", "BTC", "XOFF", "BTC-USD.CC", "BTC-EUR.CC"},
	} {
		listings, err := db.Listings(ctx, market.CatalogFilter{Key: tc.key})
		if err != nil || len(listings) != 1 {
			t.Fatal(listings, err)
		}
		primary := listings[0]
		id, err := db.CreateListing(ctx, market.ListingInput{InstrumentID: primary.InstrumentID, Symbol: tc.symbol, Exchange: tc.exchange, Currency: "EUR"})
		if err != nil {
			t.Fatal(err)
		}
		if _, err := db.SavePriceSource(ctx, id, "eodhd", market.SourceInput{ProviderSymbol: tc.eur}); err != nil {
			t.Fatal(err)
		}
		for _, symbol := range []string{tc.usd, tc.eur} {
			feeds, err := db.Feeds(ctx, symbol)
			if err != nil || len(feeds) != 1 {
				t.Fatal(feeds, err)
			}
			if _, err := db.Save(ctx, feeds[0].ID, []market.Price{{Date: "2025-01-03", Close: "123.45"}}); err != nil {
				t.Fatal(err)
			}
		}
		prefix := fmt.Sprintf("instruments/%d/", primary.InstrumentID)
		for _, child := range []string{"reports", "splits"} {
			if rows, _ := a.page(prefix + child); len(rows) != 0 {
				t.Fatal(rows)
			}
		}
		rows, next := a.page(prefix + "listings?limit=1")
		if len(rows) != 1 || next == "" || a.one(next)["currency"] != "EUR" {
			t.Fatal(rows, next)
		}
		if got := a.one(fmt.Sprintf("listings/%d/feeds", id)); got["providerSymbol"] != tc.eur {
			t.Fatal(got)
		}
		if _, err := db.SavePriceSource(ctx, id, "eodhd", market.SourceInput{ProviderSymbol: tc.eur, Interval: "DISABLED"}); err != nil {
			t.Fatal(err)
		}
		q := a.one("prices?" + tc.query + "&provider=EODHD&providerSymbol=" + tc.eur)
		if q["listingId"] != float64(id) || q["currency"] != "EUR" || q["provider"] != "EODHD" || q["providerSymbol"] != tc.eur {
			t.Fatal(q)
		}
		if _, has := q["isin"]; has != (primary.ISIN != "") {
			t.Fatal(q)
		}
		if primary.AssetCode != "" && q["assetCode"] != "BTC" {
			t.Fatal(q)
		}
		if got := a.one(fmt.Sprintf("listings/%d/prices?provider=EODHD", primary.ID)); got["currency"] != "USD" {
			t.Fatal(got)
		}
		a.get(fmt.Sprintf("listings/%d/prices/latest?provider=EODHD&providerSymbol=%s", id, tc.usd), 404)
	}
}

func TestPriceCursorAndRawRevision(t *testing.T) {
	db := isolated(t)
	ctx := t.Context()
	initialize(t, db, testInstruments()[:1])
	a := reads(t, db)
	exec := func(sql string) {
		t.Helper()
		if _, err := db.ExecContext(ctx, sql); err != nil {
			t.Fatal(err)
		}
	}
	exec(`INSERT INTO daily_price(feed_id,trading_date,close,updated_at)
        SELECT id,d,100,'2025-01-04T12:00Z' FROM price_feed CROSS JOIN (VALUES ('2025-01-02'::date),('2025-01-03'::date)) dates(d)`)
	exec(`INSERT INTO corporate_action(instrument_id,ex_date,new_units,old_units,source,updated_at)
        SELECT id,'2025-01-06',2,1,'EODHD','2025-01-07T12:00Z' FROM instrument`)
	const query = "prices?isin=US0378331005&provider=EODHD&providerSymbol=AAPL.US"
	first, next := a.page(query + "&limit=1")
	if len(first) != 1 || !strings.Contains(next, "cursor=") || first[0]["date"] != "2025-01-02" {
		t.Fatal(first, next)
	}
	// A concurrent backfill before the cursor must not repeat the last quote.
	exec("INSERT INTO daily_price(feed_id,trading_date,close) SELECT id,'2025-01-01',99 FROM price_feed")
	if got := a.one(next); got["date"] != "2025-01-03" {
		t.Fatal(got)
	}
	a.get(strings.Replace(next, "AAPL.US", "AMZN.US", 1), 400)
	a.get(strings.Replace(next, "prices?", "reports?", 1), 400)
	a.get(next+"x", 400)
	price := a.one(query + "&from=2025-01-02&to=2025-01-02&updatedSince=2025-01-06T00:00:00Z")
	if price["close"] != "100" || price["splitAdjustedClose"] != "50" || price["sourceUpdatedAt"] != "2025-01-04T12:00:00Z" || price["updatedAt"] != "2025-01-07T12:00:00Z" {
		t.Fatal(price)
	}
	checkZIP := func(row map[string]any) {
		t.Helper()
		data := a.get("exports/market-data.zip?from=2025-01-02&to=2025-01-02", 200).Body.Bytes()
		z, err := zip.NewReader(bytes.NewReader(data), int64(len(data)))
		if err != nil {
			t.Fatal(err)
		}
		file, err := z.Open("stockify-data/prices.csv")
		if err != nil {
			t.Fatal(err)
		}
		defer file.Close()
		records, err := csv.NewReader(file).ReadAll()
		if err != nil || len(records) != 2 {
			t.Fatal(records, err)
		}
		for field, want := range map[string]any{"source_updated_at": row["sourceUpdatedAt"], "source": "EODHD.AAPL.US", "close_price": row["close"], "currency": row["currency"]} {
			i := slices.Index(records[0], field)
			if i < 0 || records[1][i] != want {
				t.Fatal(field, want, records)
			}
		}
	}
	checkZIP(price)
	exec("UPDATE daily_price SET close=110,updated_at='2025-01-05T00:00Z' WHERE trading_date='2025-01-02'")
	corrected := a.one(query + "&from=2025-01-02&to=2025-01-02")
	if corrected["sourceUpdatedAt"] != "2025-01-05T00:00:00Z" || corrected["updatedAt"] != price["updatedAt"] || corrected["splitAdjustedClose"] != "55" {
		t.Fatal(corrected)
	}
	checkZIP(corrected)
}

func TestSeriesCursorTieBreakers(t *testing.T) {
	db := isolated(t)
	initialize(t, db, testInstruments()[:1])
	for _, sql := range []string{
		`INSERT INTO financial_report(instrument_id,source,fiscal_year,fiscal_period,currency,period_end,revenue)
        SELECT id,s,y,'FY','USD',d,100 FROM instrument CROSS JOIN
        (VALUES ('MANUAL',2025,'2025-12-31'::date),('SEC.0000320193',2025,'2025-12-31'::date),('MANUAL',2024,'2024-12-31'::date)) t(s,y,d)`,
		`INSERT INTO corporate_action(instrument_id,ex_date,new_units,old_units,source)
        SELECT id,d,2,1,s FROM instrument CROSS JOIN (VALUES ('2025-01-01'::date,'MANUAL'),('2025-02-01'::date,'EODHD')) t(d,s)`,
		`INSERT INTO exchange_rate(base_currency,quote_currency,rate_date,source,rate)
        VALUES ('EUR','USD','2025-01-01','ECB',1.25), ('EUR','USD','2025-01-01','MANUAL',1.23)`,
	} {
		if _, err := db.ExecContext(t.Context(), sql); err != nil {
			t.Fatal(err)
		}
	}
	a := reads(t, db)
	id := a.one("instruments?isin=US0378331005")["id"]
	prefix := fmt.Sprintf("instruments/%.0f/", id)
	for path, want := range map[string][]string{
		prefix + "reports": {"MANUAL", "SEC", "MANUAL"}, prefix + "splits": {"MANUAL", "EODHD"},
		"fx-rates": {"ECB", "MANUAL"},
	} {
		next := path + "?limit=1"
		for _, provider := range want {
			if next == "" {
				t.Fatal("missing cursor", path)
			}
			rows, link := a.page(next)
			if len(rows) != 1 || rows[0]["provider"] != provider {
				t.Fatal(next, rows)
			}
			next = link
		}
		if next != "" {
			t.Fatal("unexpected extra page", next)
		}
	}
	if got := a.one("reports?provider=SEC&providerSymbol=0000320193"); got["providerSymbol"] != "0000320193" {
		t.Fatal(got)
	}
	for provider, date := range map[string]string{"MANUAL": "2025-01-01", "EODHD": "2025-02-01"} {
		for _, path := range []string{"splits?isin=US0378331005&", prefix + "splits?"} {
			got := a.one(path + "provider=" + provider + "&from=2025-01-01&to=2025-03-01&limit=1")
			if got["provider"] != provider || got["exDate"] != date {
				t.Fatal(path, got)
			}
		}
	}
	if got := a.one("fx-rates?provider=ECB"); got["rate"] != "1.25" {
		t.Fatal(got)
	}
}

// Follow the exact Location emitted by POST. IDs must work independently of
// catalog ordering, ticker collisions, pagination, and provider subscriptions.
func TestInstrumentIdentifiersAPI(t *testing.T) {
	db := isolated(t)
	initialize(t, db, testInstruments()[:1])
	a := reads(t, db)
	write := func(method, path, body string, status int) *httptest.ResponseRecorder {
		t.Helper()
		req := httptest.NewRequestWithContext(t.Context(), method, path, strings.NewReader(body))
		req.Header.Set("Authorization", "Bearer admin")
		req.Header.Set("Content-Type", "application/json")
		if strings.HasPrefix(path, "/api/imports/") {
			req.Header.Set("Content-Type", "text/csv")
		}
		w := httptest.NewRecorder()
		a.handler.ServeHTTP(w, req)
		if w.Code != status {
			t.Fatalf("%s %s: got %d instead of %d: %s", method, path, w.Code, status, w.Body)
		}
		return w
	}
	const stock = `{"isin":"US0231351067","name":"Amazon","wkn":"906866","ticker":"AMZN"}`
	created := write("POST", "/api/instruments", stock, 201)
	var ref struct{ ID int64 }
	if err := json.Unmarshal(created.Body.Bytes(), &ref); err != nil || ref.ID <= 1 {
		t.Fatal(ref, err)
	}
	location := created.Header().Get("Location")
	if location != fmt.Sprintf("/api/instruments/%d", ref.ID) {
		t.Fatal(location)
	}
	detail := strings.TrimPrefix(location, "/api/")
	read := func() market.Instrument {
		t.Helper()
		var item market.Instrument
		if err := json.Unmarshal(a.get(detail, 200).Body.Bytes(), &item); err != nil || item.ID != ref.ID || item.ISIN != "US0231351067" || item.Fundamentals == nil {
			t.Fatal(item, err)
		}
		return item
	}
	if item := read(); item.WKN != "906866" || item.Ticker != "AMZN" {
		t.Fatal(item)
	}
	for _, filter := range []string{"wkn=906866", "ticker=AMZN", "q=amzn", "q=9068", "q=us0231351067"} {
		if row := a.one("instruments?" + filter); row["id"] != float64(ref.ID) {
			t.Fatal(row)
		}
	}
	write("POST", "/api/instruments", `{"isin":"DE0000000123","name":"Other","wkn":"906866"}`, 409)
	write("POST", "/api/instruments", `{"isin":"DE0000000123","name":"Other","ticker":"AMZN"}`, 201)
	if rows, _ := a.page("instruments?ticker=AMZN"); len(rows) != 2 {
		t.Fatal(rows)
	}
	write("PUT", location, `{"isin":"US0231351067","name":"Amazon","wkn":"001ABC","ticker":"EX.A"}`, 204)
	if item := read(); item.WKN != "001ABC" || item.Ticker != "EX.A" {
		t.Fatal(item)
	}
	const csv = "isin,wkn,ticker\nUS0231351067,906866,AMZN\n"
	write("POST", "/api/imports/instruments", csv, 409)
	write("PUT", location, `{"isin":"US0231351067","name":"Amazon"}`, 204)
	if item := read(); item.WKN != "" || item.Ticker != "" {
		t.Fatal(item)
	}
	write("POST", "/api/imports/instruments?preview=true", csv, 200)
	if item := read(); item.WKN != "" || item.Ticker != "" {
		t.Fatal("preview committed", item)
	}
	for _, changes := range []int{1, 0} {
		w := write("POST", "/api/imports/instruments", csv, 200)
		var result market.ImportResult
		if err := json.Unmarshal(w.Body.Bytes(), &result); err != nil || result.Changes != changes {
			t.Fatal(result, err)
		}
	}
	if item := read(); item.WKN != "906866" || item.Ticker != "AMZN" {
		t.Fatal(item)
	}
	write("DELETE", location, "", 204)
	a.get(detail, 404)
}
