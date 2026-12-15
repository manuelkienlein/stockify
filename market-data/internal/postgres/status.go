package postgres

import (
	"context"

	"stockify/market-data/internal/market"
)

// Monitor persisted jobs from every instance. Never expose tokens, contacts,
// database errors or provider response bodies through operational endpoints.
func (s *Store) Status(ctx context.Context) (market.Status, error) {
	var v market.Status
	pool := s.Stats()
	v.DBOpen, v.DBInUse, v.DBMax = pool.OpenConnections, pool.InUse, pool.MaxOpenConnections
	q := &v.EODHD
	err := s.QueryRowContext(ctx, `SELECT now(),(SELECT count(*) FROM instrument),(SELECT count(*) FROM listing),
        (SELECT count(*) FROM price_feed WHERE enabled AND provider='EODHD'),
        (SELECT count(*) FROM currency WHERE fx_enabled),
        coalesce((SELECT max(trading_date)::text FROM daily_price),''),
        coalesce((SELECT max(rate_date)::text FROM exchange_rate),''),
        coalesce((SELECT max(period_end)::text FROM financial_report),''),
        CASE WHEN usage_date=CURRENT_DATE THEN calls ELSE 0 END,
        (SELECT count(*) FROM unnest(requests) t WHERE t>now()-interval '1 minute'),
        CASE WHEN blocked_until>now() THEN blocked_until END,
        CASE WHEN usage_date=CURRENT_DATE THEN price_units ELSE 0 END,
        CASE WHEN usage_date=CURRENT_DATE THEN fundamental_units ELSE 0 END,
        CASE WHEN remote_checked_at::date=CURRENT_DATE THEN remote_daily ELSE 0 END,remote_checked_at,
        (SELECT count(*) FROM price_feed f WHERE f.provider='EODHD' AND f.enabled AND sync_interval<>'MANUAL'
          AND NOT EXISTS(SELECT FROM daily_price p WHERE p.feed_id=f.id
            AND p.trading_date>=CURRENT_DATE-CASE sync_interval WHEN 'DAILY' THEN 4 WHEN 'WEEKLY' THEN 11 ELSE 35 END))
        FROM provider_usage WHERE provider='EODHD'`).Scan(&v.AsOf, &v.Instruments, &v.Listings, &v.ActiveFeeds, &v.FXCurrencies,
		&v.LatestPrice, &v.LatestFX, &v.LatestReport, &q.Used, &q.LastMinute, &q.BlockedUntil, &q.PriceUnits, &q.FundamentalUnits, &q.RemoteDaily, &q.Checked, &v.StaleFeeds)
	if err != nil {
		return v, err
	}
	rows, err := s.QueryContext(ctx, `SELECT scope,count(*) FILTER (WHERE status='queued'),
        count(*) FILTER (WHERE status='running'),count(*) FILTER (WHERE status='ok'),
        count(*) FILTER (WHERE status='failed'),count(*) FILTER (WHERE status='deferred'),
        max(finished_at) FILTER(WHERE status='ok'),max(finished_at) FILTER(WHERE status IN ('failed','partial')),
        count(*) FILTER(WHERE status='cancelled'),count(*) FILTER(WHERE status='partial'),
        count(*) FILTER(WHERE archive_failed),
        coalesce((SELECT extract(epoch FROM finished_at-started_at) FROM sync_job j
           WHERE j.scope=s.scope AND j.finished_at IS NOT NULL AND j.started_at IS NOT NULL
           ORDER BY finished_at DESC LIMIT 1),0)
        FROM (VALUES ('prices'),('fx'),('sec'),('eodhd')) s(scope)
        LEFT JOIN sync_job USING(scope) GROUP BY s.scope ORDER BY s.scope`)
	if err != nil {
		return v, err
	}
	defer rows.Close()
	for rows.Next() {
		var x market.SyncStatus
		if err := rows.Scan(&x.Scope, &x.Queued, &x.Running, &x.Succeeded, &x.Failed, &x.Deferred, &x.LastSuccess, &x.LastFailure, &x.Cancelled, &x.Partial, &x.ArchiveFailures, &x.Duration); err != nil {
			return v, err
		}
		v.Sync = append(v.Sync, x)
	}
	return v, rows.Err()
}
