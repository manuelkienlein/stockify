package main

import (
	"errors"
	"os"
	"strings"
	"testing"
	"time"

	"github.com/jackc/pgx/v5/pgconn"
	"github.com/pressly/goose/v3"

	"stockify/market-data/internal/market"
	"stockify/market-data/internal/postgres"
)

// Stop before the migration under test, using the same version table as serve.
func schemaAt(t *testing.T, version int64) *postgres.Store {
	t.Helper()
	db := emptySchema(t)
	migrateTo(t, db, version)
	return db
}

func migrateTo(t *testing.T, db *postgres.Store, version int64) {
	t.Helper()
	provider, err := goose.NewProvider(goose.DialectPostgres, db.DB,
		os.DirFS("../../internal/postgres/migrations"), goose.WithTableName("market_data_migrations"))
	if err != nil {
		t.Fatal(err)
	}
	if _, err := provider.UpTo(t.Context(), version); err != nil {
		t.Fatal(err)
	}
}

func TestUpgradeExistingMarketData(t *testing.T) {
	if os.Getenv("TEST_DATABASE_URL") == "" {
		t.Skip("set TEST_DATABASE_URL to run PostgreSQL integration tests")
	}
	for _, tc := range []struct {
		name                  string
		original, missingStep bool
	}{
		{"original views", true, false},
		{"original views and untracked split checks", true, true},
		{"current views and untracked split checks", false, true},
		{"current views", false, false},
	} {
		t.Run(tc.name, func(t *testing.T) {
			ctx := t.Context()
			db := schemaAt(t, 2)
			exec := func(sql string) {
				t.Helper()
				if _, err := db.ExecContext(ctx, sql); err != nil {
					t.Fatal(err)
				}
			}
			exec(`
				INSERT INTO organization(name) VALUES ('Example');
				INSERT INTO instrument(isin,name,organization_id) VALUES ('US0378331005','Apple',1);
				INSERT INTO instrument(asset_code,name,kind) VALUES ('BTC','Bitcoin','CRYPTO');
				INSERT INTO listing(instrument_id,symbol,exchange_mic,currency) VALUES (1,'APC','XETR','EUR');
				INSERT INTO price_feed(listing_id,provider,provider_symbol) VALUES (1,'MANUAL','1');
				INSERT INTO daily_price(feed_id,trading_date,close) VALUES (1,'2026-01-02',123.45);
				INSERT INTO split_check(instrument_id,checked_on) VALUES (1,'2026-01-03');
				INSERT INTO sync_job(scope,origin,request,status,pruned_runs,pruned_failed_runs,pruned_rows_written)
				VALUES ('prices','cli','{}','ok',7,2,123);
			`)
			if tc.original {
				// Reproduce both original projections (673223a), including column
				// positions and types, without copying the entire initial schema.
				exec(`
					ALTER TABLE sync_job RENAME COLUMN pruned_runs TO archived_runs;
					ALTER TABLE sync_job RENAME COLUMN pruned_failed_runs TO archived_failed;
					ALTER TABLE sync_job RENAME COLUMN pruned_rows_written TO archived_rows;
					ALTER VIEW instrument_details RENAME TO fixture_instruments;
					CREATE VIEW instrument_details AS
					SELECT id,isin,kind,organization_id,description,benchmark,expense_ratio_pct,
					       distribution,replication,name,country_code,sector_code FROM fixture_instruments;
					ALTER VIEW organization_details RENAME TO fixture_organizations;
					CREATE VIEW organization_details AS
					SELECT id,name,sec_cik,country_code,industry_name,description,website FROM fixture_organizations;
				`)
			}
			if tc.missingStep {
				// Only the disposable test schema loses its version 2 entry.
				exec("DELETE FROM market_data_migrations WHERE version_id=2")
			}
			exec(`CREATE VIEW existing_consumer AS SELECT i.id,i.kind,o.name
				FROM instrument_details i JOIN organization_details o ON o.id=i.organization_id`)
			migrateTo(t, db, 3)
			// Migration 003 preserves the external view. Retire the test dependencies
			// before migration 004 removes the underlying projections without CASCADE.
			var visible bool
			if err := db.QueryRow("SELECT EXISTS (SELECT FROM existing_consumer WHERE id=1 AND kind='STOCK' AND name='Example')").Scan(&visible); err != nil || !visible {
				t.Fatal(err)
			}
			exec("DROP VIEW existing_consumer")
			if tc.original {
				exec("DROP VIEW fixture_instruments, fixture_organizations")
			}
			exec(`INSERT INTO provider_profile (instrument_id,provider,organization_id,profile) VALUES
    (1,'sec',1,'{"name":"SEC name","countryCode":"US","organization":{"industryName":"Hardware"}}'),
    (1,'eodhd',1,'{"name":"Provider name","sectorCode":"TECHNOLOGY","organization":{"website":"https://example.org"}}')`)
			for range 2 {
				if err := db.Migrate(ctx); err != nil {
					t.Fatal(err)
				}
				if err := db.CheckSchema(ctx); err != nil {
					t.Fatal(err)
				}
			}
			exec("UPDATE instrument SET wkn='865985',ticker='AAPL' WHERE id=1")
			items, err := db.Instruments(ctx, market.CatalogFilter{ID: 1})
			if err != nil || len(items) != 1 || items[0].WKN != "865985" || items[0].Ticker != "AAPL" {
				t.Fatal(items, err)
			}
			var intact bool
			err = db.QueryRowContext(ctx, `SELECT
				to_regclass('provider_profile') IS NULL AND to_regclass('instrument_details') IS NULL AND to_regclass('organization_details') IS NULL
                AND EXISTS (SELECT FROM instrument WHERE id=1 AND name='Apple' AND country_code='US' AND sector_code='TECHNOLOGY')
				AND EXISTS (SELECT FROM instrument WHERE id=2 AND asset_code='BTC' AND catalog_updated_at IS NOT NULL)
				AND EXISTS (SELECT FROM organization WHERE id=1 AND industry_name='Hardware' AND website='https://example.org' AND catalog_updated_at IS NOT NULL)
				AND EXISTS (SELECT FROM split_check WHERE instrument_id=1 AND checked_on='2026-01-03')
				AND EXISTS (SELECT FROM daily_price WHERE feed_id=1 AND trading_date='2026-01-02' AND close=123.45)
				AND EXISTS (SELECT FROM sync_job WHERE pruned_runs=7 AND pruned_failed_runs=2 AND pruned_rows_written=123)
				AND (SELECT count(*) FROM market_data_migrations WHERE version_id IN (2,3,4) AND is_applied)=3
			`).Scan(&intact)
			if err != nil || !intact {
				t.Fatalf("upgrade changed existing data or lost a view column: %v", err)
			}
		})
	}
}

