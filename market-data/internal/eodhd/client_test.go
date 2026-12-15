package eodhd

import (
	"context"
	"errors"
	"io"
	"net/http"
	"strings"
	"testing"
	"time"

	"stockify/market-data/internal/config"
	"stockify/market-data/internal/market"
)

func TestPriceValidation(t *testing.T) {
	day, _ := market.Date("2026-01-02")
	good := `[{"date":"2026-01-02","open":"91","high":101,"low":90,"close":93.233456789012345678,"volume":0,"adjusted_close":9.275e1}]`
	prices, err := parse([]byte(good), day, day)
	if err != nil || len(prices) != 1 || prices[0].Close != "93.233456789012345678" || prices[0].Volume != "0" || prices[0].AdjustedClose != "92.75" {
		t.Fatalf("%v %v", prices, err)
	}
	for _, bad := range []string{"null", "{}", "[] extra", good[:len(good)-1] + "," + good[1:], strings.Replace(good, "2026-01-02", "2026-01-03", 1)} {
		if _, err := parse([]byte(bad), day, day); err == nil {
			t.Error("accepted", bad)
		}
	}
	for _, part := range []string{`"close":null`, `"close":0`, `"close":-1`, `"close":1e20`, `"close":1e-19`, `"close":1e100000`, `"close":1,"high":2`, `"close":1,"open":1,"high":2,"low":2`, `"close":1,"volume":-1`} {
		if _, err := parse([]byte(`[{"date":"2026-01-02",`+part+`}]`), day, day); err == nil {
			t.Error("accepted", part)
		}
	}
}

type allowance struct {
	calls int
	until time.Time
}

func (a *allowance) Reserve(_ context.Context, _, _, cost int) (time.Duration, error) {
	a.calls += cost
	return 0, nil
}

func (a *allowance) Block(_ context.Context, t time.Time) error { a.until = t; return nil }

type transport func(*http.Request) (*http.Response, error)

func (f transport) RoundTrip(r *http.Request) (*http.Response, error) { return f(r) }

func TestRequest(t *testing.T) {
	day, _ := market.Date("2026-01-02")
	for _, code := range []int{200, 401, 402, 429, 503} {
		q := new(allowance)
		c := New("secret-token", config.Provider{Timeout: time.Second}, q)
		c.http.Transport = transport(func(r *http.Request) (*http.Response, error) {
			if r.URL.Host != "eodhd.com" || r.URL.Path != "/api/eod/AAPL.US" || r.URL.Query().Get("from") != "2026-01-02" || r.URL.Query().Get("api_token") != "secret-token" {
				t.Error("incorrect request")
			}
			return &http.Response{StatusCode: code, Header: http.Header{"Retry-After": {"120"}}, Body: io.NopCloser(strings.NewReader(`[{"date":"2026-01-02","close":12.3}]`))}, nil
		})
		rows, err := c.Prices(t.Context(), "AAPL.US", day, day)
		if q.calls != 1 {
			t.Errorf("%d reservations", q.calls)
		}
		if code == 200 {
			if len(rows) != 1 || err != nil {
				t.Fatal(rows, err)
			}
		} else if err == nil || strings.Contains(err.Error(), "secret-token") {
			t.Fatal("missing or unsafe error")
		}
		if code == 402 || code == 429 || code == 503 {
			if !errors.Is(err, market.ErrBlocked) || !q.until.After(time.Now()) {
				t.Fatal(err, q.until)
			}
		}
	}
}

func TestNetworkErrorRedactsURL(t *testing.T) {
	q := new(allowance)
	c := New("secret-token", config.Provider{}, q)
	ctx, cancel := context.WithCancel(t.Context())
	c.http.Transport = transport(func(r *http.Request) (*http.Response, error) {
		cancel()
		return nil, errors.New(r.URL.String())
	})
	_, err := c.Prices(ctx, "AAPL.US", time.Now(), time.Now())
	if !errors.Is(err, context.Canceled) || strings.Contains(err.Error(), "secret-token") {
		t.Fatal(err)
	}
}

type usageRecorder struct{ used, limit int }

func (r *usageRecorder) ReconcileUsage(_ context.Context, _ string, used, limit int) error {
	r.used, r.limit = used, limit
	return nil
}

func TestUsageAndAuth(t *testing.T) {
	q := new(allowance)
	client := New("test", config.Provider{Timeout: time.Second}, q)
	var store usageRecorder
	status := 200
	client.http.Transport = transport(func(r *http.Request) (*http.Response, error) {
		if r.URL.Path != "/api/user" {
			t.Fatal("wrong endpoint")
		}
		return &http.Response{StatusCode: status, Body: io.NopCloser(strings.NewReader(`{"apiRequests":59,"apiRequestsDate":"2026-01-02","dailyRateLimit":100000}`))}, nil
	})
	if err := client.Reconcile(t.Context(), &store); err != nil || store.used != 59 || store.limit != 100000 {
		t.Fatal(store, err)
	}
	status = 401
	if err := client.Reconcile(t.Context(), &store); !errors.Is(err, market.ErrCredentials) {
		t.Fatal(err)
	}
}

func TestSplits(t *testing.T) {
	day, _ := market.Date("2026-01-02")
	const body = `[{"date":"2020-08-31","split":"4.000000/1.000000"},{"date":"2025-01-02","split":"0.25/1"},{"date":"2026-01-02","split":"1.50/1.00"}]`
	q := new(allowance)
	c := New("secret-token", config.Provider{Timeout: time.Second}, q)
	c.http.Transport = transport(func(r *http.Request) (*http.Response, error) {
		if r.URL.Path != "/api/splits/AAPL.US" || r.URL.Query().Get("to") != "2026-01-02" || r.URL.Query().Get("fmt") != "json" || r.URL.Query().Get("api_token") != "secret-token" {
			t.Error("wrong split request")
		}
		return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader(body))}, nil
	})
	rows, err := c.Splits(t.Context(), "AAPL.US", "US0378331005", day)
	if err != nil || q.calls != 1 || len(rows) != 3 {
		t.Fatal(rows, err)
	}
	for i, want := range [][2]int32{{4, 1}, {1, 4}, {3, 2}} {
		r := rows[i]
		if r.ISIN != "US0378331005" || r.Source != "EODHD" || r.NewUnits != want[0] || r.OldUnits != want[1] {
			t.Error(r)
		}
	}
	for _, bad := range []string{"null", "{}", `[{"date":"2026-01-03","split":"2/1"}]`, `[{"date":"2026-01-02","split":"2/1"},{"date":"2026-01-02","split":"3/1"}]`} {
		if _, err := parseSplits([]byte(bad), "US0378331005", day); err == nil {
			t.Error("accepted", bad)
		}
	}
}
