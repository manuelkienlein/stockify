package postgres

import (
	"context"
	"database/sql"
	"encoding/json"
	"fmt"
	"time"

	"stockify/market-data/internal/market"
)

func (s *Store) InvalidateSplitCheck(ctx context.Context, isin string) error {
	_, err := s.ExecContext(ctx, "DELETE FROM split_check WHERE instrument_id=(SELECT id FROM instrument WHERE isin=$1)", isin)
	return err
}

// A failed check must leave the previous checkpoint due for retry.
func (s *Store) SaveSplitCheck(ctx context.Context, isin string, day time.Time, rows []market.Split) (int, error) {
	tx, err := s.BeginTx(ctx, nil)
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()
	for _, row := range rows {
		if row.ISIN != isin {
			return 0, market.ErrInvalid
		}
	}
	n, err := saveSplits(ctx, tx, rows, "EODHD")
	if err != nil {
		return 0, err
	}
	res, err := tx.ExecContext(ctx, `INSERT INTO split_check(instrument_id,checked_on)
        SELECT id,$2 FROM instrument WHERE isin=$1 AND kind<>'CRYPTO'
        ON CONFLICT(instrument_id) DO UPDATE SET checked_on=excluded.checked_on`, isin, day)
	if err != nil {
		return 0, err
	}
	if affected, err := res.RowsAffected(); err != nil || affected != 1 {
		return 0, market.ErrInvalid
	}
	return n, tx.Commit()
}

// Both imports and provider runs share the prices lock. Never overwrite another
// ratio: a consumer may already have confirmed the action in a portfolio.
func saveSplits(ctx context.Context, tx *sql.Tx, rows []market.Split, source string) (int, error) {
	if len(rows) == 0 {
		return 0, nil
	}
	for _, r := range rows {
		if r.Source != source {
			return 0, market.ErrInvalid
		}
	}
	data, err := json.Marshal(rows)
	if err != nil {
		return 0, err
	}
	const input = `jsonb_to_recordset($1::jsonb) AS x(isin text,"exDate" date,"newUnits" integer,"oldUnits" integer)`
	var n int
	err = tx.QueryRowContext(ctx, `
 WITH added AS (
   INSERT INTO corporate_action(instrument_id,ex_date,new_units,old_units,source)
   SELECT i.id,x."exDate",x."newUnits",x."oldUnits",$2 FROM `+input+`
   JOIN instrument i ON i.isin=x.isin AND i.kind<>'CRYPTO'
   ON CONFLICT DO NOTHING RETURNING instrument_id,ex_date
 ), pending AS (
   INSERT INTO price_refresh(feed_id,effective_date,through_date)
   SELECT f.id,a.ex_date,a.ex_date-1 FROM added a
   JOIN listing l ON l.instrument_id=a.instrument_id JOIN price_feed f ON f.listing_id=l.id
   WHERE f.provider='EODHD'
   ON CONFLICT(feed_id,effective_date) DO UPDATE SET through_date=greatest(price_refresh.through_date,excluded.through_date)
 )
 SELECT count(*) FROM added`, string(data), source).Scan(&n)
	if err != nil {
		return 0, err
	}
	if n != len(rows) {
		var isin, date string
		err = tx.QueryRowContext(ctx, `
   SELECT x.isin,x."exDate"::text FROM `+input+`
   LEFT JOIN instrument i ON i.isin=x.isin
   LEFT JOIN corporate_action a ON a.instrument_id=i.id AND a.ex_date=x."exDate"
   WHERE a.instrument_id IS NULL OR a.new_units::bigint*x."oldUnits"<>a.old_units::bigint*x."newUnits"
   LIMIT 1`, string(data)).Scan(&isin, &date)
		if err == nil {
			return 0, fmt.Errorf("%w: unknown security or conflicting split for %s on %s", market.ErrConflict, isin, date)
		}
		if err != sql.ErrNoRows {
			return 0, err
		}
	}
	return n, nil
}

const splitWindow = `
 a.ex_date>=coalesce(nullif($2,'')::date,'-infinity'::date)
 AND a.ex_date<=coalesce(nullif($3,'')::date,'infinity'::date)
 AND ($4::timestamptz IS NULL OR a.updated_at>=$4)`

func (s reader) Splits(ctx context.Context, f market.Filter, visit func(market.Split) error) error {
	scope := f.Scope("SPLITS")
	if scope == "" {
		return nil
	}
	if f.AssetCode != "" {
		return nil
	}
	rows, err := s.db.QueryContext(ctx, `
 SELECT i.isin,to_char(a.ex_date,'YYYY-MM-DD'),a.new_units,a.old_units,a.source,a.updated_at
 FROM corporate_action a JOIN instrument i ON i.id=a.instrument_id
 WHERE ($1='' OR i.isin=$1) AND `+splitWindow+`
 AND ($11::text IS NULL OR (i.isin)=ANY(string_to_array($11,',')))
 AND (NOT $7::boolean OR EXISTS (SELECT FROM listing l WHERE l.instrument_id=i.id)
      OR EXISTS (SELECT FROM financial_report r WHERE r.instrument_id=i.id))
 AND ($6::bigint=0 OR i.id=$6) AND ($8='' OR a.source=$8)
 AND ($9='' OR (i.isin,a.ex_date)>($9,nullif($10,'')::date))
 ORDER BY i.isin,a.ex_date LIMIT nullif($5::bigint,0)`, f.ISIN, f.From, f.To, f.UpdatedSince,
		f.Limit, f.InstrumentID, f.CatalogOnly, f.Provider, f.After.ISIN, f.After.Date, scope)
	if err != nil {
		return err
	}
	defer rows.Close()
	for rows.Next() {
		var r market.Split
		if err := rows.Scan(&r.ISIN, &r.ExDate, &r.NewUnits, &r.OldUnits, &r.Source, &r.Updated); err != nil {
			return err
		}
		if err := visit(r); err != nil {
			return err
		}
	}
	return rows.Err()
}

// Read at most one 730-day provider window plus one extra observation
// to detect earlier history. Never assume that the series has no gaps.
func (s *Store) RefreshWindow(ctx context.Context, id int64, before time.Time) ([]time.Time, error) {
	rows, err := s.QueryContext(ctx, `
 SELECT p.trading_date FROM daily_price p WHERE p.feed_id=$1
 AND p.trading_date < $2 AND p.trading_date <= (
    SELECT max(through_date) FROM price_refresh WHERE feed_id=$1 AND effective_date<=current_date
 ) ORDER BY p.trading_date DESC LIMIT 731`, id, before)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var days []time.Time
	for rows.Next() {
		var day time.Time
		if err := rows.Scan(&day); err != nil {
			return nil, err
		}
		days = append(days, day)
	}
	return days, rows.Err()
}

func (s *Store) AdvanceRefresh(ctx context.Context, id int64, from time.Time, done bool) error {
	if done {
		_, err := s.ExecContext(ctx, "DELETE FROM price_refresh WHERE feed_id=$1 AND effective_date<=current_date", id)
		return err
	}
	_, err := s.ExecContext(ctx, `UPDATE price_refresh SET through_date=$2::date-1
   WHERE feed_id=$1 AND effective_date<=current_date AND through_date>=$2::date`, id, from)
	return err
}
