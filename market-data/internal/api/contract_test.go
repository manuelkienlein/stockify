package api

import (
	"context"
	"encoding/json"
	"mime"
	"net/http/httptest"
	"net/url"
	"strconv"
	"strings"
	"testing"
	"time"

	"github.com/getkin/kin-openapi/openapi3"

	"stockify/market-data/internal/market"
)

// Drive the real HTTP router with deterministic data, including all write
// operations. New endpoints must supply a successful response fixture.
type contractStore struct{ sample }

func (contractStore) Instruments(_ context.Context, f market.CatalogFilter) ([]market.Instrument, error) {
	if f.ID == 17 || f.WKN == "865985" || f.Ticker == "AAPL" {
		return []market.Instrument{{ID: 17, Metadata: market.Metadata{InstrumentFields: market.InstrumentFields{WKN: "865985", Ticker: "AAPL"}}, Name: "Apple", Kind: "STOCK", ISIN: "US0378331005", Fundamentals: []market.ProviderMapping{{Provider: "EODHD", ProviderSymbol: "AAPL.US", Enabled: true}}}}, nil
	}
	if f.ID != 0 && f.ID != 1 {
		return nil, nil
	}
	return []market.Instrument{{ID: 1, Name: "Bitcoin", Kind: "CRYPTO", AssetCode: "BTC", Fundamentals: []market.ProviderMapping{}}}, nil
}

func (contractStore) Listings(context.Context, market.CatalogFilter) ([]market.Listing, error) {
	return []market.Listing{{ID: 1, InstrumentID: 1, AssetCode: "BTC", Symbol: "BTC", Exchange: "XOFF", Currency: "USD", Feeds: []market.ProviderMapping{{Provider: "EODHD", ProviderSymbol: "BTC-USD.CC", Interval: "WEEKLY", Enabled: true}}}}, nil
}

func (contractStore) DeletePriceSource(context.Context, int64, string, string) error { return nil }

func (contractStore) DeleteFundamentalsSource(context.Context, int64, string) error { return nil }

func (contractStore) SyncCatalog(context.Context) (market.SyncCatalog, error) {
	at := time.Date(2026, 1, 2, 22, 0, 0, 0, time.UTC)
	btc := market.SyncInstrument{ID: 1, Key: "crypto:BTC", Kind: "CRYPTO", Name: "Bitcoin", Symbol: "BTC", Currency: "USD",
		ActiveFeeds: 1, Exchange: "XOFF", LastPriceSync: &at, LatestQuote: &market.SyncQuote{Date: "2026-01-02",
			Close: "91234.56", Currency: "USD", Exchange: "XOFF", Source: "EODHD.BTC-USD.CC", UpdatedAt: at}}
	return market.SyncCatalog{Instruments: []market.SyncInstrument{btc}, Pairs: []market.SyncPair{}, Currencies: []market.Currency{}}, nil
}

