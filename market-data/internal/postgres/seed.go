package postgres

import (
	"context"
	"database/sql"
	"encoding/json"
	"fmt"

	"stockify/market-data/internal/market"
)

// Initialize is called under the same advisory lock as migration.
// Claim the import in the seed transaction. A rollback leaves it retryable.
func (s *Store) Initialize(ctx context.Context, load func(bool) (market.Seed, error)) error {
	tx, err := s.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	result, err := tx.ExecContext(ctx, "INSERT INTO catalog_initialization DEFAULT VALUES ON CONFLICT DO NOTHING")
	if err != nil {
		return err
	}
	if n, err := result.RowsAffected(); err != nil || n == 0 {
		return err
	}
	var empty bool
	if err := tx.QueryRowContext(ctx, "SELECT NOT EXISTS(SELECT FROM instrument)").Scan(&empty); err != nil {
		return err
	}
	seed, err := load(empty)
	if err != nil {
		return err
	}
	for _, c := range seed.Currencies {
		_, err = tx.ExecContext(ctx, `
            INSERT INTO currency(code,name,fx_enabled) VALUES ($1,$2,$3)
            ON CONFLICT(code) DO UPDATE SET name=excluded.name,fx_enabled=excluded.fx_enabled`, c.Code, c.Name, c.FXEnabled)
		if err != nil {
			return err
		}
	}
	if empty && len(seed.Instruments) > 0 {
		if _, err := s.mergeInstruments(ctx, tx, seed.Instruments); err != nil {
			return err
		}
	}
	return tx.Commit()
}

// Stage the complete list once, including instruments with several listings.
func (s *Store) stageInstruments(ctx context.Context, tx *sql.Tx, items []market.Subscription) error {
	data, err := json.Marshal(items)
	if err != nil {
		return err
	}
	_, err = tx.ExecContext(ctx, `
 CREATE TEMP TABLE requested_feeds ON COMMIT DROP AS
 SELECT nullif(isin,'') AS isin, "assetCode" AS asset_code,
        instrument_key(nullif(isin,''),"assetCode") AS instrument_key,
        name,kind,wkn,ticker,symbol,mic,currency,
        coalesce(nullif(coalesce(nullif("interval",''),$2),'DISABLED'),'DAILY') AS sync_interval,
        coalesce(nullif("interval",''),$2)<>'DISABLED' AS enabled,
        upper(provider) AS provider,provider_symbol,
        organization->>'name' AS issuer,organization->>'secCik' AS cik,
        organization->>'countryCode' AS issuer_country,organization->>'industryName' AS industry,
        organization->>'description' AS issuer_description,organization->>'website' AS website,
        "countryCode" AS country_code,"sectorCode" AS sector_code,description,
        benchmark,"expenseRatioPct" AS expense_ratio_pct,distribution,replication
 FROM jsonb_to_recordset($1::jsonb) AS t(
    isin text,"assetCode" text,"interval" text,name text,kind text,wkn text,ticker text,symbol text,mic text,currency text,provider text,provider_symbol text,
    organization jsonb,"countryCode" text,"sectorCode" text,description text,
    benchmark text,"expenseRatioPct" numeric,distribution text,replication text)`, string(data), s.DefaultInterval)
	return err
}

