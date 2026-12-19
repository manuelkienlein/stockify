package collector

import (
	"context"
	"testing"
	"time"

	"stockify/market-data/internal/market"
)

type metadataQueue struct {
	FundamentalsStore
	complete bool
	planned  int
}

func (q *metadataQueue) Targets(_ context.Context, _, _, isin string) ([]market.Target, error) {
	return []market.Target{{InstrumentID: 1, MetadataComplete: q.complete, Item: market.Subscription{ISIN: isin}}}, nil
}
func (q *metadataQueue) Plan(_ context.Context, n int) error                           { q.planned = n; return nil }
func (*metadataQueue) StartFundamentals(context.Context, int64, string) (int64, error) { return 1, nil }
func (*metadataQueue) Finish(context.Context, int64, int, error) error                 { return nil }
func (*metadataQueue) SaveMetadata(context.Context, string, market.Profile, string) (int, error) {
	return 0, nil
}

type metadataProvider struct {
	FundamentalsProvider
	calls int
}

func (p *metadataProvider) Metadata(context.Context, market.Subscription) (market.Profile, error) {
	p.calls++
	return market.Profile{Name: "Apple"}, nil
}

func TestMetadataSkipsCompleteStocksBeforeProviderCall(t *testing.T) {
	for _, tc := range []struct {
		mode     string
		complete bool
		want     int
	}{{market.FillMissing, true, 0}, {market.FillMissing, false, 1}, {market.Overwrite, true, 1}} {
		q := &metadataQueue{complete: tc.complete, planned: -1}
		p := &metadataProvider{}
		f := Fundamentals{Store: q, Provider: p, Source: "eodhd", Mode: tc.mode}
		err := f.Sync(t.Context(), Request{ISIN: "US0378331005"}, time.Time{})
		if err != nil || q.planned != tc.want || p.calls != tc.want {
			t.Errorf("mode=%s complete=%t: planned=%d calls=%d want=%d err=%v", tc.mode, tc.complete, q.planned, p.calls, tc.want, err)
		}
	}
}
