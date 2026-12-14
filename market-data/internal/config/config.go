// Package config reads public configuration. Secrets only come from the environment.
package config

import (
	"errors"
	"fmt"
	"io"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"time"

	"github.com/robfig/cron/v3"
	"go.yaml.in/yaml/v3"
	"stockify/market-data/internal/market"
)

type Config struct {
	Server    struct{ Port int }
	Scheduler struct{ Timezone string }
	Providers struct{ EODHD Provider }
	Sync      struct {
		Prices Schedule
		FX     FXSchedule
	}
	InstrumentsFile string `yaml:"instruments_file"`
	Archive         Archive
	Instruments     []market.Subscription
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
	Currencies  []string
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
	return decode(file, filepath.Dir(path))
}

func decode(r io.Reader, dir string) (Config, error) {
	var c Config
	c.Server.Port = 8080
	c.Scheduler.Timezone = "UTC"
	c.Providers.EODHD = Provider{Enabled: true, Daily: 20, Minute: 20, Timeout: 15 * time.Second}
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
	if c.InstrumentsFile != "" {
		if c.Instruments != nil {
			return c, errors.New("choose either instruments_file or inline instruments")
		}
		if !filepath.IsLocal(c.InstrumentsFile) {
			return c, errors.New("instruments_file must be relative to the YAML directory")
		}
		items, err := loadInstruments(filepath.Join(dir, c.InstrumentsFile))
		if err != nil {
			return c, err
		}
		c.Instruments = items
	}
	for n := range c.Instruments {
		if c.Instruments[n].Kind == "" {
			c.Instruments[n].Kind = "STOCK"
		}
	}
	if err := c.validate(); err != nil {
		return c, err
	}
	return c, validateMetadata(c.Instruments)
}

var (
	symbol         = regexp.MustCompile("^[A-Z0-9][A-Z0-9._-]{0,39}$")
	providerSymbol = regexp.MustCompile("^[A-Z0-9][A-Z0-9._-]{0,40}[.][A-Z0-9]{1,10}$")
	mic            = regexp.MustCompile("^[A-Z0-9]{4}$")
	currency       = regexp.MustCompile("^[A-Z]{3}$")
)

func (c Config) validate() error {
	if c.Server.Port < 1 || c.Server.Port > 65535 {
		return errors.New("invalid server.port")
	}
	if _, err := time.LoadLocation(c.Scheduler.Timezone); err != nil || c.Scheduler.Timezone == "" {
		return errors.New("invalid scheduler.timezone")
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
	if fx.Enabled && len(fx.Currencies) == 0 || len(fx.Currencies) > 50 {
		return errors.New("configure 1 to 50 sync.fx.currencies")
	}
	codes := map[string]bool{}
	for _, code := range fx.Currencies {
		if !market.ValidForeignCurrency(code) || codes[code] {
			return fmt.Errorf("invalid or duplicate sync.fx currency %q", code)
		}
		codes[code] = true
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
	if c.Instruments == nil {
		return errors.New("set instruments_file or use instruments: [] to disable all feeds")
	}
	seen := map[string]bool{}
	instruments := map[string]market.Instrument{}
	for n, i := range c.Instruments {
		if !market.ValidISIN(i.ISIN) || strings.TrimSpace(i.Name) == "" || !mic.MatchString(i.Exchange) || !currency.MatchString(i.Currency) || !symbol.MatchString(i.Symbol) || i.Provider != "eodhd" || !providerSymbol.MatchString(i.ProviderSymbol) {
			return fmt.Errorf("invalid instruments[%d], check ISIN, name, symbol, MIC, currency and EODHD mapping", n)
		}
		switch i.Kind {
		case "STOCK", "ETF", "BOND_ETF", "FUND", "ETC", "CRYPTO":
		default:
			return fmt.Errorf("invalid kind for %s: %q", i.ISIN, i.Kind)
		}
		instrument := market.Instrument{ISIN: i.ISIN, Name: i.Name, Kind: i.Kind}
		if previous, ok := instruments[i.ISIN]; ok && previous != instrument {
			return fmt.Errorf("conflicting names or kinds for %s", i.ISIN)
		}
		instruments[i.ISIN] = instrument
		key := i.ISIN + "/" + i.Exchange + "/" + i.Symbol + "/" + i.Currency
		if seen[key] || seen[i.ProviderSymbol] {
			return fmt.Errorf("duplicate listing or provider symbol at instruments[%d]", n)
		}
		seen[key], seen[i.ProviderSymbol] = true, true
	}
	return nil
}
