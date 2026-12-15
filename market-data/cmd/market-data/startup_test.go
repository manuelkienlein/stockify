package main

import (
	"archive/zip"
	"context"
	"errors"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"stockify/market-data/internal/collector"
	"stockify/market-data/internal/config"
	"stockify/market-data/internal/jobs"
	"stockify/market-data/internal/market"
	"stockify/market-data/internal/postgres"
)

const shippedConfig = "../../config.yaml"

func TestStartupValidationBeforeConnecting(t *testing.T) {
	t.Setenv("MARKET_DATA_PROVIDERS_EODHD_ENABLED", "true")
	t.Setenv("MARKET_DATA_SYNC_PRICES_ENABLED", "true")
	t.Setenv("MARKET_DATA_SYNC_FUNDAMENTALS_ENABLED", "false")
	t.Setenv("MARKET_DATA_SYNC_FUNDAMENTALS_PROVIDERS", "sec")
	if err := run(t.Context(), []string{"validate-config", "--config", shippedConfig}, config.Environment{}); err != nil {
		t.Fatal(err)
	}
	for _, tc := range []struct {
		name string
		args []string
		env  config.Environment
		want string
	}{
		{"missing key", []string{"serve"}, config.Environment{}, "MARKET_DATA_API_KEY is required"},
		{"same keys", []string{"serve"}, config.Environment{APIKey: "reader", AdminKey: "reader"}, "must be different"},
		{"missing provider token", []string{"serve"}, config.Environment{APIKey: "reader"}, "EODHD_API_TOKEN"},
		{"fundamentals require opt-in", []string{"sync", "--only", "fundamentals", "--provider", "eodhd"}, config.Environment{EODHDToken: "test-key"}, "explicit configuration"},
		{"missing database", []string{"sync", "--only", "catalog"}, config.Environment{}, "DATABASE_URL is required"},
		{"invalid connection", []string{"export"}, config.Environment{DatabaseURL: "invalid_property=test-key bad-dsn"}, "invalid DATABASE_URL"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			err := run(t.Context(), append(tc.args, "--config", shippedConfig), tc.env)
			if err == nil || !strings.Contains(err.Error(), tc.want) || strings.Contains(err.Error(), "test-key") {
				t.Fatalf("expected %q without credentials, got %v", tc.want, err)
			}
		})
	}
}

func TestInitialSchema(t *testing.T) {
	// isolated runs migrations twice, before the optional CSV seed.
	db := isolated(t)
	var applied int
	if err := db.QueryRow("SELECT count(*) FROM market_data_migrations WHERE version_id=1 AND is_applied").Scan(&applied); err != nil || applied != 1 {
		t.Fatalf("initial migration applied %d times: %v", applied, err)
	}
	var ready bool
	if err := db.QueryRow(`SELECT
        EXISTS (SELECT FROM currency WHERE code='EUR' AND NOT fx_enabled)
        AND EXISTS (SELECT FROM provider_usage WHERE provider='EODHD' AND calls=0)
        AND NOT EXISTS (SELECT FROM catalog_initialization)`).Scan(&ready); err != nil || !ready {
		t.Fatalf("unexpected state before catalog initialization: ready=%t, err=%v", ready, err)
	}
}

func TestInitialMigrationCanRetryAfterFailure(t *testing.T) {
	ctx := t.Context()
	db := emptySchema(t)
	// Force a conflict near the end of the migration, after the tables and seeds.
	if _, err := db.ExecContext(ctx, "CREATE VIEW organization_details AS SELECT 1 AS placeholder"); err != nil {
		t.Fatal(err)
	}
	if err := db.Migrate(ctx); err == nil {
		t.Fatal("expected view name conflict")
	}
	if err := db.CheckSchema(ctx); err == nil || !strings.Contains(err.Error(), "upgrade") {
		t.Fatalf("pending migration: %v", err)
	}
	if _, err := db.ExecContext(ctx, "DROP VIEW organization_details"); err != nil {
		t.Fatal(err)
	}
	if err := db.Migrate(ctx); err != nil {
		t.Fatal("retry after rollback", err)
	}
	if err := db.CheckSchema(ctx); err != nil {
		t.Fatal(err)
	}
}

