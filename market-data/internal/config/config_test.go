package config

import (
	"os"
	"path/filepath"
	"strings"
	"testing"

	"stockify/market-data/internal/market"
)

func TestConfiguration(t *testing.T) {
	c, err := decode(strings.NewReader("sync: {fx: {enabled: true}}"))
	if err != nil || !c.Sync.FX.Enabled || !c.Providers.EODHD.Enabled || c.Scheduler.Timezone != "UTC" {
		t.Fatal(c, err)
	}
	for _, bad := range []string{
		"unknown: true", "{}\n---\nx: 1", "instruments_file: instruments.csv",
		"scheduler: {timezone: bad/zone}", "scheduler: {catch_up_max_age: 59s}", "scheduler: {catch_up_max_age: 169h}",
		"sync: {prices: {cron: '* *'}}",
		"sync: {prices: {concurrency: 0}}",
		"archive: {enabled: false}",
		"sync: {fx: {currencies: [USD]}}", "instruments: []",
	} {
		if _, err := decode(strings.NewReader(bad)); err == nil {
			t.Error("invalid configuration accepted", bad)
		}
	}
	for _, bad := range []string{"providers: [other]", "providers: []", "providers: [sec, sec]", "history_years: 0", "history_years: 21", "cron: invalid"} {
		if _, err := decode(strings.NewReader("sync:\n  fundamentals:\n    " + bad)); err == nil {
			t.Errorf("accepted %q", bad)
		}
	}
	if _, err := decode(strings.NewReader("{}")); err != nil {
		t.Error(err)
	}
}

func TestInstrumentCSV(t *testing.T) {
	dir := t.TempDir()

	const header = "name,isin,exchange,symbol,currency,provider_symbol,provider\n"
	const row = "\"Test, Inc.\",US0378331005,XNAS,AAPL,USD,AAPL.US,eodhd\n"
	load := func(csv string) ([]market.Subscription, error) {
		if err := os.WriteFile(filepath.Join(dir, "my.csv"), []byte(csv), 0600); err != nil {
			t.Fatal(err)
		}
		return loadInstruments(filepath.Join(dir, "my.csv"))
	}
	c, err := load("\ufeff" + header + row)
	if err != nil || len(c) != 1 || c[0].Name != "Test, Inc." || c[0].Kind != "STOCK" {
		t.Fatal(c, err)
	}
	issuerOnly := "isin,name,organization_name,sec_cik\nUS0231351067,Example,Issuer,1018724\n"
	if items, err := load(issuerOnly); err != nil || len(items) != 1 || items[0].Organization.SECCIK != "0001018724" || items[0].Symbol != "" {
		t.Fatal(items, err)
	}
	plain := "isin,symbol,exchange,currency\nUS0378331005,AAPL,XNAS,USD\nUS0231351067,AMZN,XNAS,USD\nDE0000000123,,,\n"
	if items, err := load(plain); err != nil || len(items) != 3 || items[0].Provider != "" || items[2].Symbol != "" {
		t.Fatal(items, err)
	}
	for _, mapping := range []string{"AAPL.US,", ",eodhd", "AAPL.US,unknown"} {
		if _, err := load(header + strings.Replace(row, "AAPL.US,eodhd", mapping, 1)); err == nil {
			t.Error("accepted incomplete mapping", mapping)
		}
	}
	if _, err := load(strings.Replace(plain, "AAPL,XNAS", "AAPL,", 1)); err == nil {
		t.Error("accepted partial listing")
	}
	withKind := "kind," + header + "ETF," + row
	c, err = load(withKind)
	if err != nil || c[0].Kind != "ETF" {
		t.Fatal(c, err)
	}
	if _, err := load("kind," + header + "UNKNOWN," + row); err == nil {
		t.Error("accepted unknown kind")
	}
	if _, err := load(withKind + "STOCK," + strings.NewReplacer("XNAS", "XETR", "AAPL.US", "APC.XETRA").Replace(row)); err == nil {
		t.Error("accepted conflicting kinds for the same ISIN")
	}
	for _, bad := range []string{"", header + row + row, header + row + "ABC", header + strings.Replace(row, "XNAS", "../", 1), strings.Replace(header, "provider_symbol", "provider", 1) + row} {
		if _, err := load(bad); err == nil {
			t.Errorf("accepted %q", bad)
		}
	}
}

