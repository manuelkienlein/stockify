package api

import (
	"context"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"stockify/market-data/internal/market"
)

type catalogStub struct {
	Store
	instrument                      market.InstrumentInput
	listing                         market.ListingInput
	issuer                          market.Organization
	currency                        market.Currency
	priceSource, fundamentalsSource market.SourceInput
}

func (s *catalogStub) SaveInstrument(_ context.Context, id int64, i market.InstrumentInput) (int64, error) {
	if id == 99 {
		return 0, market.ErrNotFound
	}
	s.instrument = i
	return 17, nil
}

func (s *catalogStub) CreateListing(_ context.Context, l market.ListingInput) (int64, error) {
	s.listing = l
	return 18, nil
}

func (s *catalogStub) SaveOrganization(_ context.Context, id int64, o market.Organization) (int64, error) {
	s.issuer = o
	return 19, nil
}

func (s *catalogStub) SavePriceSource(_ context.Context, id int64, provider string, source market.SourceInput) (bool, error) {
	if id != 18 || provider != "eodhd" {
		return false, market.ErrNotFound
	}
	created := s.priceSource.ProviderSymbol == ""
	s.priceSource = source
	return created, nil
}

func (s *catalogStub) SaveFundamentalsSource(_ context.Context, id int64, provider string, source market.SourceInput) (bool, error) {
	if id != 17 || provider != "eodhd" {
		return false, market.ErrNotFound
	}
	created := s.fundamentalsSource.ProviderSymbol == ""
	s.fundamentalsSource = source
	return created, nil
}

func (s *catalogStub) SaveCurrency(_ context.Context, create bool, c market.Currency) error {
	s.currency = c
	return nil
}

func (s *catalogStub) DeleteInstrument(context.Context, int64) error { return market.ErrConflict }

func (s *catalogStub) DeleteListing(context.Context, int64) error { return market.ErrBusy }

func (s *catalogStub) DeleteOrganization(context.Context, int64) error { return nil }

func (s *catalogStub) DeleteCurrency(context.Context, string) error { return nil }

func (s *catalogStub) Currencies(context.Context, string) ([]market.Currency, error) {
	return []market.Currency{s.currency}, nil
}

