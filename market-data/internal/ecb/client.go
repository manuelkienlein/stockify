// Package ecb retrieves daily reference rates from the ECB Data Portal.
package ecb

import (
	"bytes"
	"context"
	"encoding/csv"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"time"

	"github.com/shopspring/decimal"
	"stockify/market-data/internal/market"
)

type Client struct{ http *http.Client }

func New(timeout time.Duration) *Client {
	return &Client{http: &http.Client{Timeout: timeout}}
}

func (c *Client) Rates(ctx context.Context, codes []string, from, to time.Time) ([]market.Rate, []byte, error) {
	q := url.Values{"format": {"csvdata"}, "startPeriod": {from.Format(time.DateOnly)}, "endPeriod": {to.Format(time.DateOnly)}}
	endpoint := "https://data-api.ecb.europa.eu/service/data/EXR/D." + strings.Join(codes, "+") + ".EUR.SP00.A?" + q.Encode()
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, endpoint, nil)
	if err != nil {
		return nil, nil, err
	}
	resp, err := c.http.Do(req)
	if err != nil {
		return nil, nil, fmt.Errorf("ECB request failed: %w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode == http.StatusNoContent {
		return nil, nil, nil
	}
	if resp.StatusCode != http.StatusOK {
		return nil, nil, fmt.Errorf("ECB HTTP %d", resp.StatusCode)
	}
	const maxBytes = 16 << 20
	body, err := io.ReadAll(io.LimitReader(resp.Body, maxBytes+1))
	if err != nil {
		return nil, nil, err
	}
	if len(body) > maxBytes {
		return nil, nil, errors.New("ECB response too large")
	}
	if len(bytes.TrimSpace(body)) == 0 && to.Sub(from) < 7*24*time.Hour {
		return nil, nil, nil
	}
	rates, err := parse(body, codes, from, to)
	return rates, body, err
}

func parse(data []byte, codes []string, from, to time.Time) ([]market.Rate, error) {
	r := csv.NewReader(bytes.NewReader(data))
	header, err := r.Read()
	if err != nil {
		return nil, fmt.Errorf("ECB header: %w", err)
	}
	pos := map[string]int{}
	for i, k := range header {
		k = strings.TrimPrefix(k, "\ufeff")
		if _, ok := pos[k]; ok {
			return nil, fmt.Errorf("duplicate ECB column %q", k)
		}
		pos[k] = i
	}
	for _, k := range []string{"FREQ", "CURRENCY", "CURRENCY_DENOM", "EXR_TYPE", "EXR_SUFFIX", "TIME_PERIOD", "OBS_VALUE", "UNIT_MULT"} {
		if _, ok := pos[k]; !ok {
			return nil, fmt.Errorf("missing ECB column %s", k)
		}
	}
	requested := map[string]bool{}
	for _, code := range codes {
		requested[code] = true
	}
	var rates []market.Rate
	seen := map[string]bool{}
	for {
		row, err := r.Read()
		if errors.Is(err, io.EOF) {
			break
		}
		if err != nil {
			return nil, fmt.Errorf("ECB row: %w", err)
		}
		code, date := row[pos["CURRENCY"]], row[pos["TIME_PERIOD"]]
		day, err := market.Date(date)
		if err != nil || day.Before(from) || day.After(to) || !requested[code] || row[pos["FREQ"]] != "D" ||
			row[pos["CURRENCY_DENOM"]] != "EUR" || row[pos["EXR_TYPE"]] != "SP00" || row[pos["EXR_SUFFIX"]] != "A" || row[pos["UNIT_MULT"]] != "0" {
			return nil, errors.New("unexpected ECB series or date")
		}
		raw := row[pos["OBS_VALUE"]]
		if raw == "" {
			continue
		}
		if seen[code+date] {
			return nil, fmt.Errorf("duplicate ECB observation %s %s", code, date)
		}
		seen[code+date] = true
		if len(raw) > 48 {
			return nil, errors.New("oversized ECB value")
		}
		rate, err := decimal.NewFromString(raw)
		if err != nil || rate.Exponent() < -18 || rate.Exponent() > 18 || !rate.IsPositive() || rate.GreaterThanOrEqual(decimal.New(1, 18)) {
			return nil, fmt.Errorf("invalid ECB rate for %s on %s", code, date)
		}
		rates = append(rates, market.Rate{Base: "EUR", Quote: code, Date: date, Rate: rate.String(), Source: "ECB"})
	}
	return rates, nil
}
