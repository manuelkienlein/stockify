package config

import (
	"fmt"

	"stockify/market-data/internal/market"
)

// Allow a profile to be supplied on just one listing. Conflicting definitions
// must fail before seeding the database.
func validateMetadata(items []market.Subscription) error {
	profiles := map[string]market.Metadata{}
	issuers := map[string]market.Organization{}
	names := map[string]string{}
	wkns := map[string]string{}
	for _, i := range items {
		key := market.InstrumentKey(i.ISIN, i.AssetCode)
		m := i.Metadata
		if m.WKN != "" {
			if prev := wkns[m.WKN]; prev != "" && prev != key {
				return fmt.Errorf("conflicting instruments for WKN %s", m.WKN)
			}
			wkns[m.WKN] = key
		}
		if err := m.Organization.Normalize(); err != nil {
			return fmt.Errorf("invalid metadata for %s: %w", key, err)
		}
		if m == (market.Metadata{}) {
			continue
		}
		o := m.Organization
		if i.AssetCode != "" && o.Name != "" {
			return fmt.Errorf("%s cannot have an issuer", key)
		}
		if o.Name != "" {
			if o.SECCIK != "" {
				if prev := names[o.SECCIK]; prev != "" && prev != o.Name {
					return fmt.Errorf("conflicting organizations for SEC CIK %s", o.SECCIK)
				}
				names[o.SECCIK] = o.Name
			}
			if prev, ok := issuers[o.Name]; ok && prev != o {
				if o == (market.Organization{Name: o.Name}) {
					o = prev
				} else if prev != (market.Organization{Name: o.Name}) {
					return fmt.Errorf("conflicting organization data for %s", o.Name)
				}
			}
			issuers[o.Name] = o
			m.Organization = market.Organization{Name: o.Name}
		}
		if prev, ok := profiles[key]; ok && prev != m {
			return fmt.Errorf("conflicting instrument metadata for %s", key)
		}
		profiles[key] = m
	}
	for n := range items {
		m := profiles[market.InstrumentKey(items[n].ISIN, items[n].AssetCode)]
		m.Organization = issuers[m.Organization.Name]
		items[n].Metadata = m
	}
	return nil
}
