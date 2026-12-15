package postgres

import (
	"context"

	"stockify/market-data/internal/market"
)

// Monitor persisted jobs from every instance. Never expose tokens, contacts,
// database errors or provider response bodies through operational endpoints.
func (s *Store) Status(ctx context.Context) (market.Status, error) {
	var v market.Status
	q := &v.EODHD
	err := s.QueryRowContext(ctx, `SELECT now(),(SELECT count(*) FROM instrument),(SELECT count(*) FROM listing),
        (SELECT count(*) FROM price_feed WHERE enabled AND provider='EODHD'),
        (SELECT count(*) FROM currency WHERE fx_enabled),
        coalesce((SELECT max(trading_date)::text FROM daily_price),''),
        coalesce((SELECT max(rate_date)::text FROM exchange_rate),''),
        coalesce((SELECT max(period_end)::text FROM financial_report),''),
        CASE WHEN usage_date=CURRENT_DATE THEN calls ELSE 0 END,
        (SELECT count(*) FROM unnest(requests) t WHERE t>now()-interval '1 minute'),
        CASE WHEN blocked_until>now() THEN blocked_until END
        FROM provider_usage WHERE provider='EODHD'`).Scan(&v.AsOf, &v.Instruments, &v.Listings, &v.ActiveFeeds, &v.FXCurrencies,
		&v.LatestPrice, &v.LatestFX, &v.LatestReport, &q.Used, &q.LastMinute, &q.BlockedUntil)
	if err != nil {
		return v, err
	}
	rows, err := s.QueryContext(ctx, `SELECT scope,count(*) FILTER (WHERE status='queued'),
        count(*) FILTER (WHERE status='running'),count(*) FILTER (WHERE status='ok'),
        count(*) FILTER (WHERE status='failed'),count(*) FILTER (WHERE status='deferred'),
        max(finished_at) FILTER(WHERE status='ok'),max(finished_at) FILTER(WHERE status='failed')
        FROM (VALUES ('prices'),('fx'),('sec'),('eodhd')) s(scope)
        LEFT JOIN sync_job USING(scope) GROUP BY scope ORDER BY scope`)
	if err != nil {
		return v, err
	}
	defer rows.Close()
	for rows.Next() {
		var x market.SyncStatus
		if err := rows.Scan(&x.Scope, &x.Queued, &x.Running, &x.Succeeded, &x.Failed, &x.Deferred, &x.LastSuccess, &x.LastFailure); err != nil {
			return v, err
		}
		v.Sync = append(v.Sync, x)
	}
	return v, rows.Err()
}
