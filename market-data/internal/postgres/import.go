package postgres

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"

	"stockify/market-data/internal/market"
)

// Preview executes the same constraints and joins and rolls back the file.
func (s *Store) Import(ctx context.Context, b market.Import, preview bool) (market.ImportResult, error) {
	out := market.ImportResult{Dataset: b.Dataset, Preview: preview}
	var scopes []string
	switch b.Dataset {
	case "instruments":
		scopes = []string{"prices", "sec", "eodhd"}
	case "organizations":
		scopes = []string{"sec", "eodhd"}
	case "currencies", "fx_rates":
		scopes = []string{"fx"}
	case "prices":
		scopes = []string{"prices"}
	case "reports":
		scopes = []string{"sec", "eodhd"}
	default:
		return out, market.ErrInvalid
	}
	rollback := errors.New("preview")
	err := s.edit(ctx, func(tx *sql.Tx) error {
		var err error
		switch b.Dataset {
		case "instruments":
			out.Rows = len(b.Instruments)
			out.Changes, err = s.mergeInstruments(ctx, tx, b.Instruments)
		case "organizations":
			out.Rows = len(b.Organizations)
			for i, o := range b.Organizations {
				var conflict bool
				if err = tx.QueryRowContext(ctx, `SELECT EXISTS (SELECT FROM organization
                    WHERE name=$1 AND sec_cik<>nullif($2,''))`, o.Name, o.SECCIK).Scan(&conflict); err != nil {
					return err
				}
				if conflict {
					return fmt.Errorf("%w: conflicting CIK at record %d", market.ErrConflict, i+2)
				}
				res, err := tx.ExecContext(ctx, `INSERT INTO organization AS o(name,sec_cik,country_code,industry_name,description,website)
                    VALUES ($1,nullif($2,''),nullif($3,''),nullif($4,''),nullif($5,''),nullif($6,'')) `+fillIssuer,
					o.Name, o.SECCIK, o.CountryCode, o.IndustryName, o.Description, o.Website)
				if err != nil {
					return err
				}
				n, err := res.RowsAffected()
				if err != nil {
					return err
				}
				out.Changes += int(n)
			}
		case "currencies":
			out.Rows = len(b.Currencies)
			for _, c := range b.Currencies {
				res, err := tx.ExecContext(ctx, `INSERT INTO currency(code,name,fx_enabled) VALUES ($1,$2,$3)
                    ON CONFLICT(code) DO UPDATE SET name=excluded.name WHERE currency.name='' AND excluded.name<>''`, c.Code, c.Name, c.FXEnabled)
				if err != nil {
					return err
				}
				n, err := res.RowsAffected()
				if err != nil {
					return err
				}
				out.Changes += int(n)
			}
			var count int
			if err = tx.QueryRowContext(ctx, "SELECT count(*) FROM currency WHERE fx_enabled").Scan(&count); err != nil {
				return err
			}
			if count > market.MaxFXCurrencies {
				return fmt.Errorf("%w: too many active currencies", market.ErrConflict)
			}
		case "prices":
			out.Rows = len(b.Prices)
			out.Changes, err = importPrices(ctx, tx, b.Prices)
		case "fx_rates":
			out.Rows = len(b.Rates)
			codes := map[string]bool{}
			for _, r := range b.Rates {
				if r.Source != "MANUAL" {
					return market.ErrInvalid
				}
				for _, code := range []string{r.Base, r.Quote} {
					if !codes[code] {
						if _, err := tx.ExecContext(ctx, "INSERT INTO currency(code) VALUES($1) ON CONFLICT DO NOTHING", code); err != nil {
							return err
						}
						codes[code] = true
					}
				}
			}
			// A legacy EUR-per-unit observation and an explicit pair must not
			// overwrite each other in storage or collapse onto the same ZIP key.
			data, e := json.Marshal(b.Rates)
			if e != nil {
				return e
			}
			if len(b.Rates) > 0 {
				var conflict bool
				e = tx.QueryRowContext(ctx, `SELECT EXISTS (
                  SELECT FROM jsonb_to_recordset($1::jsonb) r(base text,quote text,date date,"eurPerUnit" numeric)
                  JOIN exchange_rate e ON e.source='MANUAL' AND e.rate_date=r.date
                   AND ((e.base_currency=r.base AND e.quote_currency=r.quote
                         AND (e.manual_eur_per_unit IS NULL)<>(r."eurPerUnit" IS NULL))
                      OR (e.base_currency=r.quote AND e.quote_currency=r.base
                         AND (e.manual_eur_per_unit IS NOT NULL OR r."eurPerUnit" IS NOT NULL))))`, string(data)).Scan(&conflict)
				if e != nil {
					return e
				}
				if conflict {
					return fmt.Errorf("%w: conflicting EUR rate formats for the same date, use the original format", market.ErrConflict)
				}
			}
			out.Changes, err = saveRates(ctx, tx, b.Rates)
		case "reports":
			out.Rows = len(b.Reports)
			groups := map[string][]market.Report{}
			for _, r := range b.Reports {
				if r.Source != "MANUAL" {
					return market.ErrInvalid
				}
				groups[r.ISIN] = append(groups[r.ISIN], r)
			}
			for isin, reports := range groups {
				var id int64
				err := tx.QueryRowContext(ctx, "SELECT id FROM instrument WHERE isin=$1 AND kind='STOCK'", isin).Scan(&id)
				if errors.Is(err, sql.ErrNoRows) {
					return fmt.Errorf("%w: unknown stock %s", market.ErrConflict, isin)
				}
				if err != nil {
					return err
				}
				n, err := saveReports(ctx, tx, id, reports)
				if err != nil {
					return err
				}
				out.Changes += n
			}
		}
		if err != nil {
			return err
		}
		if preview {
			return rollback
		}
		return nil
	}, scopes...)
	if err == rollback {
		err = nil
	}
	return out, err
}

