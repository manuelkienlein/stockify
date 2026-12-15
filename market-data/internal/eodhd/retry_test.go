package eodhd

import (
	"context"
	"errors"
	"io"
	"net/http"
	"strings"
	"testing"
	"testing/synctest"
	"time"

	"stockify/market-data/internal/config"
	"stockify/market-data/internal/market"
)

func TestRetryBudget(t *testing.T) {
	for _, tc := range []struct {
		name     string
		codes    []int
		duration time.Duration
		success  bool
	}{
		{"transient outage", []int{500, 502, 200}, 3 * time.Second, true},
		{"provider offline", []int{503, 503, 503}, 3 * time.Second, false},
		{"request timeout", []int{408, 200}, time.Second, true},
		{"unknown symbol", []int{404}, 0, false},
		{"redirect", []int{302}, 0, false},
	} {
		t.Run(tc.name, func(t *testing.T) {
			synctest.Test(t, func(t *testing.T) {
				q := new(allowance)
				client := New("test-key", config.Provider{Timeout: time.Second}, q)
				calls := 0
				client.http.Transport = transport(func(r *http.Request) (*http.Response, error) {
					if calls >= len(tc.codes) || q.calls != calls+1 || r.URL.Host != "eodhd.com" {
						t.Fatal("unexpected or unreserved request", calls, q.calls)
					}
					code := tc.codes[calls]
					calls++
					return &http.Response{StatusCode: code, Header: http.Header{"Location": {"https://example.test/other"}}, Body: io.NopCloser(strings.NewReader("[]"))}, nil
				})
				start := time.Now()
				_, err := client.Prices(t.Context(), "AAPL.US", start, start)
				if (err == nil) != tc.success || calls != len(tc.codes) || time.Since(start) != tc.duration {
					t.Fatalf("calls=%d delay=%s err=%v", calls, time.Since(start), err)
				}
				if err != nil && strings.Contains(err.Error(), "test-key") {
					t.Fatal("leaked credential")
				}
			})
		})
	}
}

type delayedQuota struct {
	allowance
	reservations int
}

func (q *delayedQuota) Reserve(context.Context, int, int, int) (time.Duration, error) {
	q.reservations++
	if q.reservations == 1 {
		return time.Minute, nil
	}
	return 0, market.ErrDailyLimit
}

func TestQuotaWaitAndCancellation(t *testing.T) {
	for _, cancelEarly := range []bool{false, true} {
		synctest.Test(t, func(t *testing.T) {
			q := new(delayedQuota)
			client := New("test-key", config.Provider{}, q)
			client.http.Transport = transport(func(*http.Request) (*http.Response, error) {
				t.Fatal("sent a request without quota")
				return nil, nil
			})
			ctx := t.Context()
			want, attempts := market.ErrDailyLimit, 2
			if cancelEarly {
				var cancel context.CancelFunc
				ctx, cancel = context.WithTimeout(ctx, time.Second)
				defer cancel()
				want, attempts = context.DeadlineExceeded, 1
			}
			_, err := client.Prices(ctx, "AAPL.US", time.Now(), time.Now())
			if !errors.Is(err, want) || q.reservations != attempts {
				t.Fatal(err, q.reservations)
			}
		})
	}
}

func TestRetryAfter(t *testing.T) {
	now := time.Date(2026, 1, 1, 12, 0, 0, 0, time.UTC)
	for header, want := range map[string]time.Duration{
		"120": 2 * time.Minute,
		now.Add(5 * time.Minute).Format(http.TimeFormat): 5 * time.Minute,
		now.Add(-time.Hour).Format(http.TimeFormat):      time.Minute,
		"": time.Minute, "0": time.Minute, "invalid": time.Minute,
	} {
		if got := retryAt(header, now).Sub(now); got != want {
			t.Errorf("%q: got %s, want %s", header, got, want)
		}
	}
}
