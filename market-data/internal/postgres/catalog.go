package postgres

import (
	"context"
	"database/sql"
	"errors"
	"fmt"

	"github.com/jackc/pgx/v5/pgconn"

	"stockify/market-data/internal/market"
)

// Keep only the affected inputs stable. Disjoint edits and syncs can proceed
// concurrently. Acquire every lock without waiting to avoid lock inversions.
func (s *Store) edit(ctx context.Context, fn func(*sql.Tx) error, scopes ...string) error {
	tx, err := s.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	var locked bool
	if err = tx.QueryRowContext(ctx, "SELECT pg_try_advisory_xact_lock_shared($1)", writerLock).Scan(&locked); err != nil {
		return err
	}
	if !locked {
		return market.ErrBusy
	}
	for _, scope := range scopes {
		if err = tx.QueryRowContext(ctx, "SELECT pg_try_advisory_xact_lock($1)", scopeKeys[scope]).Scan(&locked); err != nil {
			return err
		}
		if !locked {
			return market.ErrBusy
		}
	}
	if err = fn(tx); err == nil {
		return tx.Commit()
	}
	if errors.Is(err, sql.ErrNoRows) {
		return market.ErrNotFound
	}
	var pg *pgconn.PgError
	if errors.As(err, &pg) {
		switch pg.Code {
		case "23505":
			if pg.ConstraintName == "exchange_rate_pair_day" {
				return fmt.Errorf("%w: reverse rate already exists for this source and date", market.ErrConflict)
			}
			return fmt.Errorf("%w: duplicate identifier", market.ErrConflict)
		case "23503":
			return fmt.Errorf("%w: missing reference or entry still in use", market.ErrConflict)
		case "23514", "22001", "22021", "22P05":
			return market.ErrInvalid
		}
	}
	return err
}

func (s *Store) SaveOrganization(ctx context.Context, id int64, o market.Organization) (int64, error) {
	err := s.edit(ctx, func(tx *sql.Tx) error {
		var err error
		id, err = writeOrganization(ctx, tx, id, o)
		return err
	}, "sec", "eodhd")
	return id, err
}

func writeOrganization(ctx context.Context, tx *sql.Tx, id int64, o market.Organization) (int64, error) {
	args := []any{o.Name, o.SECCIK, o.CountryCode, o.IndustryName, o.Description, o.Website}
	query := `INSERT INTO organization(name,sec_cik,country_code,industry_name,description,website)
            VALUES($1,nullif($2,''),nullif($3,''),nullif($4,''),nullif($5,''),nullif($6,'')) RETURNING id`
	if id != 0 {
		query = `UPDATE organization SET name=$1,sec_cik=nullif($2,''),country_code=nullif($3,''),
                industry_name=nullif($4,''),description=nullif($5,''),website=nullif($6,'') WHERE id=$7 RETURNING id`
		args = append(args, id)
	}
	err := tx.QueryRowContext(ctx, query, args...).Scan(&id)
	return id, err
}

func (s *Store) SaveInstrument(ctx context.Context, id int64, i market.InstrumentInput) (int64, error) {
	err := s.edit(ctx, func(tx *sql.Tx) error {
		args := []any{i.ISIN, i.Name, i.Kind, i.OrganizationID, i.CountryCode, i.SectorCode, i.Description, i.Benchmark, i.ExpenseRatioPct, i.Distribution, i.Replication, i.AssetCode, i.WKN, i.Ticker}
		query := `INSERT INTO instrument(isin,name,kind,organization_id,country_code,sector_code,description,benchmark,expense_ratio_pct,distribution,replication,asset_code,wkn,ticker)
            VALUES(nullif($1,''),$2,$3,nullif($4::bigint,0),nullif($5,''),nullif($6,''),nullif($7,''),nullif($8,''),nullif($9,'')::numeric,nullif($10,''),nullif($11,''),nullif($12,''),nullif($13,''),nullif($14,'')) RETURNING id`
		if id != 0 {
			var isin, assetCode, kind string
			if err := tx.QueryRowContext(ctx, "SELECT coalesce(isin,''),coalesce(asset_code,''),kind FROM instrument WHERE id=$1 FOR UPDATE", id).Scan(&isin, &assetCode, &kind); err != nil {
				return err
			}
			if isin != i.ISIN || assetCode != i.AssetCode || kind != i.Kind {
				return fmt.Errorf("%w: instrument identifier and kind are immutable", market.ErrConflict)
			}
			query = `UPDATE instrument SET isin=nullif($1,''),asset_code=nullif($12,''),name=$2,kind=$3,organization_id=nullif($4::bigint,0),
                country_code=nullif($5,''),sector_code=nullif($6,''),description=nullif($7,''),benchmark=nullif($8,''),
                expense_ratio_pct=nullif($9,'')::numeric,distribution=nullif($10,''),replication=nullif($11,''),
                wkn=nullif($13,''),ticker=nullif($14,'') WHERE id=$15 RETURNING id`
			args = append(args, id)
		}
		return tx.QueryRowContext(ctx, query, args...).Scan(&id)
	}, "sec", "eodhd")
	return id, err
}

