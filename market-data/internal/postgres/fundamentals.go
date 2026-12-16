package postgres

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"

	"stockify/market-data/internal/market"
)

// Rotate by instrument, even when a listing changes or there is no feed.
// SEC resolves a missing CIK via a US ticker. EODHD fundamentals always
// require their own explicit, enabled mapping.
func (s *Store) Targets(ctx context.Context, provider, symbol, isin string) ([]market.Target, error) {
	rows, err := s.QueryContext(ctx, `
 SELECT i.id,i.isin,coalesce(o.sec_cik,''),coalesce(fs.provider_symbol,feed.provider_symbol,'')
 FROM instrument i
 LEFT JOIN organization o ON o.id=i.organization_id
 LEFT JOIN fundamentals_source fs ON $1='eodhd' AND fs.instrument_id=i.id AND fs.provider='EODHD'
 LEFT JOIN LATERAL (
     SELECT f.provider_symbol FROM listing l JOIN price_feed f ON f.listing_id=l.id
     WHERE l.instrument_id=i.id AND f.provider='EODHD' AND f.enabled
       AND ($2='' OR f.provider_symbol=$2)
       AND (o.sec_cik IS NOT NULL OR (i.isin LIKE 'US%' AND f.provider_symbol LIKE '%.US'))
     ORDER BY l.id,f.id LIMIT 1
 ) feed ON $1='sec' AND (o.sec_cik IS NULL OR $2<>'')
 WHERE i.kind='STOCK' AND ($3='' OR i.isin=$3)
   AND ($2='' OR coalesce(fs.provider_symbol,feed.provider_symbol)=$2)
   AND (($1='sec' AND (o.sec_cik IS NOT NULL OR feed.provider_symbol IS NOT NULL))
        OR ($1='eodhd' AND fs.enabled))
 ORDER BY (SELECT max(started_at) FROM sync_run r WHERE r.instrument_id=i.id
           AND r.dataset=$1 AND status<>'deferred') NULLS FIRST,i.id`, provider, symbol, isin)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var targets []market.Target
	for rows.Next() {
		var t market.Target
		i := &t.Item
		if err := rows.Scan(&t.InstrumentID, &i.ISIN, &i.Organization.SECCIK, &i.ProviderSymbol); err != nil {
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

func (s *Store) SaveFundamentals(ctx context.Context, item market.Subscription, provider string, d market.Fundamentals) (int, error) {
	tx, err := s.BeginTx(ctx, nil)
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()
	profile, err := json.Marshal(d.Profile)
	if err != nil {
		return 0, err
	}
	var id int64
	var issuer sql.NullInt64
	err = tx.QueryRowContext(ctx, "SELECT id,organization_id FROM instrument WHERE isin=$1 AND kind='STOCK' FOR UPDATE", item.ISIN).Scan(&id, &issuer)
	if err != nil {
		return 0, err
	}
	if o := d.Profile.Organization; o.Name != "" {
		if !issuer.Valid {
			// A stable CIK is a stronger match than provider-specific spelling.
			err = tx.QueryRowContext(ctx, `
                SELECT id FROM organization WHERE sec_cik=$1 OR name=$2
                ORDER BY (sec_cik=$1) DESC NULLS LAST LIMIT 1`, o.SECCIK, o.Name).Scan(&issuer)
			if errors.Is(err, sql.ErrNoRows) {
				err = tx.QueryRowContext(ctx, "INSERT INTO organization(name) VALUES($1) RETURNING id", o.Name).Scan(&issuer)
			}
			if err != nil {
				return 0, err
			}
			if _, err = tx.ExecContext(ctx, "UPDATE instrument SET organization_id=$1 WHERE id=$2", issuer, id); err != nil {
				return 0, err
			}
		}
		if o.SECCIK != "" {
			var cik string
			if err = tx.QueryRowContext(ctx, `
                UPDATE organization SET sec_cik=coalesce(sec_cik,$2) WHERE id=$1 RETURNING sec_cik`, issuer, o.SECCIK).Scan(&cik); err != nil {
				return 0, err
			}
			if cik != o.SECCIK {
				return 0, fmt.Errorf("provider CIK disagrees with issuer for %s", item.ISIN)
			}
		}
	}
	_, err = tx.ExecContext(ctx, `
 INSERT INTO provider_profile(instrument_id,provider,profile,organization_id) VALUES($1,$2,$3,$4)
 ON CONFLICT(instrument_id,provider) DO UPDATE SET profile=excluded.profile,organization_id=excluded.organization_id,checked_at=now()
 WHERE (provider_profile.profile,provider_profile.organization_id) IS DISTINCT FROM
       (excluded.profile,excluded.organization_id)`, id, provider, string(profile), issuer)
	if err != nil {
		return 0, err
	}
	if len(d.Reports) == 0 {
		return 0, tx.Commit()
	}
	n, err := saveReports(ctx, tx, id, d.Reports)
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
	rows, err := s.db.QueryContext(ctx, `
 SELECT i.isin,r.source,r.fiscal_year,r.fiscal_period,r.currency,coalesce(r.period_start::text,''),r.period_end::text,
    coalesce(r.published_on::text,''),coalesce(trim_scale(r.revenue)::text,''),coalesce(trim_scale(r.operating_income)::text,''),
    coalesce(trim_scale(r.net_income)::text,''),coalesce(trim_scale(r.total_assets)::text,''),
    coalesce(trim_scale(r.free_cash_flow)::text,''),coalesce(trim_scale(r.eps)::text,''),r.updated_at
 FROM financial_report r JOIN instrument i ON i.id=r.instrument_id
 WHERE ($1='' OR i.isin=$1) AND `+reportWindow+`
 AND ($6::bigint=0 OR i.id=$6)
 AND ($7='' OR split_part(r.source,'.',1)=$7) AND ($8='' OR r.source=$7||'.'||$8)
 AND ($9='' OR r.period_end<nullif($9,'')::date OR
      (r.period_end=nullif($9,'')::date AND (i.isin,r.fiscal_year,r.fiscal_period,r.source,r.currency)>($10,$11,$12,$13,$14)))
 ORDER BY r.period_end DESC,i.isin,r.fiscal_year,r.fiscal_period,r.source,r.currency
 LIMIT nullif($5::bigint,0)`, f.InstrumentKey(), f.From, f.To, f.UpdatedSince, f.Limit, f.InstrumentID,
		f.Provider, f.ProviderSymbol, f.After.Date, f.After.ISIN, f.After.Year, f.After.Period, f.After.Source, f.After.Currency)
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
