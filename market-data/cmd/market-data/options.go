package main

import (
	"errors"
	"flag"
	"fmt"
	"os"
	"path/filepath"
	"time"

	"stockify/market-data/internal/collector"
	"stockify/market-data/internal/config"
	"stockify/market-data/internal/market"
)

type options struct {
	command, configFile string
	filter              market.Filter
	symbol, only        string
	filename, output    string
}

type jobs struct {
	prices, fx bool
}

func parseArgs(args []string) (options, error) {
	o := options{command: "serve"}
	if len(args) > 0 {
		o.command = args[0]
		args = args[1:]
	}
	flags := flag.NewFlagSet(o.command, flag.ContinueOnError)
	flags.StringVar(&o.configFile, "config", "config.yaml", "YAML configuration file")
	var format, dataset string
	switch o.command {
	case "serve", "archive", "validate-config":
	case "sync", "export":
		flags.StringVar(&o.filter.From, "from", "", "first date (YYYY-MM-DD)")
		flags.StringVar(&o.filter.To, "to", "", "last date (YYYY-MM-DD)")
		if o.command == "sync" {
			flags.StringVar(&o.symbol, "symbol", "", "only sync one EODHD symbol, e.g. AAPL.US")
			flags.StringVar(&o.only, "only", "", "prices, fx or catalog (default: all configured providers)")
		} else {
			flags.StringVar(&o.filter.ISIN, "isin", "", "only this ISIN for instruments, issuers and prices")
			flags.StringVar(&o.filter.Currency, "currency", "", "only this quote currency for FX rates")
			flags.StringVar(&dataset, "dataset", "", "all, prices, fx, instruments or organizations (default: all for ZIP, prices for CSV)")
			flags.StringVar(&format, "format", "zip", "zip or csv")
			flags.StringVar(&o.output, "output", "", "output filename")
		}
	default:
		fmt.Fprintln(os.Stderr, "Usage: market-data [serve|sync|export|archive|validate-config] [flags]")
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
	if err := o.filter.Validate(); err != nil {
		return o, err
	}
	if o.command == "sync" {
		if o.filter.To != "" && o.filter.From == "" {
			return o, errors.New("sync --to requires --from")
		}
		if o.filter.To > time.Now().UTC().Format(time.DateOnly) || o.filter.From > time.Now().UTC().Format(time.DateOnly) {
			return o, errors.New("cannot sync future dates")
		}
		if o.only == "catalog" && (o.symbol != "" || o.filter.From != "" || o.filter.To != "") {
			return o, errors.New("--only catalog reconciles the complete configuration without date or symbol filters")
		}
		if o.only != "" && o.only != "prices" && o.only != "fx" && o.only != "catalog" {
			return o, errors.New("expected --only prices, fx or catalog")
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
		switch {
		case dataset == "prices" && (format == "zip" || format == "csv") && o.filter.Currency == "":
			o.filename = "prices." + format
		case (dataset == "instruments" || dataset == "organizations") && format == "csv" && o.filter.Currency == "":
			o.filename = dataset + ".csv"
		case dataset == "fx" && format == "csv" && o.filter.ISIN == "":
			o.filename = "fx-rates.csv"
		case dataset == "all" && format == "zip":
			o.filename = "market-data.zip"
		default:
			return o, errors.New("choose prices (CSV/ZIP), fx, instruments or organizations (CSV) or all (ZIP) with matching filters")
		}
		if o.output == "" {
			o.output = o.filename
			// instruments.csv is also the default input file in the working directory.
			if dataset == "instruments" || dataset == "organizations" {
				o.output = "stockify-" + o.filename
			}
		}
	}
	return o, nil
}

func (o options) request() collector.Request {
	r := collector.Request{Symbol: o.symbol}
	if o.filter.From != "" {
		r.From, _ = market.Date(o.filter.From)
	}
	if o.filter.To != "" {
		r.To, _ = market.Date(o.filter.To)
	}
	return r
}

func (o options) jobs(c config.Config) (jobs, error) {
	prices := c.Providers.EODHD.Enabled && len(c.Instruments) > 0
	fx := c.Sync.FX.Enabled
	if o.command == "serve" {
		return jobs{prices: prices && c.Sync.Prices.Enabled, fx: fx}, nil
	}
	if o.command != "sync" || o.only == "catalog" {
		return jobs{}, nil
	}
	if o.only == "fx" {
		prices = false
	}
	if o.only == "prices" {
		fx = false
	}
	if !prices && !fx {
		return jobs{}, errors.New("no active sources for the requested sync")
	}
	if o.symbol != "" {
		for _, item := range c.Instruments {
			if item.ProviderSymbol == o.symbol {
				return jobs{prices: true}, nil
			}
		}
		return jobs{}, fmt.Errorf("unknown provider symbol %s", o.symbol)
	}
	return jobs{prices: prices, fx: fx}, nil
}

func (o options) checkOutput(instruments string) error {
	out, err := os.Stat(o.output)
	if errors.Is(err, os.ErrNotExist) {
		return nil
	}
	if err != nil {
		return err
	}
	inputs := []string{o.configFile}
	if instruments != "" {
		inputs = append(inputs, filepath.Join(filepath.Dir(o.configFile), instruments))
	}
	for _, path := range inputs {
		info, err := os.Stat(path)
		if err != nil {
			return err
		}
		if os.SameFile(out, info) {
			return fmt.Errorf("export would overwrite %s, choose another --output", path)
		}
	}
	return nil
}
