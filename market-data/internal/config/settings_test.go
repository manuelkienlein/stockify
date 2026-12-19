package config

import (
	"log/slog"
	"os"
	"slices"
	"strings"
	"testing"
	"time"
)

func TestSettingsPrecedence(t *testing.T) {
	// Even an omitted section must be configurable from the environment.
	t.Setenv("MARKET_DATA_SCHEDULER_TIMEZONE", "Europe/Berlin")
	t.Setenv("MARKET_DATA_SCHEDULER_CATCH_UP_ON_STARTUP", "false")
	t.Setenv("MARKET_DATA_SCHEDULER_CATCH_UP_MAX_AGE", "90m")
	t.Setenv("MARKET_DATA_PROVIDERS_EODHD_DAILY_LIMIT", "123")
	t.Setenv("MARKET_DATA_PROVIDERS_EODHD_REQUESTS_PER_MINUTE", "")
	t.Setenv("MARKET_DATA_SYNC_FX_TIMEOUT", "2m30s")
	t.Setenv("MARKET_DATA_SYNC_PRICES_ENABLED", "false")
	t.Setenv("MARKET_DATA_SYNC_PRICES_OVERLAP_DAYS", "0")
	t.Setenv("MARKET_DATA_SYNC_PRICES_SPLITS", "false")
	t.Setenv("MARKET_DATA_SYNC_PRICES_SPLIT_INTERVAL_DAYS", "14")
	t.Setenv("MARKET_DATA_SYNC_PRICES_CRON", "0 1 * * *")
	t.Setenv("MARKET_DATA_SYNC_FUNDAMENTALS_PROVIDERS", "sec, eodhd")
	c, err := readSettings(strings.NewReader(`
providers:
  eodhd: {daily_limit: 99, requests_per_minute: 10}
sync:
  prices: {enabled: true, overlap_days: 7}
  fundamentals: {providers: [eodhd]}
`))
	if err != nil {
		t.Fatal(err)
	}
	if c.Scheduler.CatchUpOnStartup || c.Scheduler.CatchUpMaxAge != 90*time.Minute || c.Scheduler.Timezone != "Europe/Berlin" || c.Providers.EODHD.Daily != 123 || c.Providers.EODHD.Minute != 10 ||
		c.Sync.FX.Timeout != 150*time.Second || c.Sync.Prices.Enabled || c.Sync.Prices.Splits || c.Sync.Prices.Overlap != 0 ||
		c.Sync.Prices.SplitIntervalDays != 14 || c.Sync.Prices.Cron != "0 1 * * *" ||
		!slices.Equal(c.Sync.Fundamentals.Providers, []string{"sec", "eodhd"}) {
		t.Fatal("expected environment values to override YAML", c)
	}
}

func TestSettingsFallback(t *testing.T) {
	t.Setenv("MARKET_DATA_SYNC_FX_TIMEOUT", "")
	t.Setenv("MARKET_DATA_SYNC_PRICES_ENABLED", "")
	t.Setenv("MARKET_DATA_SYNC_PRICES_SPLITS", "")
	t.Setenv("MARKET_DATA_SYNC_FUNDAMENTALS_PROVIDERS", "")
	c, err := readSettings(strings.NewReader("sync: {prices: {enabled: false}}"))
	if err != nil || c.Sync.Prices.Enabled || c.Sync.FX.Timeout != 45*time.Second ||
		!slices.Equal(c.Sync.Fundamentals.Providers, []string{"sec"}) {
		t.Fatal("expected YAML followed by defaults", c, err)
	}
	c, err = readSettings(strings.NewReader("{}"))
	if err != nil || !c.Sync.Prices.Enabled || !c.Sync.Prices.Splits {
		t.Fatal("settings leaked from a previous load", c, err)
	}
}

func TestShippedSettings(t *testing.T) {
	file, err := os.Open("../../config.yaml")
	if err != nil {
		t.Fatal(err)
	}
	defer file.Close()
	t.Setenv("MARKET_DATA_PROVIDERS_EODHD_TIMEOUT", "")
	t.Setenv("MARKET_DATA_SYNC_PRICES_ENABLED", "false")
	t.Setenv("MARKET_DATA_SYNC_FUNDAMENTALS_ENABLED", "false")
	t.Setenv("MARKET_DATA_SYNC_FX_ENABLED", "false")
	t.Setenv("MARKET_DATA_PROVIDERS_EODHD_ENABLED", "false")
	c, err := readSettings(file)
	if err != nil || c.Providers.EODHD.Timeout != 30*time.Second || c.Providers.EODHD.Enabled ||
		c.Sync.Prices.Enabled || c.Sync.Fundamentals.Enabled || c.Sync.FX.Enabled {
		t.Fatal("could not disable providers with the shipped YAML", c, err)
	}
}

func TestInvalidSettings(t *testing.T) {
	for name, value := range map[string]string{
		"MARKET_DATA_SYNC_PRICES_ENABLED":         "sometimes",
		"MARKET_DATA_SYNC_FX_TIMEOUT":             "slow",
		"MARKET_DATA_PROVIDERS_EODHD_DAILY_LIMIT": "unlimited",
	} {
		t.Run(name, func(t *testing.T) {
			t.Setenv(name, value)
			if _, err := readSettings(strings.NewReader("{}")); err == nil {
				t.Fatal("malformed override ignored")
			}
		})
	}
	for _, data := range []string{
		"unknown: {}", "{}\n---\n{}", "server: {port: 42, port: 43}",
		"market_data_api_key: invalid", "providers: {eodhd: {api_token: invalid}}",
	} {
		if _, err := readSettings(strings.NewReader(data)); err == nil {
			t.Errorf("accepted invalid YAML %q", data)
		}
	}
}