func TestRestoreSplitCheckReference(t *testing.T) {
	for _, state := range []string{"empty", "existing check", "retry after restoring instrument"} {
		t.Run(state, func(t *testing.T) {
			ctx := t.Context()
			db := schemaAt(t, 1)
			// A surviving table can have both columns and the original primary
			// key but no reference to the newly created instrument table.
			if _, err := db.ExecContext(ctx, `CREATE TABLE split_check (
				instrument_id bigint PRIMARY KEY, checked_on date NOT NULL
			)`); err != nil {
				t.Fatal(err)
			}
			const stock = "INSERT INTO instrument(isin,name) VALUES ('US0378331005','Apple')"
			if state != "empty" {
				if _, err := db.ExecContext(ctx, "INSERT INTO split_check VALUES (1,'2026-01-03')"); err != nil {
					t.Fatal(err)
				}
				if state == "retry after restoring instrument" {
					err := db.Migrate(ctx)
					if pgErr, ok := errors.AsType[*pgconn.PgError](err); !ok || pgErr.Code != "23503" {
						t.Fatalf("expected foreign key violation for unmatched check, got %v", err)
					}
				}
				if _, err := db.ExecContext(ctx, stock); err != nil {
					t.Fatal(err)
				}
			}
			if err := db.Migrate(ctx); err != nil {
				t.Fatal(err)
			}
			if err := db.CheckSchema(ctx); err != nil {
				t.Fatal(err)
			}
			if state == "empty" {
				if _, err := db.ExecContext(ctx, stock); err != nil {
					t.Fatal(err)
				}
			} else {
				var preserved bool
				if err := db.QueryRowContext(ctx, "SELECT checked_on='2026-01-03' FROM split_check WHERE instrument_id=1").Scan(&preserved); err != nil || !preserved {
					t.Fatal("lost existing checkpoint", err)
				}
			}
			if _, err := db.SaveSplitCheck(ctx, "US0378331005", time.Date(2026, 1, 4, 0, 0, 0, 0, time.UTC), nil); err != nil {
				t.Fatal(err)
			}
			if err := db.DeleteInstrument(ctx, 1); err != nil {
				t.Fatal(err)
			}
			var empty bool
			if err := db.QueryRowContext(ctx, "SELECT NOT EXISTS (SELECT FROM split_check)").Scan(&empty); err != nil || !empty {
				t.Fatal("deleting an instrument must also remove its checkpoint", err)
			}
		})
	}
}

func TestRejectIncompatibleSplitCheck(t *testing.T) {
	db := schemaAt(t, 1)
	if _, err := db.ExecContext(t.Context(), "CREATE TABLE split_check(instrument_id bigint, checked_on date NOT NULL)"); err != nil {
		t.Fatal(err)
	}
	if err := db.Migrate(t.Context()); err == nil || !strings.Contains(err.Error(), "Incompatible split_check") {
		t.Fatalf("expected a schema mismatch for split_check without a key or foreign key, got %v", err)
	}
	var pending bool
	if err := db.QueryRowContext(t.Context(),
		"SELECT NOT EXISTS (SELECT FROM market_data_migrations WHERE version_id>=2 AND is_applied)").Scan(&pending); err != nil || !pending {
		t.Fatal("incompatible schema was marked as migrated", err)
	}
}
