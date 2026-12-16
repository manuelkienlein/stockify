package api

import (
	"errors"
	"fmt"
	"mime"
	"net/http"
	"net/url"
	"runtime"
	"strconv"
	"time"

	"stockify/market-data/internal/buildinfo"
	"stockify/market-data/internal/importcsv"
	"stockify/market-data/internal/market"
)

func (h handler) importCSV(w http.ResponseWriter, r *http.Request) {
	media, _, err := mime.ParseMediaType(r.Header.Get("Content-Type"))
	if err != nil || media != "text/csv" {
		problem(w, "expected text/csv", http.StatusUnsupportedMediaType)
		return
	}
	q, err := url.ParseQuery(r.URL.RawQuery)
	if err != nil || (len(q) != 0 && (len(q) != 1 || len(q["preview"]) != 1 || (q.Get("preview") != "true" && q.Get("preview") != "false"))) {
		problem(w, "expected optional preview=true or false", 400)
		return
	}
	batch, err := importcsv.Read(r.PathValue("dataset"), r.Body)
	if errors.Is(err, importcsv.ErrTooLarge) {
		problem(w, err.Error(), 413)
		return
	}
	if err != nil {
		problem(w, err.Error(), 400)
		return
	}
	result, err := h.store.Import(r.Context(), batch, q.Get("preview") == "true")
	if err != nil {
		writeResult(w, r, 0, "", err)
		return
	}
	jsonResponse(w, result)
}

func (h handler) enqueue(w http.ResponseWriter, r *http.Request) {
	if r.URL.RawQuery != "" {
		problem(w, "unexpected query", 400)
		return
	}
	var req market.SyncRequest
	if !decodeBody(w, r, &req) {
		return
	}
	if err := req.Normalize(time.Now()); err != nil {
		problem(w, err.Error(), 400)
		return
	}
	if h.options.Check == nil {
		problem(w, "sync not configured", 503)
		return
	}
	if err := h.options.Check(req); err != nil {
		writeResult(w, r, 0, "", err)
		return
	}
	j, err := h.store.Enqueue(r.Context(), req)
	if err != nil {
		writeResult(w, r, 0, "", err)
		return
	}
	w.Header().Set("Location", r.URL.Path+"/"+strconv.FormatInt(j.ID, 10))
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(http.StatusAccepted)
	jsonResponse(w, j)
}

func jobPage(r *http.Request, filter bool) (pagination, string, error) {
	q, err := parseQuery(r)
	if err != nil {
		return pagination{}, "", err
	}
	for name := range q {
		switch name {
		case "limit", "offset":
		case "status":
			if !filter {
				return pagination{}, "", errors.New("unexpected status filter")
			}
			switch q.Get("status") {
			case "queued", "running", "ok", "failed", "partial", "cancelled", "deferred":
			default:
				return pagination{}, "", errors.New("invalid job status")
			}
		default:
			return pagination{}, "", errors.New("unknown query parameter")
		}
	}
	p, err := parsePage(q, 50, 200)
	return p, q.Get("status"), err
}

func (h handler) jobs(w http.ResponseWriter, r *http.Request) {
	id, err := identifier(r)
	p, status, pageErr := jobPage(r, true)
	if err != nil || pageErr != nil || (id != 0 && r.URL.RawQuery != "") {
		problem(w, "invalid job filter or id", 400)
		return
	}
	jobs, err := h.store.Jobs(r.Context(), id, status, p.limit+1, p.offset)
	respond(w, r, jobs, id != 0, err, p)
}

func (h handler) runs(w http.ResponseWriter, r *http.Request) {
	id, err := identifier(r)
	p, _, pageErr := jobPage(r, false)
	if err != nil || pageErr != nil {
		problem(w, "invalid pagination or job id", 400)
		return
	}
	jobs, err := h.store.Jobs(r.Context(), id, "", 1, 0)
	if err != nil {
		fail(w, err)
		return
	}
	if len(jobs) == 0 {
		problem(w, "not found", 404)
		return
	}
	runs, err := h.store.Runs(r.Context(), id, p.limit+1, p.offset)
	respond(w, r, runs, false, err, p)
}

