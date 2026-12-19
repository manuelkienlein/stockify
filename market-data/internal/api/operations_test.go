package api

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"stockify/market-data/internal/market"
)

type operationsStore struct {
	Store
	job     market.Job
	imports int
}

func (s *operationsStore) Import(_ context.Context, b market.Import, preview bool) (market.ImportResult, error) {
	s.imports++
	return market.ImportResult{Dataset: b.Dataset, Rows: len(b.Currencies) + len(b.Organizations) + len(b.Instruments) + len(b.Prices) + len(b.Splits) + len(b.Rates) + len(b.Reports), Preview: preview}, nil
}

func (s *operationsStore) Enqueue(_ context.Context, r market.SyncRequest) (market.Job, error) {
	if s.job.ID != 0 {
		return market.Job{}, market.ErrBusy
	}
	s.job = market.Job{ID: 5, Origin: "api", Created: updated, Status: "queued", Request: r}
	return s.job, nil
}

func (s *operationsStore) Jobs(_ context.Context, id int64, status string, limit, offset int) ([]market.Job, error) {
	if id != 0 && id != 5 || status != "" && status != s.job.Status || offset > 0 {
		return []market.Job{}, nil
	}
	return []market.Job{s.job}, nil
}

func (s *operationsStore) Runs(context.Context, int64, int, int) ([]market.Run, error) {
	return []market.Run{}, nil
}

func (s *operationsStore) Status(context.Context) (market.Status, error) {
	return market.Status{Instruments: 2, DueFeeds: 3, DueSplits: 1, EODHD: market.Quota{Used: 7}, Sync: []market.SyncStatus{
		{Scope: "metadata_sec", Dataset: "metadata", Provider: "sec"},
		{Scope: "metadata_eodhd", Dataset: "metadata", Provider: "eodhd"},
		{Scope: "prices", Dataset: "prices", Provider: "eodhd", Failed: 1},
		{Scope: "fx", Dataset: "fx", Provider: "ecb"},
		{Scope: "sec", Dataset: "fundamentals", Provider: "sec"},
		{Scope: "eodhd", Dataset: "fundamentals", Provider: "eodhd", Succeeded: 3},
	}}, nil
}

func TestStatusSeparatesProviderSchedules(t *testing.T) {
	next := time.Date(2026, 1, 1, 22, 30, 0, 0, time.UTC)
	router := New(new(operationsStore), "read", "", Options{Schedule: func(scope string) (bool, *time.Time) {
		if scope == "eodhd" || scope == "metadata_sec" {
			return false, nil
		}
		return true, &next
	}})
	req := httptest.NewRequest("GET", "/api/status", nil)
	req.Header.Set("Authorization", "Bearer read")
	w := httptest.NewRecorder()
	router.ServeHTTP(w, req)
	var data struct{ Sync []map[string]any }
	if err := json.Unmarshal(w.Body.Bytes(), &data); err != nil || w.Code != 200 || len(data.Sync) != 6 {
		t.Fatal(err, w.Body.String())
	}
	want := map[string]bool{"prices/eodhd": true, "fx/ecb": true, "fundamentals/sec": true, "fundamentals/eodhd": false, "metadata/sec": false, "metadata/eodhd": true}
	for _, row := range data.Sync {
		key := row["dataset"].(string) + "/" + row["provider"].(string)
		enabled, ok := want[key]
		_, hasScope := row["scope"]
		_, hasNext := row["nextScheduledAt"]
		if !ok || hasScope || row["enabled"] != enabled || hasNext != enabled {
			t.Fatal(row)
		}
		if key == "fundamentals/eodhd" && row["succeeded"] != float64(3) {
			t.Fatal("disabled schedules must retain history", row)
		}
		delete(want, key)
	}
}

