package postgres

import (
	"context"
	"database/sql"
	"log/slog"
	"time"

	"stockify/market-data/internal/market"
)

const organizationColumns = `
 coalesce(o.id,0),coalesce(o.name,''),coalesce(o.sec_cik,''),coalesce(o.country_code,''),
 coalesce(o.industry_name,''),coalesce(o.description,''),coalesce(o.website,'')`

func organizationFields(o *market.Organization) []any {
	return []any{&o.ID, &o.Name, &o.SECCIK, &o.CountryCode, &o.IndustryName, &o.Description, &o.Website}
}

func (s *Store) Organizations(ctx context.Context, filter market.CatalogFilter) ([]market.Organization, error) {
	rows, err := s.QueryContext(ctx, `
 SELECT `+organizationColumns+` FROM organization o
 WHERE ($2::bigint=0 OR o.id=$2) AND ($3='' OR strpos(lower(o.name),lower($3))>0)
 AND (($1='' AND $4='' AND $5::boolean IS NULL) OR EXISTS (
    SELECT FROM instrument i WHERE i.organization_id=o.id AND ($1='' OR i.isin=$1)
    AND ($4='' OR i.kind=$4)
    AND ($5 IS NULL OR $5=EXISTS(SELECT FROM listing l JOIN price_feed f ON f.listing_id=l.id
        WHERE l.instrument_id=i.id AND f.provider='EODHD' AND f.enabled))))
 ORDER BY o.name,o.id LIMIT nullif($6::bigint,0) OFFSET $7`, filter.Key, filter.ID, filter.Search, filter.Kind, filter.Enabled, filter.Limit, filter.Offset)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	items := []market.Organization{}
	for rows.Next() {
		var o market.Organization
		if err := rows.Scan(organizationFields(&o)...); err != nil {
			return nil, err
		}
		items = append(items, o)
	}
	return items, rows.Err()
}

const profileColumns = `
 coalesce(i.wkn,''),coalesce(i.ticker,''),coalesce(i.country_code,''),coalesce(i.sector_code,''),coalesce(i.description,''),
 coalesce(i.benchmark,''),coalesce(i.expense_ratio_pct::text,''),coalesce(i.distribution,''),
 coalesce(i.replication,''),` + organizationColumns

func scanProfile(rows *sql.Rows, m *market.Metadata, fields ...any) error {
	fields = append(fields, &m.WKN, &m.Ticker, &m.CountryCode, &m.SectorCode, &m.Description, &m.Benchmark,
		&m.ExpenseRatioPct, &m.Distribution, &m.Replication)
	return rows.Scan(append(fields, organizationFields(&m.Organization)...)...)
}

func (s *Store) Instruments(ctx context.Context, filter market.CatalogFilter) ([]market.Instrument, error) {
	rows, err := s.QueryContext(ctx, `
 SELECT i.id,coalesce(i.isin,''),coalesce(i.asset_code,''),coalesce(nullif(i.name,''),i.asset_code,i.isin),i.kind,coalesce(fs.provider,''),coalesce(fs.provider_symbol,''),coalesce(fs.enabled,false),`+profileColumns+`
 FROM (
   SELECT d.* FROM instrument d
   WHERE ($1='' OR instrument_key(d.isin,d.asset_code)=$1) AND ($2::bigint=0 OR d.id=$2)
   AND ($8='' OR d.wkn=$8) AND ($9='' OR d.ticker=$9)
   AND ($3='' OR strpos(lower(d.name),lower($3))>0 OR strpos(d.asset_code,upper($3))>0
     OR strpos(d.isin,upper($3))>0 OR strpos(d.wkn,upper($3))>0 OR strpos(d.ticker,upper($3))>0
     OR EXISTS(SELECT FROM listing l LEFT JOIN price_feed p ON p.listing_id=l.id
       WHERE l.instrument_id=d.id AND (strpos(l.symbol,upper($3))>0 OR
        (p.provider='EODHD' AND strpos(p.provider_symbol,upper($3))>0))))
   AND ($4='' OR d.kind=$4)
   AND ($5::boolean IS NULL OR $5=EXISTS(SELECT FROM listing l JOIN price_feed f ON f.listing_id=l.id
        WHERE l.instrument_id=d.id AND f.provider='EODHD' AND f.enabled))
   ORDER BY d.id LIMIT nullif($6::bigint,0) OFFSET $7
 ) i LEFT JOIN organization o ON o.id=i.organization_id
 LEFT JOIN fundamentals_source fs ON fs.instrument_id=i.id ORDER BY i.id,fs.provider`, filter.Key, filter.ID, filter.Search, filter.Kind, filter.Enabled, filter.Limit, filter.Offset, filter.WKN, filter.Ticker)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	items := []market.Instrument{}
	for rows.Next() {
		var i market.Instrument
		var f market.ProviderMapping
		if err := scanProfile(rows, &i.Metadata, &i.ID, &i.ISIN, &i.AssetCode, &i.Name, &i.Kind, &f.Provider, &f.ProviderSymbol, &f.Enabled); err != nil {
			return nil, err
		}
		if len(items) == 0 || items[len(items)-1].ID != i.ID {
			i.Fundamentals = []market.ProviderMapping{}
			items = append(items, i)
		}
		if f.Provider != "" {
			last := &items[len(items)-1]
			last.Fundamentals = append(last.Fundamentals, f)
		}
	}
	return items, rows.Err()
}