func TestCatalogMetadata(t *testing.T) {
	const prefix = "isin,name,kind,symbol,exchange,currency,provider,provider_symbol,"
	const row = "US0378331005,Apple,STOCK,AAPL,XNAS,USD,eodhd,AAPL.US,"
	dir := t.TempDir()
	load := func(body string) ([]market.Subscription, error) {
		if err := os.WriteFile(filepath.Join(dir, "items.csv"), []byte(prefix+body), 0600); err != nil {
			t.Fatal(err)
		}
		return loadInstruments(filepath.Join(dir, "items.csv"))
	}
	header := "organization_name,sec_cik,organization_country_code,industry_name,country_code,sector_code,description,website\n"
	details := "Apple,320193,US,Technology,US,TECHNOLOGY,\"Text, with comma\",https://www.apple.com/\n"
	other := "US0378331005,Apple,STOCK,APC,XETR,EUR,eodhd,APC.XETRA,"
	c, err := load(header + row + details + other + ",,,,,,,\n")
	if err != nil {
		t.Fatal(err)
	}
	a, b := c[0], c[1]
	if a.Metadata != b.Metadata || a.Organization.SECCIK != "0000320193" || a.Description != "Text, with comma" || a.Organization.CountryCode != "US" {
		t.Fatal(a, b)
	}
	share := "US0000000001,Other,STOCK,SHR,XNAS,USD,eodhd,SHR.US,"
	c, err = load(header + share + "Apple,,,,,,,\n" + row + details)
	if err != nil || c[0].Organization != a.Organization {
		t.Fatal(c, err)
	}
	for _, bad := range []string{
		"sec_cik\n" + row + "320193\n",
		"organization_name,sec_cik\n" + row + "Apple,0000\n",
		"organization_name,sec_cik\n" + row + "Apple,ABC\n",
		"organization_name,sec_cik\n" + row + "Apple,12345678901\n",
		"organization_name,website\n" + row + "Apple,javascript:alert(1)\n",
		"sector_code\n" + row + "TECH-NO\n",
		"country_code\n" + row + "USA\n",
		"benchmark\n" + row + "World\n",
		header + row + details + other + strings.Replace(details, "TECHNOLOGY", "OTHER", 1),
		header + row + details + share + strings.Replace(details, "Apple,", "Another,", 1),
		header + row + details + share + strings.Replace(details, "320193", "123", 1),
		"country_code,country_code\n" + row + "US,US\n",
	} {
		if _, err := load(bad); err == nil {
			t.Errorf("accepted %q", bad)
		}
	}
	fund := "expense_ratio_pct,distribution,benchmark,replication\n" + strings.Replace(row, "STOCK", "ETF", 1)
	c, err = load(fund + "0.12345,ACCUMULATING,World,Physical\n")
	if err != nil || c[0].ExpenseRatioPct != "0.12345" {
		t.Fatal(c, err)
	}
	for _, bad := range []string{"-1,ACCUMULATING", "100.001,DISTRIBUTING", "1.000001,ACCUMULATING", "0.1,OTHER", "NaN,DISTRIBUTING"} {
		if _, err := load(fund + bad + ",World,Physical\n"); err == nil {
			t.Errorf("accepted %q", bad)
		}
	}
}

