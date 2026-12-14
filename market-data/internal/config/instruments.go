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

// Validate the complete file before the caller can reconcile the database.
// A truncated or empty file must never silently disable every feed.
func loadInstruments(path string) ([]market.Subscription, error) {
	f, err := os.Open(path)
	if err != nil {
		return nil, err
	}
	defer f.Close()
	rows := csv.NewReader(f)
	header, err := rows.Read()
	if err != nil {
		return nil, fmt.Errorf("%s: missing CSV header: %w", path, err)
	}
	fields := []string{"isin", "name", "symbol", "exchange", "currency", "provider", "provider_symbol"}
	columns := map[string]int{}
	for i, k := range header {
		columns[strings.TrimSpace(strings.TrimPrefix(k, "\ufeff"))] = i
	}
	for _, k := range fields {
		if _, ok := columns[k]; !ok {
			return nil, fmt.Errorf("%s: missing CSV column %q", path, k)
		}
	}
	kindColumn, hasKind := columns["kind"]
	if hasKind {
		fields = append(fields, "kind")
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
		for i, s := range record {
			if !utf8.ValidString(s) || strings.ContainsRune(s, 0) {
				return nil, fmt.Errorf("%s: invalid text in record %d", path, len(items)+2)
			}
			record[i] = strings.TrimSpace(s)
		}
		get := func(key string) string { return record[columns[key]] }
		item := market.Subscription{
			ISIN: get("isin"), Name: get("name"), Symbol: get("symbol"),
			Exchange: get("exchange"), Currency: get("currency"),
			Provider: get("provider"), ProviderSymbol: get("provider_symbol"),
		}
		if hasKind {
			item.Kind = record[kindColumn]
		}
		items = append(items, item)
	}
	if len(items) == 0 {
		return nil, fmt.Errorf("%s: empty instrument list, use instruments: [] to disable all", path)
	}
	return items, nil
}
