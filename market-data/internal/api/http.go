package api

import (
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"log/slog"
	"net/http"
	"runtime/debug"
	"strconv"
	"strings"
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
	bytes    int64
}

func (w *observedWriter) Unwrap() http.ResponseWriter { return w.ResponseWriter }

func (w *observedWriter) WriteHeader(status int) {
	if w.status != 0 {
		return
	}
	w.status = status
	if status >= 400 && w.Header().Get("Content-Type") != problemMediaType {
		w.Header().Del("Content-Length")
		w.status = 0
		problem(w, http.StatusText(status), status)
		w.suppress = true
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
	n, err := w.ResponseWriter.Write(data)
	w.bytes += int64(n)
	return n, err
}

// Only use server-defined route patterns. Redirects and unmatched paths can
// contain arbitrary input. Never log query strings, tokens or request bodies.
func route(r *http.Request) string {
	_, pattern, matched := strings.Cut(r.Pattern, " ")
	if matched {
		return pattern
	}
	if r.Pattern == "/api/" {
		return "/api/"
	}
	return "unmatched"
}

func (m *httpMetrics) wrap(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		start := time.Now()
		var id [16]byte
		rand.Read(id[:])
		requestID := hex.EncodeToString(id[:])
		w.Header().Set("X-Request-ID", requestID)
		observed := &observedWriter{ResponseWriter: w}
		m.active.Inc()
		defer func() {
			m.active.Dec()
			recovered := recover()
			abort := recovered == http.ErrAbortHandler
			if recovered != nil && !abort {
				m.panics.Inc()
				// Panic values may contain request payloads or credentials.
				slog.Error("HTTP handler panic", "request_id", requestID, "route", route(r), "stack", string(debug.Stack()))
				if observed.status == 0 {
					w.Header().Del("Content-Length")
					w.Header().Del("Content-Disposition")
					problem(observed, "request failed", http.StatusInternalServerError)
				} else {
					abort = true
				}
			}
			status := observed.status
			if status == 0 {
				status = http.StatusOK
			}
			if status == http.StatusTooManyRequests {
				m.limited.Inc()
			}
			elapsed := time.Since(start)
			m.duration.Observe(elapsed.Seconds())
			m.requests.WithLabelValues(strconv.Itoa(status/100) + "xx").Inc()
			level := slog.LevelInfo
			switch {
			case status >= 500:
				level = slog.LevelError
			case abort || status >= 400:
				level = slog.LevelWarn
			case r.Pattern == "GET /health" || r.Pattern == "GET /api/metrics":
				level = slog.LevelDebug
			}
			slog.Log(r.Context(), level, "http request", "request_id", requestID, "method", r.Method, "route", route(r),
				"status", status, "duration_ms", float64(elapsed.Microseconds())/1000, "response_bytes", observed.bytes, "aborted", abort)
			if abort {
				panic(http.ErrAbortHandler)
			}
		}()
		next.ServeHTTP(observed, r)
	})
}
