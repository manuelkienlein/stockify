package eodhd

import (
	"context"
	"encoding/json"
	"errors"
	"net/url"

	"stockify/market-data/internal/market"
)

type UsageStore interface {
	ReconcileUsage(context.Context, string, int, int) error
}

// Read only quota fields. Never retain the user profile or log its response.
func (c *Client) Reconcile(ctx context.Context, store UsageStore) error {
	data, err := c.get(ctx, "https://eodhd.com/api/user?fmt=json&api_token="+url.QueryEscape(c.token), 0, 1<<20)
	if err != nil {
		return err
	}
	var usage struct {
		Date  string `json:"apiRequestsDate"`
		Used  *int   `json:"apiRequests"`
		Limit int    `json:"dailyRateLimit"`
	}
	if json.Unmarshal(data, &usage) != nil || usage.Used == nil || *usage.Used < 0 || *usage.Used > 2147483647 || usage.Limit <= 0 || usage.Limit > 2147483647 {
		return errors.New("invalid EODHD usage")
	}
	if _, err := market.Date(usage.Date); err != nil {
		return errors.New("invalid EODHD usage date")
	}
	return store.ReconcileUsage(ctx, usage.Date, *usage.Used, usage.Limit)
}
