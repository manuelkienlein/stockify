package eodhd

import (
	"context"
	"encoding/json"
	"errors"
	"net/url"
	"strings"
	"time"

	"stockify/market-data/internal/market"
)

// Ask for the complete event list, including late corrections outside the price overlap.
func (c *Client) Splits(ctx context.Context, symbol, isin string, to time.Time) ([]market.Split, error) {
	q := url.Values{"api_token": {c.token}, "fmt": {"json"}, "to": {to.Format(time.DateOnly)}}
	raw, err := c.get(ctx, "https://eodhd.com/api/splits/"+url.PathEscape(symbol)+"?"+q.Encode(), 1, maxSize)
	if err != nil {
		return nil, err
	}
	return parseSplits(raw, isin, to)
}

func parseSplits(raw []byte, isin string, to time.Time) ([]market.Split, error) {
	var rows []struct{ Date, Split string }
	invalid := errors.New("invalid EODHD split data")
	if err := json.Unmarshal(raw, &rows); err != nil || rows == nil || len(rows) > 10000 {
		return nil, invalid
	}
	seen := map[string]bool{}
	out := make([]market.Split, 0, len(rows))
	for _, r := range rows {
		newer, older, _ := strings.Cut(r.Split, "/")
		split, err := market.NewSplit(isin, r.Date, newer, older, "EODHD")
		if err != nil || seen[r.Date] || r.Date > to.Format(time.DateOnly) {
			return nil, invalid
		}
		seen[r.Date] = true
		out = append(out, split)
	}
	return out, nil
}
