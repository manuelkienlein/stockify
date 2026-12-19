// Package config loads and validates Market Data settings.
package config

import (
	"errors"
	"io"
	"os"
	"strings"
	"time"

	"github.com/robfig/cron/v3"

	"stockify/market-data/internal/market"
)

func Load(path string) (Config, error) {
	file, err := os.Open(path)
	if err != nil {
		return Config{}, err
	}
	defer file.Close()
	return decode(file)
}

func decode(r io.Reader) (Config, error) {
	c, err := readSettings(r)
	if err != nil {
		return Config{}, err
	}
	return c, c.validate()
}

func (c Config) validate() error {
	if !market.ValidInterval(c.Sync.Prices.DefaultInterval) {
		return errors.New("invalid sync.prices.default_interval")
	}
	if c.Server.MaxExports < 1 || c.Server.MaxExports > 16 {
		return errors.New("server.max_exports must be 1..16")
	}
	if c.Retention.Runs < 1 || c.Retention.Jobs < c.Retention.Runs || c.Retention.Jobs > 36500 {
		return errors.New("expected 1 <= retention.run_days <= retention.job_days <= 36500")
	}
	if c.Server.Port < 1 || c.Server.Port > 65535 {
		return errors.New("invalid server.port")
	}
	if _, err := time.LoadLocation(c.Scheduler.Timezone); err != nil || c.Scheduler.Timezone == "" {
		return errors.New("invalid scheduler.timezone")
	}
	if age := c.Scheduler.CatchUpMaxAge; age < time.Minute || age > 7*24*time.Hour {
		return errors.New("scheduler.catch_up_max_age must be between 1m and 168h")
	}
	fund := c.Sync.Fundamentals
	if fund.HistoryYears < 1 || fund.HistoryYears > 20 {
		return errors.New("invalid sync.fundamentals.history_years (1..20)")
	}
	if err := c.validateSchedule("fundamentals", fund.Enabled, fund.Cron, fund.Providers); err != nil {
		return err
	}
	meta := c.Sync.Metadata
	if meta.Mode != market.FillMissing && meta.Mode != market.Overwrite {
		return errors.New("sync.metadata.mode must be fill_missing or overwrite")
	}
	if err := c.validateSchedule("metadata", meta.Enabled, meta.Cron, meta.Providers); err != nil {
		return err
	}
	s := c.Sync.Prices
	if s.SplitIntervalDays < 1 || s.SplitIntervalDays > 365 {
		return errors.New("sync.prices.split_interval_days must be 1..365")
	}
	if _, err := cron.ParseStandard(s.Cron); err != nil || len(strings.Fields(s.Cron)) != 5 {
		return errors.New("expected a five-field sync.prices.cron")
	}
	if s.InitialDays < 1 || s.InitialDays > 36500 || s.Overlap < 0 || s.Overlap > 365 || s.Concurrency < 1 || s.Concurrency > 16 {
		return errors.New("invalid sync.prices history, overlap or concurrency")
	}
	fx := c.Sync.FX
	if _, err := cron.ParseStandard(fx.Cron); err != nil || len(strings.Fields(fx.Cron)) != 5 {
		return errors.New("expected a five-field sync.fx.cron")
	}
	if fx.InitialDays < 1 || fx.InitialDays > 36500 || fx.Overlap < 0 || fx.Overlap > 365 || fx.Timeout <= 0 || fx.Timeout > 5*time.Minute {
		return errors.New("invalid sync.fx history, overlap or timeout")
	}
	p := c.Providers.EODHD
	if p.Timeout <= 0 || p.Timeout > 5*time.Minute || p.Reserve < 0 || p.Reserve >= p.Daily || p.Daily > 2147483647 || p.Daily < 1 || p.Minute < 1 || p.Minute > 1000 {
		return errors.New("invalid EODHD timeout or limits")
	}
	return nil
}

func (c Config) validateSchedule(dataset string, enabled bool, expr string, providers []string) error {
	if _, err := cron.ParseStandard(expr); err != nil || len(strings.Fields(expr)) != 5 {
		return errors.New("expected a five-field sync." + dataset + ".cron")
	}
	if len(providers) == 0 {
		return errors.New("choose sec or eodhd in sync." + dataset + ".providers")
	}
	seen := map[string]bool{}
	for _, p := range providers {
		if seen[p] || (p != "sec" && p != "eodhd") || (enabled && p == "eodhd" && !c.Providers.EODHD.Enabled) {
			return errors.New("invalid, disabled or duplicate " + dataset + " provider")
		}
		seen[p] = true
	}
	return nil
}
