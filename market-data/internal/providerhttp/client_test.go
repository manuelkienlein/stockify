package providerhttp

import (
	"context"
	"errors"
	"io"
	"net/http"
	"strings"
	"testing"
	"testing/iotest"
	"time"
)

type roundTrip func(*http.Request) (*http.Response, error)

func (fn roundTrip) RoundTrip(req *http.Request) (*http.Response, error) { return fn(req) }

type trackedBody struct {
	io.Reader
	closed bool
}

func (b *trackedBody) Close() error {
	b.closed = true
	return nil
}

func TestBoundedFetch(t *testing.T) {
	const endpoint = "https://provider.test/prices?api_token=secret"
	for _, tc := range []struct {
		name string
		code int
		text string
		want error
	}{
		{"at limit", 200, "1234", nil},
		{"over limit", 200, "12345", ErrTooLarge},
		{"redirect", 302, "secret", nil},
		{"rate limit", 429, "secret", nil},
		{"network error", 0, "", ErrTransport},
	} {
		t.Run(tc.name, func(t *testing.T) {
			client := New("Test", time.Second, "application/json", "Test agent")
			body := &trackedBody{Reader: strings.NewReader(tc.text)}
			attempts := 0
			client.Transport = roundTrip(func(req *http.Request) (*http.Response, error) {
				attempts++
				if attempts != 1 || req.Method != "GET" || req.URL.String() != endpoint ||
					req.Header.Get("Accept") != "application/json" || req.UserAgent() != "Test agent" {
					t.Fatal("unexpected request or followed a redirect")
				}
				if tc.code == 0 {
					return nil, errors.New(endpoint)
				}
				return &http.Response{StatusCode: tc.code, Body: body, Header: http.Header{
					"Location": {"https://other.test/"}, "Retry-After": {"15"},
				}}, nil
			})
			data, err := client.Fetch(t.Context(), endpoint, 4)
			if attempts != 1 || tc.code != 0 && !body.closed {
				t.Fatal("missing request or body not closed")
			}
			if err != nil && (data != nil || strings.Contains(err.Error(), "secret")) {
				t.Fatal("exposed payload or credentials")
			}
			if tc.code >= 300 {
				status, ok := errors.AsType[*StatusError](err)
				if !ok || status.Code != tc.code || status.RetryAfter != "15" {
					t.Fatal(err)
				}
			} else if !errors.Is(err, tc.want) || err == nil && string(data) != tc.text {
				t.Fatal(string(data), err)
			}
		})
	}
}

func TestInterruptedResponse(t *testing.T) {
	client := New("Test", time.Second, "application/json", "")
	body := &trackedBody{Reader: io.MultiReader(strings.NewReader("partial"), iotest.ErrReader(errors.New("secret")))}
	client.Transport = roundTrip(func(*http.Request) (*http.Response, error) {
		return &http.Response{StatusCode: http.StatusOK, Body: body}, nil
	})
	data, err := client.Fetch(t.Context(), "https://provider.test", 100)
	if !errors.Is(err, ErrTransport) || strings.Contains(err.Error(), "secret") || data != nil || !body.closed {
		t.Fatal("an interrupted response must be closed and discarded without exposing transport details")
	}
	if err := Wait(t.Context(), time.Millisecond); err != nil {
		t.Fatal(err)
	}
}

func TestCancellationAndRedaction(t *testing.T) {
	client := New("Test", 0, "text/csv", "")
	if client.Timeout <= 0 {
		t.Fatal("missing default timeout")
	}
	if _, err := client.Fetch(t.Context(), "https://%secret", 1); err == nil || strings.Contains(err.Error(), "secret") {
		t.Fatal("invalid URLs must be redacted")
	}
	ctx, cancel := context.WithCancel(t.Context())
	client.Transport = roundTrip(func(req *http.Request) (*http.Response, error) {
		cancel()
		return nil, req.Context().Err()
	})
	if _, err := client.Fetch(ctx, "https://test.invalid", 1); !errors.Is(err, context.Canceled) {
		t.Fatal(err)
	}
	for _, delay := range []time.Duration{0, time.Hour} {
		if err := Wait(ctx, delay); !errors.Is(err, context.Canceled) {
			t.Fatal(err)
		}
	}
}
