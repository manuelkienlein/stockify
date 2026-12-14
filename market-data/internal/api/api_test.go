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
	"stockify/market-data/internal/market"
	"testing"
)

type sample struct{ Store }

func (sample) Catalog(ctx context.Context, f market.Filter, visit func(market.Subscription) error) error {
	if f.ISIN != "" && f.ISIN != "US0378331005" {
		return nil
	}
	return visit(market.Subscription{ISIN: "US0378331005", Symbol: "AAPL", Name: "Apple, Inc.", Kind: "STOCK", Currency: "USD"})
}

func (sample) Quotes(ctx context.Context, f market.Filter, visit func(market.Quote) error) error {
	if f.ListingID == 99 {
		return nil
	}
	return visit(market.Quote{ListingID: 1, ISIN: "US0378331005", Symbol: "AAPL", Currency: "USD", Exchange: "XNAS", Source: "EODHD.AAPL.US", Price: market.Price{Date: "2026-01-02", Close: "93.233456789012345678", Volume: "0"}})
}

func TestReadAPI(t *testing.T) {
	h := New(sample{}, "test")
	for _, tc := range []struct {
		path, key string
		status    int
	}{
		{"/health/live", "", 200},
		{"/api/v1/prices", "bad", 401},
		{"/api/v1/exports/prices.zip", "", 401},
		{"/api/v1/prices?from=2025-02-29", "test", 400},
		{"/api/v1/prices?from=2025-01-02&to=2025-01-01", "test", 400},
		{"/api/v1/prices?limit=10001", "test", 400},
		{"/api/v1/prices?isin=bad", "test", 400},
		{"/api/v1/prices?offset=-2", "test", 400},
		{"/api/v1/listings/99/prices/latest", "test", 404},
		{"/api/v1/listings/1/prices/latest", "test", 200},
		{"/api/v1/exports/prices.zip?limit=4", "test", 400},
		{"/api/v1/prices?updatedSince=2026-01-02T00:00:00Z", "test", 200},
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
	r := httptest.NewRequest("GET", "/api/v1/exports/prices.zip?isin=US0378331005", nil)
	r.Header.Set("Authorization", "Bearer test")
	w := httptest.NewRecorder()
	New(sample{}, "test").ServeHTTP(w, r)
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

func (sample) Rates(ctx context.Context, f market.Filter, visit func(market.Rate) error) error {
	if f.Currency != "" && f.Currency != "USD" {
		return nil
	}
	return visit(market.Rate{Date: "2025-01-02", Base: "EUR", Quote: "USD", Rate: "1.2", Source: "ECB"})
}

func TestFXEndpoints(t *testing.T) {
	h := New(sample{}, "test")
	get := func(path string) *httptest.ResponseRecorder {
		r := httptest.NewRequest("GET", "/api/v1/"+path, nil)
		r.Header.Set("Authorization", "Bearer test")
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		return w
	}
	for _, path := range []string{"fx-rates?currency=EUR", "prices?currency=USD", "fx-rates?isin=US0378331005", "exports/market-data.zip?offset=1", "fx-rates?currency=XYZ&currency=ABC"} {
		if get(path).Code != http.StatusBadRequest {
			t.Error(path)
		}
	}
	var rates []market.Rate
	if err := json.Unmarshal(get("fx-rates?currency=USD").Body.Bytes(), &rates); err != nil || len(rates) != 1 || rates[0].Rate != "1.2" || rates[0].Base != "EUR" {
		t.Fatal(rates, err)
	}
	if get("fx-rates?currency=GBP").Body.String() != "[]\n" {
		t.Error("wrong currency returned")
	}
	expected := "currency,rate_date,eur_per_unit,source\nUSD,2025-01-02,0.833333333333333333,ECB\n"
	if csv := get("exports/fx-rates.csv").Body.String(); csv != expected {
		t.Fatal(csv)
	}
	zipBytes := get("exports/market-data.zip").Body.Bytes()
	z, err := zip.NewReader(bytes.NewReader(zipBytes), int64(len(zipBytes)))
	if err != nil || len(z.File) != 3 {
		t.Fatal(err)
	}
	instruments, err := z.Open("stockify-data/instruments.csv")
	if err != nil {
		t.Fatal(err)
	}
	defer instruments.Close()
	want := "isin,symbol,name,kind,currency\nUS0378331005,AAPL,\"Apple, Inc.\",STOCK,USD\n"
	if contents, err := io.ReadAll(instruments); err != nil || string(contents) != want {
		t.Fatal(string(contents), err)
	}
	f, err := z.Open("stockify-data/fx_rates.csv")
	if err != nil {
		t.Fatal(err)
	}
	defer f.Close()
	if contents, err := io.ReadAll(f); err != nil || string(contents) != expected {
		t.Fatal(string(contents), err)
	}
}

// Exercise net/http's real download path, including transfers beyond its
// initial 512-byte buffer, not only ResponseRecorder.
func TestCompleteDownload(t *testing.T) {
	server := httptest.NewServer(New(sample{}, "test"))
	defer server.Close()
	req, err := http.NewRequestWithContext(t.Context(), http.MethodGet, server.URL+"/api/v1/exports/market-data.zip", nil)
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
