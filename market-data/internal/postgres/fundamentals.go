package postgres

import (
	"context"
	"database/sql"
	"encoding/json"

	"stockify/market-data/internal/market"
)

// Rotate by instrument, even when a listing changes or there is no feed.
// SEC resolves a missing CIK via a US ticker. EODHD fundamentals always
// require their own explicit, enabled mapping. Only a metadata job
// may use an active price feed when no such mapping exists.
func (s *Store) Targets(ctx context.Context, scope, symbol, isin string) ([]market.Target, error) {
	rows, err := s.QueryContext(ctx, `
 SELECT i.id,i.isin,coalesce(o.sec_cik,''),coalesce(fs.provider_symbol,feed.provider_symbol,''),
        (i.name<>'' AND i.country_code IS NOT NULL AND o.id IS NOT NULL
         AND o.country_code IS NOT NULL AND o.industry_name IS NOT NULL
         AND (o.sec_cik IS NOT NULL OR i.isin NOT LIKE 'US%')
         AND ($1='metadata_sec' OR (i.sector_code IS NOT NULL AND o.description IS NOT NULL AND o.website IS NOT NULL)))
 FROM instrument i
 LEFT JOIN organization o ON o.id=i.organization_id
 LEFT JOIN fundamentals_source fs ON $1 IN ('eodhd','metadata_eodhd') AND fs.instrument_id=i.id AND fs.provider='EODHD'
 LEFT JOIN LATERAL (
     SELECT f.provider_symbol FROM listing l JOIN price_feed f ON f.listing_id=l.id
     WHERE l.instrument_id=i.id AND f.provider='EODHD' AND f.enabled
       AND ($2='' OR f.provider_symbol=$2)
       AND ($1='metadata_eodhd' OR o.sec_cik IS NOT NULL OR (i.isin LIKE 'US%' AND f.provider_symbol LIKE '%.US'))
     ORDER BY l.id,f.id LIMIT 1
 ) feed ON ($1 IN ('sec','metadata_sec') AND (o.sec_cik IS NULL OR $2<>'')) OR ($1='metadata_eodhd' AND fs.instrument_id IS NULL)
 WHERE i.kind='STOCK' AND ($3='' OR i.isin=$3)
   AND ($2='' OR coalesce(fs.provider_symbol,feed.provider_symbol)=$2)
   AND (($1 IN ('sec','metadata_sec') AND (o.sec_cik IS NOT NULL OR feed.provider_symbol IS NOT NULL))
        OR fs.enabled OR ($1='metadata_eodhd' AND feed.provider_symbol IS NOT NULL))
 ORDER BY (SELECT max(started_at) FROM sync_run r WHERE r.instrument_id=i.id
           AND r.dataset=$1 AND status<>'deferred') NULLS FIRST,i.id`, scope, symbol, isin)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var targets []market.Target
	for rows.Next() {
		var t market.Target
		i := &t.Item
		if err := rows.Scan(&t.InstrumentID, &i.ISIN, &i.Organization.SECCIK, &i.ProviderSymbol, &t.MetadataComplete); err != nil {
			return nil, err
		}
		targets = append(targets, t)
	}
	return targets, rows.Err()
}

func (s *Store) StartFundamentals(ctx context.Context, instrumentID int64, provider string) (int64, error) {
	var id int64
	err := s.QueryRowContext(ctx, "INSERT INTO sync_run(instrument_id,dataset,status,job_id) VALUES($1,$2,'running',nullif($3::bigint,0)) RETURNING id", instrumentID, provider, s.jobID).Scan(&id)
	return id, err
}

func (s *Store) SaveReports(ctx context.Context, isin string, reports []market.Report) (int, error) {
	if len(reports) == 0 {
		return 0, nil
	}
	tx, err := s.BeginTx(ctx, nil)
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()
	var id int64
	if err = tx.QueryRowContext(ctx, "SELECT id FROM instrument WHERE isin=$1 AND kind='STOCK'", isin).Scan(&id); err != nil {
		return 0, err
	}
	n, err := saveReports(ctx, tx, id, reports)
	if err != nil {
		return 0, err
	}
	return n, tx.Commit()
}

