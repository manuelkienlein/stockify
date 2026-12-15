package postgres

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"

	"stockify/market-data/internal/market"
)

// Select once per ISIN. Rotate requests independently of the price schedule.
type Target struct {
	FeedID int64
	Item   market.Subscription
}

func (s *Store) Targets(ctx context.Context, provider, symbol string) ([]Target, error) {
	rows, err := s.QueryContext(ctx, `
 SELECT id,isin,symbol,exchange_mic,currency,provider_symbol,cik FROM (
    SELECT DISTINCT ON (i.isin) f.id,i.isin,l.symbol,l.exchange_mic,l.currency,f.provider_symbol,coalesce(o.sec_cik,'') cik,
      (SELECT max(started_at) FROM sync_run r WHERE r.feed_id=f.id AND r.dataset=$1 AND status<>'deferred') last_run
    FROM instrument i JOIN listing l ON l.instrument_id=i.id JOIN price_feed f ON f.listing_id=l.id
    LEFT JOIN organization o ON o.id=i.organization_id
    WHERE f.enabled AND i.kind='STOCK' AND ($2='' OR f.provider_symbol=$2)
      AND ($1<>'sec' OR o.sec_cik IS NOT NULL OR (i.isin LIKE 'US%' AND f.provider_symbol LIKE '%.US'))
    ORDER BY i.isin,l.id,f.id
 ) t ORDER BY last_run NULLS FIRST,id`, provider, symbol)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var items []Target
	for rows.Next() {
		var t Target
		i := &t.Item
		i.Kind, i.Provider = "STOCK", "eodhd"
		if err := rows.Scan(&t.FeedID, &i.ISIN, &i.Symbol, &i.Exchange, &i.Currency, &i.ProviderSymbol, &i.Organization.SECCIK); err != nil {
			return nil, err
		}
		items = append(items, t)
	}
	return items, rows.Err()
}

func (s *Store) StartFundamentals(ctx context.Context, feedID int64, provider string) (int64, error) {
	var id int64
	err := s.QueryRowContext(ctx, "INSERT INTO sync_run(feed_id,dataset,status) VALUES($1,$2,'running') RETURNING id", feedID, provider).Scan(&id)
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
 ON CONFLICT(instrument_id,provider) DO UPDATE SET profile=excluded.profile,organization_id=excluded.organization_id,checked_at=now()`, id, provider, string(profile), issuer)
	if err != nil {
		return 0, err
	}
	if len(d.Reports) == 0 {
		return 0, tx.Commit()
	}
	data, err := json.Marshal(d.Reports)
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
	return int(count), tx.Commit()
}

const reportWindow = `
 r.period_end>=coalesce(nullif($4,'')::date,'-infinity'::date)
 AND r.period_end<=coalesce(nullif($5,'')::date,'infinity'::date)
 AND ($6::timestamptz IS NULL OR r.updated_at >= $6)`

func (s *Store) Reports(ctx context.Context, f market.Filter, visit func(market.Report) error) error {
	rows, err := s.QueryContext(ctx, `
 SELECT i.isin,r.source,r.fiscal_year,r.fiscal_period,r.currency,coalesce(r.period_start::text,''),r.period_end::text,
    coalesce(r.published_on::text,''),coalesce(trim_scale(r.revenue)::text,''),coalesce(trim_scale(r.operating_income)::text,''),
    coalesce(trim_scale(r.net_income)::text,''),coalesce(trim_scale(r.total_assets)::text,''),
    coalesce(trim_scale(r.free_cash_flow)::text,''),coalesce(trim_scale(r.eps)::text,''),r.updated_at
 FROM financial_report r JOIN instrument i ON i.id=r.instrument_id
 WHERE ($1='' OR i.isin=$1) AND `+reportWindow+`
 ORDER BY r.period_end DESC,i.isin,r.fiscal_year,r.fiscal_period,r.source,r.currency
 LIMIT nullif($2::bigint,0) OFFSET $3`, f.ISIN, f.Limit, f.Offset, f.From, f.To, f.UpdatedSince)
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
