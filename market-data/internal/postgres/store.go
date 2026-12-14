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
	"stockify/market-data/internal/config"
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
func (s *Store) Configure(ctx context.Context, items []config.Instrument) error {
	tx, err := s.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if _, err = tx.ExecContext(ctx, "UPDATE price_feed SET enabled=false WHERE enabled"); err != nil {
		return err
	}
	for _, i := range items {
		var id int64
		err = tx.QueryRowContext(ctx, `
   WITH asset AS (
    INSERT INTO instrument(isin,name) VALUES($1,$2)
    ON CONFLICT(isin) DO UPDATE SET name=excluded.name RETURNING id
   ), venue AS (
    INSERT INTO listing(instrument_id,symbol,exchange_mic,currency) SELECT id,$3,$4,$5 FROM asset
    ON CONFLICT(instrument_id,exchange_mic,symbol,currency) DO UPDATE SET symbol=excluded.symbol RETURNING id
   )
   INSERT INTO price_feed(listing_id,provider,provider_symbol) SELECT id,'EODHD',$6 FROM venue
   ON CONFLICT(provider,provider_symbol) DO UPDATE SET enabled=true
   WHERE price_feed.listing_id=excluded.listing_id RETURNING id`,
			i.ISIN, i.Name, i.Symbol, i.Exchange, i.Currency, i.ProviderSymbol).Scan(&id)
		if errors.Is(err, sql.ErrNoRows) {
			return fmt.Errorf("provider symbol %s is already bound to another listing", i.ProviderSymbol)
		}
		if err != nil {
			return err
		}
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
