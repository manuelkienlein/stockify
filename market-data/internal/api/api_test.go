package api

import (
	"archive/zip"
	"bytes"
	"context"
	"encoding/csv"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"stockify/market-data/internal/market"
)

type sample struct{ Store }

func (sample) PingContext(context.Context) error { return nil }

var sampleIssuer = market.Organization{ID: 1, Name: "Apple Inc.", CountryCode: "US", SECCIK: "0000320193", Website: "https://www.apple.com/"}

func (sample) Organizations(_ context.Context, f market.CatalogFilter) ([]market.Organization, error) {
	isin, id := f.Key, f.ID
	if (isin != "" && isin != "US0378331005") || (id != 0 && id != sampleIssuer.ID) {
		return []market.Organization{}, nil
	}
	return []market.Organization{sampleIssuer}, nil
}

func (sample) Currencies(context.Context, string) ([]market.Currency, error) {
	return []market.Currency{{Code: "CAD"}, {Code: "GBP"}, {Code: "JPY", Name: "Yen"}, {Code: "USD", Name: "US dollar"}}, nil
}

var updated = time.Date(2026, 1, 2, 10, 0, 0, 123000000, time.UTC)

func (sample) Catalog(ctx context.Context, f market.Filter, visit func(market.Subscription) error) error {
	if f.ISIN != "" && f.ISIN != "US0378331005" {
		return nil
	}
	return visit(market.Subscription{
		ISIN: "US0378331005", ProviderSymbol: "AAPL.US", Symbol: "AAPL", Name: "Apple, Inc.", Kind: "STOCK", Currency: "USD",
		Metadata: market.Metadata{InstrumentFields: market.InstrumentFields{CountryCode: "US", SectorCode: "TECHNOLOGY"}, Organization: sampleIssuer},
	})
}

func (sample) Quotes(ctx context.Context, f market.Filter, visit func(market.Quote) error) error {
	if f.ListingID == 99 || (f.ISIN != "" && f.ISIN != "US0378331005") {
		return nil
	}
	return visit(market.Quote{ListingID: 1, ISIN: "US0378331005", Symbol: "AAPL", Currency: "USD", Exchange: "XNAS", Source: "EODHD.AAPL.US", SourceUpdated: updated, Updated: updated, Price: market.Price{Date: "2026-01-02", Close: "93.233456789012345678", Volume: "0"}})
}

func TestBearerAuthentication(t *testing.T) {
	router := New(sample{}, "read", "admin", Options{})
	for _, tc := range []struct {
		authorization []string
		want          int
	}{
		{[]string{"bearer read"}, 200},
		{[]string{"Bearer   admin"}, 200},
		{[]string{"Bearer ADMIN"}, 401},
		{[]string{"Bearer Bearer admin"}, 401},
		{[]string{"Basic admin"}, 401},
		{[]string{"Bearer read", "Bearer admin"}, 401},
	} {
		req := httptest.NewRequest(http.MethodGet, "/api/organizations", nil)
		req.Header["Authorization"] = tc.authorization
		w := httptest.NewRecorder()
		router.ServeHTTP(w, req)
		if w.Code != tc.want {
			t.Errorf("Authorization %q: got %d, want %d", tc.authorization, w.Code, tc.want)
		}
		if w.Code == http.StatusUnauthorized && w.Header().Get("WWW-Authenticate") != "Bearer" {
			t.Error("missing Bearer challenge")
		}
	}
}

