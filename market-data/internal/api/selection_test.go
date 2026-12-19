package api

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"stockify/market-data/internal/market"
)

// Capture exactly what reaches the storage boundary. A fixture that always
// returns the first instrument would hide lost path IDs or dropped filters.
type selectionStore struct {
	sample
	catalog market.CatalogFilter
	splits  market.Filter
}

const instrumentID = 4294967313

func (s *selectionStore) Instruments(_ context.Context, f market.CatalogFilter) ([]market.Instrument, error) {
	s.catalog = f
	switch f.ID {
	case 404:
		return nil, nil
	case 500:
		return nil, errors.New("private database detail")
	}
	return []market.Instrument{{ID: instrumentID, ISIN: "US0378331005", Name: "Apple", Kind: "STOCK", Fundamentals: []market.ProviderMapping{}}}, nil
}

func (s *selectionStore) Listings(_ context.Context, f market.CatalogFilter) ([]market.Listing, error) {
	if f.ID == 500 {
		return nil, errors.New("private database detail")
	}
	if f.ID == instrumentID {
		return []market.Listing{{ID: f.ID}}, nil
	}
	return nil, nil
}

func (s *selectionStore) Quotes(context.Context, market.Filter, func(market.Quote) error) error {
	return nil
}

func (s *selectionStore) Splits(_ context.Context, f market.Filter, visit func(market.Split) error) error {
	s.splits = f
	if f.InstrumentID != 0 && f.InstrumentID != instrumentID || f.Provider == "" {
		return nil
	}
	return visit(market.Split{ISIN: "US0378331005", ExDate: "2020-08-31", NewUnits: 4, OldUnits: 1, Source: f.Provider, Updated: updated})
}

func TestInstrumentSelection(t *testing.T) {
	store := new(selectionStore)
	router := New(store, "read", "admin", Options{})
	get := func(path string, want int) string {
		t.Helper()
		req := httptest.NewRequest(http.MethodGet, "/api/"+path, nil)
		req.Header.Set("Authorization", "Bearer read")
		w := httptest.NewRecorder()
		router.ServeHTTP(w, req)
		if w.Code != want || strings.Contains(w.Body.String(), "private database detail") {
			t.Fatalf("%s: got %d instead of %d: %s", path, w.Code, want, w.Body)
		}
		return w.Body.String()
	}
	const detail = "instruments/4294967313"
	var item market.Instrument
	if err := json.Unmarshal([]byte(get(detail, 200)), &item); err != nil || item.ID != instrumentID ||
		store.catalog != (market.CatalogFilter{ID: instrumentID, Limit: 1}) {
		t.Fatal(item, store.catalog, err)
	}
	get("instruments?wkn=865985&ticker=AAPL", 200)
	if store.catalog.WKN != "865985" || store.catalog.Ticker != "AAPL" {
		t.Fatal(store.catalog)
	}
	for _, path := range []string{"instruments?isIn=invalid", "instruments?ticker=X%2FA", "instruments?wkn=ABCDE", "instruments?kind=unknown", "instruments/US0378331005", "instruments/17?limit=1"} {
		get(path, 400)
	}
	for _, provider := range []string{"MANUAL", "EODHD"} {
		for path, id := range map[string]int64{"splits": 0, detail + "/splits": instrumentID} {
			data := get(path+"?provider="+provider+"&from=2020-01-01&to=2020-12-31&limit=2", 200)
			if f := store.splits; f.Provider != provider || f.InstrumentID != id || f.Limit != 3 ||
				f.From != "2020-01-01" || f.To != "2020-12-31" || !strings.Contains(data, `"provider":"`+provider+`"`) {
				t.Fatal(path, f, data)
			}
		}
	}
	for _, path := range []string{detail + "/listings", detail + "/splits", "listings/4294967313/prices"} {
		if got := get(path, 200); got != "[]\n" {
			t.Fatal(path, got)
		}
	}
	for _, id := range []string{"404", "500"} {
		want := 404
		if id == "500" {
			want = 500
		}
		for _, path := range []string{"instruments/" + id, "instruments/" + id + "/splits", "instruments/" + id + "/listings", "listings/" + id + "/prices", "listings/" + id + "/feeds"} {
			get(path, want)
		}
	}
}
