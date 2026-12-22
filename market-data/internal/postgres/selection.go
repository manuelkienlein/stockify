package postgres

import (
	"context"

	"stockify/market-data/internal/market"
)

// Keep instruments without a listing visible for administration. Without either
// a listing or a report denomination there is no currency to import into Core.
func (s *Store) SyncCatalog(ctx context.Context) (market.SyncCatalog, error) {
	catalog := market.SyncCatalog{Instruments: []market.SyncInstrument{}, Pairs: []market.SyncPair{}}
	rows, err := s.QueryContext(ctx, `
 SELECT i.id,instrument_key(i.isin,i.asset_code),coalesce(nullif(i.name,''),i.asset_code,l.symbol,i.isin),
 i.kind,coalesce(i.asset_code,l.symbol,i.ticker,''),coalesce(l.currency,
 (SELECT currency FROM financial_report WHERE instrument_id=i.id ORDER BY period_end DESC,source,currency LIMIT 1),'')
 FROM instrument i LEFT JOIN LATERAL (
   SELECT l.symbol,l.currency FROM listing l LEFT JOIN price_feed f ON f.listing_id=l.id
   WHERE l.instrument_id=i.id ORDER BY f.enabled DESC NULLS LAST,(f.provider='EODHD') DESC,l.id,f.id LIMIT 1
 ) l ON true ORDER BY lower(i.name),i.id`)
	if err != nil {
		return catalog, err
	}
	defer rows.Close()
	for rows.Next() {
		var item market.SyncInstrument
		if err := rows.Scan(&item.ID, &item.Key, &item.Name, &item.Kind, &item.Symbol, &item.Currency); err != nil {
			return catalog, err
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