func TestReadAPI(t *testing.T) {
	h := New(sample{}, "test", "", Options{})
	for _, tc := range []struct {
		path, key string
		status    int
	}{
		{"/health", "", 200},
		{"/health/live", "", 404},
		{"/health/ready", "", 404},
		{"/api/v1/instruments", "test", 404},
		{"/api/prices", "bad", 401},
		{"/api/splits", "", 401},
		{"/api/splits?isin=US0378331005&limit=1&from=2018-01-01", "test", 200},
		{"/api/splits?assetCode=BTC", "test", 400},
		{"/api/exports/splits.csv?offset=1", "test", 400},
		{"/api/reports", "", 401},
		{"/api/exports/reports.csv", "", 401},
		{"/api/reports?isin=US0378331005&limit=2", "test", 200},
		{"/api/reports?currency=USD", "test", 400},
		{"/api/reports?from=2025-02-29", "test", 400},
		{"/api/exports/reports.csv?offset=1", "test", 400},
		{"/api/organizations", "", 401},
		{"/api/organizations", "test", 200},
		{"/api/organizations/1", "test", 200},
		{"/api/organizations/2", "test", 404},
		{"/api/organizations/0", "test", 400},
		{"/api/organizations?isin=bad", "test", 400},
		{"/api/organizations?isin=US0378331005&isin=US0231351067", "test", 400},
		{"/api/organizations?isin=", "test", 400},
		{"/api/organizations?symbol=AAPL", "test", 400},
		{"/api/exports/organizations.csv", "bad", 401},
		{"/api/exports/prices.zip", "", 401},
		{"/api/prices?from=2025-02-29", "test", 400},
		{"/api/prices?from=2025-01-02&to=2025-01-01", "test", 400},
		{"/api/prices?limit=10001", "test", 400},
		{"/api/prices?isin=bad", "test", 400},
		{"/api/prices?offset=-2", "test", 400},
		{"/api/listings/99/prices/latest", "test", 404},
		{"/api/listings/1/prices/latest", "test", 200},
		{"/api/exports/prices.zip?limit=4", "test", 400},
		{"/api/prices?updatedSince=2026-01-02T00:00:00Z", "test", 200},
	} {
		r := httptest.NewRequest(http.MethodGet, tc.path, nil)
		r.Header.Set("Authorization", "Bearer "+tc.key)
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		if w.Code != tc.status {
			t.Errorf("%s: %d", tc.path, w.Code)
		}
		if w.Code == 200 && !json.Valid(w.Body.Bytes()) {
			t.Errorf("invalid JSON %s", tc.path)
		}
	}
}

func TestStockifyZIP(t *testing.T) {
	r := httptest.NewRequest("GET", "/api/exports/prices.zip?isin=US0378331005", nil)
	r.Header.Set("Authorization", "Bearer test")
	w := httptest.NewRecorder()
	New(sample{}, "test", "", Options{}).ServeHTTP(w, r)
	if w.Code != 200 || w.Header().Get("Content-Type") != "application/zip" {
		t.Fatal(w.Code)
	}
	z, err := zip.NewReader(bytes.NewReader(w.Body.Bytes()), int64(w.Body.Len()))
	if err != nil || len(z.File) != 1 || z.File[0].Name != "stockify-data/prices.csv" {
		t.Fatal(err)
	}
	f, err := z.File[0].Open()
	if err != nil {
		t.Fatal(err)
	}
	defer f.Close()
	rows, err := csv.NewReader(f).ReadAll()
	if err != nil || len(rows) != 2 || len(rows[0]) != 14 {
		t.Fatal(rows, err)
	}
	for i, expected := range []string{"isin", "symbol", "quote_date", "currency", "close_price", "source", "venue", "listing_symbol", "open_price", "high_price", "low_price", "adjusted_close", "volume", "recorded_at"} {
		if rows[0][i] != expected {
			t.Error(i, expected)
		}
	}
	if rows[1][4] != "93.233456789012345678" || rows[1][5] != "EODHD.AAPL.US" || rows[1][12] != "0" || rows[1][13] != "" {
		t.Error(rows[1])
	}
}

func (sample) Splits(_ context.Context, f market.Filter, visit func(market.Split) error) error {
	if f.AssetCode != "" || f.ISIN != "" && f.ISIN != "US0378331005" {
		return nil
	}
	return visit(market.Split{ISIN: "US0378331005", ExDate: "2020-08-31", NewUnits: 4, OldUnits: 1, Source: "EODHD", Updated: updated})
}

func (sample) Reports(_ context.Context, f market.Filter, visit func(market.Report) error) error {
	if f.ISIN != "" && f.ISIN != "US0378331005" {
		return nil
	}
	return visit(market.Report{ISIN: "US0378331005", FiscalYear: 2025, FiscalPeriod: "FY", PeriodEnd: "2025-09-27", Currency: "CAD", Source: "SEC.0000320193", Updated: updated, NetIncome: "-123.4"})
}

func (sample) Rates(ctx context.Context, f market.Filter, visit func(market.Rate) error) error {
	if f.QuoteCurrency != "" && f.QuoteCurrency != "USD" {
		return nil
	}
	return visit(market.Rate{Date: "2025-01-02", Base: "EUR", Quote: "USD", Rate: "1.2", Source: "ECB", Updated: updated})
}