func TestRejectNewerSchema(t *testing.T) {
	ctx := t.Context()
	db := isolated(t)
	if _, err := db.ExecContext(ctx, "INSERT INTO market_data_migrations(version_id,is_applied) VALUES(999999,true)"); err != nil {
		t.Fatal(err)
	}
	for _, check := range []func(context.Context) error{db.CheckSchema, db.Migrate} {
		if err := check(ctx); err == nil || !strings.Contains(err.Error(), "newer") {
			t.Fatalf("expected refusal of newer schema, got %v", err)
		}
	}
}

// Exercise the CLI's actual connection pool in the same disposable schema used by the test.
func commandEnvironment(t *testing.T, db *postgres.Store) config.Environment {
	t.Helper()
	var schema string
	if err := db.QueryRow("SELECT current_schema()").Scan(&schema); err != nil || !strings.HasPrefix(schema, "market_test_") {
		t.Fatal("missing test schema", err)
	}
	dsn := os.Getenv("TEST_DATABASE_URL")
	if strings.HasPrefix(dsn, "postgres://") || strings.HasPrefix(dsn, "postgresql://") {
		u, err := url.Parse(dsn)
		if err != nil {
			t.Fatal("invalid TEST_DATABASE_URL")
		}
		q := u.Query()
		q.Set("search_path", schema)
		u.RawQuery = q.Encode()
		dsn = u.String()
	} else {
		dsn += " search_path=" + schema
	}
	check, err := postgres.Open(t.Context(), dsn)
	if err != nil {
		t.Fatal(err)
	}
	defer check.Close()
	var actual string
	if err := check.QueryRow("SELECT current_schema()").Scan(&actual); err != nil || actual != schema {
		t.Fatal("connection not isolated", err)
	}
	return config.Environment{DatabaseURL: dsn, APIKey: "reader"}
}

func TestCLIColdStartPreviewAndReopen(t *testing.T) {
	db := emptySchema(t)
	env := commandEnvironment(t, db)
	command := func(args ...string) error {
		return run(t.Context(), append(args, "--config", shippedConfig), env)
	}
	dir := t.TempDir()
	path := filepath.Join(dir, "market-data.zip")
	if err := command("export", "--output", path); err == nil || !strings.Contains(err.Error(), "schema is missing") {
		t.Fatal(err)
	}
	var untouched bool
	if err := db.QueryRow("SELECT to_regclass('market_data_migrations') IS NULL").Scan(&untouched); err != nil || !untouched {
		t.Fatal("export initialized the database", err)
	}
	if err := command("sync", "--only", "catalog"); err != nil {
		t.Fatal(err)
	}
	csv := filepath.Join(dir, "fx_rates.csv")
	if err := os.WriteFile(csv, []byte("base_currency,quote_currency,rate_date,rate\nUSD,EUR,2025-01-03,0.812345678901234567\n"), 0600); err != nil {
		t.Fatal(err)
	}
	if err := command("import", "--input", csv, "--preview"); err != nil {
		t.Fatal(err)
	}
	var n int
	if err := db.QueryRow("SELECT count(*) FROM exchange_rate").Scan(&n); err != nil || n != 0 {
		t.Fatal("preview was persisted", n, err)
	}
	if err := command("import", "--input", csv); err != nil {
		t.Fatal(err)
	}
	if err := command("sync", "--only", "catalog"); err != nil {
		t.Fatal(err)
	}
	if err := command("export", "--output", path); err != nil {
		t.Fatal(err)
	}
	z, err := zip.OpenReader(path)
	if err != nil {
		t.Fatal(err)
	}
	defer z.Close()
	entry, err := z.Open("stockify-data/fx_rates.csv")
	if err != nil {
		t.Fatal(err)
	}
	defer entry.Close()
	raw, err := io.ReadAll(entry)
	if err != nil || strings.Count(string(raw), "USD,EUR,2025-01-03,0.812345678901234567,MANUAL,") != 1 {
		t.Fatalf("unexpected CLI export %q, err=%v", raw, err)
	}
}