func TestCatalogWrites(t *testing.T) {
	stub := new(catalogStub)
	h := New(stub, "read", "admin", Options{})
	const instrument = `{"isin":"US0378331005","name":"Apple","organizationId":19,"wkn":"865985","ticker":"AAPL"}`
	const listing = `{"instrumentId":17,"symbol":"AAPL","exchange":"XNAS","currency":"USD"}`
	for _, tc := range []struct {
		method, path, key, body string
		status                  int
		location                string
	}{
		{"POST", "instruments", "", instrument, 401, ""},
		{"POST", "instruments", "read", instrument, 403, ""},
		{"DELETE", "organizations/19", "read", "", 403, ""},
		{"PUT", "currencies/GBP", "read", "{}", 403, ""},
		{"POST", "instruments", "admin", instrument, 201, "instruments/17"},
		{"POST", "listings", "admin", `{"instrumentId":17,"symbol":"AAPL","exchange":"XNAS","currency":"USD"}`, 201, "listings/18"},
		{"PUT", "listings/18/feeds/eodhd/AAPL.US", "read", `{"providerSymbol":"AAPL.US"}`, 403, ""},
		{"PUT", "listings/18/feeds/eodhd/AAPL.US", "admin", `{"interval":"DAILY"}`, 201, "listings/18/feeds/eodhd/AAPL.US"},
		{"PUT", "listings/18/feeds/eodhd/AAPL.US", "admin", `{"interval":"DAILY"}`, 204, ""},
		{"PUT", "listings/18/feeds/eodhd/AAPL.US", "admin", `{}`, 400, ""},
		{"PUT", "listings/18/feeds/eodhd/bad", "admin", `{"interval":"DAILY"}`, 400, ""},
		{"PUT", "listings/18/feeds/eodhd/AAPL.US", "admin", `{"interval":"DAILY","providerSymbol":"OTHER.US"}`, 400, ""},
		{"PUT", "instruments/17/fundamentals/eodhd", "admin", `{"providerSymbol":"APC.XETRA","enabled":false}`, 201, "instruments/17/fundamentals/eodhd"},
		{"PUT", "instruments/17/fundamentals/eodhd", "admin", `{"providerSymbol":"APC.XETRA","enabled":false}`, 204, ""},
		{"PUT", "listings/18/feeds/eodhd/AAPL.US", "admin", `{"providerSymbol":"AAPL.US","interval":"DISABLED","enabled":true}`, 400, ""},
		{"PUT", "listings/18/feeds/other/AAPL.US", "admin", `{"providerSymbol":"AAPL.US"}`, 400, ""},
		{"PUT", "instruments/17/fundamentals/eodhd", "admin", `{"providerSymbol":"../x"}`, 400, ""},
		{"POST", "listings", "admin", listing, 201, "listings/18"},
		{"POST", "organizations", "admin", `{"name":"Apple","secCik":"320193"}`, 201, "organizations/19"},
		{"POST", "currencies", "admin", `{"code":"GBP","fxEnabled":true}`, 201, "currencies/GBP"},
		{"GET", "currencies/GBP", "admin", "", 200, ""},
		{"GET", "currencies", "read", "", 200, ""},
		{"GET", "currencies?isin=x", "read", "", 400, ""},
		{"PUT", "instruments/17", "admin", instrument, 204, ""},
		{"PUT", "instruments/99", "admin", instrument, 404, ""},
		{"POST", "instruments", "admin", instrument + "{}", 400, ""},
		{"POST", "instruments", "admin", `{"isin":"US0378331005","name":"Apple","expenseRatioPct":"0.5"}`, 400, ""},
		{"POST", "instruments", "admin", `{"isin":"US0378331005","name":"Apple","typo":1}`, 400, ""},
		{"PUT", "organizations/19", "admin", `{"name":"Apple","secCik":"0"}`, 400, ""},
		{"POST", "listings", "admin", strings.Replace(listing, "}", ",\"providerSymbol\":\"AAPL.US\"}", 1), 400, ""},
		{"PUT", "listings/18", "admin", listing, 405, ""},
		{"POST", "currencies", "admin", `{"code":"EUR","fxEnabled":true}`, 400, ""},
		{"PUT", "currencies/GBP", "admin", "null", 400, ""},
		{"PUT", "currencies/GBP", "admin", `{"code":"USD"}`, 409, ""},
		{"DELETE", "instruments/17", "admin", "", 409, ""},
		{"DELETE", "listings/18", "admin", "", 409, ""},
		{"DELETE", "organizations/19", "admin", "", 204, ""},
		{"DELETE", "currencies/GBP", "admin", "", 204, ""},
	} {
		r := httptest.NewRequest(tc.method, "/api/"+tc.path, strings.NewReader(tc.body))
		r.Header.Set("Authorization", "Bearer "+tc.key)
		r.Header.Set("Content-Type", "application/json")
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		if w.Code != tc.status || tc.location != "" && w.Header().Get("Location") != "/api/"+tc.location {
			t.Errorf("%s %s: %d %v %s", tc.method, tc.path, w.Code, w.Header(), w.Body.String())
		}
	}
	if stub.priceSource.Enabled != nil || stub.priceSource.ProviderSymbol != "AAPL.US" || stub.fundamentalsSource.Enabled == nil || *stub.fundamentalsSource.Enabled || stub.fundamentalsSource.ProviderSymbol != "APC.XETRA" {
		t.Fatal(stub)
	}
	if stub.instrument.WKN != "865985" || stub.instrument.Ticker != "AAPL" || stub.instrument.Kind != "STOCK" || stub.instrument.OrganizationID != 19 || stub.issuer.SECCIK != "0000320193" || !stub.currency.FXEnabled {
		t.Fatal(stub)
	}
	for _, adminKey := range []string{"", "read"} {
		r := httptest.NewRequest(http.MethodDelete, "/api/organizations/19", nil)
		r.Header.Set("Authorization", "Bearer read")
		w := httptest.NewRecorder()
		New(stub, "read", adminKey, Options{}).ServeHTTP(w, r)
		if w.Code != http.StatusForbidden {
			t.Fatal(w.Code)
		}
	}
}

func TestInstrumentInputContract(t *testing.T) {
	stub := new(catalogStub)
	handler := New(stub, "read", "admin", Options{})
	for _, body := range []string{
		`{"name":"Stock","isin":"US0378331005","organizationId":0}`,
		`{"name":"Stock","isin":"US0378331005","wkn":null}`,
		`{"name":"Stock","isin":"US0378331005","wkn":"ABCDE"}`,
		`{"name":"Stock","isin":"US0378331005","wkn":865985}`,
		`{"name":"Stock","isin":"US0378331005","ticker":"BAD/NAME"}`,
		`{"name":"Stock","isin":"US0378331005","ticker":""}`,
		`{"name":"Stock","isin":"US0378331005","Ticker":"ABC"}`,
		`{"name":"Stock","isin":"US0378331005","assetCode":""}`,
		`{"name":"Bitcoin","kind":"CRYPTO","assetCode":"BTC","wkn":"123456"}`,
	} {
		req := httptest.NewRequest("POST", "/api/instruments", strings.NewReader(body))
		req.Header.Set("Authorization", "Bearer admin")
		req.Header.Set("Content-Type", "application/json")
		w := httptest.NewRecorder()
		handler.ServeHTTP(w, req)
		if w.Code != 400 || stub.instrument.Name != "" {
			t.Fatalf("%s: %d %s", body, w.Code, w.Body)
		}
	}
}
