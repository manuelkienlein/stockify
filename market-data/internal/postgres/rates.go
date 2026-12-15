package postgres

import (
	"context"
	"encoding/json"
	"time"

	"stockify/market-data/internal/market"
)

// An added currency must receive its own initial history even if other
// currencies have already caught up.
func (s *Store) LastRates(ctx context.Context) (map[string]time.Time, error) {
	rows, err := s.QueryContext(ctx, `
 SELECT quote_currency,max(rate_date) FROM exchange_rate
 WHERE base_currency='EUR' AND source='ECB' GROUP BY quote_currency`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	result := make(map[string]time.Time)
	for rows.Next() {
		var code string
		var last time.Time
		if err := rows.Scan(&code, &last); err != nil {
			return nil, err
		}
		result[code] = last
	}
	return result, rows.Err()
}

func (s *Store) SaveRates(ctx context.Context, rates []market.Rate) (int, error) {
	return saveRates(ctx, s.DB, rates)
}

func saveRates(ctx context.Context, s executor, rates []market.Rate) (int, error) {
	if len(rates) == 0 {
		return 0, nil
	}
	data, err := json.Marshal(rates)
	if err != nil {
		return 0, err
	}
	res, err := s.ExecContext(ctx, `
 INSERT INTO exchange_rate AS e(base_currency,quote_currency,rate_date,source,rate,manual_eur_per_unit)
 SELECT base,quote,date,source,rate,"eurPerUnit"
 FROM jsonb_to_recordset($1::jsonb) AS t(base text,quote text,date date,source text,rate numeric,"eurPerUnit" numeric)
 ON CONFLICT(base_currency,quote_currency,source,rate_date)
 DO UPDATE SET rate=excluded.rate,manual_eur_per_unit=excluded.manual_eur_per_unit,updated_at=now()
 WHERE (e.rate,e.manual_eur_per_unit) IS DISTINCT FROM (excluded.rate,excluded.manual_eur_per_unit)`, string(data))
	if err != nil {
		return 0, err
	}
	n, err := res.RowsAffected()
	return int(n), err
}

func (s reader) Rates(ctx context.Context, f market.Filter, visit func(market.Rate) error) error {
	rows, err := s.db.QueryContext(ctx, `
 SELECT base_currency,quote_currency,to_char(rate_date,'YYYY-MM-DD'),source,rate::text,updated_at,coalesce(trim_scale(manual_eur_per_unit)::text,'')
 FROM exchange_rate WHERE ($8='' OR base_currency=$8) AND ($1='' OR quote_currency=$1)
 AND rate_date>=coalesce(nullif($2,'')::date,'-infinity'::date)
 AND rate_date<=coalesce(nullif($3,'')::date,'infinity'::date)
 AND ($4::timestamptz IS NULL OR updated_at >= $4)
 AND ($7='' OR source=$7) ORDER BY base_currency,quote_currency,rate_date,source LIMIT nullif($5::bigint,0) OFFSET $6`,
		f.Currency, f.From, f.To, f.UpdatedSince, f.Limit, f.Offset, f.Source, f.BaseCurrency)
	if err != nil {
		return err
	}
	defer rows.Close()
	for rows.Next() {
		var rate market.Rate
		if err := rows.Scan(&rate.Base, &rate.Quote, &rate.Date, &rate.Source, &rate.Rate, &rate.Updated, &rate.EURPerUnit); err != nil {
			return err
		}
		if err := visit(rate); err != nil {
			return err
		}
	}
	return rows.Err()
}

func (s *Store) RateYears(ctx context.Context, since *time.Time, source string) ([]int, error) {
	rows, err := s.QueryContext(ctx, `SELECT DISTINCT extract(year FROM rate_date)::int FROM exchange_rate
 WHERE ($1::timestamptz IS NULL OR updated_at >= $1) AND source=$2 ORDER BY 1`, since, source)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var years []int
	for rows.Next() {
		var year int
		if err := rows.Scan(&year); err != nil {
			return nil, err
		}
		years = append(years, year)
	}
	return years, rows.Err()
}
