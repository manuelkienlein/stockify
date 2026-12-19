package eodhd

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"net/url"
	"strconv"
	"time"

	"github.com/shopspring/decimal"

	"stockify/market-data/internal/config"
	"stockify/market-data/internal/market"
	"stockify/market-data/internal/observability"
	"stockify/market-data/internal/providerhttp"
)

type Quota interface {
	Reserve(context.Context, int, int, int) (time.Duration, error)
	Block(context.Context, time.Time) error
}

type Client struct {
	token  string
	quota  Quota
	limits config.Provider
	http   *providerhttp.Client
}

func New(token string, limits config.Provider, quota Quota) *Client {
	return &Client{token, quota, limits, providerhttp.New("EODHD", limits.Timeout, "application/json", "")}
}

const maxSize = 8 << 20

var errInvalid = errors.New("invalid EODHD price data")

// Never log the request or an error containing its URL. The query contains credentials.
func (c *Client) Prices(ctx context.Context, symbol string, from, to time.Time) ([]market.Price, error) {
	q := url.Values{"period": {"d"}, "order": {"a"}, "from": {from.Format(time.DateOnly)}, "to": {to.Format(time.DateOnly)}}
	b, err := c.get(ctx, "eod/"+url.PathEscape(symbol), q, 1, maxSize)
	if err != nil {
		return nil, err
	}
	return parse(b, from, to)
}

func (c *Client) get(ctx context.Context, path string, q url.Values, cost int, size int64) ([]byte, error) {
	q.Set("api_token", c.token)
	q.Set("fmt", "json")
	endpoint := "https://eodhd.com/api/" + path + "?" + q.Encode()
	for attempt := 0; attempt < 3; attempt++ {
		if attempt > 0 {
			if err := providerhttp.Wait(ctx, time.Second<<(attempt-1)); err != nil {
				return nil, err
			}
		}
		if err := c.reserve(ctx, cost); err != nil {
			return nil, err
		}
		if attempt > 0 {
			observability.Retry("EODHD")
		}
		body, err := c.http.Fetch(ctx, endpoint, size)
		if errors.Is(err, providerhttp.ErrTransport) {
			continue
		}
		status, ok := errors.AsType[*providerhttp.StatusError](err)
		if !ok {
			return body, err
		}
		code := status.Code
		switch {
		case code == 402 || code == 429 || code == 503 && status.RetryAfter != "":
			now := time.Now().UTC()
			until := retryAt(status.RetryAfter, now)
			if code == 402 {
				until = now.Truncate(24*time.Hour).AddDate(0, 0, 1)
			}
			if err := c.quota.Block(ctx, until); err != nil {
				return nil, err
			}
			return nil, market.ErrBlocked
		case code == 401 || code == 403:
			return nil, market.ErrCredentials
		case code < 500 && code != 408:
			return nil, err
		}
	}
	return nil, errors.New("EODHD unavailable after three attempts")
}

func (c *Client) reserve(ctx context.Context, cost int) error {
	for {
		if err := ctx.Err(); err != nil {
			return err
		}
		delay, err := c.quota.Reserve(ctx, c.limits.Daily, c.limits.Minute, cost)
		if err != nil || delay <= 0 {
			return err
		}
		if err := providerhttp.Wait(ctx, delay); err != nil {
			return err
		}
	}
}

func retryAt(value string, now time.Time) time.Time {
	if seconds, err := strconv.ParseUint(value, 10, 31); err == nil && seconds > 0 {
		return now.Add(time.Duration(seconds) * time.Second)
	}
	if t, err := http.ParseTime(value); err == nil && t.After(now) {
		return t
	}
	return now.Add(time.Minute)
}

type row struct {
	Date                           string
	Open, High, Low, Close, Volume json.Number
	Adjusted                       json.Number `json:"adjusted_close"`
}

// Match Stockify's numeric(38,18) bounds without converting prices to float64.
func number(n json.Number, allowZero bool) (string, error) {
	if n == "" {
		return "", nil
	}
	if len(n) > 80 {
		return "", errInvalid
	}
	d, err := decimal.NewFromString(string(n))
	if err != nil || d.Exponent() < -100 || d.Exponent() > 20 || d.IsNegative() || !allowZero && d.IsZero() || !d.Equal(d.Truncate(18)) || d.GreaterThanOrEqual(decimal.New(1, 20)) {
		return "", errInvalid
	}
	return d.String(), nil
}

func parse(b []byte, from, to time.Time) ([]market.Price, error) {
	var rows []row
	if err := json.Unmarshal(b, &rows); err != nil || rows == nil || len(rows) > 730 {
		return nil, errInvalid
	}
	seen := map[string]bool{}
	prices := make([]market.Price, 0, len(rows))
	for _, r := range rows {
		date, err := market.Date(r.Date)
		if err != nil || date.Before(from) || date.After(to) || seen[r.Date] || r.Close == "" {
			return nil, errInvalid
		}
		seen[r.Date] = true
		p := market.Price{Date: r.Date}
		for _, field := range []struct {
			n   json.Number
			dst *string
		}{
			{r.Open, &p.Open}, {r.High, &p.High}, {r.Low, &p.Low}, {r.Close, &p.Close}, {r.Adjusted, &p.AdjustedClose}, {r.Volume, &p.Volume},
		} {
			*field.dst, err = number(field.n, field.dst == &p.Volume)
			if err != nil {
				return nil, err
			}
		}
		if !p.ValidRange() {
			return nil, errInvalid
		}
		prices = append(prices, p)
	}
	return prices, nil
}
