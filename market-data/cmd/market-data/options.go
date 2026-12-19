package main

import (
	"errors"
	"flag"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"time"

	"stockify/market-data/internal/collector"
	"stockify/market-data/internal/config"
	"stockify/market-data/internal/jobs"
	"stockify/market-data/internal/market"
)

type options struct {
	command, configFile          string
	filter                       market.Filter
	symbol, only, provider, mode string
	filename, output             string
	dataset, input               string
	preview                      bool
}

func parseArgs(args []string) (options, error) {
	o := options{command: "serve"}
	if len(args) > 0 {
		o.command = args[0]
		args = args[1:]
	}
	flags := flag.NewFlagSet(o.command, flag.ContinueOnError)
	flags.StringVar(&o.configFile, "config", "config.yaml", "YAML configuration file")
	var format, dataset, updatedSince string
	switch o.command {
	case "serve", "validate-config":
	case "import":
		flags.StringVar(&o.input, "input", "", "CSV file, or - for stdin")
		flags.StringVar(&o.dataset, "dataset", "", "instruments, currencies, organizations, prices, splits, reports or fx_rates (defaults to file name)")
		flags.BoolVar(&o.preview, "preview", false, "validate in a rolled-back transaction")
	case "sync", "export":
		flags.StringVar(&o.filter.From, "from", "", "first date (YYYY-MM-DD)")
		flags.StringVar(&o.filter.To, "to", "", "last date (YYYY-MM-DD)")
		flags.StringVar(&o.filter.ISIN, "isin", "", "one ISIN (export, fundamentals or metadata)")
		if o.command == "sync" {
			flags.StringVar(&o.symbol, "symbol", "", "only sync one EODHD symbol, e.g. AAPL.US")
			flags.StringVar(&o.only, "only", "", "prices, fx, catalog, fundamentals or metadata")
			flags.StringVar(&o.provider, "provider", "", "sec or eodhd (with --only fundamentals or metadata)")
			flags.StringVar(&o.mode, "mode", "", "metadata only: fill_missing (default) or overwrite")
		} else {
			flags.StringVar(&updatedSince, "updated-since", "", "changes since this RFC3339 timestamp")
			flags.StringVar(&o.filter.AssetCode, "asset-code", "", "one native crypto asset, e.g. BTC")
			flags.StringVar(&o.filter.BaseCurrency, "base-currency", "", "only this base currency for FX rates")
			flags.StringVar(&o.filter.QuoteCurrency, "quote-currency", "", "only this quote currency for FX rates")
			flags.StringVar(&dataset, "dataset", "", "all, prices, fx, splits, reports, instruments or organizations (default: all for ZIP, prices for CSV)")
			flags.StringVar(&format, "format", "zip", "zip or csv")
			flags.StringVar(&o.output, "output", "", "output filename")
		}
	default:
		fmt.Fprintln(os.Stderr, "Usage: market-data [serve|sync|import|export|validate-config] [flags]")
		if o.command == "--help" || o.command == "-h" {
			return o, flag.ErrHelp
		}
		return o, errors.New("unknown command")
	}
	if err := flags.Parse(args); err != nil {
		return o, err
	}
	if flags.NArg() > 0 {
		return o, errors.New("unexpected arguments")
	}
	if o.command == "import" {
		if o.input == "" || (o.input == "-" && o.dataset == "") {
			return o, errors.New("import requires --input and, for stdin, --dataset")
		}
		if o.dataset == "" {
			o.dataset = strings.TrimSuffix(filepath.Base(o.input), ".csv")
		}
	}
	if updatedSince != "" {
		t, err := time.Parse(time.RFC3339, updatedSince)
		if err != nil {
			return o, errors.New("--updated-since requires an RFC3339 timestamp")
		}
		o.filter.UpdatedSince = &t
	}
	if err := o.filter.Validate(); err != nil {
		return o, err
	}
	if o.command == "sync" {
		if o.only == "metadata" {
			request := o.metadataRequest()
			if err := request.Normalize(time.Now()); err != nil {
				return o, err
			}
			o.mode = request.Mode
			return o, nil
		}
		if o.mode != "" {
			return o, errors.New("--mode requires --only metadata")
		}
		if o.filter.ISIN != "" && (o.only != "fundamentals" || o.symbol != "") {
			return o, errors.New("sync --isin requires --only fundamentals or metadata without --symbol")
		}
		if o.filter.To != "" && o.filter.From == "" {
			return o, errors.New("sync --to requires --from")
		}
		if o.filter.To > time.Now().UTC().Format(time.DateOnly) || o.filter.From > time.Now().UTC().Format(time.DateOnly) {
			return o, errors.New("cannot sync future dates")
		}
		if o.only == "catalog" && (o.symbol != "" || o.filter.From != "" || o.filter.To != "") {
			return o, errors.New("--only catalog initializes the database without date or symbol filters")
		}
		if o.provider != "" && (o.only != "fundamentals" || (o.provider != "sec" && o.provider != "eodhd")) {
			return o, errors.New("--provider sec or eodhd requires --only fundamentals")
		}
		if o.only == "fundamentals" {
			if o.filter.From != "" || o.filter.To != "" {
				return o, errors.New("use sync.fundamentals.history_years instead of a date filter")
			}
			return o, nil
		}
		if o.only != "" && o.only != "prices" && o.only != "fx" && o.only != "catalog" {
			return o, errors.New("expected --only prices, fx, catalog, fundamentals or metadata")
		}
		if o.symbol != "" {
			if o.only == "fx" {
				return o, errors.New("cannot combine --symbol with --only fx")
			}
			o.only = "prices"
		}
	}
	if o.command == "export" {
		if dataset == "" {
			if format == "zip" {
				dataset = "all"
			} else {
				dataset = "prices"
			}
		}
		fxFilter := o.filter.QuoteCurrency != "" || o.filter.BaseCurrency != ""
		if fxFilter && dataset != "fx" && dataset != "all" || o.filter.AssetCode != "" && (dataset == "splits" || dataset == "reports" || dataset == "fx") {
			return o, errors.New("invalid filter for this dataset")
		}
		switch {
		case dataset == "prices" && (format == "zip" || format == "csv"):
			o.filename = "prices." + format
		case (dataset == "splits" || dataset == "reports" || dataset == "instruments" || dataset == "organizations") && format == "csv":
			o.filename = dataset + ".csv"
		case dataset == "fx" && format == "csv" && o.filter.ISIN == "":
			o.filename = "fx-rates.csv"
		case dataset == "all" && format == "zip":
			o.filename = "market-data.zip"
		default:
			return o, errors.New("choose prices (CSV/ZIP), fx, splits, reports, instruments or organizations (CSV) or all (ZIP) with matching filters")
		}
		if o.output == "" {
			o.output = o.filename
			if dataset == "instruments" || dataset == "organizations" {
				o.output = "stockify-" + o.filename
			}
		}
	}
	return o, nil
}