func TestOperations(t *testing.T) {
	db := new(operationsStore)
	api := New(db, "read", "admin", Options{Check: func(r market.SyncRequest) error {
		if r.Provider == "ecb" {
			return market.ErrInvalid
		}
		return nil
	}, Daily: 20, Minute: 5, Reserve: 2, Schedule: func(scope string) (bool, *time.Time) {
		if scope != "prices" {
			return false, nil
		}
		dt := time.Date(2026, 1, 1, 22, 30, 0, 0, time.UTC)
		return true, &dt
	}})
	const csv = "base_currency,quote_currency,rate_date,rate\nUSD,EUR,2025-01-02,0.95"
	const job = `{"dataset":"fundamentals","isin":"US0231351067"}`
	for _, tc := range []struct {
		method, path, key, body string
		code                    int
		contains                string
	}{
		{"POST", "imports/splits", "read", csv, 403, ""},
		{"POST", "imports/splits?preview=true", "admin", "isin,ex_date,new_units,old_units\nUS0378331005,2020-08-31,4,1", 200, `"rows":1`},
		{"POST", "imports/fx_rates", "read", csv, 403, ""},
		{"POST", "imports/fx_rates?preview=true", "admin", csv, 200, `"preview":true`},
		{"POST", "imports/fx_rates", "admin", csv, 200, `"rows":1`},
		{"POST", "imports/fx_rates?preview=typo", "admin", csv, 400, ""},
		{"POST", "imports/fx_rates", "admin", "{}", 415, ""},
		{"POST", "imports/fx_rates", "admin", csv + ",invalid", 400, ""},
		{"POST", "sync-jobs", "read", job, 403, ""},
		{"POST", "sync-jobs", "admin", `{"dataset":"fx"}`, 400, ""},
		{"POST", "sync-jobs", "admin", `{"dataset":"prices","from":"2100-01-01"}`, 400, ""},
		{"POST", "sync-jobs", "admin", `{"dataset":"fundamentals","provider":"unknown"}`, 400, ""},
		{"POST", "sync-jobs", "admin", `{"dataset":"prices","symbol":"bad/path"}`, 400, ""},
		{"POST", "sync-jobs", "admin", `{"dataset":"fx","symbol":"EX.US"}`, 400, ""},
		{"POST", "sync-jobs", "admin", job, 202, `"provider":"sec"`},
		{"POST", "sync-jobs", "admin", job, 409, ""},
		{"GET", "sync-jobs?status=queued&limit=1", "read", "", 200, `"status":"queued"`},
		{"GET", "sync-jobs?offset=-1", "read", "", 400, ""},
		{"GET", "sync-jobs?limit=201", "read", "", 400, ""},
		{"GET", "sync-jobs/5", "read", "", 200, `"id":5`},
		{"GET", "sync-jobs/8", "admin", "", 404, ""},
		{"GET", "sync-jobs/5/runs", "read", "", 200, "[]"},
		{"GET", "sync-jobs/5/runs?status=ok", "read", "", 400, ""},
		{"GET", "status", "", "", 401, ""},
		{"GET", "status", "read", "", 200, `"dailyLimit":20`},
		{"GET", "status", "admin", "", 200, `"dailyLimit":20`},
		{"GET", "status", "read", "", 200, `"nextScheduledAt":"2026-01-01T22:30:00Z"`},
		{"GET", "status", "read", "", 200, `"remaining":11`},
		{"GET", "status", "read", "", 200, `"duePriceFeeds":3`},
		{"GET", "status", "read", "", 200, `"dueSplitChecks":1`},
		{"GET", "metrics", "", "", 401, ""},
		{"GET", "metrics", "read", "", 200, `market_data_sync_jobs{scope="prices",status="failed"} 1`},
		{"GET", "metrics", "admin", "", 200, `market_data_sync_jobs{scope="prices",status="failed"} 1`},
	} {
		r := httptest.NewRequest(tc.method, "/api/"+tc.path, strings.NewReader(tc.body))
		r.Header.Set("Authorization", "Bearer "+tc.key)
		r.Header.Set("Content-Type", "application/json")
		if strings.HasPrefix(tc.body, "base_currency,") || strings.HasPrefix(tc.body, "isin,") {
			r.Header.Set("Content-Type", "text/csv; charset=utf-8")
		}
		w := httptest.NewRecorder()
		api.ServeHTTP(w, r)
		if w.Code != tc.code || !strings.Contains(w.Body.String(), tc.contains) {
			t.Errorf("%s: %d %s", tc.path, w.Code, w.Body.String())
		}
		if w.Code == 202 && w.Header().Get("Location") != "/api/sync-jobs/5" {
			t.Fatal(w.Header())
		}
	}
	if db.imports != 3 {
		t.Fatal(db.imports)
	}
}

