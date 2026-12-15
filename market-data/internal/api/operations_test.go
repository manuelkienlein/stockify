package api

import (
	"context"
	"net/http/httptest"
	"strings"
	"testing"

	"stockify/market-data/internal/market"
)

type operationsStore struct {
	Store
	job     market.Job
	imports int
}

func (s *operationsStore) Import(_ context.Context, b market.Import, preview bool) (market.ImportResult, error) {
	s.imports++
	return market.ImportResult{Dataset: b.Dataset, Rows: len(b.Rates), Preview: preview}, nil
}

func (s *operationsStore) Enqueue(_ context.Context, r market.SyncRequest) (market.Job, error) {
	if s.job.ID != 0 {
		return market.Job{}, market.ErrBusy
	}
	s.job = market.Job{ID: 5, Status: "queued", Request: r}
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
	return market.Status{Instruments: 2, Sync: []market.SyncStatus{{Scope: "prices", Failed: 1}}}, nil
}

func TestOperations(t *testing.T) {
	db := new(operationsStore)
	api := New(db, "read", "admin", Options{Check: func(r market.SyncRequest) error {
		if r.Provider == "ecb" {
			return market.ErrInvalid
		}
		return nil
	}, Daily: 20, Minute: 5})
	const csv = "currency,rate_date,eur_per_unit\nUSD,2025-01-02,0.95"
	const job = `{"dataset":"fundamentals","isin":"US0231351067"}`
	for _, tc := range []struct {
		method, path, key, body string
		code                    int
		contains                string
	}{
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
		{"GET", "metrics", "", "", 401, ""},
		{"GET", "metrics", "read", "", 200, `market_data_sync_jobs{scope="prices",status="failed"} 1`},
		{"GET", "metrics", "admin", "", 200, `market_data_sync_jobs{scope="prices",status="failed"} 1`},
	} {
		r := httptest.NewRequest(tc.method, "/api/v1/"+tc.path, strings.NewReader(tc.body))
		r.Header.Set("Authorization", "Bearer "+tc.key)
		r.Header.Set("Content-Type", "application/json")
		if strings.HasPrefix(tc.body, "currency,") {
			r.Header.Set("Content-Type", "text/csv; charset=utf-8")
		}
		w := httptest.NewRecorder()
		api.ServeHTTP(w, r)
		if w.Code != tc.code || !strings.Contains(w.Body.String(), tc.contains) {
			t.Errorf("%s: %d %s", tc.path, w.Code, w.Body.String())
		}
		if w.Code == 202 && w.Header().Get("Location") != "/api/v1/sync-jobs/5" {
			t.Fatal(w.Header())
		}
	}
	if db.imports != 2 {
		t.Fatal(db.imports)
	}
}