// A listing consists entirely of its identity. Moving it would relabel past prices.
func (s *Store) CreateListing(ctx context.Context, l market.ListingInput) (int64, error) {
	var id int64
	err := s.edit(ctx, func(tx *sql.Tx) error {
		return tx.QueryRowContext(ctx, `INSERT INTO listing(instrument_id,symbol,exchange_mic,currency)
            VALUES($1,$2,$3,$4) RETURNING id`, l.InstrumentID, l.Symbol, l.Exchange, l.Currency).Scan(&id)
	}, "prices", "sec", "eodhd")
	return id, err
}

// Check existence under the same scope lock as the write for accurate PUT responses.
func (s *Store) SavePriceSource(ctx context.Context, listingID int64, provider string, source market.SourceInput) (bool, error) {
	var created bool
	err := s.edit(ctx, func(tx *sql.Tx) error {
		var asset, currency string
		if err := tx.QueryRowContext(ctx, `SELECT coalesce(i.asset_code,''),l.currency,
            NOT EXISTS (SELECT FROM price_feed WHERE provider=upper($2) AND provider_symbol=$3)
            FROM listing l JOIN instrument i ON i.id=l.instrument_id WHERE l.id=$1`,
			listingID, provider, source.ProviderSymbol).Scan(&asset, &currency, &created); err != nil {
			return err
		}
		if !source.ValidPrice(provider, asset, currency) {
			return market.ErrInvalid
		}
		return s.setPriceSource(ctx, tx, listingID, provider, source, created)
	}, "prices", "sec", "eodhd")
	return created && err == nil, err
}

// A new symbol starts a separate series. Never move a historical feed.
func (s *Store) setPriceSource(ctx context.Context, tx *sql.Tx, id int64, provider string, source market.SourceInput, created bool) error {
	// A new feed inherits the configured interval. Omitted values on an
	// existing feed must not re-enable it or reset its schedule on a retry.
	var enabled *bool
	if source.Interval != "" {
		enabled = new(source.Interval != "DISABLED")
	}
	interval := source.Interval
	if interval == "" {
		interval = s.DefaultInterval
	}
	// Replaying a disabled historical mapping must not switch off the current one.
	if interval != "DISABLED" && (created || source.Interval != "") {
		if _, err := tx.ExecContext(ctx, `UPDATE price_feed SET enabled=false,next_sync_at=NULL
            WHERE listing_id=$1 AND provider=upper($2) AND provider_symbol<>$3 AND enabled`,
			id, provider, source.ProviderSymbol); err != nil {
			return err
		}
	}
	setInterval := source.Interval != "" && source.Interval != "DISABLED"
	res, err := tx.ExecContext(ctx, `
        INSERT INTO price_feed AS old(listing_id,provider,provider_symbol,enabled,sync_interval)
        VALUES($1,upper($2),$3,coalesce($4::boolean,$5<>'DISABLED'),coalesce(nullif($5,'DISABLED'),'DAILY'))
        ON CONFLICT(provider,provider_symbol) DO UPDATE SET
          enabled=coalesce($4,old.enabled),
          sync_interval=CASE WHEN $6 THEN excluded.sync_interval ELSE old.sync_interval END,
          next_sync_at=CASE WHEN old.enabled<>$4 OR ($6 AND old.sync_interval<>excluded.sync_interval)
             THEN NULL ELSE old.next_sync_at END
        WHERE old.listing_id=excluded.listing_id`, id, provider, source.ProviderSymbol, enabled, interval, setInterval)
	if err != nil {
		return err
	}
	if n, err := res.RowsAffected(); err != nil {
		return err
	} else if n == 0 {
		return fmt.Errorf("%w: provider symbol belongs to another listing", market.ErrConflict)
	}
	return nil
}

func (s *Store) SaveFundamentalsSource(ctx context.Context, instrumentID int64, provider string, source market.SourceInput) (bool, error) {
	if !source.Valid(provider) || source.Interval != "" {
		return false, market.ErrInvalid
	}
	var created bool
	err := s.edit(ctx, func(tx *sql.Tx) error {
		var kind string
		if err := tx.QueryRowContext(ctx, `SELECT kind, NOT EXISTS (
            SELECT FROM fundamentals_source WHERE instrument_id=$1 AND provider=upper($2)
        ) FROM instrument WHERE id=$1`, instrumentID, provider).Scan(&kind, &created); err != nil {
			return err
		}
		if kind != "STOCK" {
			return fmt.Errorf("%w: fundamentals require a stock", market.ErrInvalid)
		}
		_, err := tx.ExecContext(ctx, `
            INSERT INTO fundamentals_source(instrument_id,provider,provider_symbol,enabled) VALUES($1,upper($2),$3,coalesce($4::boolean,true))
            ON CONFLICT(instrument_id,provider) DO UPDATE SET provider_symbol=excluded.provider_symbol, enabled=excluded.enabled`,
			instrumentID, provider, source.ProviderSymbol, source.Enabled)
		return err
	}, "eodhd")
	return created && err == nil, err
}