type fxOnly struct{ sample }

func (fxOnly) Rates(_ context.Context, _ market.Filter, visit func(market.Rate) error) error {
	return visit(market.Rate{Date: "2025-01-02", Base: "EUR", Quote: "JPY", Rate: "150", Source: "ECB", Updated: updated})
}

func TestFXOnlyCurrencyInZIP(t *testing.T) {
	req := httptest.NewRequest("GET", "/api/exports/market-data.zip?isin=US0231351067", nil)
	req.Header.Set("Authorization", "Bearer test")
	w := httptest.NewRecorder()
	New(fxOnly{}, "test", "", Options{}).ServeHTTP(w, req)
	z, err := zip.NewReader(bytes.NewReader(w.Body.Bytes()), int64(w.Body.Len()))
	if err != nil {
		t.Fatal(err)
	}
	f, err := z.Open("stockify-data/currencies.csv")
	if err != nil {
		t.Fatal(err)
	}
	defer f.Close()
	if data, err := io.ReadAll(f); err != nil || string(data) != "currency_code,currency_name,symbol\nJPY,Yen,\n" {
		t.Fatal(string(data), err)
	}
}

type coins struct{ sample }

func (coins) Catalog(_ context.Context, _ market.Filter, visit func(market.Subscription) error) error {
	for _, code := range []string{"BTC", "ETH"} {
		if err := visit(market.Subscription{Symbol: code, Kind: "CRYPTO", Name: code, Currency: "USD"}); err != nil {
			return err
		}
	}
	return nil
}

func (coins) Quotes(_ context.Context, _ market.Filter, visit func(market.Quote) error) error {
	for _, code := range []string{"BTC", "ETH"} {
		if err := visit(market.Quote{AssetCode: code, Symbol: code + "-USD", Exchange: "XOFF", Currency: "USD", Source: "MANUAL", Price: market.Price{Date: "2025-01-02", Close: "123"}}); err != nil {
			return err
		}
	}
	return nil
}

func (coins) Rates(_ context.Context, _ market.Filter, visit func(market.Rate) error) error {
	return visit(market.Rate{Date: "2025-01-02", Base: "GBP", Quote: "USD", Rate: "1.234567890123456789", Source: "MANUAL"})
}

func (coins) Splits(context.Context, market.Filter, func(market.Split) error) error { return nil }

func (coins) Reports(context.Context, market.Filter, func(market.Report) error) error { return nil }

func TestCryptoAndPairZIP(t *testing.T) {
	req := httptest.NewRequest("GET", "/api/exports/market-data.zip", nil)
	req.Header.Set("Authorization", "Bearer test")
	w := httptest.NewRecorder()
	New(coins{}, "test", "", Options{}).ServeHTTP(w, req)
	z, err := zip.NewReader(bytes.NewReader(w.Body.Bytes()), int64(w.Body.Len()))
	if err != nil {
		t.Fatal(err)
	}
	read := func(name string) [][]string {
		t.Helper()
		f, err := z.Open("stockify-data/" + name + ".csv")
		if err != nil {
			t.Fatal(err)
		}
		defer f.Close()
		rows, err := csv.NewReader(f).ReadAll()
		if err != nil || len(rows) == 0 {
			t.Fatal(name, rows, err)
		}
		return rows[1:]
	}
	instruments, prices := read("instruments"), read("prices")
	if len(instruments) != 2 || len(prices) != 2 {
		t.Fatal(instruments, prices)
	}
	for n, code := range []string{"BTC", "ETH"} {
		if instruments[n][0] != "" || instruments[n][1] != code || prices[n][0] != "" || prices[n][1] != code || prices[n][7] != code+"-USD" {
			t.Fatal(instruments[n], prices[n])
		}
	}
	rates := read("fx_rates")
	if len(rates) != 1 || rates[0][0] != "GBP" || rates[0][1] != "USD" || rates[0][3] != "1.234567890123456789" || rates[0][5] != "" {
		t.Fatal(rates)
	}
	if currencies := read("currencies"); len(currencies) != 4 || currencies[1][0] != "GBP" || currencies[3][0] != "USD" {
		t.Fatal(currencies)
	}
}

