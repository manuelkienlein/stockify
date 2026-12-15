package api

import (
	"encoding/json"
	"fmt"
	"log/slog"
	"net/http"
	"strings"
	"sync/atomic"
	"time"
)

const problemMediaType = "application/problem+json"

// Keep router, download and domain errors in the same Problem Details format.
func problem(w http.ResponseWriter, message string, status int) {
	title := http.StatusText(status)
	w.Header().Set("Content-Type", problemMediaType)
	w.WriteHeader(status)
	if err := json.NewEncoder(w).Encode(map[string]any{
		"type": "about:blank", "title": title, "status": status, "detail": message,
		"code": strings.ToLower(strings.ReplaceAll(title, " ", "_")),
	}); err != nil {
		slog.Warn("write problem details", "error", err)
	}
}

type observedWriter struct {
	http.ResponseWriter
	status   int
	suppress bool
}

func (w *observedWriter) Unwrap() http.ResponseWriter { return w.ResponseWriter }

func (w *observedWriter) WriteHeader(status int) {
	if w.status != 0 {
		return
	}
	w.status = status
	if status >= 400 && w.Header().Get("Content-Type") != problemMediaType {
		w.Header().Del("Content-Length")
		w.suppress = true
		problem(w.ResponseWriter, http.StatusText(status), status)
		return
	}
	w.ResponseWriter.WriteHeader(status)
}

func (w *observedWriter) Write(data []byte) (int, error) {
	if w.suppress {
		return len(data), nil
	}
	if w.status == 0 {
		w.status = 200
	}
	return w.ResponseWriter.Write(data)
}

// Fixed status classes avoid instrument IDs, search strings or credentials in labels.
var latencyBounds = [...]time.Duration{
	5 * time.Millisecond, 25 * time.Millisecond, 100 * time.Millisecond,
	500 * time.Millisecond, time.Second, 5 * time.Second, 30 * time.Second,
}

type httpMetrics struct {
	buckets [len(latencyBounds) + 1]atomic.Uint64
	classes [6]atomic.Uint64
	nanos   atomic.Uint64
}

func (m *httpMetrics) wrap(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		start := time.Now()
		observed := &observedWriter{ResponseWriter: w}
		next.ServeHTTP(observed, r)
		status := observed.status
		if status == 0 {
			status = 200
		}
		m.classes[status/100].Add(1)
		elapsed := time.Since(start)
		m.nanos.Add(uint64(elapsed))
		bucket := 0
		for bucket < len(latencyBounds) && elapsed > latencyBounds[bucket] {
			bucket++
		}
		m.buckets[bucket].Add(1)
	})
}

func (m *httpMetrics) write(w http.ResponseWriter) {
	fmt.Fprintln(w, "# TYPE market_data_http_requests_total counter")
	for i := 1; i <= 5; i++ {
		count := m.classes[i].Load()
		fmt.Fprintf(w, "market_data_http_requests_total{class=\"%dxx\"} %d\n", i, count)
	}
	// Sum disjoint buckets at scrape time. Concurrent requests cannot
	// cause a later cumulative bucket to be smaller than an earlier one.
	fmt.Fprintln(w, "# TYPE market_data_http_request_duration_seconds histogram")
	var total uint64
	for i, upper := range latencyBounds {
		total += m.buckets[i].Load()
		fmt.Fprintf(w, "market_data_http_request_duration_seconds_bucket{le=\"%g\"} %d\n", upper.Seconds(), total)
	}
	total += m.buckets[len(latencyBounds)].Load()
	fmt.Fprintf(w, "market_data_http_request_duration_seconds_bucket{le=\"+Inf\"} %d\n", total)
	fmt.Fprintf(w, "market_data_http_request_duration_seconds_sum %f\nmarket_data_http_request_duration_seconds_count %d\n", float64(m.nanos.Load())/1e9, total)
}
