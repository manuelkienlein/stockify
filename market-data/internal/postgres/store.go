package postgres

import (
	"cmp"
	"context"
	"database/sql"
	"database/sql/driver"
	"embed"
	"encoding/json"
	"errors"
	"fmt"
	"io/fs"
	"slices"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/stdlib"
	"github.com/pressly/goose/v3"

	"stockify/market-data/internal/export"
	"stockify/market-data/internal/market"
)

//go:embed migrations/*.sql
var migrations embed.FS

type Store struct {
	*sql.DB
	reader
	jobID             int64
	ReserveUnits      int
	DefaultInterval   string
	SplitIntervalDays int
	scheduled         bool
	historical        bool
}

type reader struct {
	db interface {
		QueryContext(context.Context, string, ...any) (*sql.Rows, error)
	}
}

func NewStore(db *sql.DB) *Store {
	return &Store{DB: db, reader: reader{db}, DefaultInterval: "DAILY"}
}

// Keep every file in a ZIP on the same snapshot during concurrent syncs.
func (s *Store) Snapshot(ctx context.Context, visit func(export.Source) error) error {
	tx, err := s.BeginTx(ctx, &sql.TxOptions{Isolation: sql.LevelRepeatableRead, ReadOnly: true})
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if err := visit(reader{tx}); err != nil {
		return err
	}
	return tx.Commit()
}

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
	return NewStore(db), nil
}

func (s *Store) migrationProvider(ctx context.Context) (*goose.Provider, error) {
	files, err := fs.Sub(migrations, "migrations")
	if err != nil {
		return nil, err
	}
	provider, err := goose.NewProvider(goose.DialectPostgres, s.DB, files, goose.WithTableName("market_data_migrations"))
	if err != nil {
		return nil, err
	}
	current, target, err := provider.GetVersions(ctx)
	if err != nil {
		return nil, err
	}
	if current > target {
		return nil, fmt.Errorf("market data schema %d is newer than supported version %d", current, target)
	}
	return provider, nil
}

// Import and export must never initialize or upgrade an unrelated database.
func (s *Store) CheckSchema(ctx context.Context) error {
	var initialized bool
	if err := s.QueryRowContext(ctx, "SELECT to_regclass('market_data_migrations') IS NOT NULL").Scan(&initialized); err != nil {
		return err
	}
	if !initialized {
		return errors.New("market data schema is missing, run sync --only catalog first")
	}
	provider, err := s.migrationProvider(ctx)
	if err != nil {
		return err
	}
	pending, err := provider.HasPending(ctx)
	if err != nil {
		return err
	}
	if pending {
		return errors.New("market data schema needs an upgrade, run sync --only catalog first")
	}
	return nil
}

func (s *Store) Migrate(ctx context.Context) error {
	provider, err := s.migrationProvider(ctx)
	if err != nil {
		return err
	}
	_, err = provider.Up(ctx)
	return err
}

const writerLock int64 = 7462291601

// Exclusive protects schema changes and the one-time seed only.
func (s *Store) Exclusive(ctx context.Context, fn func() error) error {
	return s.lock(ctx, writerLock, fn)
}

// Use a dedicated session per dataset across CLI, API and scheduled runs.
// Never return a session with a live advisory lock to the pool.
func (s *Store) lock(ctx context.Context, key int64, fn func() error) error {
	conn, err := s.Conn(ctx)
	if err != nil {
		return err
	}
	defer conn.Close()
	var acquired bool
	if err := conn.QueryRowContext(ctx, "SELECT pg_try_advisory_lock($1)", key).Scan(&acquired); err != nil {
		return err
	}
	if !acquired {
		return market.ErrBusy
	}
	defer func() {
		release, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		if _, err := conn.ExecContext(release, "SELECT pg_advisory_unlock($1)", key); err != nil {
			conn.Raw(func(any) error { return driver.ErrBadConn })
		}
	}()
	return fn()
}

