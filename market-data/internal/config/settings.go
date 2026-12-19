package config

import (
	"bytes"
	"errors"
	"fmt"
	"io"
	"strings"
	"time"

	"github.com/go-viper/mapstructure/v2"
	"github.com/spf13/viper"
	"go.yaml.in/yaml/v3"
)

type Config struct {
	Server struct {
		Port       int
		MaxExports int `yaml:"max_exports"`
	}
	Scheduler struct {
		Timezone         string
		CatchUpOnStartup bool          `yaml:"catch_up_on_startup"`
		CatchUpMaxAge    time.Duration `yaml:"catch_up_max_age"`
	}
	Providers struct{ EODHD Provider }
	Sync      struct {
		Prices       Schedule
		FX           FXSchedule
		Fundamentals FundamentalsSchedule
		Metadata     MetadataSchedule
	}
	Retention struct {
		Runs int `yaml:"run_days"`
		Jobs int `yaml:"job_days"`
	}
}

type MetadataSchedule struct {
	Enabled   bool
	Cron      string
	Providers []string
	Mode      string
}

type FundamentalsSchedule struct {
	Enabled      bool
	Cron         string
	Providers    []string
	HistoryYears int `yaml:"history_years"`
}

type Schedule struct {
	Splits            bool
	SplitIntervalDays int `yaml:"split_interval_days"`
	Enabled           bool
	Cron              string
	InitialDays       int `yaml:"initial_history_days"`
	Overlap           int `yaml:"overlap_days"`
	Concurrency       int
	DefaultInterval   string `yaml:"default_interval"`
}

type FXSchedule struct {
	Enabled     bool
	Cron        string
	InitialDays int `yaml:"initial_history_days"`
	Overlap     int `yaml:"overlap_days"`
	Timeout     time.Duration
}

type Provider struct {
	Enabled    bool
	Reserve    int  `yaml:"reserve"`
	CheckUsage bool `yaml:"check_usage"`
	Daily      int  `yaml:"daily_limit"`
	Minute     int  `yaml:"requests_per_minute"`
	Timeout    time.Duration
}

// Register every leaf so Viper also finds environment overrides for omitted YAML
// sections. A blank variable falls through to the file, then to the default.
func settings() *viper.Viper {
	v := viper.New()
	v.SetConfigType("yaml")
	v.SetEnvPrefix("MARKET_DATA")
	v.SetEnvKeyReplacer(strings.NewReplacer(".", "_"))
	v.AutomaticEnv()

	v.SetDefault("server.port", 8080)
	v.SetDefault("server.max_exports", 2)
	v.SetDefault("retention.run_days", 90)
	v.SetDefault("retention.job_days", 365)
	v.SetDefault("providers.eodhd.reserve", 0)
	v.SetDefault("providers.eodhd.check_usage", false)
	v.SetDefault("sync.prices.default_interval", "DAILY")
	v.SetDefault("scheduler.timezone", "UTC")
	v.SetDefault("scheduler.catch_up_on_startup", true)
	v.SetDefault("scheduler.catch_up_max_age", 24*time.Hour)

	v.SetDefault("providers.eodhd.enabled", true)
	v.SetDefault("providers.eodhd.daily_limit", 20)
	v.SetDefault("providers.eodhd.requests_per_minute", 20)
	v.SetDefault("providers.eodhd.timeout", 15*time.Second)

	v.SetDefault("sync.prices.enabled", true)
	v.SetDefault("sync.prices.splits", true)
	v.SetDefault("sync.prices.split_interval_days", 7)
	v.SetDefault("sync.prices.cron", "30 22 * * *")
	v.SetDefault("sync.prices.initial_history_days", 365)
	v.SetDefault("sync.prices.overlap_days", 14)
	v.SetDefault("sync.prices.concurrency", 2)

	v.SetDefault("sync.fundamentals.enabled", false)
	v.SetDefault("sync.fundamentals.cron", "0 5 * * 0")
	v.SetDefault("sync.fundamentals.providers", []string{"sec"})
	v.SetDefault("sync.fundamentals.history_years", 5)

	v.SetDefault("sync.metadata.enabled", false)
	v.SetDefault("sync.metadata.cron", "0 3 1 * *")
	v.SetDefault("sync.metadata.providers", []string{"eodhd"})
	v.SetDefault("sync.metadata.mode", "fill_missing")

	v.SetDefault("sync.fx.enabled", true)
	v.SetDefault("sync.fx.cron", "15 16 * * 1-5")
	v.SetDefault("sync.fx.initial_history_days", 365)
	v.SetDefault("sync.fx.overlap_days", 14)
	v.SetDefault("sync.fx.timeout", 45*time.Second)
	return v
}

func readSettings(r io.Reader) (Config, error) {
	data, err := io.ReadAll(r)
	if err != nil {
		return Config{}, err
	}
	// Viper's YAML reader accepts extra documents and drops empty maps.
	// Check the original schema before environment overrides can hide mistakes.
	decoder := yaml.NewDecoder(bytes.NewReader(data))
	decoder.KnownFields(true)
	if err := decoder.Decode(new(Config)); err != nil {
		return Config{}, fmt.Errorf("invalid YAML configuration: %w", err)
	}
	if err := decoder.Decode(new(any)); err != io.EOF {
		return Config{}, errors.New("expected exactly one YAML document")
	}

	v := settings()
	if err := v.ReadConfig(bytes.NewReader(data)); err != nil {
		return Config{}, fmt.Errorf("invalid YAML configuration: %w", err)
	}
	var c Config
	if err := v.UnmarshalExact(&c, func(d *mapstructure.DecoderConfig) { d.TagName = "yaml" }); err != nil {
		return Config{}, fmt.Errorf("invalid configuration: %w", err)
	}
	c.Sync.Prices.DefaultInterval = strings.ToUpper(strings.TrimSpace(c.Sync.Prices.DefaultInterval))
	for _, providers := range [][]string{c.Sync.Fundamentals.Providers, c.Sync.Metadata.Providers} {
		for i, provider := range providers {
			providers[i] = strings.TrimSpace(provider)
		}
	}
	return c, nil
}
