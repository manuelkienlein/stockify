package api

import (
	"archive/zip"
	"bytes"
	"context"
	"encoding/csv"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"stockify/market-data/internal/market"
	"testing"
)

type sample struct{ Store }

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
