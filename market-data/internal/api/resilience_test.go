package api

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"

	"stockify/market-data/internal/export"
	"stockify/market-data/internal/market"
)

type unavailableStore struct{ sample }

func (unavailableStore) PingContext(context.Context) error {
	return errors.New("private database detail")
}
func (unavailableStore) Status(context.Context) (market.Status, error) {
	return market.Status{}, errors.New("private database detail")
}

func TestOutageKeepsLivenessSeparate(t *testing.T) {
	h := New(unavailableStore{}, "read", "", Options{})
	for path, code := range map[string]int{"/health/live": 200, "/health/ready": 503, "/api/v1/status": 500, "/api/v1/metrics": 500} {
		r := httptest.NewRequest(http.MethodGet, path, nil)
		r.Header.Set("Authorization", "Bearer read")
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		if w.Code != code || !json.Valid(w.Body.Bytes()) || strings.Contains(w.Body.String(), "private database detail") {
			t.Errorf("%s: %d %q", path, w.Code, w.Body.String())
		}
	}
}

type interruptedExport struct {
	sample
	started chan struct{}
	release chan struct{}
	err     error
}

func (s *interruptedExport) Quotes(ctx context.Context, _ market.Filter, visit func(market.Quote) error) error {
	// Exceed the CSV writer's buffer before the source fails.
	if err := visit(market.Quote{Symbol: strings.Repeat("X", 8192)}); err != nil {
		return err
	}
	close(s.started)
	select {
	case <-s.release:
		return s.err
	case <-ctx.Done():
		return ctx.Err()
	}
}

func TestConcurrentExportFailureIsAtomic(t *testing.T) {
	dir := t.TempDir()
	t.Setenv("TMPDIR", dir)
	for _, tc := range []struct {
		name string
		err  error
		code int
	}{
		{"interrupted", errors.New("private database detail"), 500},
		{"too large", export.ErrSize, 422},
	} {
		t.Run(tc.name, func(t *testing.T) {
			store := &interruptedExport{started: make(chan struct{}), release: make(chan struct{}), err: tc.err}
			h := New(store, "read", "", Options{MaxExports: 1})
			get := func(file string) *httptest.ResponseRecorder {
				r := httptest.NewRequestWithContext(t.Context(), http.MethodGet, "/api/v1/exports/"+file, nil)
				r.Header.Set("Authorization", "Bearer read")
				w := httptest.NewRecorder()
				h.ServeHTTP(w, r)
				return w
			}
			done := make(chan *httptest.ResponseRecorder, 1)
			go func() { done <- get("prices.csv") }()
			select {
			case <-store.started:
			case w := <-done:
				t.Fatalf("did not start: %d", w.Code)
			}
			busy := get("splits.csv")
			close(store.release)
			first := <-done
			if busy.Code != 429 || busy.Header().Get("Retry-After") == "" {
				t.Fatal(busy.Code, busy.Header())
			}
			if first.Code != tc.code || first.Header().Get("Content-Disposition") != "" || !json.Valid(first.Body.Bytes()) || strings.Contains(first.Body.String(), "private database detail") {
				t.Fatalf("returned partial export or internal details: %d %q", first.Code, first.Body.String())
			}
			if next := get("splits.csv"); next.Code != 200 {
				t.Fatal("export slot not released", next.Code)
			}
			if files, err := os.ReadDir(dir); err != nil || len(files) != 0 {
				t.Fatal("temporary exports left behind", files, err)
			}
		})
	}
}