func (s *Store) Listings(ctx context.Context, filter market.CatalogFilter) ([]market.Listing, error) {
	rows, err := s.QueryContext(ctx, `
 SELECT l.id,l.instrument_id,coalesce(l.isin,''),coalesce(l.asset_code,''),l.symbol,l.exchange_mic,l.currency,coalesce(f.provider,''),CASE WHEN f.provider='MANUAL' THEN '' ELSE coalesce(f.provider_symbol,'') END,coalesce(f.enabled,false),
 CASE WHEN f.provider='EODHD' THEN CASE WHEN f.enabled THEN f.sync_interval ELSE 'DISABLED' END ELSE '' END,
 f.last_attempt_at,f.last_success_at,f.next_sync_at,coalesce(f.consecutive_failures,0)
 FROM (
    SELECT l.*,d.isin,d.asset_code FROM listing l JOIN instrument d ON d.id=l.instrument_id
    WHERE ($1='' OR instrument_key(d.isin,d.asset_code)=$1) AND ($2::bigint=0 OR l.id=$2) AND ($8::bigint=0 OR l.instrument_id=$8)
      AND ($3='' OR strpos(lower(d.name),lower($3))>0 OR strpos(l.symbol,upper($3))>0 OR
        EXISTS(SELECT FROM price_feed p WHERE p.listing_id=l.id AND p.provider='EODHD' AND strpos(p.provider_symbol,upper($3))>0))
      AND ($4='' OR d.kind=$4)
      AND ($5::boolean IS NULL OR $5=EXISTS(SELECT FROM price_feed p WHERE p.listing_id=l.id AND p.provider='EODHD' AND p.enabled))
    ORDER BY l.id LIMIT nullif($6::bigint,0) OFFSET $7
 ) l LEFT JOIN price_feed f ON f.listing_id=l.id
 ORDER BY l.id,f.enabled DESC,(f.provider='EODHD') DESC,f.id DESC`, filter.Key, filter.ID, filter.Search, filter.Kind, filter.Enabled, filter.Limit, filter.Offset, filter.InstrumentID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	items := []market.Listing{}
	for rows.Next() {
		var l market.Listing
		var f market.ProviderMapping
		if err := rows.Scan(&l.ID, &l.InstrumentID, &l.ISIN, &l.AssetCode, &l.Symbol, &l.Exchange, &l.Currency, &f.Provider, &f.ProviderSymbol, &f.Enabled, &f.Interval, &f.LastAttempt, &f.LastSuccess, &f.NextSync, &f.Failures); err != nil {
			return nil, err
		}
		if len(items) == 0 || items[len(items)-1].ID != l.ID {
			l.Feeds = []market.ProviderMapping{}
			items = append(items, l)
		}
		if f.Provider != "" {
			last := &items[len(items)-1]
			last.Feeds = append(last.Feeds, f)
		}
	}
	return items, rows.Err()
}

// Price, report and split windows share the same date parameters in Catalog.
const priceDates = `
 p.trading_date>=coalesce(nullif($2,'')::date,'-infinity'::date)
 AND p.trading_date<=coalesce(nullif($3,'')::date,'infinity'::date)`

const priceWindow = priceDates + ` AND ($4::timestamptz IS NULL OR p.updated_at >= $4)`

// An announced split first changes the JSON quote on its ex-date. A late
// announcement instead changes it when the event is recorded.
const splitRevision = `greatest(a.updated_at,a.ex_date::timestamp AT TIME ZONE 'UTC')`

// Keep the updated_at index usable on large histories. The second branch
// reads only previously unchanged bars before the latest affected ex-date.
const revisedPrices = `(
 SELECT * FROM daily_price WHERE updated_at >= $4::timestamptz
 UNION ALL
 SELECT old.* FROM (
    SELECT a.instrument_id,max(a.ex_date) AS ex_date FROM corporate_action a
    WHERE a.ex_date<=current_date AND ` + splitRevision + ` >= $4
    GROUP BY a.instrument_id
 ) changed
 JOIN listing venue ON venue.instrument_id=changed.instrument_id
 JOIN price_feed feed ON feed.listing_id=venue.id
 JOIN daily_price old ON old.feed_id=feed.id AND old.trading_date<changed.ex_date
 WHERE old.updated_at < $4
)`

// Catalog emits one stable listing per ISIN. For an issuer-only stock,
// Core can use the ISIN and the most recent report denomination until a
// listing exists. Never invent a trading currency or an external symbol.
func (s reader) Catalog(ctx context.Context, f market.Filter, visit func(market.Subscription) error) error {
	scope := f.Scope("CATALOG")
	if scope == "" {
		return nil
	}
	dataset := ""
	if f.Selection != nil {
		dataset = f.Selection.Dataset
	}
	rows, err := s.db.QueryContext(ctx, `
 SELECT DISTINCT ON (instrument_key(i.isin,i.asset_code)) coalesce(i.isin,''),coalesce(nullif(i.name,''),i.asset_code,l.symbol,i.isin),i.kind,coalesce(i.asset_code,l.symbol,i.isin),coalesce(l.currency,report.currency),
 CASE WHEN f.enabled AND f.provider='EODHD' THEN f.provider_symbol ELSE '' END,`+profileColumns+`
 FROM instrument i LEFT JOIN organization o ON o.id=i.organization_id
 LEFT JOIN listing l ON l.instrument_id=i.id
 LEFT JOIN price_feed f ON f.listing_id=l.id
 LEFT JOIN LATERAL (
     SELECT currency FROM financial_report
     WHERE instrument_id=i.id AND l.id IS NULL
     ORDER BY period_end DESC,source,currency LIMIT 1
 ) report ON true
 JOIN currency c ON c.code=coalesce(l.currency,report.currency)
 WHERE ($1='' OR instrument_key(i.isin,i.asset_code)=$1) AND ($5::bigint=0 OR l.id=$5)
 AND ($6::text IS NULL OR instrument_key(i.isin,i.asset_code)=ANY(string_to_array($6,',')))
 AND ($7<>'SPLITS' OR EXISTS (SELECT FROM corporate_action WHERE instrument_id=i.id))
 AND ($7<>'REPORTS' OR EXISTS (SELECT FROM financial_report WHERE instrument_id=i.id))
 AND (($2='' AND $3=''
         AND ($4::timestamptz IS NULL OR greatest(i.catalog_updated_at,o.catalog_updated_at,c.catalog_updated_at)>=$4
           OR EXISTS (SELECT FROM listing other JOIN currency oc ON oc.code=other.currency
                      WHERE other.instrument_id=i.id AND oc.catalog_updated_at>=$4)))
      OR EXISTS (SELECT FROM listing changed JOIN price_feed cf ON cf.listing_id=changed.id
                 JOIN daily_price p ON p.feed_id=cf.id WHERE changed.instrument_id=i.id AND `+priceWindow+`)
      OR EXISTS (SELECT FROM corporate_action a WHERE a.instrument_id=i.id AND `+splitWindow+`)
      OR EXISTS (SELECT FROM financial_report r WHERE r.instrument_id=i.id AND `+reportWindow+`))
 ORDER BY instrument_key(i.isin,i.asset_code),f.enabled DESC NULLS LAST,(f.provider='EODHD') DESC,l.id,f.id`, f.InstrumentKey(), f.From, f.To, f.UpdatedSince, f.ListingID, scope, dataset)
	if err != nil {
		return err
	}
	defer rows.Close()
	for rows.Next() {
		var item market.Subscription
		if err := scanProfile(rows, &item.Metadata, &item.ISIN, &item.Name, &item.Kind, &item.Symbol, &item.Currency, &item.ProviderSymbol); err != nil {
			return err
		}
		if err := visit(item); err != nil {
			return err
		}
	}
	return rows.Err()
}

// Quotes reads one consistent result set without buffering a full export in RAM.
func (s reader) Quotes(ctx context.Context, f market.Filter, visit func(market.Quote) error) error {
	scope := f.Scope("PRICES")
	if scope == "" {
		return nil
	}
	source, window := "daily_price", priceWindow
	if !f.RawOnly && f.UpdatedSince != nil {
		source, window = revisedPrices, priceDates
	}
	prices := "JOIN " + source + " p ON p.feed_id=f.id AND " + window
	order := " ORDER BY p.feed_id,p.trading_date"
	if f.Latest {
		// Read one observation per feed via the primary key, then rank the candidates.
		prices = "CROSS JOIN LATERAL (SELECT * FROM " + source + " p WHERE p.feed_id=f.id AND " + window +
			" ORDER BY p.trading_date DESC LIMIT 1) p"
		order = " ORDER BY p.trading_date DESC,(f.provider='MANUAL') DESC,f.enabled DESC,f.id"
		f.Limit = 1
	}
	// CSV and ZIP keep the raw revision and transfer splits separately.
	projection, adjustment := "p.updated_at,p.close::text", ""
	if !f.RawOnly {
		projection = "greatest(p.updated_at,adj.revised),coalesce(adj.price,p.close::text)"
		adjustment = ` CROSS JOIN LATERAL (
            SELECT max(` + splitRevision + `) AS revised,
                CASE WHEN count(*)>0 THEN trim_scale(round(p.close::numeric(38,18)*split_product(a.old_units)/split_product(a.new_units),18))::text END AS price
            FROM corporate_action a WHERE a.instrument_id=i.id AND a.ex_date>p.trading_date AND a.ex_date<=current_date
        ) adj `
	}
	query := `
 SELECT f.id,p.updated_at,l.id,coalesce(i.isin,''),coalesce(i.asset_code,''),l.symbol,l.exchange_mic,l.currency,CASE WHEN f.provider='MANUAL' THEN 'MANUAL' ELSE f.provider||'.'||f.provider_symbol END,
 to_char(p.trading_date,'YYYY-MM-DD'),coalesce(p.open::text,''),coalesce(p.high::text,''),coalesce(p.low::text,''),
 p.close::text,coalesce(p.adjusted_close::text,''),coalesce(p.volume::text,''),` + projection + `
 FROM price_feed f JOIN listing l ON f.listing_id=l.id JOIN instrument i ON l.instrument_id=i.id
 ` + prices + adjustment + `
 WHERE ($1='' OR instrument_key(i.isin,i.asset_code)=$1) AND ($5::bigint=0 OR l.id=$5)
 AND ($11::text IS NULL OR instrument_key(i.isin,i.asset_code)=ANY(string_to_array($11,',')))
 AND ($7='' OR f.provider=$7) AND ($8='' OR f.provider_symbol=$8)
 AND (p.feed_id,p.trading_date)>($9::bigint,coalesce(nullif($10,'')::date,'-infinity'::date))
 ` + order + " LIMIT nullif($6::bigint,0)"
	rows, err := s.db.QueryContext(ctx, query, f.InstrumentKey(), f.From, f.To, f.UpdatedSince, f.ListingID, f.Limit, f.Provider, f.ProviderSymbol, f.After.FeedID, f.After.Date, scope)
	if err != nil {
		return err
	}
	defer rows.Close()
	for rows.Next() {
		var q market.Quote
		if err := rows.Scan(&q.FeedID, &q.SourceUpdated, &q.ListingID, &q.ISIN, &q.AssetCode, &q.Symbol, &q.Exchange, &q.Currency, &q.Source, &q.Date, &q.Open, &q.High, &q.Low, &q.Close, &q.AdjustedClose, &q.Volume, &q.Updated, &q.SplitAdjustedClose); err != nil {
			return err
		}
		if err := visit(q); err != nil {
			return err
		}
	}
	return rows.Err()
}

// Do not reduce local usage for a stale remote reading or an in-flight call.
func (s *Store) ReconcileUsage(ctx context.Context, date string, used, limit int) error {
	_, err := s.ExecContext(ctx, `UPDATE provider_usage SET
   remote_daily=$3,remote_checked_at=now(),
   usage_date=CURRENT_DATE,
   calls=greatest(CASE WHEN usage_date=CURRENT_DATE THEN calls ELSE 0 END,
                  CASE WHEN $1::date=CURRENT_DATE THEN $2::integer ELSE 0 END),
   price_units=CASE WHEN usage_date=CURRENT_DATE THEN price_units ELSE 0 END,
   fundamental_units=CASE WHEN usage_date=CURRENT_DATE THEN fundamental_units ELSE 0 END
   WHERE provider='EODHD'`, date, used, limit)
	return err
}

// Reserve counts every attempt including retries. The rolling minute is kept
// across restarts. A nonzero delay tells the caller to wait outside the DB.
func (s *Store) Reserve(ctx context.Context, daily, minute, cost int) (time.Duration, error) {
	tx, err := s.BeginTx(ctx, nil)
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()
	var calls, count, ceiling int
	var now time.Time
	var blocked, expires sql.NullTime
	err = tx.QueryRowContext(ctx, `
 SELECT now(),blocked_until,CASE WHEN usage_date=CURRENT_DATE THEN calls ELSE 0 END,
 CASE WHEN remote_checked_at::date=CURRENT_DATE THEN least(remote_daily,$1::integer) ELSE $1 END,
 (SELECT count(*) FROM unnest(requests) t WHERE t>now()-interval '1 minute'),
 (SELECT min(t)+interval '1 minute' FROM unnest(requests) t WHERE t>now()-interval '1 minute')
 FROM provider_usage WHERE provider='EODHD' FOR UPDATE`, daily).Scan(&now, &blocked, &calls, &ceiling, &count, &expires)
	if err != nil {
		return 0, err
	}
	ceiling -= s.ReserveUnits
	if cost < 0 || (cost > 0 && calls > ceiling-cost) {
		return 0, market.ErrDailyLimit
	}
	if blocked.Valid && blocked.Time.After(now) {
		return 0, market.ErrBlocked
	}
	if count >= minute {
		return expires.Time.Sub(now), nil
	}
	_, err = tx.ExecContext(ctx, `
 UPDATE provider_usage SET usage_date=CURRENT_DATE,calls=$1,
 price_units=(CASE WHEN usage_date=CURRENT_DATE THEN price_units ELSE 0 END)+CASE WHEN $2::integer=1 THEN 1 ELSE 0 END,
 fundamental_units=(CASE WHEN usage_date=CURRENT_DATE THEN fundamental_units ELSE 0 END)+CASE WHEN $2=10 THEN 10 ELSE 0 END,
 requests=array_append(ARRAY(SELECT t FROM unnest(requests) t WHERE t>now()-interval '1 minute'),now())
 WHERE provider='EODHD'`, calls+cost, cost)
	if err != nil {
		return 0, err
	}
	if err := tx.Commit(); err != nil {
		return 0, err
	}
	for _, pct := range []int64{80, 95} {
		if int64(calls)*100 < int64(ceiling)*pct && int64(calls+cost)*100 >= int64(ceiling)*pct {
			slog.Warn("EODHD budget threshold reached", "percent", pct, "units", calls+cost, "availableBudget", ceiling)
		}
	}
	return 0, nil
}

func (s *Store) Block(ctx context.Context, until time.Time) error {
	_, err := s.ExecContext(ctx, "UPDATE provider_usage SET blocked_until=greatest(blocked_until,$1) WHERE provider='EODHD'", until)
	return err
}