func importPrices(ctx context.Context, tx *sql.Tx, quotes []market.Quote) (int, error) {
	type key struct{ instrument, code, symbol, mic string }
	ids := map[key]int64{}
	groups := map[int64][]market.Price{}
	seen := map[int64]map[string]bool{}
	for n, q := range quotes {
		k := key{market.InstrumentKey(q.ISIN, q.AssetCode), q.Currency, q.Symbol, q.Exchange}
		id, ok := ids[k]
		if !ok {
			var count int
			if err := tx.QueryRowContext(ctx, `SELECT count(*),coalesce(min(l.id),0) FROM listing l JOIN instrument i ON i.id=l.instrument_id
                WHERE instrument_key(i.isin,i.asset_code)=$1 AND l.currency=$2 AND ($3='' OR l.symbol=$3) AND ($4='' OR l.exchange_mic=$4)`,
				k.instrument, k.code, k.symbol, k.mic).Scan(&count, &id); err != nil {
				return 0, err
			}
			if count != 1 {
				return 0, fmt.Errorf("%w: record %d requires exactly one existing listing for %s, check venue and listing_symbol", market.ErrConflict, n+2, k.instrument)
			}
			ids[k] = id
		}
		if seen[id] == nil {
			seen[id] = map[string]bool{}
		}
		if seen[id][q.Date] {
			return 0, fmt.Errorf("%w: duplicate listing and date at record %d", market.ErrConflict, n+2)
		}
		seen[id][q.Date] = true
		groups[id] = append(groups[id], q.Price)
	}
	total := 0
	for listing, prices := range groups {
		var feed int64
		// The local key is only used internally for archive partitioning.
		err := tx.QueryRowContext(ctx, `INSERT INTO price_feed(listing_id,provider,provider_symbol)
            VALUES($1,'MANUAL',$1::bigint::text)
            ON CONFLICT(provider,provider_symbol) DO UPDATE SET enabled=true
            WHERE price_feed.listing_id=excluded.listing_id RETURNING id`, listing).Scan(&feed)
		if err != nil {
			return 0, err
		}
		n, err := savePrices(ctx, tx, feed, prices)
		if err != nil {
			return 0, err
		}
		total += n
	}
	return total, nil
}