func TestFXEndpoints(t *testing.T) {
	h := New(sample{}, "test", "", Options{})
	get := func(path string) *httptest.ResponseRecorder {
		r := httptest.NewRequest("GET", "/api/"+path, nil)
		r.Header.Set("Authorization", "Bearer test")
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		return w
	}
	for _, path := range []string{"fx-rates?baseCurrency=EUR&quoteCurrency=EUR", "prices?currency=USD", "fx-rates?isin=US0378331005", "exports/market-data.zip?offset=1", "fx-rates?currency=USD", "fx-rates?quoteCurrency=XYZ&quoteCurrency=ABC"} {
		if get(path).Code != http.StatusBadRequest {
			t.Error(path)
		}
	}
	var rates []market.Rate
	if err := json.Unmarshal(get("fx-rates?quoteCurrency=USD").Body.Bytes(), &rates); err != nil || len(rates) != 1 || rates[0].Rate != "1.2" || rates[0].Base != "EUR" {
		t.Fatal(rates, err)
	}
	if get("fx-rates?quoteCurrency=GBP").Body.String() != "[]\n" {
		t.Error("wrong currency returned")
	}
	expected := "base_currency,quote_currency,rate_date,rate,source\nEUR,USD,2025-01-02,1.2,ECB\n"
	if csv := get("exports/fx-rates.csv").Body.String(); csv != expected {
		t.Fatal(csv)
	}
	zipBytes := get("exports/market-data.zip").Body.Bytes()
	z, err := zip.NewReader(bytes.NewReader(zipBytes), int64(len(zipBytes)))
	if err != nil || len(z.File) != 8 {
		t.Fatal(err)
	}
	instruments, err := z.Open("stockify-data/instruments.csv")
	if err != nil {
		t.Fatal(err)
	}
	defer instruments.Close()
	want := "isin,symbol,name,kind,currency,organization_name,sec_cik,country_code,sector_code,description,benchmark,expense_ratio_pct,distribution,replication,eodhd_symbol,eodhd_currency\n" +
		"US0378331005,AAPL,\"Apple, Inc.\",STOCK,USD,Apple Inc.,0000320193,US,TECHNOLOGY,,,,,,AAPL.US,USD\n"
	if contents, err := io.ReadAll(instruments); err != nil || string(contents) != want || get("exports/instruments.csv").Body.String() != want {
		t.Fatal(string(contents), err)
	}
	for file, want := range map[string]string{
		"splits.csv":        "isin,ex_date,new_units,old_units,source\nUS0378331005,2020-08-31,4,1,EODHD\n",
		"reports.csv":       "isin,fiscal_year,fiscal_period,period_start,period_end,published_on,currency,source,revenue,operating_income,net_income,total_assets,free_cash_flow,eps\nUS0378331005,2025,FY,,2025-09-27,,CAD,SEC.0000320193,,,-123.4,,,\n",
		"organizations.csv": "organization_name,sec_cik,country_code,industry_name,description\nApple Inc.,0000320193,US,,\n",
		"currencies.csv":    "currency_code,currency_name,symbol\nCAD,CAD,\nGBP,GBP,\nJPY,Yen,\nUSD,US dollar,\n",
		"prices.csv":        "isin,symbol,quote_date,currency,close_price,source,venue,listing_symbol,open_price,high_price,low_price,adjusted_close,volume,recorded_at,source_updated_at\nUS0378331005,AAPL,2026-01-02,USD,93.233456789012345678,EODHD.AAPL.US,XNAS,AAPL,,,,,0,,2026-01-02T10:00:00.123Z\n",
		"exchanges.csv":     "venue,venue_name,mic\nXNAS,,XNAS\n",
	} {
		f, err := z.Open("stockify-data/" + file)
		if err != nil {
			t.Fatal(err)
		}
		contents, err := io.ReadAll(f)
		f.Close()
		if err != nil || string(contents) != want {
			t.Fatal(file, string(contents), err)
		}
		if (file == "splits.csv" || file == "reports.csv" || file == "organizations.csv") && get("exports/"+file).Body.String() != want {
			t.Fatal("standalone issuer export differs from ZIP")
		}
	}
	if got := get("exports/organizations.csv?isin=US0231351067").Body.String(); got != "organization_name,sec_cik,country_code,industry_name,description\n" {
		t.Fatal("unrelated organization in filtered export", got)
	}
	f, err := z.Open("stockify-data/fx_rates.csv")
	if err != nil {
		t.Fatal(err)
	}
	defer f.Close()
	expected = "base_currency,quote_currency,rate_date,rate,source,source_updated_at\nEUR,USD,2025-01-02,1.2,ECB,2026-01-02T10:00:00.123Z\n"
	if contents, err := io.ReadAll(f); err != nil || string(contents) != expected {
		t.Fatal(string(contents), err)
	}
}

