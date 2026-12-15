package eodhd

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"time"

	"github.com/shopspring/decimal"

	"stockify/market-data/internal/config"
	"stockify/market-data/internal/market"
)

type Quota interface {
	Reserve(context.Context, int, int, int) (time.Duration, error)
	Block(context.Context, time.Time) error
}

type Client struct {
	token  string
	quota  Quota
	limits config.Provider
	http   *http.Client
}

func New(token string, limits config.Provider, quota Quota) *Client {
	return &Client{token, quota, limits, &http.Client{
		Timeout:       limits.Timeout,
		CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
	}}
}

func wait(ctx context.Context, d time.Duration) error {
	select {
	case <-ctx.Done():
		return ctx.Err()
	case <-time.After(d):
		return nil
	}
}

const maxSize = 8 << 20

var errInvalid = errors.New("invalid EODHD price data")

// Never log the request or an error containing its URL. The query contains credentials.
func (c *Client) Prices(ctx context.Context, symbol string, from, to time.Time) ([]market.Price, []byte, error) {
	q := url.Values{"api_token": {c.token}, "fmt": {"json"}, "period": {"d"}, "order": {"a"}, "from": {from.Format(time.DateOnly)}, "to": {to.Format(time.DateOnly)}}
	endpoint := "https://eodhd.com/api/eod/" + url.PathEscape(symbol) + "?" + q.Encode()
	b, err := c.get(ctx, endpoint, 1, maxSize)
	if err != nil {
		return nil, nil, err
	}
	rows, err := parse(b, from, to)
	return rows, b, err
}

func (c *Client) get(ctx context.Context, endpoint string, cost int, size int64) ([]byte, error) {
	for attempt := 0; attempt < 3; attempt++ {
		for {
			delay, err := c.quota.Reserve(ctx, c.limits.Daily, c.limits.Minute, cost)
			if err != nil {
				return nil, err
			}
			if delay <= 0 {
				break
			}
			if err = wait(ctx, delay); err != nil {
				return nil, err
			}
		}
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, endpoint, nil)
		if err != nil {
			return nil, errors.New("invalid EODHD request")
		}
		req.Header.Set("Accept", "application/json")
		resp, err := c.http.Do(req)
		if err == nil {
			if resp.StatusCode == 200 {
				b, readErr := io.ReadAll(io.LimitReader(resp.Body, size+1))
				resp.Body.Close()
				if readErr == nil {
					if int64(len(b)) > size {
						return nil, errors.New("EODHD response too large")
					}
					return b, nil
				}
			} else {
				resp.Body.Close()
				code := resp.StatusCode
				if code == 402 || code == 429 || code == 503 && resp.Header.Get("Retry-After") != "" {
					until := retryAt(resp.Header.Get("Retry-After"), time.Now().UTC())
					if code == 402 {
						until = time.Now().UTC().Truncate(24*time.Hour).AddDate(0, 0, 1)
					}
					if err := c.quota.Block(ctx, until); err != nil {
						return nil, err
					}
					return nil, market.ErrBlocked
				}
				if code < 500 && code != 408 {
					return nil, fmt.Errorf("EODHD HTTP %d", code)
				}
			}
		}
		if attempt < 2 {
			if err := wait(ctx, time.Second<<attempt); err != nil {
				return nil, err
			}
		}
	}
	return nil, errors.New("EODHD unavailable after three attempts")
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
		if p.Open != "" || p.High != "" || p.Low != "" {
			if p.Open == "" || p.High == "" || p.Low == "" {
				return nil, errInvalid
			}
			low, high := decimal.RequireFromString(p.Low), decimal.RequireFromString(p.High)
			for _, price := range []string{p.Open, p.Close} {
				d := decimal.RequireFromString(price)
				if low.GreaterThan(d) || high.LessThan(d) {
					return nil, errInvalid
				}
			}
		}
		prices = append(prices, p)
	}
	return prices, nil
}
