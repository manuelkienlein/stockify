package postgres

import (
	"context"
	"database/sql"
	"database/sql/driver"
	"embed"
	"encoding/json"
	"errors"
	"fmt"
	"io/fs"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/stdlib"
	"github.com/pressly/goose/v3"

	"stockify/market-data/internal/market"
)

//go:embed migrations/*.sql
var migrations embed.FS

type Store struct{ *sql.DB }

func Open(ctx context.Context, dsn string) (*Store, error) {
	if dsn == "" {
		return nil, errors.New("DATABASE_URL is required")
	}
	cfg, err := pgx.ParseConfig(dsn)
	if err != nil {
		return nil, errors.New("invalid DATABASE_URL")
	}
	cfg.RuntimeParams["timezone"] = "UTC"
	db := stdlib.OpenDB(*cfg)
	db.SetMaxOpenConns(32)
	db.SetMaxIdleConns(4)
	if err := db.PingContext(ctx); err != nil {
		db.Close()
		return nil, errors.New("cannot connect to market data database")
	}
	return &Store{db}, nil
}

func (s *Store) Migrate(ctx context.Context) error {
	files, err := fs.Sub(migrations, "migrations")
	if err != nil {
		return err
	}
	provider, err := goose.NewProvider(goose.DialectPostgres, s.DB, files, goose.WithTableName("market_data_migrations"))
	if err != nil {
		return err
	}
	_, err = provider.Up(ctx)
	return err
}

// Hold one session lock across a whole operation, including command-line runs.
// Never return a session with a live advisory lock to the pool.
func (s *Store) Exclusive(ctx context.Context, fn func() error) error {
	conn, err := s.Conn(ctx)
	if err != nil {
		return err
	}
	defer conn.Close()
	var acquired bool
	if err := conn.QueryRowContext(ctx, "SELECT pg_try_advisory_lock(7462291601)").Scan(&acquired); err != nil {
		return err
	}
	if !acquired {
		return errors.New("another market data operation is running")
	}
	defer func() {
		release, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		if _, err := conn.ExecContext(release, "SELECT pg_advisory_unlock(7462291601)"); err != nil {
			conn.Raw(func(any) error { return driver.ErrBadConn })
		}
	}()
	return fn()
}

// Reconcile the entire configured set atomically. A provider ticker must never
// silently move to a new listing and take its historical prices along.
func (s *Store) Configure(ctx context.Context, items []market.Subscription) error {
	tx, err := s.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	// Stage once per configuration so the number of round trips stays constant
	// for large lists. Avoid rewriting unchanged listings or toggling every feed.
	if items == nil {
		items = []market.Subscription{}
	}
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
	var conflict string
	err = tx.QueryRowContext(ctx, `
 SELECT r.provider_symbol FROM requested_feeds r JOIN price_feed f USING(provider,provider_symbol)
 JOIN listing l ON l.id=f.listing_id JOIN instrument i ON i.id=l.instrument_id
 WHERE (i.isin,l.symbol,l.exchange_mic,l.currency)<>(r.isin,r.symbol,r.mic,r.currency) LIMIT 1`).Scan(&conflict)
	if err == nil {
		return fmt.Errorf("provider symbol %s is already bound to another listing", conflict)
	}
	if !errors.Is(err, sql.ErrNoRows) {
		return err
	}
	// A name and a CIK must not resolve to two different existing issuers.
	err = tx.QueryRowContext(ctx, `
 SELECT r.issuer FROM requested_feeds r JOIN organization o ON o.name=r.issuer OR o.sec_cik=r.cik
 WHERE r.cik IS NOT NULL AND (o.name<>r.issuer OR o.sec_cik<>r.cik) LIMIT 1`).Scan(&conflict)
	if err == nil {
		return fmt.Errorf("conflicting SEC CIK or organization name for %s", conflict)
	}
	if !errors.Is(err, sql.ErrNoRows) {
		return err
	}
	_, err = tx.ExecContext(ctx, `
 INSERT INTO organization AS o(name,sec_cik,country_code,industry_name,description,website)
 SELECT DISTINCT issuer,cik,issuer_country,industry,issuer_description,website
 FROM requested_feeds WHERE issuer IS NOT NULL
 ON CONFLICT(name) DO UPDATE SET
   sec_cik=coalesce(excluded.sec_cik,o.sec_cik),country_code=excluded.country_code,
   industry_name=excluded.industry_name,description=excluded.description,website=excluded.website
 WHERE (o.sec_cik,o.country_code,o.industry_name,o.description,o.website) IS DISTINCT FROM
   (coalesce(excluded.sec_cik,o.sec_cik),excluded.country_code,excluded.industry_name,excluded.description,excluded.website);

 INSERT INTO instrument(isin,name,kind,organization_id,country_code,sector_code,description,
                        benchmark,expense_ratio_pct,distribution,replication)
 SELECT DISTINCT r.isin,r.name,r.kind,o.id,r.country_code,r.sector_code,r.description,
                 r.benchmark,r.expense_ratio_pct,r.distribution,r.replication
 FROM requested_feeds r LEFT JOIN organization o ON o.name=r.issuer LEFT JOIN instrument i ON i.isin=r.isin
 WHERE (i.name,i.kind,i.organization_id,i.country_code,i.sector_code,i.description,
        i.benchmark,i.expense_ratio_pct,i.distribution,i.replication) IS DISTINCT FROM
       (r.name,r.kind,o.id,r.country_code,r.sector_code,r.description,
        r.benchmark,r.expense_ratio_pct,r.distribution,r.replication)
 ON CONFLICT(isin) DO UPDATE SET name=excluded.name,kind=excluded.kind,organization_id=excluded.organization_id,
   country_code=excluded.country_code,sector_code=excluded.sector_code,description=excluded.description,
   benchmark=excluded.benchmark,expense_ratio_pct=excluded.expense_ratio_pct,
   distribution=excluded.distribution,replication=excluded.replication;

 INSERT INTO listing(instrument_id,symbol,exchange_mic,currency)
 SELECT i.id,r.symbol,r.mic,r.currency FROM requested_feeds r JOIN instrument i USING(isin)
 LEFT JOIN listing l ON (l.instrument_id,l.symbol,l.exchange_mic,l.currency)=(i.id,r.symbol,r.mic,r.currency)
 WHERE l.id IS NULL;

 INSERT INTO price_feed(listing_id,provider,provider_symbol)
 SELECT l.id,r.provider,r.provider_symbol FROM requested_feeds r JOIN instrument i USING(isin)
 JOIN listing l ON (l.instrument_id,l.symbol,l.exchange_mic,l.currency)=(i.id,r.symbol,r.mic,r.currency)
 LEFT JOIN price_feed f ON (f.provider,f.provider_symbol)=(r.provider,r.provider_symbol)
 WHERE f.id IS NULL;

 UPDATE price_feed f SET enabled=NOT f.enabled
 WHERE f.enabled IS DISTINCT FROM EXISTS (
   SELECT 1 FROM requested_feeds r WHERE (r.provider,r.provider_symbol)=(f.provider,f.provider_symbol)
 );`)
	if err != nil {
		return err
	}
	return tx.Commit()
}