func TestCatalogFilterAndErrors(t *testing.T) {
	r := httptest.NewRequest("GET", "/api/listings?limit=8&offset=2&q=biTc&kind=CRYPTO&enabled=false&assetCode=BTC", nil)
	r.Pattern = "GET /api/listings"
	f, err := catalogFilter(r)
	if err != nil || f.Limit != 8 || f.Offset != 2 || f.Search != "biTc" || f.Kind != "CRYPTO" || f.Enabled == nil || *f.Enabled || f.Key != "crypto:BTC" {
		t.Fatal(f, err)
	}
	h := New(contractStore{}, "key", "admin", Options{})
	for _, suffix := range []string{"?q=", "?offset=-1", "?limit=0", "?limit=10001", "?kind=UNKNOWN", "?enabled=0", "?enabled=true&enabled=false", "?assetCode=BTC&isin=US0378331005", "/1?q=a", "/2/missing"} {
		req := httptest.NewRequest("GET", "/api/listings"+suffix, nil)
		req.Header.Set("Authorization", "Bearer key")
		w := httptest.NewRecorder()
		h.ServeHTTP(w, req)
		if w.Code < 400 || w.Header().Get("Content-Type") != problemMediaType || !strings.Contains(w.Body.String(), `"detail":`) {
			t.Fatal(suffix, w.Code, w.Body)
		}
	}
}

func TestExportSlots(t *testing.T) {
	slots := make(chan struct{}, 1)
	slots <- struct{}{}
	h := handler{store: sample{}, exports: slots}
	req := httptest.NewRequest("GET", "/api/exports/prices.csv", nil)
	w := httptest.NewRecorder()
	h.marketData(w, req)
	if w.Code != 429 || w.Header().Get("Retry-After") == "" {
		t.Fatal(w.Code)
	}
	<-slots
	w = httptest.NewRecorder()
	h.marketData(w, req)
	if w.Code != 200 || len(slots) != 0 {
		t.Fatal(w.Code)
	}
}

func TestHTTPMetrics(t *testing.T) {
	h := New(new(operationsStore), "read", "admin", Options{})
	get := func(path string) string {
		r := httptest.NewRequest("GET", "/api/"+path, nil)
		r.Header.Set("Authorization", "Bearer read")
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		return w.Body.String()
	}
	get("status")
	get("unknown?symbol=private")
	metrics := get("metrics")
	for _, fragment := range []string{
		`market_data_http_requests_total{class="2xx"} 1`,
		`market_data_http_requests_total{class="4xx"} 1`,
		`market_data_http_request_duration_seconds_bucket{le="+Inf"} 2`,
		`market_data_http_request_duration_seconds_count 2`,
		`market_data_build_info{`,
		`go_goroutines `,
		`market_data_http_requests_in_flight 1`,
		`market_data_active_imports 0`,
		`market_data_http_rate_limited_total 0`,
		`market_data_pending_price_refreshes 0`,
		`market_data_db_wait_duration_seconds_total 0`,
		`market_data_sync_next_scheduled_seconds{scope="prices"} 0`,
	} {
		if !strings.Contains(metrics, fragment) {
			t.Error("missing metric", fragment)
		}
	}
	if strings.Contains(metrics, "private") {
		t.Fatal("unexpected request data in metrics")
	}
}

func TestProblemDetails(t *testing.T) {
	h := New(new(catalogStub), "read", "admin", Options{})
	for _, tc := range []struct {
		method, path, body string
		want               int
	}{
		{"GET", "/api/unknown", "", 404},
		{"GET", "/api/version", "", 404},
		{"PUT", "/api/listings/18", "{}", 405},
		{"GET", "/api/status?extra=1", "", 400},
		{"GET", "/api/prices?isin=", "", 400},
		{"GET", "/api/reports?from=2025-01-02&from=2025-01-03", "", 400},
		{"GET", "/api/exports/organizations.csv?assetCode=BTC", "", 400},
		{"POST", "/api/organizations", `{"name":"` + strings.Repeat("x", 1<<20) + `"}`, 413},
		{"POST", "/api/organizations", `{"name":"Apple"}` + strings.Repeat(" ", 1<<20), 413},
	} {
		r := httptest.NewRequest(tc.method, tc.path, strings.NewReader(tc.body))
		r.Header.Set("Authorization", "Bearer admin")
		r.Header.Set("Content-Type", "application/json")
		if tc.want == 413 {
			r.ContentLength = -1
		}
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		var problem struct {
			Status                    int
			Type, Title, Detail, Code string
		}
		if w.Code != tc.want || w.Header().Get("Content-Type") != "application/problem+json" || json.Unmarshal(w.Body.Bytes(), &problem) != nil || problem.Status != tc.want || problem.Title != http.StatusText(tc.want) || problem.Type != "about:blank" || problem.Detail == "" || problem.Code == "" {
			t.Errorf("%s %s: %d %v %s", tc.method, tc.path, w.Code, w.Header(), w.Body)
		}
		if tc.want == 405 {
			allow := w.Header().Get("Allow")
			if !strings.Contains(allow, "GET") || !strings.Contains(allow, "DELETE") || strings.Contains(allow, "PUT") {
				t.Errorf("unexpected Allow %q", allow)
			}
		}
	}
}

