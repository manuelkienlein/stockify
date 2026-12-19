package api

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"mime"
	"net/http"
	"strconv"
	"time"

	"stockify/market-data/internal/importcsv"
	"stockify/market-data/internal/market"
)

func (h handler) importCSV(w http.ResponseWriter, r *http.Request) {
	media, _, err := mime.ParseMediaType(r.Header.Get("Content-Type"))
	if err != nil || media != "text/csv" {
		problem(w, "expected text/csv", http.StatusUnsupportedMediaType)
		return
	}
	q, err := parseQuery(r)
	if err != nil {
		problem(w, err.Error(), 400)
		return
	}
	h.metrics.imports.Inc()
	defer h.metrics.imports.Dec()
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
	slog.Info("sync job queued", "request_id", w.Header().Get("X-Request-ID"), "job", j.ID, "scope", req.Scope())
	w.Header().Set("Location", r.URL.Path+"/"+strconv.FormatInt(j.ID, 10))
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(http.StatusAccepted)
	jsonResponse(w, j)
}

func jobPage(r *http.Request) (pagination, string, error) {
	q, err := parseQuery(r)
	if err != nil {
		return pagination{}, "", err
	}
	p, err := parsePage(q, 50, 200)
	return p, q.Get("status"), err
}

func (h handler) jobs(w http.ResponseWriter, r *http.Request) {
	id, err := identifier(r)
	p, status, pageErr := jobPage(r)
	if err != nil || pageErr != nil || (id != 0 && r.URL.RawQuery != "") {
		problem(w, "invalid job filter or id", 400)
		return
	}
	jobs, err := h.store.Jobs(r.Context(), id, status, p.limit+1, p.offset)
	respond(w, r, jobs, id != 0, err, p)
}

func (h handler) runs(w http.ResponseWriter, r *http.Request) {
	id, err := identifier(r)
	p, _, pageErr := jobPage(r)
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
	ctx, cancel := context.WithTimeout(r.Context(), 5*time.Second)
	defer cancel()
	v, err := h.store.Status(ctx)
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
	if h.options.Schedule != nil {
		for i := range v.Sync {
			v.Sync[i].Enabled, v.Sync[i].Next = h.options.Schedule(v.Sync[i].Scope)
		}
	}
	if r.URL.Path == "/api/status" {
		jsonResponse(w, v)
		return
	}
	h.serveMetrics(w, r, v)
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
	w.Header().Set("Location", fmt.Sprintf("/api/sync-jobs/%d", id))
	w.WriteHeader(http.StatusAccepted)
}