// Foreign keys protect observations and sync runs. Retire a used feed with DISABLED.
func (s *Store) DeletePriceSource(ctx context.Context, id int64, provider, symbol string) error {
	return s.edit(ctx, func(tx *sql.Tx) error {
		return tx.QueryRowContext(ctx, `DELETE FROM price_feed WHERE listing_id=$1 AND provider=upper($2)
            AND provider_symbol=$3 AND provider='EODHD' RETURNING id`, id, provider, symbol).Scan(&id)
	}, "prices", "sec", "eodhd")
}

func (s *Store) DeleteFundamentalsSource(ctx context.Context, id int64, provider string) error {
	return s.edit(ctx, func(tx *sql.Tx) error {
		return tx.QueryRowContext(ctx, `DELETE FROM fundamentals_source WHERE instrument_id=$1
            AND provider=upper($2) RETURNING instrument_id`, id, provider).Scan(&id)
	}, "eodhd")
}

func (s reader) Currencies(ctx context.Context, code string) ([]market.Currency, error) {
	rows, err := s.db.QueryContext(ctx, "SELECT code,name,fx_enabled FROM currency WHERE $1='' OR code=$1 ORDER BY code", code)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	items := []market.Currency{}
	for rows.Next() {
		var c market.Currency
		if err := rows.Scan(&c.Code, &c.Name, &c.FXEnabled); err != nil {
			return nil, err
		}
		items = append(items, c)
	}
	return items, rows.Err()
}

func (s *Store) SaveCurrency(ctx context.Context, create bool, c market.Currency) error {
	return s.edit(ctx, func(tx *sql.Tx) error {
		query := "UPDATE currency SET name=$2,fx_enabled=$3 WHERE code=$1 RETURNING code"
		if create {
			query = "INSERT INTO currency(code,name,fx_enabled) VALUES($1,$2,$3) RETURNING code"
		}
		if err := tx.QueryRowContext(ctx, query, c.Code, c.Name, c.FXEnabled).Scan(&c.Code); err != nil {
			return err
		}
		if c.FXEnabled {
			var count int
			if err := tx.QueryRowContext(ctx, "SELECT count(*) FROM currency WHERE fx_enabled").Scan(&count); err != nil {
				return err
			}
			if count > market.MaxFXCurrencies {
				return fmt.Errorf("%w: at most %d active currencies", market.ErrConflict, market.MaxFXCurrencies)
			}
		}
		return nil
	}, "fx")
}

func (s *Store) DeleteOrganization(ctx context.Context, id int64) error {
	return s.edit(ctx, func(tx *sql.Tx) error {
		return tx.QueryRowContext(ctx, "DELETE FROM organization WHERE id=$1 RETURNING id", id).Scan(&id)
	}, "sec", "eodhd")
}

func (s *Store) DeleteInstrument(ctx context.Context, id int64) error {
	return s.edit(ctx, func(tx *sql.Tx) error {
		return tx.QueryRowContext(ctx, "DELETE FROM instrument WHERE id=$1 RETURNING id", id).Scan(&id)
	}, "prices", "sec", "eodhd")
}

// Deleting the unused configuration is atomic. Existing history and job
// references still block the operation through their foreign keys.
func (s *Store) DeleteInstrumentWithFeeds(ctx context.Context, id int64) error {
	return s.edit(ctx, func(tx *sql.Tx) error {
		if _, err := tx.ExecContext(ctx, "DELETE FROM price_feed USING listing l WHERE listing_id=l.id AND l.instrument_id=$1", id); err != nil {
			return err
		}
		if _, err := tx.ExecContext(ctx, "DELETE FROM listing WHERE instrument_id=$1", id); err != nil {
			return err
		}
		return tx.QueryRowContext(ctx, "DELETE FROM instrument WHERE id=$1 RETURNING id", id).Scan(&id)
	}, "prices", "sec", "eodhd")
}

func (s *Store) DeleteListing(ctx context.Context, id int64) error {
	return s.edit(ctx, func(tx *sql.Tx) error {
		if _, err := tx.ExecContext(ctx, "DELETE FROM price_feed WHERE listing_id=$1", id); err != nil {
			return err
		}
		return tx.QueryRowContext(ctx, "DELETE FROM listing WHERE id=$1 RETURNING id", id).Scan(&id)
	}, "prices", "sec", "eodhd")
}

func (s *Store) DeleteCurrency(ctx context.Context, code string) error {
	if code == "EUR" {
		return fmt.Errorf("%w: EUR is the ECB base currency", market.ErrConflict)
	}
	return s.edit(ctx, func(tx *sql.Tx) error {
		return tx.QueryRowContext(ctx, "DELETE FROM currency WHERE code=$1 RETURNING code", code).Scan(&code)
	}, "fx")
}
