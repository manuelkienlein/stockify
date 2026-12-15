package export

import (
	"archive/zip"
	"context"
	"encoding/csv"
	"io"
	"maps"
	"slices"

	"stockify/market-data/internal/market"
)

// Keep only the referenced issuers, currencies and venues in memory. Instrument and price
// rows are streamed and use the same filter as their associated reference data.
type references struct {
	issuers    map[string]market.Organization
	venues     map[string]bool
	currencies map[string]bool
}

func (r *references) collect(i market.Subscription) {
	if r != nil && i.Organization.Name != "" {
		r.issuers[i.Organization.Name] = i.Organization
	}
}

func writeInstruments(ctx context.Context, w io.Writer, db Source, f market.Filter, refs *references) error {
	out := csv.NewWriter(w)
	if err := out.Write([]string{"isin", "symbol", "name", "kind", "currency", "organization_name", "sec_cik", "country_code", "sector_code", "description", "benchmark", "expense_ratio_pct", "distribution", "replication", "eodhd_symbol", "eodhd_currency"}); err != nil {
		return err
	}
	err := db.Catalog(ctx, f, func(i market.Subscription) error {
		refs.collect(i)
		if refs != nil {
			refs.currencies[i.Currency] = true
		}
		currency := ""
		if i.ProviderSymbol != "" {
			currency = i.Currency
		}
		return out.Write([]string{i.ISIN, i.Symbol, i.Name, i.Kind, i.Currency, i.Organization.Name, i.Organization.SECCIK,
			i.CountryCode, i.SectorCode, i.Description, i.Benchmark, i.ExpenseRatioPct, i.Distribution, i.Replication, i.ProviderSymbol, currency})
	})
	if err != nil {
		return err
	}
	out.Flush()
	return out.Error()
}

func (r *references) writeOrganizations(w io.Writer) error {
	out := csv.NewWriter(w)
	if err := out.Write([]string{"organization_name", "sec_cik", "country_code", "industry_name", "description"}); err != nil {
		return err
	}
	for _, name := range slices.Sorted(maps.Keys(r.issuers)) {
		o := r.issuers[name]
		if err := out.Write([]string{o.Name, o.SECCIK, o.CountryCode, o.IndustryName, o.Description}); err != nil {
			return err
		}
	}
	out.Flush()
	return out.Error()
}

func (r *references) writeZip(z *zip.Writer, b *budget, currencies []market.Currency) error {
	entry, err := z.Create("stockify-data/currencies.csv")
	if err != nil {
		return err
	}
	b.w = entry
	out := csv.NewWriter(b)
	if err := out.Write([]string{"currency_code", "currency_name", "symbol"}); err != nil {
		return err
	}
	for _, c := range currencies {
		if !r.currencies[c.Code] {
			continue
		}
		name := c.Name
		if name == "" {
			name = c.Code
		}
		if err := out.Write([]string{c.Code, name, ""}); err != nil {
			return err
		}
	}
	out.Flush()
	if err := out.Error(); err != nil {
		return err
	}

	if len(r.issuers) > 0 {
		entry, err := z.Create("stockify-data/organizations.csv")
		if err != nil {
			return err
		}
		b.w = entry
		if err := r.writeOrganizations(b); err != nil {
			return err
		}
	}
	if len(r.venues) > 0 {
		entry, err := z.Create("stockify-data/exchanges.csv")
		if err != nil {
			return err
		}
		b.w = entry
		out := csv.NewWriter(b)
		if err := out.Write([]string{"venue", "venue_name", "mic"}); err != nil {
			return err
		}
		for _, mic := range slices.Sorted(maps.Keys(r.venues)) {
			if err := out.Write([]string{mic, "", mic}); err != nil {
				return err
			}
		}
		out.Flush()
		return out.Error()
	}
	return nil
}
