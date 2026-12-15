package api

import (
	"errors"
	"fmt"
	"mime"
	"net/http"
	"net/url"
	"strconv"
	"time"

	"stockify/market-data/internal/importcsv"
	"stockify/market-data/internal/market"
)

func (h handler) importCSV(w http.ResponseWriter, r *http.Request) {
	media, _, err := mime.ParseMediaType(r.Header.Get("Content-Type"))
	if err != nil || media != "text/csv" {
		http.Error(w, "expected text/csv", http.StatusUnsupportedMediaType)
		return
	}
	q, err := url.ParseQuery(r.URL.RawQuery)
	if err != nil || (len(q) != 0 && (len(q) != 1 || len(q["preview"]) != 1 || (q.Get("preview") != "true" && q.Get("preview") != "false"))) {
		http.Error(w, "expected optional preview=true or false", 400)
		return
	}
	batch, err := importcsv.Read(r.PathValue("dataset"), r.Body)
	if errors.Is(err, importcsv.ErrTooLarge) {
		http.Error(w, err.Error(), 413)
		return
	}
	if err != nil {
		http.Error(w, err.Error(), 400)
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
		http.Error(w, "unexpected query", 400)
		return
	}
	var req market.SyncRequest
	if !decodeBody(w, r, &req) {
		return
	}
	if err := req.Normalize(time.Now()); err != nil {
		http.Error(w, err.Error(), 400)
		return
	}
	if h.options.Check == nil {
		http.Error(w, "sync not configured", 503)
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

func page(r *http.Request, filter bool) (status string, limit, offset int, ok bool) {
	values, err := url.ParseQuery(r.URL.RawQuery)
	if err != nil {
		return
	}
	limit = 50
	for name, v := range values {
		if len(v) != 1 {
			return
		}
		switch name {
		case "limit":
			limit, err = strconv.Atoi(v[0])
			if err != nil || limit < 1 || limit > 200 {
				return
			}
		case "offset":
			offset, err = strconv.Atoi(v[0])
			if err != nil || offset < 0 {
				return
			}
		case "status":
			if !filter {
				return
			}
			switch v[0] {
			case "queued", "running", "ok", "failed", "deferred":
				status = v[0]
			default:
				return
			}
		default:
			return
		}
	}
	ok = true
	return
}

func (h handler) jobs(w http.ResponseWriter, r *http.Request) {
	id, err := identifier(r)
	status, limit, offset, ok := page(r, true)
	if err != nil || !ok || (id != 0 && r.URL.RawQuery != "") {
		http.Error(w, "invalid job filter or id", 400)
		return
	}
	jobs, err := h.store.Jobs(r.Context(), id, status, limit, offset)
	catalogResponse(w, r, jobs, id != 0, err)
}

func (h handler) runs(w http.ResponseWriter, r *http.Request) {
	id, err := identifier(r)
	_, limit, offset, ok := page(r, false)
	if err != nil || !ok {
		http.Error(w, "invalid pagination or job id", 400)
		return
	}
	jobs, err := h.store.Jobs(r.Context(), id, "", 1, 0)
	if err != nil {
		fail(w, err)
		return
	}
	if len(jobs) == 0 {
		http.NotFound(w, r)
		return
	}
	runs, err := h.store.Runs(r.Context(), id, limit, offset)
	catalogResponse(w, r, runs, false, err)
}

func (h handler) status(w http.ResponseWriter, r *http.Request) {
	if r.URL.RawQuery != "" {
		http.Error(w, "unexpected query", 400)
		return
	}
	v, err := h.store.Status(r.Context())
	if err != nil {
		fail(w, err)
		return
	}
	v.EODHD.Daily, v.EODHD.Minute = h.options.Daily, h.options.Minute
	if r.URL.Path == "/api/v1/status" {
		jsonResponse(w, v)
		return
	}

	w.Header().Set("Content-Type", "text/plain; version=0.0.4; charset=utf-8")
	fmt.Fprintf(w, "market_data_instruments %d\nmarket_data_listings %d\nmarket_data_active_price_feeds %d\nmarket_data_fx_currencies %d\n",
		v.Instruments, v.Listings, v.ActiveFeeds, v.FXCurrencies)
	fmt.Fprintf(w, "market_data_eodhd_units_today %d\nmarket_data_eodhd_daily_limit %d\nmarket_data_eodhd_requests_last_minute %d\nmarket_data_eodhd_minute_limit %d\n",
		v.EODHD.Used, v.EODHD.Daily, v.EODHD.LastMinute, v.EODHD.Minute)
	fmt.Fprintf(w, "market_data_eodhd_blocked_until_seconds %d\n", unix(v.EODHD.BlockedUntil))
	for _, s := range v.Sync {
		for _, value := range []struct {
			name string
			n    int64
		}{{"queued", s.Queued}, {"running", s.Running}, {"ok", s.Succeeded}, {"failed", s.Failed}, {"deferred", s.Deferred}} {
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
