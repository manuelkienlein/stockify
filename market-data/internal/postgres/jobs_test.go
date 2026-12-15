package postgres

import (
	"errors"
	"testing"

	"stockify/market-data/internal/market"
)

func TestMixedFailures(t *testing.T) {
	for _, tc := range []struct {
		err          error
		status, code string
	}{
		{errors.Join(market.ErrBlocked, market.ErrDailyLimit), "deferred", "provider_limit"},
		{errors.Join(market.ErrDailyLimit, errors.New("write failed")), "failed", "sync_failed"},
		{market.ErrCredentials, "failed", "provider_auth"},
	} {
		if status, code := outcome(tc.err); status != tc.status || code != tc.code {
			t.Fatal(status, code)
		}
	}
}