func TestQueuedProviderDisabledAfterRestart(t *testing.T) {
	db := isolated(t)
	ctx := t.Context()
	job, err := db.Enqueue(ctx, market.SyncRequest{Dataset: "prices", Provider: "eodhd"})
	if err != nil {
		t.Fatal(err)
	}
	app := jobs.Service{Store: db}
	if err := app.Execute(ctx, job); !errors.Is(err, market.ErrInvalid) {
		t.Fatal(err)
	}
	rows, err := db.Jobs(ctx, job.ID, "", 1, 0)
	if err != nil || len(rows) != 1 || rows[0].Finished == nil || rows[0].Status != "failed" || rows[0].Error != "unavailable_source" || rows[0].Runs != 0 {
		t.Fatal(rows, err)
	}
	if err := db.CancelJob(ctx, job.ID); !errors.Is(err, market.ErrConflict) {
		t.Fatal(err)
	}
}

type blockingRates struct{ started chan struct{} }

func (p blockingRates) Rates(ctx context.Context, _ []string, _, _ time.Time) ([]market.Rate, error) {
	close(p.started)
	<-ctx.Done()
	return nil, ctx.Err()
}

func TestServerShutdownDuringSync(t *testing.T) {
	db := isolated(t)
	initialize(t, db, nil)
	ctx, cancel := context.WithTimeout(t.Context(), 15*time.Second)
	defer cancel()
	j, err := db.Enqueue(ctx, market.SyncRequest{Dataset: "fx", Provider: "ecb"})
	if err != nil {
		t.Fatal(err)
	}
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	provider := blockingRates{started: make(chan struct{})}
	app := jobs.Service{Store: db, FX: collector.FX{Provider: provider, Schedule: config.FXSchedule{InitialDays: 1}}}
	app.Config.Scheduler.Timezone = "UTC"
	app.Config.Sync.FX.Enabled = true
	app.Config.Retention.Runs = 90
	app.Config.Retention.Jobs = 365
	done := make(chan error, 1)
	go func() { done <- serve(app, ctx, "reader", "admin", jobs.Selection{}, listener) }()
	defer func() {
		cancel()
		select {
		case err := <-done:
			if err != nil {
				t.Error(err)
			}
		case <-time.After(16 * time.Second):
			t.Error("shutdown did not stop workers and HTTP listener")
			return
		}
		rows, err := db.Jobs(t.Context(), j.ID, "", 1, 0)
		if err != nil || len(rows) != 1 || rows[0].Status != "failed" || rows[0].Error != "interrupted" || rows[0].Completed != 1 || rows[0].Failed != 1 {
			t.Errorf("missing interruption record after shutdown: %+v %v", rows, err)
		}
	}()
	// Synchronize with the active provider instead of polling a job row
	// while the worker is still acquiring or releasing its session lock.
	select {
	case <-provider.started:
	case <-ctx.Done():
		t.Fatal("worker never reached the provider")
	}
	for _, path := range []string{"/health/live", "/health/ready", "/api/v1/version"} {
		r, err := http.NewRequestWithContext(ctx, "GET", "http://"+listener.Addr().String()+path, nil)
		if err != nil {
			t.Fatal(err)
		}
		r.Header.Set("Authorization", "Bearer reader")
		resp, err := http.DefaultClient.Do(r)
		if err != nil {
			t.Fatal(err)
		}
		resp.Body.Close()
		if resp.StatusCode != 200 {
			t.Fatal(path, resp.Status)
		}
	}
}
