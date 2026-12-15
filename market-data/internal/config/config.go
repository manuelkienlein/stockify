// Package config reads public configuration. Secrets only come from the environment.
package config

import (
	"errors"
	"fmt"
	"io"
	"net/url"
	"os"
	"strings"
	"time"

	"github.com/robfig/cron/v3"
	"go.yaml.in/yaml/v3"
)

type Config struct {
	Server    struct{ Port int }
	Scheduler struct{ Timezone string }
	Providers struct{ EODHD Provider }
	Sync      struct {
		Prices       Schedule
		FX           FXSchedule
		Fundamentals FundamentalsSchedule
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
	Enabled     bool
	Cron        string
	InitialDays int `yaml:"initial_history_days"`
	Overlap     int `yaml:"overlap_days"`
	Concurrency int
}

type FXSchedule struct {
	Enabled     bool
	Cron        string
	InitialDays int `yaml:"initial_history_days"`
	Overlap     int `yaml:"overlap_days"`
	Timeout     time.Duration
}

type Provider struct {
	Enabled bool
	Daily   int `yaml:"daily_limit"`
	Minute  int `yaml:"requests_per_minute"`
	Timeout time.Duration
}

type Archive struct {
	Enabled                                                 bool
	Storage, Path, Bucket, Prefix, Region, Endpoint, Format string
	Raw                                                     bool
}

func Load(path string) (Config, error) {
	file, err := os.Open(path)
	if err != nil {
		return Config{}, err
	}
	defer file.Close()
	return decode(file)
}

func decode(r io.Reader) (Config, error) {
	var c Config
	c.Server.Port = 8080
	c.Scheduler.Timezone = "UTC"
	c.Providers.EODHD = Provider{Enabled: true, Daily: 20, Minute: 20, Timeout: 15 * time.Second}
	c.Sync.Fundamentals = FundamentalsSchedule{Cron: "0 5 * * 0", Providers: []string{"sec"}, HistoryYears: 5}
	c.Sync.Prices = Schedule{Enabled: true, Cron: "30 22 * * *", InitialDays: 365, Overlap: 14, Concurrency: 2}
	c.Sync.FX = FXSchedule{Cron: "15 16 * * 1-5", InitialDays: 365, Overlap: 14, Timeout: 45 * time.Second}
	c.Archive = Archive{Storage: "filesystem", Path: "archive", Format: "csv.gz"}
	decoder := yaml.NewDecoder(r)
	decoder.KnownFields(true)
	if err := decoder.Decode(&c); err != nil {
		return c, fmt.Errorf("invalid YAML configuration: %w", err)
	}
	if err := decoder.Decode(new(any)); err != io.EOF {
		return c, errors.New("expected exactly one YAML document")
	}
	return c, c.validate()
}

func (c Config) validate() error {
	if c.Server.Port < 1 || c.Server.Port > 65535 {
		return errors.New("invalid server.port")
	}
	if _, err := time.LoadLocation(c.Scheduler.Timezone); err != nil || c.Scheduler.Timezone == "" {
		return errors.New("invalid scheduler.timezone")
	}
	fund := c.Sync.Fundamentals
	if _, err := cron.ParseStandard(fund.Cron); err != nil || len(strings.Fields(fund.Cron)) != 5 || fund.HistoryYears < 1 || fund.HistoryYears > 20 {
		return errors.New("invalid sync.fundamentals cron or history_years (1..20)")
	}
	if len(fund.Providers) == 0 {
		return errors.New("choose sec or eodhd in sync.fundamentals.providers")
	}
	sources := map[string]bool{}
	for _, p := range fund.Providers {
		if sources[p] || (p != "sec" && p != "eodhd") || (fund.Enabled && p == "eodhd" && !c.Providers.EODHD.Enabled) {
			return errors.New("invalid, disabled or duplicate fundamentals provider")
		}
		sources[p] = true
	}
	s := c.Sync.Prices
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
	if p.Timeout <= 0 || p.Timeout > 5*time.Minute || p.Daily < 1 || p.Minute < 1 || p.Minute > 1000 {
		return errors.New("invalid EODHD timeout or limits")
	}
	a := c.Archive
	if a.Enabled {
		if a.Format != "csv.gz" {
			return errors.New("archive.format must be csv.gz")
		}
		switch a.Storage {
		case "filesystem":
			if strings.TrimSpace(a.Path) == "" {
				return errors.New("missing archive.path")
			}
		case "s3":
			if a.Bucket == "" || a.Region == "" || strings.Contains(a.Prefix, "..") {
				return errors.New("invalid S3 bucket, region or prefix")
			}
			if a.Endpoint != "" {
				u, err := url.Parse(a.Endpoint)
				if err != nil || u.Host == "" || u.User != nil || u.RawQuery != "" || u.Fragment != "" || (u.Scheme != "https" && u.Scheme != "http") {
					return errors.New("invalid S3 endpoint")
				}
			}
		default:
			return errors.New("unknown archive.storage")
		}
	}
	return nil
}