// CSVs may add listings and fill gaps. Changing existing identities or
// replacing active subscriptions remains an explicit catalog operation.
func (s *Store) mergeInstruments(ctx context.Context, tx *sql.Tx, items []market.Subscription) (int, error) {
	if len(items) == 0 {
		return 0, nil
	}
	if err := s.stageInstruments(ctx, tx, items); err != nil {
		return 0, err
	}
	var conflict bool
	if err := tx.QueryRowContext(ctx, `
        SELECT EXISTS (
            SELECT FROM requested_feeds r JOIN instrument i ON instrument_key(i.isin,i.asset_code)=r.instrument_key
            LEFT JOIN organization o ON o.id=i.organization_id
            WHERE i.kind<>r.kind OR r.issuer<>o.name OR i.wkn<>r.wkn OR i.ticker<>r.ticker
            UNION ALL
            SELECT FROM requested_feeds r JOIN organization o ON o.name=r.issuer WHERE o.sec_cik<>r.cik
            UNION ALL
            SELECT FROM requested_feeds r JOIN price_feed f ON f.provider=r.provider AND f.provider_symbol=r.provider_symbol
            JOIN listing l ON l.id=f.listing_id JOIN instrument i ON i.id=l.instrument_id
            WHERE (instrument_key(i.isin,i.asset_code),l.symbol,l.exchange_mic,l.currency)<>(r.instrument_key,r.symbol,r.mic,r.currency)
            UNION ALL
            SELECT FROM requested_feeds r JOIN instrument i ON instrument_key(i.isin,i.asset_code)=r.instrument_key
            JOIN listing l ON (l.instrument_id,l.symbol,l.exchange_mic,l.currency)=(i.id,r.symbol,r.mic,r.currency)
            JOIN price_feed f ON f.listing_id=l.id AND f.provider=r.provider AND f.enabled
            WHERE f.provider_symbol<>r.provider_symbol
        )`).Scan(&conflict); err != nil {
		return 0, err
	}
	if conflict {
		return 0, fmt.Errorf("%w: conflicting kind, WKN, ticker, issuer, CIK or provider mapping", market.ErrConflict)
	}
	total := 0
	for _, stmt := range []string{
		`INSERT INTO currency(code) SELECT DISTINCT currency FROM requested_feeds WHERE currency <> '' ON CONFLICT DO NOTHING`,
		`INSERT INTO organization AS o(name,sec_cik,country_code,industry_name,description,website)
         SELECT DISTINCT issuer,cik,issuer_country,industry,issuer_description,website
         FROM requested_feeds WHERE issuer IS NOT NULL ` + fillIssuer,
		`INSERT INTO instrument AS i(isin,asset_code,name,kind,wkn,ticker,organization_id,country_code,sector_code,description,
                                benchmark,expense_ratio_pct,distribution,replication)
         SELECT DISTINCT r.isin,r.asset_code,r.name,r.kind,r.wkn,r.ticker,o.id,r.country_code,r.sector_code,r.description,
                         r.benchmark,r.expense_ratio_pct,r.distribution,r.replication
         FROM requested_feeds r LEFT JOIN organization o ON o.name=r.issuer
         ON CONFLICT(instrument_key(isin,asset_code)) DO UPDATE SET
            wkn=coalesce(i.wkn,excluded.wkn),ticker=coalesce(i.ticker,excluded.ticker),
            name=coalesce(nullif(i.name,''),excluded.name),organization_id=coalesce(i.organization_id,excluded.organization_id),
            country_code=coalesce(i.country_code,excluded.country_code),sector_code=coalesce(i.sector_code,excluded.sector_code),
            description=coalesce(i.description,excluded.description),benchmark=coalesce(i.benchmark,excluded.benchmark),
            expense_ratio_pct=coalesce(i.expense_ratio_pct,excluded.expense_ratio_pct),
            distribution=coalesce(i.distribution,excluded.distribution),replication=coalesce(i.replication,excluded.replication)
         WHERE (i.name='' AND excluded.name<>'') OR (i.organization_id IS NULL AND excluded.organization_id IS NOT NULL)
            OR (i.wkn IS NULL AND excluded.wkn IS NOT NULL) OR (i.ticker IS NULL AND excluded.ticker IS NOT NULL)
            OR (i.country_code IS NULL AND excluded.country_code IS NOT NULL) OR (i.sector_code IS NULL AND excluded.sector_code IS NOT NULL)
            OR (i.description IS NULL AND excluded.description IS NOT NULL) OR (i.benchmark IS NULL AND excluded.benchmark IS NOT NULL)
            OR (i.expense_ratio_pct IS NULL AND excluded.expense_ratio_pct IS NOT NULL)
            OR (i.distribution IS NULL AND excluded.distribution IS NOT NULL) OR (i.replication IS NULL AND excluded.replication IS NOT NULL)`,
		`INSERT INTO listing(instrument_id,symbol,exchange_mic,currency)
         SELECT i.id,r.symbol,r.mic,r.currency FROM requested_feeds r JOIN instrument i ON instrument_key(i.isin,i.asset_code)=r.instrument_key WHERE r.symbol <> ''
         ON CONFLICT DO NOTHING`,
		`INSERT INTO price_feed(listing_id,provider,provider_symbol,enabled,sync_interval)
         SELECT l.id,r.provider,r.provider_symbol,r.enabled,r.sync_interval FROM requested_feeds r JOIN instrument i ON instrument_key(i.isin,i.asset_code)=r.instrument_key
         JOIN listing l ON (l.instrument_id,l.symbol,l.exchange_mic,l.currency)=(i.id,r.symbol,r.mic,r.currency)
         WHERE r.provider <> '' ON CONFLICT DO NOTHING`,
	} {
		res, err := tx.ExecContext(ctx, stmt)
		if err != nil {
			return 0, err
		}
		n, err := res.RowsAffected()
		if err != nil {
			return 0, err
		}
		total += int(n)
	}
	return total, nil
}

const fillIssuer = `ON CONFLICT(name) DO UPDATE SET
    sec_cik=coalesce(o.sec_cik,excluded.sec_cik),country_code=coalesce(o.country_code,excluded.country_code),
    industry_name=coalesce(o.industry_name,excluded.industry_name),description=coalesce(o.description,excluded.description),
    website=coalesce(o.website,excluded.website)
 WHERE (o.sec_cik IS NULL AND excluded.sec_cik IS NOT NULL) OR (o.country_code IS NULL AND excluded.country_code IS NOT NULL)
    OR (o.industry_name IS NULL AND excluded.industry_name IS NOT NULL) OR (o.description IS NULL AND excluded.description IS NOT NULL)
    OR (o.website IS NULL AND excluded.website IS NOT NULL)`
