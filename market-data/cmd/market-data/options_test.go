package main

import (
	"os"
	"path/filepath"
	"testing"

	"stockify/market-data/internal/config"
	"stockify/market-data/internal/jobs"
)

func TestCommandSelection(t *testing.T) {
	var c config.Config
	c.Providers.EODHD.Enabled = true
	c.Sync.Prices.Enabled = true
	c.Sync.FX.Enabled = true
	for _, test := range []struct {
		args     []string
		want     jobs.Selection
		filename string
	}{
		{[]string{"serve"}, jobs.Selection{Prices: true, FX: true}, ""},
		{[]string{"sync", "--only", "fx"}, jobs.Selection{FX: true}, ""},
		{[]string{"sync", "--only", "catalog"}, jobs.Selection{}, ""},
		{[]string{"export", "--format", "csv", "--dataset", "instruments"}, jobs.Selection{}, "instruments.csv"},
		{[]string{"export", "--format", "csv", "--dataset", "organizations"}, jobs.Selection{}, "organizations.csv"},
		{[]string{"sync", "--symbol", "AAPL.US"}, jobs.Selection{Prices: true}, ""},
		{[]string{"export"}, jobs.Selection{}, "market-data.zip"},
		{[]string{"export", "--dataset", "prices"}, jobs.Selection{}, "prices.zip"},
		{[]string{"export", "--format", "csv", "--dataset", "splits"}, jobs.Selection{}, "splits.csv"},
		{[]string{"export", "--format", "csv", "--dataset", "fx"}, jobs.Selection{}, "fx-rates.csv"},
	} {
		o, err := parseArgs(test.args)
		if err != nil {
			t.Fatal(err)
		}
		if o.configFile != "config.yaml" {
			t.Errorf("%v: unexpected default configuration path %q", test.args, o.configFile)
		}
		result, err := o.jobs(c)
		if err != nil || result != test.want || o.filename != test.filename {
			t.Error(test.args, result, o.filename, err)
		}
	}
	for _, args := range [][]string{
		{"sync", "--only", "catalog", "--symbol", "AAPL.US"},
		{"sync", "--only", "catalog", "--from", "2020-01-01"},
		{"export", "--format", "csv", "--dataset", "instruments", "--currency", "EUR"},
		{"sync", "--only", "fx", "--symbol", "AAPL.US"},
		{"export", "--format", "csv", "--dataset", "prices", "--quote-currency", "USD"},
		{"export", "--format", "csv", "--dataset", "fx", "--asset-code", "BTC"},
		{"export", "--base-currency", "USD", "--quote-currency", "USD"},
		{"export", "--format", "csv", "--dataset", "all"},
		{"sync", "--from", "2025-03-01", "--to", "2025-02-01"},
	} {
		if _, err := parseArgs(args); err == nil {
			t.Error("accepted", args)
		}
	}
}

func TestExplicitExportFilters(t *testing.T) {
	options, err := parseArgs([]string{"export", "--asset-code", "BTC", "--base-currency", "EUR", "--quote-currency", "USD"})
	if err != nil || options.filter.BaseCurrency != "EUR" || options.filter.QuoteCurrency != "USD" || options.filter.AssetCode != "BTC" {
		t.Fatal(options, err)
	}
}

func TestCatalogExportProtectsInputs(t *testing.T) {
	dir := t.TempDir()
	o, err := parseArgs([]string{"export", "--dataset", "instruments", "--format", "csv", "--config", filepath.Join(dir, "config.yaml")})
	if err != nil || o.output != "stockify-instruments.csv" {
		t.Fatal(o, err)
	}
	if err := os.Mkdir(o.initDir(), 0700); err != nil {
		t.Fatal(err)
	}
	for _, file := range []string{"config.yaml", "init/instruments.csv", "init/currencies.csv"} {
		o.output = filepath.Join(dir, file)
		if err := os.WriteFile(o.output, []byte("input"), 0600); err != nil {
			t.Fatal(err)
		}
		if err := o.checkOutput(); err == nil {
			t.Fatal("overwriting " + file)
		}
	}
	o.output = filepath.Join(dir, "output.csv")
	if err := o.checkOutput(); err != nil {
		t.Fatal(err)
	}
}

func TestMetadataOptions(t *testing.T) {
	o, err := parseArgs([]string{"sync", "--only", "metadata", "--provider", "eodhd", "--isin", "US0231351067"})
	if err != nil || o.metadataRequest().Mode != "fill_missing" || o.metadataRequest().ISIN != "US0231351067" {
		t.Fatal(o, err)
	}
	for _, args := range [][]string{{"sync", "--only", "metadata"}, {"sync", "--only", "metadata", "--provider", "sec", "--mode", "replace"}, {"sync", "--only", "prices", "--mode", "overwrite"}} {
		if _, err := parseArgs(args); err == nil {
			t.Fatal(args)
		}
	}
}

func TestMetadataScheduledOnlyByServe(t *testing.T) {
	var c config.Config
	c.Sync.Metadata.Enabled = true
	c.Sync.Metadata.Providers = []string{"eodhd", "sec"}
	c.Sync.Metadata.Mode = "overwrite"
	selected, err := (options{command: "serve"}).jobs(c)
	if err != nil || !selected.Metadata {
		t.Fatal(selected, err)
	}
	service := jobs.Service{Config: c}
	list := service.Requests(selected, (options{}).request(), "cron")
	if len(list) != 2 {
		t.Fatal(list)
	}
	for i, j := range list {
		if j.Request.Dataset != "metadata" || j.Request.Provider != c.Sync.Metadata.Providers[i] || j.Request.Mode != "overwrite" || j.Origin != "cron" {
			t.Fatal(j)
		}
	}
	c.Sync.Metadata.Enabled = false
	selected, err = (options{command: "serve"}).jobs(c)
	if err != nil || selected.Metadata {
		t.Fatal(selected, err)
	}
}