type pagedStore struct{ sample }

func (pagedStore) Instruments(_ context.Context, f market.CatalogFilter) ([]market.Instrument, error) {
	if f.Limit != 2 || f.Search != "Apple & Co" {
		return nil, errors.New("bad pagination or search")
	}
	if f.Offset == 0 {
		return []market.Instrument{{ID: 1}, {ID: 2}}, nil
	}
	return []market.Instrument{{ID: 2}}, nil
}

func (pagedStore) Jobs(_ context.Context, _ int64, status string, limit, offset int) ([]market.Job, error) {
	if limit != 2 || status != "queued" {
		return nil, errors.New("bad pagination or status")
	}
	if offset == 0 {
		return []market.Job{{ID: 2}, {ID: 1}}, nil
	}
	return []market.Job{{ID: 1}}, nil
}

func (pagedStore) Quotes(_ context.Context, f market.Filter, visit func(market.Quote) error) error {
	if f.Limit != 2 || f.AssetCode != "BTC" {
		return errors.New("bad pagination or asset")
	}
	if f.After.FeedID == 0 {
		if err := visit(market.Quote{ListingID: 1, FeedID: 7, Price: market.Price{Date: "2020-01-01"}}); err != nil {
			return err
		}
	}
	return visit(market.Quote{ListingID: 2})
}

func TestNextPageLink(t *testing.T) {
	h := New(pagedStore{}, "read", "admin", Options{})
	for _, resource := range []string{"instruments?q=Apple+%26+Co", "sync-jobs?status=queued", "prices?assetCode=BTC"} {
		target := "/api/" + resource + "&limit=1"
		for page := 0; page < 2; page++ {
			r := httptest.NewRequest("GET", target, nil)
			r.Header.Set("Authorization", "Bearer read")
			w := httptest.NewRecorder()
			h.ServeHTTP(w, r)
			var rows []json.RawMessage
			if w.Code != 200 || json.Unmarshal(w.Body.Bytes(), &rows) != nil || len(rows) != 1 {
				t.Fatalf("%s: %d %s", target, w.Code, w.Body)
			}
			link := w.Header().Get("Link")
			if page == 0 {
				next, ok := strings.CutSuffix(link, `>; rel="next"`)
				parameter := "offset=1"
				if strings.HasPrefix(resource, "prices") {
					parameter = "cursor="
				}
				if !ok || !strings.HasPrefix(next, "</api/") || !strings.Contains(next, parameter) {
					t.Fatalf("invalid next link %q", link)
				}
				target = next[1:]
			} else if link != "" {
				t.Fatalf("unexpected link on final page: %q", link)
			}
		}
	}
}

func TestMetadataJob(t *testing.T) {
	for _, tc := range []struct {
		body   string
		status int
		mode   string
	}{
		{`{"dataset":"metadata","provider":"eodhd","isin":"US0231351067"}`, 202, "fill_missing"},
		{`{"dataset":"metadata","provider":"sec","mode":"overwrite"}`, 202, "overwrite"},
		{`{"dataset":"metadata"}`, 400, ""},
		{`{"dataset":"metadata","provider":"ecb"}`, 400, ""},
		{`{"dataset":"metadata","provider":"sec","mode":"replace"}`, 400, ""},
		{`{"dataset":"metadata","provider":"sec","from":"2025-01-01"}`, 400, ""},
		{`{"dataset":"metadata","provider":"eodhd","symbol":"AMZN.US","isin":"US0231351067"}`, 400, ""},
		{`{"dataset":"fundamentals","provider":"sec","mode":"overwrite"}`, 400, ""},
	} {
		db := new(operationsStore)
		api := New(db, "read", "admin", Options{Check: func(market.SyncRequest) error { return nil }})
		r := httptest.NewRequest("POST", "/api/sync-jobs", strings.NewReader(tc.body))
		r.Header.Set("Authorization", "Bearer admin")
		r.Header.Set("Content-Type", "application/json")
		w := httptest.NewRecorder()
		api.ServeHTTP(w, r)
		req := db.job.Request
		if w.Code != tc.status || req.Mode != tc.mode || tc.status == 202 && req.Scope() != "metadata_"+req.Provider {
			t.Fatal(tc.body, w.Code, w.Body.String())
		}
	}
}