// Exercise net/http's real download path, including transfers beyond its
// initial 512-byte buffer, not only ResponseRecorder.
func TestCompleteDownload(t *testing.T) {
	server := httptest.NewServer(New(sample{}, "test", "", Options{}))
	defer server.Close()
	req, err := http.NewRequestWithContext(t.Context(), http.MethodGet, server.URL+"/api/exports/market-data.zip", nil)
	if err != nil {
		t.Fatal(err)
	}
	req.Header.Set("Authorization", "Bearer test")
	response, err := server.Client().Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer response.Body.Close()
	data, err := io.ReadAll(response.Body)
	if err != nil || len(data) <= 512 || int64(len(data)) != response.ContentLength {
		t.Fatalf("download: %d / %d bytes: %v", len(data), response.ContentLength, err)
	}
	if _, err := zip.NewReader(bytes.NewReader(data), int64(len(data))); err != nil {
		t.Fatal(err)
	}
}

func TestAssetAndCurrencyFilters(t *testing.T) {
	parse := func(path string) (market.Filter, error) {
		req := httptest.NewRequest(http.MethodGet, "/api/"+path, nil)
		req.Pattern = "GET " + req.URL.Path
		return filter(req, false)
	}
	f, err := parse("prices?assetCode=BTC")
	if err != nil || f.AssetCode != "BTC" || f.ISIN != "" {
		t.Fatal(f, err)
	}
	f, err = parse("fx-rates?baseCurrency=CHF&quoteCurrency=USD")
	if err != nil || f.BaseCurrency != "CHF" || f.QuoteCurrency != "USD" {
		t.Fatal(f, err)
	}
	for _, path := range []string{"prices?assetCode=BTC&isin=US0378331005", "prices?assetCode=btc", "fx-rates?assetCode=BTC", "reports?assetCode=ETH", "fx-rates?currency=USD&quoteCurrency=CHF"} {
		if _, err := parse(path); err == nil {
			t.Error("accepted", path)
		}
	}
}

func TestSeriesFilterBoundaries(t *testing.T) {
	router := New(contractStore{}, "read", "admin", Options{})
	for _, path := range []string{
		"listings/1/prices?isin=US0378331005", "listings/1/prices/latest?assetCode=BTC",
		"listings/1/prices/latest?cursor=x", "listings/1/feeds?limit=1",
		"instruments/1/listings?assetCode=BTC", "instruments/1/splits?isin=US0378331005",
		"instruments/1/reports?isin=US0378331005", "instruments/1/reports?assetCode=BTC",
		"prices?provider=ECB", "prices?providerSymbol=AAPL.US", "prices?provider=MANUAL&providerSymbol=AAPL.US",
		"prices?provider=EODHD&providerSymbol=AAPL", "prices?provider=EODHD&provider=MANUAL",
		"reports?provider=SEC&providerSymbol=123", "reports?provider=SEC&providerSymbol=AAPL.US",
		"splits?provider=SEC", "splits?provider=EODHD&providerSymbol=AAPL.US", "fx-rates?provider=EODHD",
		"prices?cursor=abc", "prices?cursor=" + strings.Repeat("x", 1025), "prices?offset=0",
		"reports?offset=1", "splits?offset=0", "fx-rates?offset=0",
		"exports/prices.csv?provider=EODHD", "exports/market-data.zip?cursor=abc",
	} {
		r := httptest.NewRequest("GET", "/api/"+path, nil)
		r.Header.Set("Authorization", "Bearer read")
		w := httptest.NewRecorder()
		router.ServeHTTP(w, r)
		if w.Code != 400 || w.Header().Get("Content-Type") != problemMediaType {
			t.Errorf("%s: %d %s", path, w.Code, w.Body)
		}
	}
}
