// Package providerhttp implements one bounded GET attempt. The caller owns the
// provider's quota, pacing and retry policy, including the cost of each retry.
package providerhttp

import (
	"context"
	"errors"
	"fmt"
	"io"
	"net/http"
	"time"

	"stockify/market-data/internal/observability"
)

type Client struct {
	*http.Client
	provider, accept, userAgent string
}

func New(provider string, timeout time.Duration, accept, userAgent string) *Client {
	if timeout <= 0 {
		timeout = 30 * time.Second
	}
	return &Client{
		Client: &http.Client{
			Timeout:       timeout,
			CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
		},
		provider: provider, accept: accept, userAgent: userAgent,
	}
}

type StatusError struct {
	Code       int
	RetryAfter string
	provider   string
}

func (e *StatusError) Error() string { return fmt.Sprintf("%s HTTP %d", e.provider, e.Code) }

var ErrTransport = errors.New("request failed")
var ErrTooLarge = errors.New("response too large")

// Fetch never exposes URLs, response bodies or raw transport errors. Provider
// credentials can occur in any of them. Only HTTP 200 has a payload to parse.
func (c *Client) Fetch(ctx context.Context, endpoint string, limit int64) ([]byte, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, endpoint, nil)
	if err != nil {
		return nil, fmt.Errorf("invalid %s request", c.provider)
	}
	req.Header.Set("Accept", c.accept)
	if c.userAgent != "" {
		req.Header.Set("User-Agent", c.userAgent)
	}
	start := time.Now()
	result := "transport_error"
	defer func() {
		elapsed := time.Since(start)
		observability.ProviderAttempt(c.provider, result, elapsed)
		observability.Logger(ctx).Debug("provider request", "provider", c.provider, "result", result, "duration_ms", elapsed.Milliseconds())
	}()
	res, err := c.Do(req)
	if err != nil {
		return nil, c.transportError(ctx)
	}
	defer res.Body.Close()
	if res.StatusCode != http.StatusOK {
		result = fmt.Sprintf("%dxx", res.StatusCode/100)
		if res.StatusCode == http.StatusTooManyRequests {
			result = "429"
		}
		return nil, &StatusError{Code: res.StatusCode, RetryAfter: res.Header.Get("Retry-After"), provider: c.provider}
	}
	body, err := io.ReadAll(io.LimitReader(res.Body, limit+1))
	if err != nil {
		return nil, c.transportError(ctx)
	}
	if int64(len(body)) > limit {
		result = "too_large"
		return nil, fmt.Errorf("%s %w", c.provider, ErrTooLarge)
	}
	result = "2xx"
	return body, nil
}

func (c *Client) transportError(ctx context.Context) error {
	if err := ctx.Err(); err != nil {
		return err
	}
	return fmt.Errorf("%s %w", c.provider, ErrTransport)
}

func Wait(ctx context.Context, delay time.Duration) error {
	if delay <= 0 {
		return ctx.Err()
	}
	select {
	case <-ctx.Done():
		return ctx.Err()
	case <-time.After(delay):
		return nil
	}
}
