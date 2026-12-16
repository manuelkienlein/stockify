package api

import (
	"context"
	"encoding/json"
	"mime"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/getkin/kin-openapi/openapi3"

	"stockify/market-data/internal/buildinfo"
	"stockify/market-data/internal/market"
)

// Drive the real HTTP router with deterministic data, including all write
// operations. New endpoints must supply a successful response fixture.
type contractStore struct{ sample }

func (contractStore) PingContext(context.Context) error { return nil }

func (contractStore) Instruments(_ context.Context, f market.CatalogFilter) ([]market.Instrument, error) {
	if f.ID == 17 {
		return []market.Instrument{{ID: 17, Name: "Apple", Kind: "STOCK", ISIN: "US0378331005", Fundamentals: []market.ProviderMapping{{Provider: "EODHD", ProviderSymbol: "AAPL.US", Enabled: true}}}}, nil
	}
	return []market.Instrument{{ID: 1, Name: "Bitcoin", Kind: "CRYPTO", AssetCode: "BTC", Fundamentals: []market.ProviderMapping{}}}, nil
}

func (contractStore) Listings(context.Context, market.CatalogFilter) ([]market.Listing, error) {
	return []market.Listing{{ID: 1, InstrumentID: 1, AssetCode: "BTC", Symbol: "BTC", Exchange: "XOFF", Currency: "USD", Feeds: []market.ProviderMapping{{Provider: "EODHD", ProviderSymbol: "BTC-USD.CC", Interval: "WEEKLY", Enabled: true}}}}, nil
}

func (contractStore) DeletePriceSource(context.Context, int64, string, string) error { return nil }

func (contractStore) DeleteFundamentalsSource(context.Context, int64, string) error { return nil }

func (contractStore) DeleteInstrument(context.Context, int64) error { return nil }

func (contractStore) DeleteListing(context.Context, int64) error { return nil }

func (contractStore) DeleteOrganization(context.Context, int64) error { return nil }

func (contractStore) DeleteCurrency(context.Context, string) error { return nil }

func (s *operationsStore) CancelJob(_ context.Context, id int64) error {
	if id != s.job.ID {
		return market.ErrNotFound
	}
	s.job.CancelRequested = true
	return nil
}

func TestOpenAPIResponses(t *testing.T) {
	spec, err := openapi3.NewLoader().LoadFromFile("../../openapi.yaml")
	if err != nil {
		t.Fatal(err)
	}
	if err = spec.Validate(t.Context()); err != nil {
		t.Fatal(err)
	}
	if spec.Info.Version != buildinfo.API {
		t.Fatal("API version mismatch")
	}
	bodies := map[string]string{
		"Instrument":            `{"name":"Apple","isin":"US0378331005","kind":"STOCK"}`,
		"Organization":          `{"name":"Apple"}`,
		"Listing":               `{"instrumentId":1,"symbol":"AAPL","currency":"USD","exchange":"XNAS"}`,
		"Currency":              `{"code":"USD"}`,
		"setPriceSource":        `{"interval":"WEEKLY"}`,
		"setFundamentalsSource": `{"providerSymbol":"AAPL.US"}`,
		"enqueueSync":           `{"dataset":"prices"}`,
		"importCSV":             "base_currency,quote_currency,rate_date,rate\nUSD,EUR,2025-01-02,0.95",
	}
	for path, item := range spec.Paths.Map() {
		for method, op := range item.Operations() {
			t.Run(op.OperationID, func(t *testing.T) {
				id := "1"
				if op.OperationID == "setPriceSource" {
					id = "18"
				}
				if strings.HasSuffix(op.OperationID, "FundamentalsSource") {
					id = "17"
				}
				if strings.Contains(path, "sync-jobs") {
					id = "5"
				}
				target := strings.NewReplacer("{id}", id, "{provider}", "eodhd", "{symbol}", "BTC-USD.CC", "{code}", "USD", "{dataset}", "fx_rates").Replace(path)
				var store Store = contractStore{}
				if method == "POST" || method == "PUT" {
					store = new(catalogStub)
				}
				if strings.Contains(path, "/sync-jobs") || strings.Contains(path, "/imports/") || path == "/api/v1/status" || path == "/api/v1/metrics" {
					s := new(operationsStore)
					if op.OperationID != "enqueueSync" {
						s.job = market.Job{ID: 5, Created: updated, Origin: "api", Status: "queued", Request: market.SyncRequest{Dataset: "prices"}}
					}
					store = s
				}
				api := New(store, "read", "admin", Options{Check: func(market.SyncRequest) error { return nil }})
				body := bodies[strings.TrimPrefix(strings.TrimPrefix(op.OperationID, "create"), "replace")]
				if op.RequestBody != nil {
					if media := op.RequestBody.Value.Content["application/json"]; media != nil {
						var input any
						if err := json.Unmarshal([]byte(body), &input); err != nil {
							t.Fatal(err)
						}
						if err := media.Schema.Value.VisitJSON(input); err != nil {
							t.Fatalf("request schema: %v", err)
						}
						if op.Responses.Status(413) == nil {
							t.Error("missing JSON size limit response")
						}
					}
				}
				for _, param := range op.Parameters {
					if param.Value.Name == "limit" && op.Responses.Status(200).Value.Headers["Link"] == nil {
						t.Error("paginated response must document Link")
					}
				}
				check := func(auth string, expected int) {
					t.Helper()
					r := httptest.NewRequest(method, target, strings.NewReader(body))
					if auth != "" {
						r.Header.Set("Authorization", "Bearer "+auth)
					}
					r.Header.Set("Content-Type", "application/json")
					if op.OperationID == "importCSV" {
						r.Header.Set("Content-Type", "text/csv")
					}
					w := httptest.NewRecorder()
					api.ServeHTTP(w, r)
					if expected == 0 && w.Code/100 != 2 || expected != 0 && w.Code != expected {
						t.Fatalf("%d: %s", w.Code, w.Body)
					}
					res := op.Responses.Status(w.Code)
					if res == nil {
						t.Fatalf("undocumented HTTP %d", w.Code)
					}
					for name := range res.Value.Headers {
						if name == "Link" {
							continue
						}
						if w.Header().Get(name) == "" {
							t.Errorf("missing header %s", name)
						}
					}
					if len(res.Value.Content) == 0 {
						if w.Body.Len() != 0 {
							t.Error("expected empty body")
						}
						return
					}
					media, _, _ := mime.ParseMediaType(w.Header().Get("Content-Type"))
					shape := res.Value.Content[media]
					if shape == nil || shape.Schema == nil {
						t.Fatalf("undocumented media type %q", media)
					}
					var value any = w.Body.String()
					if media == "application/json" || media == problemMediaType {
						if err := json.Unmarshal(w.Body.Bytes(), &value); err != nil {
							t.Fatal(err)
						}
					} else if w.Body.Len() == 0 {
						t.Fatal("empty response")
					}
					if err := shape.Schema.Value.VisitJSON(value); err != nil {
						t.Fatal(err)
					}
				}
				if strings.HasPrefix(path, "/api/") {
					check("", 401)
					if method != "GET" {
						check("read", 403)
					}
				}
				if method == "PUT" && strings.HasSuffix(op.OperationID, "Source") {
					check("admin", 201)
					check("admin", 204)
				} else {
					check("admin", 0)
				}
			})
		}
	}
}
