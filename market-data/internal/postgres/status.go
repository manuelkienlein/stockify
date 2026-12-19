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
	v.DBWaitCount, v.DBWaitDuration = pool.WaitCount, pool.WaitDuration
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
            AND p.trading_date>=CURRENT_DATE-CASE sync_interval WHEN 'DAILY' THEN 4 WHEN 'WEEKLY' THEN 11 ELSE 35 END)),
        (SELECT count(*) FROM price_feed WHERE provider='EODHD' AND enabled AND sync_interval<>'MANUAL'
          AND (next_sync_at IS NULL OR next_sync_at<=now())),
        (SELECT count(*) FROM instrument i LEFT JOIN split_check sc ON sc.instrument_id=i.id
          WHERE $1::int>0 AND i.kind<>'CRYPTO' AND (sc.checked_on IS NULL OR sc.checked_on<=current_date-$1::int)
            AND EXISTS (SELECT FROM listing l JOIN price_feed f ON f.listing_id=l.id
              WHERE l.instrument_id=i.id AND f.provider='EODHD' AND f.enabled AND f.sync_interval<>'MANUAL')),
        (SELECT count(DISTINCT feed_id) FROM price_refresh WHERE effective_date<=current_date)
        FROM provider_usage WHERE provider='EODHD'`, s.SplitIntervalDays).Scan(&v.AsOf, &v.Instruments, &v.Listings, &v.ActiveFeeds, &v.FXCurrencies,
		&v.LatestPrice, &v.LatestFX, &v.LatestReport, &q.Used, &q.LastMinute, &q.BlockedUntil, &q.PriceUnits, &q.FundamentalUnits, &q.RemoteDaily, &q.Checked, &v.StaleFeeds, &v.DueFeeds, &v.DueSplits, &v.PendingRefreshes)
	if err != nil {
		return v, err
	}
	rows, err := s.QueryContext(ctx, `SELECT scope,s.dataset,s.provider,count(*) FILTER (WHERE status='queued'),
        count(*) FILTER (WHERE status='running'),count(*) FILTER (WHERE status='ok'),
        count(*) FILTER (WHERE status='failed'),count(*) FILTER (WHERE status='deferred'),
        max(finished_at) FILTER(WHERE status='ok'),max(finished_at) FILTER(WHERE status IN ('failed','partial')),
        count(*) FILTER(WHERE status='cancelled'),count(*) FILTER(WHERE status='partial'),
        coalesce((SELECT extract(epoch FROM finished_at-started_at) FROM sync_job j
           WHERE j.scope=s.scope AND j.finished_at IS NOT NULL AND j.started_at IS NOT NULL
           ORDER BY finished_at DESC LIMIT 1),0),
        (SELECT max(r.finished_at) FROM sync_run r WHERE r.status='ok'
           AND (r.dataset=s.scope OR (s.scope='prices' AND r.dataset='splits'))),
        (SELECT count(*) FROM sync_run r WHERE r.status='failed'
           AND (r.dataset=s.scope OR (s.scope='prices' AND r.dataset='splits')))
        FROM (VALUES ('prices','prices','eodhd'), ('fx','fx','ecb'),
                     ('sec','fundamentals','sec'), ('eodhd','fundamentals','eodhd'),
                     ('metadata_sec','metadata','sec'), ('metadata_eodhd','metadata','eodhd')) s(scope,dataset,provider)
        LEFT JOIN sync_job USING(scope) GROUP BY s.scope,s.dataset,s.provider ORDER BY s.scope`)
	if err != nil {
		return v, err
	}
	defer rows.Close()
	for rows.Next() {
		var x market.SyncStatus
		if err := rows.Scan(&x.Scope, &x.Dataset, &x.Provider, &x.Queued, &x.Running, &x.Succeeded, &x.Failed, &x.Deferred, &x.LastSuccess, &x.LastFailure, &x.Cancelled, &x.Partial, &x.Duration, &x.LastRunSuccess, &x.FailedRuns); err != nil {
			return v, err
		}
		v.Sync = append(v.Sync, x)
	}
	return v, rows.Err()
}
