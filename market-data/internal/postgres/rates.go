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
 INSERT INTO exchange_rate AS e(base_currency,quote_currency,rate_date,source,rate)
 SELECT "baseCurrency","quoteCurrency",date,provider,rate
 FROM jsonb_to_recordset($1::jsonb) AS t("baseCurrency" text,"quoteCurrency" text,date date,provider text,rate numeric)
 ON CONFLICT(base_currency,quote_currency,source,rate_date)
 DO UPDATE SET rate=excluded.rate,updated_at=now()
 WHERE e.rate IS DISTINCT FROM excluded.rate`, string(data))
	if err != nil {
		return 0, err
	}
	n, err := res.RowsAffected()
	return int(n), err
}

func (s reader) Rates(ctx context.Context, f market.Filter, visit func(market.Rate) error) error {
	scope := f.Scope("FX")
	if scope == "" {
		return nil
	}
	rows, err := s.db.QueryContext(ctx, `
 SELECT base_currency,quote_currency,to_char(rate_date,'YYYY-MM-DD'),source,rate::text,updated_at
 FROM exchange_rate WHERE ($7='' OR base_currency=$7) AND ($1='' OR quote_currency=$1)
 AND ($12::text IS NULL OR (base_currency||'/'||quote_currency)=ANY(string_to_array($12,',')))
 AND rate_date>=coalesce(nullif($2,'')::date,'-infinity'::date)
 AND rate_date<=coalesce(nullif($3,'')::date,'infinity'::date)
 AND ($4::timestamptz IS NULL OR updated_at >= $4)
 AND ($6='' OR source=$6)
 AND ($8='' OR (base_currency,quote_currency,rate_date,source)>($8,$9,nullif($10,'')::date,$11))
 ORDER BY base_currency,quote_currency,rate_date,source LIMIT nullif($5::bigint,0)`,
		f.QuoteCurrency, f.From, f.To, f.UpdatedSince, f.Limit, f.Provider, f.BaseCurrency, f.After.Base, f.After.Quote, f.After.Date, f.After.Source, scope)
	if err != nil {
		return err
	}
	defer rows.Close()
	for rows.Next() {
		var rate market.Rate
		if err := rows.Scan(&rate.Base, &rate.Quote, &rate.Date, &rate.Source, &rate.Rate, &rate.Updated); err != nil {
			return err
		}
		if err := visit(rate); err != nil {
			return err
		}
	}
	return rows.Err()
}
