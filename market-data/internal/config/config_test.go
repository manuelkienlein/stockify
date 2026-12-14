package config

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestConfiguration(t *testing.T) {
	const file = "../../cmd/market-data/testdata/feeds.yaml"
	c, err := Load(file)
	if err != nil || len(c.Instruments) != 2 || c.Instruments[0].ProviderSymbol != "AAPL.US" || len(c.Sync.FX.Currencies) != 3 {
		t.Fatal(c, err)
	}
	data, err := os.ReadFile(file)
	if err != nil {
		t.Fatal(err)
	}
	good := string(data)
	for _, bad := range []string{
		"{}", good + "\nunknown: true", good + "\n---\nx: 1", good + "\ninstruments_file: instruments.csv",
		strings.Replace(good, "UTC", "bad/zone", 1),
		strings.Replace(good, "30 22 * * *", "* *", 1),
		strings.Replace(good, "concurrency: 2", "concurrency: 0", 1),
		strings.Replace(strings.Replace(good, "storage: filesystem", "storage: s3", 1), "enabled: false", "enabled: true", 1),
		strings.Replace(good, "USD, GBP, CHF", "EUR", 1),
		strings.Replace(good, "USD, GBP, CHF", "USD, USD", 1),
		"instruments_file: ../instruments.csv",
	} {
		if _, err := decode(strings.NewReader(bad), filepath.Dir(file)); err == nil {
			t.Error("invalid configuration accepted", bad)
		}
	}
	if _, err := decode(strings.NewReader("instruments: []"), "."); err != nil {
		t.Error(err)
	}
}

func TestInstrumentCSV(t *testing.T) {
	dir := t.TempDir()
	const cfg = "instruments_file: my.csv"
	const header = "name,isin,exchange,symbol,currency,provider_symbol,provider\n"
	const row = "\"Test, Inc.\",US0378331005,XNAS,AAPL,USD,AAPL.US,eodhd\n"
	load := func(csv string) (Config, error) {
		if err := os.WriteFile(filepath.Join(dir, "my.csv"), []byte(csv), 0600); err != nil {
			t.Fatal(err)
		}
		return decode(strings.NewReader(cfg), dir)
	}
	c, err := load("\ufeff" + header + row)
	if err != nil || len(c.Instruments) != 1 || c.Instruments[0].Name != "Test, Inc." || c.Instruments[0].Kind != "STOCK" {
		t.Fatal(c, err)
	}
	withKind := "kind," + header + "ETF," + row
	c, err = load(withKind)
	if err != nil || c.Instruments[0].Kind != "ETF" {
		t.Fatal(c, err)
	}
	if _, err := load("kind," + header + "UNKNOWN," + row); err == nil {
		t.Error("accepted unknown kind")
	}
	if _, err := load(withKind + "STOCK," + strings.NewReplacer("XNAS", "XETR", "AAPL.US", "APC.XETRA").Replace(row)); err == nil {
		t.Error("accepted conflicting kinds for the same ISIN")
	}
	for _, bad := range []string{"", header, header + row + row, header + row + "ABC", header + strings.Replace(row, "XNAS", "../", 1), strings.Replace(header, "provider_symbol", "provider", 1) + row} {
		if _, err := load(bad); err == nil {
			t.Errorf("accepted %q", bad)
		}
	}
}

func TestCatalogMetadata(t *testing.T) {
	const prefix = "isin,name,kind,symbol,exchange,currency,provider,provider_symbol,"
	const row = "US0378331005,Apple,STOCK,AAPL,XNAS,USD,eodhd,AAPL.US,"
	dir := t.TempDir()
	load := func(body string) (Config, error) {
		if err := os.WriteFile(filepath.Join(dir, "items.csv"), []byte(prefix+body), 0600); err != nil {
			t.Fatal(err)
		}
		return decode(strings.NewReader("instruments_file: items.csv"), dir)
	}
	header := "organization_name,sec_cik,organization_country_code,industry_name,country_code,sector_code,description,website\n"
	details := "Apple,320193,US,Technology,US,TECHNOLOGY,\"Text, with comma\",https://www.apple.com/\n"
	other := "US0378331005,Apple,STOCK,APC,XETR,EUR,eodhd,APC.XETRA,"
	c, err := load(header + row + details + other + ",,,,,,,\n")
	if err != nil {
		t.Fatal(err)
	}
	a, b := c.Instruments[0], c.Instruments[1]
	if a.Metadata != b.Metadata || a.Organization.SECCIK != "0000320193" || a.Description != "Text, with comma" || a.Organization.CountryCode != "US" {
		t.Fatal(a, b)
	}
	share := "US0000000001,Other,STOCK,SHR,XNAS,USD,eodhd,SHR.US,"
	c, err = load(header + share + "Apple,,,,,,,\n" + row + details)
	if err != nil || c.Instruments[0].Organization != a.Organization {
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
	if err != nil || c.Instruments[0].ExpenseRatioPct != "0.12345" {
		t.Fatal(c, err)
	}
	for _, bad := range []string{"-1,ACCUMULATING", "100.001,DISTRIBUTING", "1.000001,ACCUMULATING", "0.1,OTHER", "NaN,DISTRIBUTING"} {
		if _, err := load(fund + bad + ",World,Physical\n"); err == nil {
			t.Errorf("accepted %q", bad)
		}
	}
}

func TestInlineProfiles(t *testing.T) {
	const input = `instruments:
  - isin: US0378331005
    symbol: AAPL
    exchange: XNAS
    name: Apple
    currency: USD
    provider: eodhd
    provider_symbol: AAPL.US
    country_code: US
    organization: {name: Apple Inc., sec_cik: "320193", country_code: US}
`
	c, err := decode(strings.NewReader(input), ".")
	if err != nil || c.Instruments[0].Organization.SECCIK != "0000320193" || c.Instruments[0].CountryCode != "US" {
		t.Fatal(c, err)
	}
}
