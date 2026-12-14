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
