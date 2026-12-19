package api

import (
	"bytes"
	"encoding/json"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestAccessLog(t *testing.T) {
	var logs bytes.Buffer
	old := slog.Default()
	slog.SetDefault(slog.New(slog.NewJSONHandler(&logs, nil)))
	defer slog.SetDefault(old)
	h := New(new(operationsStore), "private-token", "", Options{})
	r := httptest.NewRequest("GET", "/api/sync-jobs/123456789?private-filter=private-query", nil)
	r.Header.Set("Authorization", "Bearer private-token")
	r.Header.Set("X-Request-ID", "private-external")
	w := httptest.NewRecorder()
	h.ServeHTTP(w, r)
	var entry struct {
		ID     string `json:"request_id"`
		Route  string
		Status int
		Bytes  int `json:"response_bytes"`
	}
	if err := json.Unmarshal(logs.Bytes(), &entry); err != nil {
		t.Fatal(err)
	}
	if entry.ID == "" || entry.ID != w.Header().Get("X-Request-ID") || entry.Route != "/api/sync-jobs/{id}" ||
		entry.Status != 400 || entry.Bytes != w.Body.Len() || strings.Contains(logs.String(), "private") || strings.Contains(logs.String(), "123456789") {
		t.Fatal(logs.String())
	}
}

func TestRecoveryBeforeAndAfterWrite(t *testing.T) {
	var logs bytes.Buffer
	old := slog.Default()
	slog.SetDefault(slog.New(slog.NewJSONHandler(&logs, nil)))
	defer slog.SetDefault(old)
	m := newHTTPMetrics()
	h := m.wrap(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/partial" {
			w.Write([]byte("partial"))
		}
		panic("secret panic value")
	}))
	w := httptest.NewRecorder()
	h.ServeHTTP(w, httptest.NewRequest("GET", "/early", nil))
	if w.Code != 500 || w.Header().Get("Content-Type") != problemMediaType || !json.Valid(w.Body.Bytes()) ||
		strings.Contains(w.Body.String()+logs.String(), "secret panic value") {
		t.Fatal(w.Code, w.Body.String(), logs.String())
	}
	w = httptest.NewRecorder()
	defer func() {
		if recover() != http.ErrAbortHandler || w.Body.String() != "partial" {
			t.Fatal("must abort a partial response")
		}
	}()
	h.ServeHTTP(w, httptest.NewRequest("GET", "/partial", nil))
}