func saveReports(ctx context.Context, tx *sql.Tx, id int64, reports []market.Report) (int, error) {
	// The database bulk input uses the full internal source key.
	type storedReport struct {
		*market.Report
		Source string `json:"source"`
	}
	rows := make([]storedReport, len(reports))
	for i := range reports {
		rows[i] = storedReport{&reports[i], reports[i].Source}
	}
	data, err := json.Marshal(rows)
	if err != nil {
		return 0, err
	}
	// A report may be denominated in a currency other than the listing's.
	// Register the code without subscribing it to ECB requests.
	_, err = tx.ExecContext(ctx, `
 INSERT INTO currency(code) SELECT DISTINCT currency FROM jsonb_to_recordset($1::jsonb) AS t(currency text)
 ON CONFLICT DO NOTHING`, string(data))
	if err != nil {
		return 0, err
	}
	res, err := tx.ExecContext(ctx, `
 INSERT INTO financial_report AS r(instrument_id,source,fiscal_year,fiscal_period,currency,period_start,period_end,
    published_on,revenue,operating_income,net_income,total_assets,free_cash_flow,eps)
 SELECT $1,source,"fiscalYear","fiscalPeriod",currency,"periodStart","periodEnd","publishedOn",
        revenue,"operatingIncome","netIncome","totalAssets","freeCashFlow",eps
 FROM jsonb_to_recordset($2::jsonb) AS t(source text,"fiscalYear" int,"fiscalPeriod" text,currency text,
    "periodStart" date,"periodEnd" date,"publishedOn" date,revenue numeric,"operatingIncome" numeric,
    "netIncome" numeric,"totalAssets" numeric,"freeCashFlow" numeric,eps numeric)
 ON CONFLICT(instrument_id,source,fiscal_year,fiscal_period,currency) DO UPDATE SET
    period_start=excluded.period_start,period_end=excluded.period_end,published_on=excluded.published_on,
    revenue=excluded.revenue,operating_income=excluded.operating_income,net_income=excluded.net_income,
    total_assets=excluded.total_assets,free_cash_flow=excluded.free_cash_flow,eps=excluded.eps,updated_at=now()
 WHERE (r.period_start,r.period_end,r.published_on,r.revenue,r.operating_income,r.net_income,r.total_assets,r.free_cash_flow,r.eps)
 IS DISTINCT FROM (excluded.period_start,excluded.period_end,excluded.published_on,excluded.revenue,excluded.operating_income,
     excluded.net_income,excluded.total_assets,excluded.free_cash_flow,excluded.eps)`, id, string(data))
	if err != nil {
		return 0, err
	}
	count, err := res.RowsAffected()
	if err != nil {
		return 0, err
	}
	return int(count), nil
}

const reportWindow = `
 r.period_end>=coalesce(nullif($2,'')::date,'-infinity'::date)
 AND r.period_end<=coalesce(nullif($3,'')::date,'infinity'::date)
 AND ($4::timestamptz IS NULL OR r.updated_at >= $4)`

func (s reader) Reports(ctx context.Context, f market.Filter, visit func(market.Report) error) error {
	scope := f.Scope("REPORTS")
	if scope == "" {
		return nil
	}
	rows, err := s.db.QueryContext(ctx, `
 SELECT i.isin,r.source,r.fiscal_year,r.fiscal_period,r.currency,coalesce(r.period_start::text,''),r.period_end::text,
    coalesce(r.published_on::text,''),coalesce(trim_scale(r.revenue)::text,''),coalesce(trim_scale(r.operating_income)::text,''),
    coalesce(trim_scale(r.net_income)::text,''),coalesce(trim_scale(r.total_assets)::text,''),
    coalesce(trim_scale(r.free_cash_flow)::text,''),coalesce(trim_scale(r.eps)::text,''),r.updated_at
 FROM financial_report r JOIN instrument i ON i.id=r.instrument_id
 WHERE ($1='' OR i.isin=$1) AND `+reportWindow+`
 AND ($15::text IS NULL OR (i.isin)=ANY(string_to_array($15,',')))
 AND ($6::bigint=0 OR i.id=$6)
 AND ($7='' OR split_part(r.source,'.',1)=$7) AND ($8='' OR r.source=$7||'.'||$8)
 AND ($9='' OR r.period_end<nullif($9,'')::date OR
      (r.period_end=nullif($9,'')::date AND (i.isin,r.fiscal_year,r.fiscal_period,r.source,r.currency)>($10,$11,$12,$13,$14)))
 ORDER BY r.period_end DESC,i.isin,r.fiscal_year,r.fiscal_period,r.source,r.currency
 LIMIT nullif($5::bigint,0)`, f.InstrumentKey(), f.From, f.To, f.UpdatedSince, f.Limit, f.InstrumentID,
		f.Provider, f.ProviderSymbol, f.After.Date, f.After.ISIN, f.After.Year, f.After.Period, f.After.Source, f.After.Currency, scope)
	if err != nil {
		return err
	}
	defer rows.Close()
	for rows.Next() {
		var r market.Report
		if err := rows.Scan(&r.ISIN, &r.Source, &r.FiscalYear, &r.FiscalPeriod, &r.Currency, &r.PeriodStart, &r.PeriodEnd, &r.PublishedOn, &r.Revenue, &r.OperatingIncome, &r.NetIncome, &r.TotalAssets, &r.FreeCashFlow, &r.EPS, &r.Updated); err != nil {
			return err
		}
		if err := visit(r); err != nil {
			return err
		}
	}
	return rows.Err()
}
