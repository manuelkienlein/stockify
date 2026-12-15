package config

import (
	"encoding/csv"
	"fmt"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"unicode/utf8"

	"stockify/market-data/internal/market"
)

// Keep filesystem access separate from loading operational settings. Once the
// database is initialized, neither startup nor any job needs the CSVs.
func LoadSeed(dir string, includeInstruments bool) (market.Seed, error) {
	var seed market.Seed
	var err error
	seed.Currencies, err = loadCurrencies(filepath.Join(dir, "currencies.csv"))
	if err == nil && includeInstruments {
		seed.Instruments, err = loadInstruments(filepath.Join(dir, "instruments.csv"))
	}
	return seed, err
}

func loadCurrencies(path string) ([]market.Currency, error) {
	f, err := os.Open(path)
	if err != nil {
		return nil, err
	}
	defer f.Close()
	records, err := csv.NewReader(f).ReadAll()
	if err != nil {
		return nil, fmt.Errorf("%s: %w", path, err)
	}
	if len(records) == 0 {
		return nil, fmt.Errorf("%s: missing header", path)
	}
	records[0][0] = strings.TrimPrefix(records[0][0], "\ufeff")
	if !slices.Equal(records[0], []string{"code", "name", "fx_enabled"}) {
		return nil, fmt.Errorf("%s: expected code,name,fx_enabled", path)
	}
	seen := map[string]bool{}
	var result []market.Currency
	enabled := 0
	for n, row := range records[1:] {
		flag := strings.TrimSpace(row[2])
		c := market.Currency{Code: strings.TrimSpace(row[0]), Name: strings.TrimSpace(row[1]), FXEnabled: flag == "true"}
		if (flag != "true" && flag != "false") || seen[c.Code] || !utf8.ValidString(c.Name) || strings.ContainsRune(c.Name, 0) || c.Validate() != nil {
			return nil, fmt.Errorf("%s: invalid or duplicate currency at record %d", path, n+2)
		}
		seen[c.Code] = true
		if c.FXEnabled {
			enabled++
		}
		result = append(result, c)
	}
	if enabled > market.MaxFXCurrencies {
		return nil, fmt.Errorf("%s: at most %d active currencies", path, market.MaxFXCurrencies)
	}
	return result, nil
}