func (h handler) status(w http.ResponseWriter, r *http.Request) {
	if r.URL.RawQuery != "" {
		problem(w, "unexpected query", 400)
		return
	}
	v, err := h.store.Status(r.Context())
	if err != nil {
		fail(w, err)
		return
	}
	v.EODHD.Daily, v.EODHD.Minute = h.options.Daily, h.options.Minute
	v.EODHD.Reserve = h.options.Reserve
	if v.EODHD.RemoteDaily > 0 {
		v.EODHD.Daily = min(v.EODHD.Daily, v.EODHD.RemoteDaily)
	}
	v.EODHD.Remaining = max(0, v.EODHD.Daily-v.EODHD.Reserve-v.EODHD.Used)
	if r.URL.Path == "/api/v1/status" {
		if h.options.Next != nil {
			for i := range v.Sync {
				v.Sync[i].Next = h.options.Next(v.Sync[i].Scope)
			}
		}
		jsonResponse(w, v)
		return
	}

	w.Header().Set("Content-Type", "text/plain; version=0.0.4; charset=utf-8")
	fmt.Fprintf(w, "market_data_instruments %d\nmarket_data_listings %d\nmarket_data_active_price_feeds %d\nmarket_data_fx_currencies %d\n",
		v.Instruments, v.Listings, v.ActiveFeeds, v.FXCurrencies)
	fmt.Fprintf(w, "market_data_eodhd_units_today %d\nmarket_data_eodhd_daily_limit %d\nmarket_data_eodhd_requests_last_minute %d\nmarket_data_eodhd_minute_limit %d\n",
		v.EODHD.Used, v.EODHD.Daily, v.EODHD.LastMinute, v.EODHD.Minute)
	fmt.Fprintf(w, "market_data_eodhd_blocked_until_seconds %d\n", unix(v.EODHD.BlockedUntil))
	h.metrics.write(w)
	fmt.Fprintf(w, "market_data_build_info{version=%q,revision=%q,go_version=%q,api_version=%q} 1\n", buildinfo.Version, buildinfo.Revision, runtime.Version(), buildinfo.API)
	fmt.Fprintf(w, "market_data_due_price_feeds %d\nmarket_data_due_split_checks %d\n", v.DueFeeds, v.DueSplits)
	fmt.Fprintf(w, "market_data_stale_price_feeds %d\nmarket_data_db_connections_open %d\nmarket_data_db_connections_in_use %d\nmarket_data_db_connections_max %d\nmarket_data_active_exports %d\n", v.StaleFeeds, v.DBOpen, v.DBInUse, v.DBMax, len(h.exports))
	fmt.Fprintf(w, "market_data_eodhd_units_remaining %d\nmarket_data_eodhd_units_reserved %d\nmarket_data_eodhd_price_units_today %d\nmarket_data_eodhd_fundamental_units_today %d\n", v.EODHD.Remaining, v.EODHD.Reserve, v.EODHD.PriceUnits, v.EODHD.FundamentalUnits)
	for _, s := range v.Sync {
		fmt.Fprintf(w, "market_data_sync_last_duration_seconds{scope=%q} %g\n", s.Scope, s.Duration)
		for _, value := range []struct {
			name string
			n    int64
		}{{"queued", s.Queued}, {"running", s.Running}, {"ok", s.Succeeded}, {"failed", s.Failed}, {"deferred", s.Deferred}, {"partial", s.Partial}, {"cancelled", s.Cancelled}} {
			fmt.Fprintf(w, "market_data_sync_jobs{scope=%q,status=%q} %d\n", s.Scope, value.name, value.n)
		}
		fmt.Fprintf(w, "market_data_sync_last_success_seconds{scope=%q} %d\nmarket_data_sync_last_failure_seconds{scope=%q} %d\n", s.Scope, unix(s.LastSuccess), s.Scope, unix(s.LastFailure))
	}
}

func unix(t *time.Time) int64 {
	if t == nil {
		return 0
	}
	return t.Unix()
}

func (h handler) cancel(w http.ResponseWriter, r *http.Request) {
	id, err := identifier(r)
	if err != nil || r.URL.RawQuery != "" || r.ContentLength != 0 {
		problem(w, "expected a job id without body or query", 400)
		return
	}
	if err = h.store.CancelJob(r.Context(), id); err != nil {
		writeResult(w, r, 0, "", err)
		return
	}
	w.Header().Set("Location", fmt.Sprintf("/api/v1/sync-jobs/%d", id))
	w.WriteHeader(http.StatusAccepted)
}
