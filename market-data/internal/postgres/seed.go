package postgres

import (
	"context"
	"database/sql"
	"encoding/json"

	"stockify/market-data/internal/market"
)

// Initialize is called under the same advisory lock as migration and sync.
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
		if err := seedInstruments(ctx, tx, seed.Instruments); err != nil {
			return err
		}
	}
	return tx.Commit()
}

// Stage the complete list once, including instruments with several listings.
func seedInstruments(ctx context.Context, tx *sql.Tx, items []market.Subscription) error {
	data, err := json.Marshal(items)
	if err != nil {
		return err
	}
	_, err = tx.ExecContext(ctx, `
 CREATE TEMP TABLE requested_feeds ON COMMIT DROP AS
 SELECT isin,name,kind,symbol,mic,currency,upper(provider) AS provider,provider_symbol,
        organization->>'name' AS issuer,organization->>'secCik' AS cik,
        organization->>'countryCode' AS issuer_country,organization->>'industryName' AS industry,
        organization->>'description' AS issuer_description,organization->>'website' AS website,
        "countryCode" AS country_code,"sectorCode" AS sector_code,description,
        benchmark,"expenseRatioPct" AS expense_ratio_pct,distribution,replication
 FROM jsonb_to_recordset($1::jsonb) AS t(
    isin text,name text,kind text,symbol text,mic text,currency text,provider text,provider_symbol text,
    organization jsonb,"countryCode" text,"sectorCode" text,description text,
    benchmark text,"expenseRatioPct" numeric,distribution text,replication text)`, string(data))
	if err != nil {
		return err
	}
	_, err = tx.ExecContext(ctx, `
 INSERT INTO currency(code) SELECT DISTINCT currency FROM requested_feeds WHERE currency <> '' ON CONFLICT DO NOTHING;
 INSERT INTO organization(name,sec_cik,country_code,industry_name,description,website)
 SELECT DISTINCT issuer,cik,issuer_country,industry,issuer_description,website
 FROM requested_feeds WHERE issuer IS NOT NULL;

 INSERT INTO instrument(isin,name,kind,organization_id,country_code,sector_code,description,
                        benchmark,expense_ratio_pct,distribution,replication)
 SELECT DISTINCT r.isin,r.name,r.kind,o.id,r.country_code,r.sector_code,r.description,
                 r.benchmark,r.expense_ratio_pct,r.distribution,r.replication
 FROM requested_feeds r LEFT JOIN organization o ON o.name=r.issuer;

 INSERT INTO listing(instrument_id,symbol,exchange_mic,currency)
 SELECT i.id,r.symbol,r.mic,r.currency FROM requested_feeds r JOIN instrument i USING(isin) WHERE r.symbol <> '';

 INSERT INTO price_feed(listing_id,provider,provider_symbol)
 SELECT l.id,r.provider,r.provider_symbol FROM requested_feeds r JOIN instrument i USING(isin)
 JOIN listing l ON (l.instrument_id,l.symbol,l.exchange_mic,l.currency)=(i.id,r.symbol,r.mic,r.currency) WHERE r.provider <> '';`)
	return err
}
