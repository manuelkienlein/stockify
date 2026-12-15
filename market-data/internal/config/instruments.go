package config

import (
	"encoding/csv"
	"errors"
	"fmt"
	"io"
	"os"
	"strings"
	"unicode/utf8"

	"stockify/market-data/internal/market"
)

// A header without records starts an empty catalog for API-only setup.
func loadInstruments(path string) ([]market.Subscription, error) {
	f, err := os.Open(path)
	if err != nil {
		return nil, err
	}
	defer f.Close()
	return ReadInstruments(f, path, 0)
}

func ReadInstruments(f io.Reader, path string, limit int) ([]market.Subscription, error) {
	rows := csv.NewReader(f)
	header, err := rows.Read()
	if err != nil {
		return nil, fmt.Errorf("%s: missing CSV header: %w", path, err)
	}
	fields := []string{"isin"}
	columns := map[string]int{}
	for i, k := range header {
		columns[strings.TrimSpace(strings.TrimPrefix(k, "\ufeff"))] = i
	}
	for _, group := range [][]string{{"symbol", "exchange", "currency"}, {"provider", "provider_symbol"}} {
		for _, name := range group {
			if _, ok := columns[name]; ok {
				fields = append(fields, group...)
				break
			}
		}
	}
	for _, k := range fields {
		if _, ok := columns[k]; !ok {
			return nil, fmt.Errorf("%s: missing CSV column %q", path, k)
		}
	}
	for _, optional := range []string{
		"name", "kind", "price_enabled", "price_interval", "organization_name", "sec_cik", "organization_country_code", "industry_name",
		"organization_description", "website", "country_code", "sector_code", "description",
		"benchmark", "expense_ratio_pct", "distribution", "replication",
	} {
		if _, ok := columns[optional]; ok {
			fields = append(fields, optional)
		}
	}
	if len(header) != len(fields) {
		return nil, fmt.Errorf("%s: unexpected or duplicate column", path)
	}
	var items []market.Subscription
	for {
		record, err := rows.Read()
		if errors.Is(err, io.EOF) {
			break
		}
		if err != nil {
			return nil, fmt.Errorf("%s: %w", path, err)
		}
		if limit > 0 && len(items) >= limit {
			return nil, fmt.Errorf("more than %d records", limit)
		}
		for i, s := range record {
			if !utf8.ValidString(s) || strings.ContainsRune(s, 0) {
				return nil, fmt.Errorf("%s: invalid text in record %d", path, len(items)+2)
			}
			record[i] = strings.TrimSpace(s)
		}
		get := func(key string) string {
			if index, ok := columns[key]; ok {
				return record[index]
			}
			return ""
		}
		enabled := get("price_enabled")
		if enabled != "" && (get("provider_symbol") == "" || enabled != "false" && enabled != "true") {
			return nil, fmt.Errorf("%s: price_enabled requires true or false and a provider symbol", path)
		}
		interval := strings.ToUpper(get("price_interval"))
		if interval != "" && (!market.ValidInterval(interval) || get("provider_symbol") == "" || enabled != "" && (enabled == "false") != (interval == "DISABLED")) {
			return nil, fmt.Errorf("%s: invalid or conflicting price_interval at record %d", path, len(items)+2)
		}
		item := market.Subscription{
			Interval:      interval,
			PriceDisabled: enabled == "false" || interval == "DISABLED",
			ISIN:          get("isin"), Name: get("name"), Kind: get("kind"), Symbol: get("symbol"),
			Exchange: get("exchange"), Currency: get("currency"),
			Provider: get("provider"), ProviderSymbol: get("provider_symbol"),
			Metadata: market.Metadata{
				Organization: market.Organization{
					Name: get("organization_name"), SECCIK: get("sec_cik"), CountryCode: get("organization_country_code"),
					IndustryName: get("industry_name"), Description: get("organization_description"), Website: get("website"),
				},
				InstrumentFields: market.InstrumentFields{CountryCode: get("country_code"), SectorCode: get("sector_code"), Description: get("description"),
					Benchmark: get("benchmark"), ExpenseRatioPct: get("expense_ratio_pct"),
					Distribution: get("distribution"), Replication: get("replication")},
			},
		}
		items = append(items, item)
	}
	return items, validateInstruments(items)
}

func validateInstruments(items []market.Subscription) error {
	seen := map[string]bool{}
	type identity struct{ name, kind string }
	instruments := map[string]identity{}
	for n := range items {
		i := &items[n]
		if i.Kind == "CRYPTO" && i.ISIN == "" {
			i.AssetCode = i.Symbol
		}
		key := market.InstrumentKey(i.ISIN, i.AssetCode)
		input := market.InstrumentInput{AssetCode: i.AssetCode, ISIN: i.ISIN, Name: i.Name, Kind: i.Kind, InstrumentFields: i.InstrumentFields}
		if err := input.Normalize(); err != nil {
			return fmt.Errorf("instruments.csv record %d: %w", n+2, err)
		}
		i.Kind = input.Kind
		current := identity{i.Name, i.Kind}
		if previous, ok := instruments[key]; ok && previous != current {
			return fmt.Errorf("conflicting names or kinds for %s", key)
		}
		instruments[key] = current
		source := market.SourceInput{ProviderSymbol: i.ProviderSymbol}
		if (i.Provider != "" || i.ProviderSymbol != "") && !source.Valid(i.Provider) {
			return fmt.Errorf("invalid price mapping at instruments.csv record %d", n+2)
		}
		listing := market.ListingInput{Symbol: i.Symbol, Exchange: i.Exchange, Currency: i.Currency}
		if (listing != (market.ListingInput{}) || i.Provider != "") && listing.Validate() != nil {
			return fmt.Errorf("invalid listing at instruments.csv record %d", n+2)
		}
		listingKey := key + "/" + i.Exchange + "/" + i.Symbol + "/" + i.Currency
		if seen[listingKey] || (i.ProviderSymbol != "" && seen[i.ProviderSymbol]) {
			return fmt.Errorf("duplicate listing or provider symbol at instruments.csv record %d", n+2)
		}
		seen[listingKey] = true
		if i.ProviderSymbol != "" {
			seen[i.ProviderSymbol] = true
		}
	}
	return validateMetadata(items)
}