func (contractStore) DeleteInstrumentWithFeeds(context.Context, int64) error { return nil }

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
	if spec.Info.Version != "unversioned" {
		t.Fatal("expected an unversioned API")
	}
	bodies := map[string]string{
		"Instrument":            `{"name":"Apple","isin":"US0378331005","wkn":"865985","ticker":"AAPL","kind":"STOCK"}`,
		"Organization":          `{"name":"Apple"}`,
		"Listing":               `{"instrumentId":1,"symbol":"AAPL","currency":"USD","exchange":"XNAS"}`,
		"Currency":              `{"code":"USD"}`,
		"setPriceSource":        `{"interval":"WEEKLY"}`,
		"setFundamentalsSource": `{"providerSymbol":"AAPL.US"}`,
		"exportSelection":       `{"all":false,"dataset":"ALL","instruments":["US0378331005"]}`,
		"enqueueSync":           `{"dataset":"prices"}`,
		"importCSV":             csvFixtures["fx_rates"],
	}
	for path, item := range spec.Paths.Map() {
		for method, op := range item.Operations() {
			t.Run(op.OperationID, func(t *testing.T) {
				id := "1"
				if op.OperationID == "setPriceSource" {
					id = "18"
				}
				if strings.HasSuffix(op.OperationID, "FundamentalsSource") || op.OperationID == "getInstrument" {
					id = "17"
				}
				if strings.Contains(path, "sync-jobs") {
					id = "5"
				}
				resolve := func(pattern string) string {
					return strings.NewReplacer("{id}", id, "{provider}", "eodhd", "{symbol}", "BTC-USD.CC", "{code}", "USD", "{dataset}", "fx_rates").Replace(pattern)
				}
				target := resolve(path)
				var store Store = contractStore{}
				if (method == "POST" || method == "PUT") && op.OperationID != "exportSelection" {
					store = new(catalogStub)
				}
				if strings.Contains(path, "/sync-jobs") || strings.Contains(path, "/imports/") || path == "/api/status" || path == "/api/metrics" {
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
				mediaType := "application/json"
				if op.OperationID == "importCSV" {
					mediaType = "text/csv"
				}
				check := func(target, auth, body, contentType string, expected int) {
					t.Helper()
					r := httptest.NewRequest(method, target, strings.NewReader(body))
					if auth != "" {
						r.Header.Set("Authorization", "Bearer "+auth)
					}
					r.Header.Set("Content-Type", contentType)
					w := httptest.NewRecorder()
					api.ServeHTTP(w, r)
					if expected == 0 && w.Code/100 != 2 || expected != 0 && w.Code != expected {
						t.Fatalf("%s %s: got %d, want %d: %s", method, target, w.Code, expected, w.Body)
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
					check(target, "", body, mediaType, 401)
					if method != "GET" && op.OperationID != "exportSelection" {
						check(target, "read", body, mediaType, 403)
					}
				}
				if op.RequestBody != nil {
					check(target, "admin", body, "text/plain", 415)
					check(target, "admin", "", mediaType, 400)
					if mediaType == "application/json" {
						check(target, "admin", `{"unexpected":true}`, mediaType, 400)
						check(target, "admin", body+"{}", mediaType, 400)
					}
				}
				check(target+"?unexpected=1", "admin", body, mediaType, 400)
				for _, ref := range op.Parameters {
					param := ref.Value
					if param.In == "path" {
						bad := strings.Replace(path, "{"+param.Name+"}", "invalid!", 1)
						check(resolve(bad), "admin", body, mediaType, 400)
						if param.Name == "id" {
							for _, invalid := range []string{"0", "-1", "9223372036854775808"} {
								check(resolve(strings.Replace(path, "{id}", invalid, 1)), "admin", body, mediaType, 400)
							}
						}
						if param.Name == "dataset" {
							for _, name := range param.Schema.Value.Enum {
								dataset := name.(string)
								check(strings.Replace(path, "{dataset}", dataset, 1)+"?preview=true", "admin", csvFixtures[dataset], mediaType, 200)
							}
						}
					}
				}
				checkQueryContract(t, target, op, func(path string, status int) {
					t.Helper()
					check(path, "admin", body, mediaType, status)
				})
				if method == "PUT" && strings.HasSuffix(op.OperationID, "Source") {
					check(target, "admin", body, mediaType, 201)
					check(target, "admin", body, mediaType, 204)
				} else if method == "GET" || op.OperationID == "exportSelection" {
					check(target, "read", body, mediaType, 200)
				} else {
					check(target, "admin", body, mediaType, 0)
				}
			})
		}
	}
}

var csvFixtures = map[string]string{
	"currencies":    "code,name,fx_enabled\nUSD,Dollar,false",
	"organizations": "organization_name\nApple",
	"instruments":   "isin,name,wkn,ticker\nUS0378331005,Apple,865985,AAPL",
	"prices":        "isin,quote_date,currency,close_price\nUS0378331005,2025-01-02,USD,123",
	"splits":        "isin,ex_date,new_units,old_units\nUS0378331005,2020-08-31,4,1",
	"reports":       "isin,fiscal_year,fiscal_period,period_end,currency,revenue\nUS0378331005,2025,FY,2025-12-31,USD,123",
	"fx_rates":      "base_currency,quote_currency,rate_date,rate\nUSD,EUR,2025-01-02,0.95",
}

// Exercise every documented query parameter, including all enum choices, and
// ensure parameters from other operations are rejected rather than ignored.
func checkQueryContract(t *testing.T, target string, op *openapi3.Operation, check func(string, int)) {
	t.Helper()
	values := map[string]string{
		"isin": "US0378331005", "assetCode": "BTC", "ticker": "AAPL", "wkn": "865985",
		"q": "Apple & Co", "kind": "STOCK", "enabled": "true", "limit": "1", "offset": "0",
		"from": "2025-01-02", "to": "2025-12-31", "updatedSince": "2025-01-02T00:00:00+01:00",
		"baseCurrency": "EUR", "quoteCurrency": "USD", "provider": "EODHD", "providerSymbol": "AAPL.US",
		"preview": "true", "status": "queued", "cursor": "invalid",
	}
	for _, ref := range op.Parameters {
		param := ref.Value
		if param.In != "query" {
			continue
		}
		name := param.Name
		value, ok := values[name]
		if !ok {
			t.Fatalf("no fixture for query parameter %s", name)
		}
		delete(values, name)
		schema := param.Schema.Value
		if name == "cursor" {
			pos := market.Position{Date: "2025-01-02", FeedID: 1, ISIN: "US0378331005", Source: "MANUAL", Base: "EUR", Quote: "USD", Currency: "USD", Year: 2025, Period: "FY"}
			value = cursor(httptest.NewRequest("GET", target, nil), pos)
		}
		candidates := []string{value}
		if len(schema.Enum) > 0 {
			candidates = nil
			for _, choice := range schema.Enum {
				candidates = append(candidates, choice.(string))
			}
			check(target+"?"+name+"=INVALID", 400)
		} else if schema.Type.Is("boolean") {
			candidates = []string{"true", "false"}
			check(target+"?"+name+"=invalid", 400)
		} else if schema.Type.Is("integer") {
			check(target+"?"+name+"="+strconv.Itoa(int(*schema.Min)-1), 400)
			if schema.Max != nil {
				candidates = append(candidates, strconv.Itoa(int(*schema.Max)))
				check(target+"?"+name+"="+strconv.Itoa(int(*schema.Max)+1), 400)
			}
		}
		for _, candidate := range candidates {
			q := url.Values{name: {candidate}}
			if name == "providerSymbol" {
				q.Set("provider", "EODHD")
			}
			check(target+"?"+q.Encode(), 200)
			q.Add(name, candidate)
			check(target+"?"+q.Encode(), 400)
		}
		check(target+"?"+name+"=", 400)
	}
	for name, value := range values {
		check(target+"?"+name+"="+url.QueryEscape(value), 400)
	}
}