func TestSeedFiles(t *testing.T) {
	dir := t.TempDir()
	write := func(file, data string) {
		t.Helper()
		if err := os.WriteFile(filepath.Join(dir, file), []byte(data), 0600); err != nil {
			t.Fatal(err)
		}
	}
	write("config.yaml", "sync: {fx: {enabled: true}}")
	if _, err := Load(filepath.Join(dir, "config.yaml")); err != nil {
		t.Fatal("settings require CSVs", err)
	}
	const header = "code,name,fx_enabled\n"
	write("currencies.csv", header+"EUR,Euro,false\nGBP,Pound,true\n")
	if _, err := LoadSeed(dir, true); err == nil {
		t.Fatal("missing instrument file")
	}
	seed, err := LoadSeed(dir, false)
	if err != nil || len(seed.Currencies) != 2 || !seed.Currencies[1].FXEnabled {
		t.Fatal(seed, err)
	}
	write("instruments.csv", "isin,symbol,exchange,currency,provider,provider_symbol\n")
	if seed, err = LoadSeed(dir, true); err != nil || len(seed.Instruments) != 0 {
		t.Fatal(seed, err)
	}
	for _, bad := range []string{"", "code,name\n", header + "EUR,Euro,true", header + "USD,Dollar,yes", header + "UK,Pound,false", header + "GBP,,true\nGBP,,false"} {
		write("currencies.csv", bad)
		if _, err := LoadSeed(dir, true); err == nil {
			t.Errorf("accepted %q", bad)
		}
	}
}

func TestDefaultCryptoPriceFeeds(t *testing.T) {
	items, err := loadInstruments("../../init/instruments.csv")
	if err != nil {
		t.Fatal(err)
	}
	want := map[string]string{"BTC": "BTC-USD.CC", "ETH": "ETH-USD.CC"}
	for _, item := range items {
		if _, ok := want[item.AssetCode]; !ok {
			continue
		}
		if item.ISIN != "" || item.Kind != "CRYPTO" || item.Symbol != item.AssetCode || item.Currency != "USD" ||
			item.Exchange != "XOFF" || item.Provider != "eodhd" || item.Interval == "DISABLED" || item.ProviderSymbol != want[item.AssetCode] {
			t.Fatalf("unexpected crypto listing: %+v", item)
		}
		delete(want, item.AssetCode)
	}
	if len(want) != 0 {
		t.Fatal("missing", want)
	}
}

func TestCryptoListingsCanDisablePrices(t *testing.T) {
	const csv = "isin,name,kind,symbol,exchange,currency,provider,provider_symbol,price_interval\n,Bitcoin,CRYPTO,BTC,XOFF,USD,eodhd,BTC-USD.CC,DISABLED\n"
	items, err := ReadInstruments(strings.NewReader(csv), "test", 0)
	if err != nil || len(items) != 1 || items[0].Interval != "DISABLED" {
		t.Fatal(items, err)
	}
}

func TestStockRequiresISIN(t *testing.T) {
	if _, err := ReadInstruments(strings.NewReader("isin,name,kind,symbol,exchange,currency\n,Share,STOCK,BTC,XNAS,USD\n"), "test", 0); err == nil {
		t.Error("accepted a stock without an ISIN")
	}
}

func TestInstrumentIdentifiersCSV(t *testing.T) {
	const header = "isin,wkn,ticker,name,symbol,exchange,currency\n"
	const first = "US0378331005,001ABC,EX.A,Example,EX,XNAS,USD\n"
	const second = "US0378331005,,,Example,EX2,XETR,EUR\n"
	items, err := ReadInstruments(strings.NewReader(header+first+second), "instruments", 0)
	if err != nil || len(items) != 2 {
		t.Fatal(items, err)
	}
	for _, item := range items {
		if item.WKN != "001ABC" || item.Ticker != "EX.A" {
			t.Fatal("lost identifier across listings", item)
		}
	}
	for _, invalid := range []string{
		strings.Replace(first, "001ABC", "123", 1),
		strings.Replace(first, "EX.A", "BAD/NAME", 1),
		first + strings.Replace(second, ",,,", ",001ABD,EX.A,", 1),
		first + strings.Replace(first, "US0378331005", "US0231351067", 1),
	} {
		if _, err := ReadInstruments(strings.NewReader(header+invalid), "instruments", 0); err == nil {
			t.Errorf("accepted invalid identifiers: %s", invalid)
		}
	}
}