func (o options) metadataRequest() market.SyncRequest {
	return market.SyncRequest{Dataset: "metadata", Provider: o.provider, Mode: o.mode, ISIN: o.filter.ISIN, Symbol: o.symbol, From: o.filter.From, To: o.filter.To}
}

func (o options) request() collector.Request {
	r := collector.Request{Symbol: o.symbol, ISIN: o.filter.ISIN}
	if o.filter.From != "" {
		r.From, _ = market.Date(o.filter.From)
	}
	if o.filter.To != "" {
		r.To, _ = market.Date(o.filter.To)
	}
	return r
}

func (o options) jobs(c config.Config) (jobs.Selection, error) {
	prices := c.Providers.EODHD.Enabled
	fx := c.Sync.FX.Enabled
	fund := c.Sync.Fundamentals.Enabled
	if o.command == "serve" {
		return jobs.Selection{Prices: prices && c.Sync.Prices.Enabled, FX: fx, Fundamentals: fund, Metadata: c.Sync.Metadata.Enabled}, nil
	}
	if o.command != "sync" || o.only == "catalog" || o.only == "metadata" {
		return jobs.Selection{}, nil
	}
	if o.only == "fundamentals" {
		return jobs.Selection{Fundamentals: true}, nil
	}
	fund = fund && o.only == "" && o.filter.From == ""
	if o.only == "fx" {
		prices = false
	}
	if o.only == "prices" {
		fx = false
	}
	if !prices && !fx && !fund {
		return jobs.Selection{}, errors.New("no active sources for the requested sync")
	}
	return jobs.Selection{Prices: prices, FX: fx, Fundamentals: fund}, nil
}

func (o options) initDir() string {
	return filepath.Join(filepath.Dir(o.configFile), "init")
}

func (o options) checkOutput() error {
	out, err := os.Stat(o.output)
	if errors.Is(err, os.ErrNotExist) {
		return nil
	}
	if err != nil {
		return err
	}
	inputs := []string{o.configFile, filepath.Join(o.initDir(), "instruments.csv"), filepath.Join(o.initDir(), "currencies.csv")}
	for _, path := range inputs {
		info, err := os.Stat(path)
		if errors.Is(err, os.ErrNotExist) {
			continue
		}
		if err != nil {
			return err
		}
		if os.SameFile(out, info) {
			return fmt.Errorf("export would overwrite %s, choose another --output", path)
		}
	}
	return nil
}