func (s *Store) Feeds(ctx context.Context, symbol string) ([]market.Feed, error) {
	rows, err := s.QueryContext(ctx, `
 SELECT f.id,f.provider_symbol,
   (SELECT max(p.trading_date) FROM daily_price p WHERE p.feed_id=f.id)
 FROM price_feed f WHERE f.enabled AND ($1='' OR provider_symbol=$1)
 ORDER BY (SELECT max(started_at) FROM sync_run r WHERE r.feed_id=f.id AND r.status<>'deferred') NULLS FIRST, f.id`, symbol)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var feeds []market.Feed
	for rows.Next() {
		var f market.Feed
		if err := rows.Scan(&f.ID, &f.Symbol, &f.Last); err != nil {
			return nil, err
		}
		feeds = append(feeds, f)
	}
	return feeds, rows.Err()
}

func (s *Store) Start(ctx context.Context, id int64) (int64, error) {
	var run int64
	err := s.QueryRowContext(ctx, "INSERT INTO sync_run(feed_id,status) VALUES($1,'running') RETURNING id", id).Scan(&run)
	return run, err
}

func (s *Store) Finish(ctx context.Context, run int64, count int, cause error) error {
	status := "ok"
	var msg *string
	if cause != nil {
		status = "failed"
		if errors.Is(cause, market.ErrDailyLimit) || errors.Is(cause, market.ErrBlocked) {
			status = "deferred"
		}
		desc := cause.Error()
		msg = &desc
	}
	_, err := s.ExecContext(ctx, "UPDATE sync_run SET finished_at=now(),status=$2,rows_written=$3,error_message=$4 WHERE id=$1", run, status, count, msg)
	return err
}

func (s *Store) Save(ctx context.Context, feedID int64, prices []market.Price) (int, error) {
	if len(prices) == 0 {
		return 0, nil
	}
	// jsonb_to_recordset performs one atomic bulk upsert, including corrections.
	data, err := json.Marshal(prices)
	if err != nil {
		return 0, err
	}
	res, err := s.ExecContext(ctx, `
 INSERT INTO daily_price AS p(feed_id,trading_date,open,high,low,close,adjusted_close,volume)
 SELECT $1,date,open,high,low,close,"adjustedClose",volume
 FROM jsonb_to_recordset($2::jsonb) AS q(date date,open numeric,high numeric,low numeric,close numeric,"adjustedClose" numeric,volume numeric)
 ON CONFLICT(feed_id,trading_date) DO UPDATE SET
 open=excluded.open,high=excluded.high,low=excluded.low,close=excluded.close,
 adjusted_close=excluded.adjusted_close,volume=excluded.volume,updated_at=now()
 WHERE (p.open,p.high,p.low,p.close,p.adjusted_close,p.volume) IS DISTINCT FROM
 (excluded.open,excluded.high,excluded.low,excluded.close,excluded.adjusted_close,excluded.volume)`, feedID, string(data))
	if err != nil {
		return 0, err
	}
	n, err := res.RowsAffected()
	return int(n), err
}

func (s *Store) StartFX(ctx context.Context) (int64, error) {
	var run int64
	err := s.QueryRowContext(ctx, "INSERT INTO sync_run(dataset,status) VALUES('fx','running') RETURNING id").Scan(&run)
	return run, err
}

// Called with the writer lock held. All remaining running jobs belong to a
// previous process that exited before recording the result.
func (s *Store) Recover(ctx context.Context) error {
	_, err := s.ExecContext(ctx, "UPDATE sync_run SET status='failed',finished_at=now(),error_message='interrupted' WHERE status='running'")
	return err
}
