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
	Scheduler struct{ Timezone string }
	Providers struct{ EODHD Provider }
	Sync      struct {
		Prices       Schedule
		FX           FXSchedule
		Fundamentals FundamentalsSchedule
	}
	Retention struct {
		Runs int `yaml:"run_days"`
		Jobs int `yaml:"job_days"`
	}
	Archive Archive
}

type FundamentalsSchedule struct {
	Enabled      bool
	Cron         string
	Providers    []string
	HistoryYears int `yaml:"history_years"`
}

type Schedule struct {
	Enabled         bool
	Cron            string
	InitialDays     int `yaml:"initial_history_days"`
	Overlap         int `yaml:"overlap_days"`
	Concurrency     int
	DefaultInterval string `yaml:"default_interval"`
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

type Archive struct {
	Enabled                                                 bool
	Storage, Path, Bucket, Prefix, Region, Endpoint, Format string
	Raw                                                     bool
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

	v.SetDefault("providers.eodhd.enabled", true)
	v.SetDefault("providers.eodhd.daily_limit", 20)
	v.SetDefault("providers.eodhd.requests_per_minute", 20)
	v.SetDefault("providers.eodhd.timeout", 15*time.Second)

	v.SetDefault("sync.prices.enabled", true)
	v.SetDefault("sync.prices.cron", "30 22 * * *")
	v.SetDefault("sync.prices.initial_history_days", 365)
	v.SetDefault("sync.prices.overlap_days", 14)
	v.SetDefault("sync.prices.concurrency", 2)

	v.SetDefault("sync.fundamentals.enabled", false)
	v.SetDefault("sync.fundamentals.cron", "0 5 * * 0")
	v.SetDefault("sync.fundamentals.providers", []string{"sec"})
	v.SetDefault("sync.fundamentals.history_years", 5)

	v.SetDefault("sync.fx.enabled", true)
	v.SetDefault("sync.fx.cron", "15 16 * * 1-5")
	v.SetDefault("sync.fx.initial_history_days", 365)
	v.SetDefault("sync.fx.overlap_days", 14)
	v.SetDefault("sync.fx.timeout", 45*time.Second)

	v.SetDefault("archive.enabled", false)
	v.SetDefault("archive.storage", "filesystem")
	v.SetDefault("archive.path", "archive")
	v.SetDefault("archive.format", "csv.gz")
	v.SetDefault("archive.raw", false)
	v.SetDefault("archive.bucket", "")
	v.SetDefault("archive.prefix", "")
	v.SetDefault("archive.region", "")
	v.SetDefault("archive.endpoint", "")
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
	for i, provider := range c.Sync.Fundamentals.Providers {
		c.Sync.Fundamentals.Providers[i] = strings.TrimSpace(provider)
	}
	return c, nil
}
