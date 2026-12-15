package postgres

import (
	"errors"
	"fmt"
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
		{errors.Join(market.ErrBlocked, fmt.Errorf("%w: upload failed", market.ErrArchive)), "failed", "archive_failed"},
		{market.ErrCredentials, "failed", "provider_auth"},
	} {
		if status, code := outcome(tc.err); status != tc.status || code != tc.code {
			t.Fatal(status, code)
		}
	}
}
