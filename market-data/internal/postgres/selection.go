package postgres

import (
	"context"
	"time"

	"stockify/market-data/internal/market"
)

// Keep instruments without a listing visible for administration. Without either
// a listing or a report denomination there is no currency to import into Core.
func (s *Store) SyncCatalog(ctx context.Context) (market.SyncCatalog, error) {
	catalog := market.SyncCatalog{Instruments: []market.SyncInstrument{}, Pairs: []market.SyncPair{}}
	rows, err := s.QueryContext(ctx, `
 SELECT i.id,instrument_key(i.isin,i.asset_code),coalesce(nullif(i.name,''),i.asset_code,l.symbol,i.isin),
 i.kind,coalesce(i.asset_code,l.symbol,i.ticker,''),coalesce(l.currency,
 (SELECT currency FROM financial_report WHERE instrument_id=i.id ORDER BY period_end DESC,source,currency LIMIT 1),''),
 coalesce(i.wkn,''),i.organization_id,coalesce(l.exchange_mic,''),coalesce(l.active_feeds,0),l.last_price_sync,
 coalesce(q.close,''),coalesce(to_char(q.trading_date,'YYYY-MM-DD'),''),coalesce(q.currency,''),coalesce(q.exchange_mic,''),
 coalesce(q.source,''),q.updated_at
 FROM instrument i LEFT JOIN LATERAL (
   SELECT l.symbol,l.currency,l.exchange_mic,
          count(*) FILTER (WHERE f.provider='EODHD' AND f.enabled) OVER () AS active_feeds,
          max(f.last_success_at) FILTER (WHERE f.provider='EODHD') OVER () AS last_price_sync
   FROM listing l LEFT JOIN price_feed f ON f.listing_id=l.id
   WHERE l.instrument_id=i.id ORDER BY f.enabled DESC NULLS LAST,(f.provider='EODHD') DESC,l.id,f.id LIMIT 1
 ) l ON true
 LEFT JOIN LATERAL (
   -- Same tie-break as Quotes(Latest). Read just the newest row per feed via its primary key.
   SELECT trim_scale(p.close)::text AS close,p.trading_date,l.currency,l.exchange_mic,p.updated_at,
          CASE WHEN f.provider='MANUAL' THEN 'MANUAL' ELSE f.provider||'.'||f.provider_symbol END AS source
   FROM listing l JOIN price_feed f ON f.listing_id=l.id
   CROSS JOIN LATERAL (
     SELECT close,trading_date,updated_at FROM daily_price
     WHERE feed_id=f.id AND trading_date<=current_date ORDER BY trading_date DESC LIMIT 1
   ) p
   WHERE l.instrument_id=i.id
   ORDER BY p.trading_date DESC,(f.provider='MANUAL') DESC,f.enabled DESC,f.id LIMIT 1
 ) q ON true ORDER BY lower(i.name),i.id`)
	if err != nil {
		return catalog, err
	}
	defer rows.Close()
	for rows.Next() {
		var item market.SyncInstrument
		var quote market.SyncQuote
		var updated *time.Time
		if err := rows.Scan(&item.ID, &item.Key, &item.Name, &item.Kind, &item.Symbol, &item.Currency,
			&item.WKN, &item.OrganizationID, &item.Exchange, &item.ActiveFeeds, &item.LastPriceSync,
			&quote.Close, &quote.Date, &quote.Currency, &quote.Exchange, &quote.Source, &updated); err != nil {
			return catalog, err
		}
		if updated != nil {
			quote.UpdatedAt = *updated
			item.LatestQuote = &quote
		}
		catalog.Instruments = append(catalog.Instruments, item)
	}
	if err := rows.Err(); err != nil {
		return catalog, err
	}
	rates, err := s.QueryContext(ctx, `
 (SELECT DISTINCT ON (base_currency,quote_currency,source) base_currency||'/'||quote_currency,rate_date::text,trim_scale(rate)::text,source
 FROM exchange_rate ORDER BY base_currency,quote_currency,source,rate_date DESC)
 UNION ALL
 SELECT 'EUR/'||c.code,'','','ECB' FROM currency c WHERE c.fx_enabled AND NOT EXISTS (
   SELECT FROM exchange_rate WHERE base_currency='EUR' AND quote_currency=c.code AND source='ECB')
 ORDER BY 1,4`)
	if err != nil {
		return catalog, err
	}
	defer rates.Close()
	for rates.Next() {
		var pair market.SyncPair
		if err := rates.Scan(&pair.Pair, &pair.Date, &pair.Rate, &pair.Source); err != nil {
			return catalog, err
		}
		catalog.Pairs = append(catalog.Pairs, pair)
	}
	if err := rates.Err(); err != nil {
		return catalog, err
	}
	catalog.Currencies, err = s.Currencies(ctx, "")
	return catalog, err
}
