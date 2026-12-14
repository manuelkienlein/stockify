package main

import (
	"testing"

	"stockify/market-data/internal/config"
)

func TestCommandSelection(t *testing.T) {
	c, err := config.Load("testdata/feeds.yaml")
	if err != nil {
		t.Fatal(err)
	}
	for _, test := range []struct {
		args     []string
		want     jobs
		filename string
	}{
		{[]string{"serve"}, jobs{prices: true, fx: true}, ""},
		{[]string{"sync", "--only", "fx"}, jobs{fx: true}, ""},
		{[]string{"sync", "--symbol", "AAPL.US"}, jobs{prices: true}, ""},
		{[]string{"export"}, jobs{}, "market-data.zip"},
		{[]string{"export", "--dataset", "prices"}, jobs{}, "prices.zip"},
		{[]string{"export", "--format", "csv", "--dataset", "fx"}, jobs{}, "fx-rates.csv"},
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
	for _, args := range [][]string{{"sync", "--only", "fx", "--symbol", "AAPL.US"}, {"export", "--format", "csv", "--dataset", "all"}, {"sync", "--from", "2025-03-01", "--to", "2025-02-01"}} {
		if _, err := parseArgs(args); err == nil {
			t.Error("accepted", args)
		}
	}
}