func TestEnvironmentOnly(t *testing.T) {
	t.Setenv("LOG_LEVEL", "")
	t.Setenv("DATABASE_URL", "host=db")
	t.Setenv("MARKET_DATA_API_KEY", " read ")
	t.Setenv("MARKET_DATA_ADMIN_KEY", "write")
	t.Setenv("EODHD_API_TOKEN", "test-token")
	t.Setenv("SEC_CONTACT", "contact@example.test")
	e, err := LoadEnvironment()
	if err != nil || e.LogLevel != slog.LevelInfo || e.DatabaseURL != "host=db" ||
		e.APIKey != "read" || e.AdminKey != "write" || e.EODHDToken != "test-token" || e.SECContact != "contact@example.test" {
		t.Fatal("unexpected process settings", err)
	}
	t.Setenv("LOG_LEVEL", "debug")
	if e, err := LoadEnvironment(); err != nil || e.LogLevel != slog.LevelDebug {
		t.Fatal("log level was not applied", err)
	}
	t.Setenv("LOG_LEVEL", "invalid")
	if _, err := LoadEnvironment(); err == nil {
		t.Fatal("expected an invalid log level error")
	}
}

func TestSchedulingDefaults(t *testing.T) {
	c, err := decode(strings.NewReader("{}"))
	if err != nil || c.Sync.Prices.SplitIntervalDays != 7 || c.Sync.Prices.DefaultInterval != "DAILY" || c.Retention.Runs != 90 || c.Retention.Jobs != 365 || c.Server.MaxExports != 2 {
		t.Fatal(c, err)
	}
	t.Setenv("MARKET_DATA_SYNC_PRICES_DEFAULT_INTERVAL", "weekly")
	c, err = decode(strings.NewReader("sync: {prices: {default_interval: MONTHLY}}"))
	if err != nil || c.Sync.Prices.DefaultInterval != "WEEKLY" {
		t.Fatal(c, err)
	}
	t.Setenv("MARKET_DATA_SYNC_PRICES_DEFAULT_INTERVAL", "")
	for _, s := range []string{"sync: {prices: {split_interval_days: 0}}", "sync: {prices: {split_interval_days: 366}}", "sync: {prices: {default_interval: BAD}}", "retention: {run_days: 0}", "retention: {job_days: 1}", "server: {max_exports: 0}", "providers: {eodhd: {reserve: 20}}"} {
		if _, err := decode(strings.NewReader(s)); err == nil {
			t.Error(s)
		}
	}
}

func TestPriceIntervalCSV(t *testing.T) {
	const head = "isin,symbol,exchange,currency,provider,provider_symbol,price_interval\nUS0378331005,AAPL,XNAS,USD,eodhd,AAPL.US,"
	for _, value := range []string{"DAILY", "WEEKLY", "MONTHLY", "MANUAL", "DISABLED"} {
		rows, err := ReadInstruments(strings.NewReader(head+value), "input", 1)
		if err != nil || rows[0].Interval != value {
			t.Fatal(value, rows, err)
		}
	}
	for _, v := range []string{"true", "false", "ignored"} {
		if _, err := ReadInstruments(strings.NewReader(head+v), "input", 1); err == nil {
			t.Fatal(v)
		}
	}
}

func TestCryptoPairMustMatchListing(t *testing.T) {
	const header = "isin,kind,symbol,exchange,currency,provider,provider_symbol\n"
	for _, symbol := range []string{"LTC-USD.CC", "ETH-EUR.CC", "LTC.US"} {
		if _, err := ReadInstruments(strings.NewReader(header+",CRYPTO,LTC,XOFF,EUR,eodhd,"+symbol), "input", 1); err == nil {
			t.Fatal(symbol)
		}
	}
}

func TestMetadataSettings(t *testing.T) {
	for _, k := range []string{"ENABLED", "PROVIDERS", "MODE", "CRON"} {
		t.Setenv("MARKET_DATA_SYNC_METADATA_"+k, "")
	}
	c, err := decode(strings.NewReader("{}"))
	m := c.Sync.Metadata
	if err != nil || m.Enabled || m.Cron != "0 3 1 * *" || !slices.Equal(m.Providers, []string{"eodhd"}) || m.Mode != "fill_missing" {
		t.Fatal(m, err)
	}
	for _, bad := range []string{"mode: replace", "cron: invalid", "providers: []", "providers: [other]", "providers: [sec,sec]"} {
		if _, err := decode(strings.NewReader("sync: {metadata: {" + bad + "}}")); err == nil {
			t.Error("accepted", bad)
		}
	}
	if _, err := decode(strings.NewReader("providers: {eodhd: {enabled: false}}\nsync: {metadata: {enabled: true}}")); err == nil {
		t.Error("scheduled disabled EODHD")
	}
	t.Setenv("MARKET_DATA_SYNC_METADATA_ENABLED", "true")
	t.Setenv("MARKET_DATA_SYNC_METADATA_PROVIDERS", "sec, eodhd")
	t.Setenv("MARKET_DATA_SYNC_METADATA_MODE", "overwrite")
	t.Setenv("MARKET_DATA_SYNC_METADATA_CRON", "30 6 * * 1")
	c, err = decode(strings.NewReader("sync: {metadata: {enabled: false, providers: [sec], mode: fill_missing}}"))
	m = c.Sync.Metadata
	if err != nil || !m.Enabled || m.Cron != "30 6 * * 1" || !slices.Equal(m.Providers, []string{"sec", "eodhd"}) || m.Mode != "overwrite" {
		t.Fatal(m, err)
	}
}