func (s *Store) Feeds(ctx context.Context, symbol string) ([]market.Feed, error) {
	rows, err := s.QueryContext(ctx, `
 SELECT f.id,f.provider_symbol,CASE WHEN i.kind<>'CRYPTO' THEN coalesce(i.isin,'') ELSE '' END,
        p.trading_date,coalesce(p.close::text,''),sc.checked_on,
        $2::boolean AND coalesce(f.next_sync_at>now(),false) AS split_only,
        CASE WHEN $2::boolean AND f.next_sync_at>now() THEN
            (SELECT max(started_at) FROM sync_run WHERE feed_id=f.id AND dataset='splits' AND status='failed')
        ELSE f.last_attempt_at END,
        -- A deferred run that advanced last_attempt_at already received prices.
        -- Give a pending correction one turn. After a history-only attempt the
        -- timestamps no longer match, even if the quota was exhausted again.
        CASE WHEN f.last_attempt_at IS NOT NULL AND EXISTS (
            SELECT FROM price_refresh WHERE feed_id=f.id AND effective_date<=current_date
        ) THEN coalesce((
            SELECT r.status='deferred' AND r.started_at=f.last_attempt_at FROM sync_run r
            WHERE r.feed_id=f.id AND r.dataset='prices' ORDER BY r.id DESC LIMIT 1
        ),false) ELSE false END
 FROM price_feed f JOIN listing l ON l.id=f.listing_id JOIN instrument i ON i.id=l.instrument_id
 LEFT JOIN split_check sc ON sc.instrument_id=i.id
 LEFT JOIN LATERAL (
     SELECT trading_date,close FROM daily_price WHERE feed_id=f.id ORDER BY trading_date DESC LIMIT 1
 ) p ON true
 WHERE f.provider='EODHD' AND f.enabled AND
 (($1<>'' AND provider_symbol=$1) OR ($1='' AND f.sync_interval<>'MANUAL'
    AND (NOT $2::boolean OR f.next_sync_at IS NULL OR f.next_sync_at<=now()
         OR ($3::int>0 AND i.kind<>'CRYPTO' AND (sc.checked_on IS NULL OR sc.checked_on<=current_date-$3::int)))))`, symbol, s.scheduled, s.SplitIntervalDays)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var feeds []market.Feed
	for rows.Next() {
		var f market.Feed
		if err := rows.Scan(&f.ID, &f.Symbol, &f.ISIN, &f.Last, &f.LastClose, &f.SplitChecked, &f.SplitOnly, &f.LastAttempt, &f.RefreshFirst); err != nil {
			return nil, err
		}
		feeds = append(feeds, f)
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	orderFeeds(feeds)
	return feeds, nil
}

// A real attempt counts for rotation even on a holiday or a broken symbol.
// A refusal before spending quota leaves the feed in place. Split-only work
// rotates by its own check date without changing the price schedule.
func orderFeeds(feeds []market.Feed) {
	value := func(t *time.Time) time.Time {
		if t == nil {
			return time.Time{}
		}
		return t.UTC()
	}
	priority := func(f market.Feed) (time.Time, time.Time, time.Time) {
		latest := value(f.Last)
		if f.SplitOnly {
			latest = value(f.SplitChecked)
		}
		attempt := value(f.LastAttempt)
		day := attempt.Truncate(24 * time.Hour)
		if latest.After(day) {
			day = latest
		}
		return day, latest, attempt
	}
	slices.SortFunc(feeds, func(a, b market.Feed) int {
		ad, al, aa := priority(a)
		bd, bl, ba := priority(b)
		return cmp.Or(ad.Compare(bd), al.Compare(bl), aa.Compare(ba), cmp.Compare(a.ID, b.ID))
	})
}

func (s *Store) StartSplit(ctx context.Context, id int64) (int64, error) {
	var run int64
	err := s.QueryRowContext(ctx, "INSERT INTO sync_run(feed_id,dataset,status,job_id) VALUES($1,'splits','running',nullif($2::bigint,0)) RETURNING id", id, s.jobID).Scan(&run)
	return run, err
}

func (s *Store) Start(ctx context.Context, id int64) (int64, error) {
	var run int64
	err := s.QueryRowContext(ctx, "INSERT INTO sync_run(feed_id,status,job_id) VALUES($1,'running',nullif($2::bigint,0)) RETURNING id", id, s.jobID).Scan(&run)
	return run, err
}

func (s *Store) Finish(ctx context.Context, run int64, count int, cause error) error {
	return s.finish(ctx, run, count, cause, false)
}

// A subsequent split or history request can exhaust the budget even after
// a successful price response. Rotate that feed but keep the work due.
func (s *Store) FinishPrice(ctx context.Context, run int64, count int, cause error, received bool) error {
	return s.finish(ctx, run, count, cause, received)
}

func (s *Store) finish(ctx context.Context, run int64, count int, cause error, received bool) error {
	status := "ok"
	if cause != nil {
		status = "failed"
		if limited(cause) {
			status = "deferred"
		}
	}
	_, err := s.ExecContext(ctx, `WITH done AS (
        UPDATE sync_run SET finished_at=now(),status=$2,rows_written=$3 WHERE id=$1
        RETURNING feed_id,started_at,status,dataset)
    UPDATE price_feed f SET last_attempt_at=d.started_at,
        last_success_at=CASE WHEN d.status='ok' THEN now() ELSE last_success_at END,
        consecutive_failures=CASE d.status WHEN 'ok' THEN 0 WHEN 'failed' THEN consecutive_failures+1 ELSE consecutive_failures END,
        next_sync_at=CASE WHEN d.status<>'ok' OR $4::boolean THEN next_sync_at
             WHEN sync_interval='DAILY' THEN CURRENT_DATE + interval '1 day'
             WHEN sync_interval='WEEKLY' THEN CURRENT_DATE + interval '7 days'
             WHEN sync_interval='MONTHLY' THEN CURRENT_DATE + interval '1 month' END
    FROM done d WHERE f.id=d.feed_id AND d.dataset='prices' AND (d.status<>'deferred' OR $5::boolean)`, run, status, count, s.historical, received)
	return err
}

func (s *Store) Save(ctx context.Context, feedID int64, prices []market.Price) (int, error) {
	if len(prices) == 0 {
		return 0, nil
	}
	return savePrices(ctx, s.DB, feedID, prices)
}

type executor interface {
	ExecContext(context.Context, string, ...any) (sql.Result, error)
}

func savePrices(ctx context.Context, s executor, feedID int64, prices []market.Price) (int, error) {
	// jsonb_to_recordset performs one atomic bulk upsert, including corrections.
	data, err := json.Marshal(prices)
	if err != nil {
		return 0, err
	}
	res, err := s.ExecContext(ctx, `
 WITH incoming AS (
   SELECT * FROM jsonb_to_recordset($2::jsonb) AS q(date date,open numeric,high numeric,low numeric,close numeric,"adjustedClose" numeric,volume numeric)
 ), revised AS (
   -- An adjustment in the overlap (e.g. a dividend) can change the entire prefix.
   INSERT INTO price_refresh(feed_id,effective_date,through_date)
   SELECT $1::bigint,current_date,(SELECT min(date) FROM incoming)-1
   WHERE EXISTS (SELECT FROM price_feed f JOIN listing l ON l.id=f.listing_id JOIN instrument i ON i.id=l.instrument_id
                 WHERE f.id=$1 AND f.provider='EODHD' AND i.kind<>'CRYPTO')
     AND EXISTS (SELECT FROM incoming q JOIN daily_price old ON old.feed_id=$1 AND old.trading_date=q.date
                 WHERE old.adjusted_close IS NOT NULL AND q."adjustedClose" IS NOT NULL
                   AND old.adjusted_close<>q."adjustedClose")
   ON CONFLICT(feed_id,effective_date) DO UPDATE SET through_date=greatest(price_refresh.through_date,excluded.through_date)
 )
 INSERT INTO daily_price AS p(feed_id,trading_date,open,high,low,close,adjusted_close,volume)
 SELECT $1,date,open,high,low,close,"adjustedClose",volume FROM incoming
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
	err := s.QueryRowContext(ctx, "INSERT INTO sync_run(dataset,status,job_id) VALUES('fx','running',nullif($1::bigint,0)) RETURNING id", s.jobID).Scan(&run)
	return run, err
}
