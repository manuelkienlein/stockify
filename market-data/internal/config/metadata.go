package config

import (
	"errors"
	"fmt"
	"net/url"
	"regexp"
	"strings"
	"unicode/utf8"

	"stockify/market-data/internal/market"
)

var (
	country      = regexp.MustCompile("^[A-Z]{2}$")
	sector       = regexp.MustCompile("^[A-Z][A-Z0-9_]{0,99}$")
	cik          = regexp.MustCompile("^[0-9]{1,10}$")
	expenseRatio = regexp.MustCompile(`^(?:[0-9]{1,2}(?:\.[0-9]{1,5})?|100(?:\.0{1,5})?)$`)
)

// Allow a profile to be supplied on just one listing. Conflicting definitions
// must fail before any feeds can be disabled or reassigned.
func validateMetadata(items []market.Subscription) error {
	profiles := map[string]market.Metadata{}
	issuers := map[string]market.Organization{}
	names := map[string]string{}
	for _, i := range items {
		m := i.Metadata
		if err := normalize(&m, i.Kind); err != nil {
			return fmt.Errorf("invalid metadata for %s: %w", i.ISIN, err)
		}
		if utf8.RuneCountInString(i.Name) > 200 {
			return fmt.Errorf("instrument name too long for %s", i.ISIN)
		}
		if m == (market.Metadata{}) {
			continue
		}
		o := m.Organization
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
		if prev, ok := profiles[i.ISIN]; ok && prev != m {
			return fmt.Errorf("conflicting instrument metadata for %s", i.ISIN)
		}
		profiles[i.ISIN] = m
	}
	for n := range items {
		m := profiles[items[n].ISIN]
		m.Organization = issuers[m.Organization.Name]
		items[n].Metadata = m
	}
	return nil
}

func normalize(m *market.Metadata, kind string) error {
	o := &m.Organization
	o.Name = strings.TrimSpace(o.Name)
	if *o != (market.Organization{}) && o.Name == "" {
		return errors.New("organization_name required for issuer details")
	}
	if o.SECCIK != "" {
		if !cik.MatchString(o.SECCIK) || strings.Trim(o.SECCIK, "0") == "" {
			return errors.New("invalid sec_cik")
		}
		o.SECCIK = strings.Repeat("0", 10-len(o.SECCIK)) + o.SECCIK
	}
	if (m.CountryCode != "" && !country.MatchString(m.CountryCode)) || (o.CountryCode != "" && !country.MatchString(o.CountryCode)) {
		return errors.New("country codes must have two uppercase letters")
	}
	if m.SectorCode != "" && !sector.MatchString(m.SectorCode) {
		return errors.New("invalid sector_code")
	}
	if o.Website != "" {
		u, err := url.Parse(o.Website)
		if err != nil || u.Hostname() == "" || u.User != nil || (u.Scheme != "https" && u.Scheme != "http") {
			return errors.New("invalid organization website")
		}
	}
	if utf8.RuneCountInString(o.Name) > 200 || utf8.RuneCountInString(o.IndustryName) > 100 ||
		utf8.RuneCountInString(m.Benchmark) > 200 || utf8.RuneCountInString(m.Replication) > 100 {
		return errors.New("organization name, industry, benchmark or replication too long")
	}
	if m.Benchmark != "" || m.ExpenseRatioPct != "" || m.Distribution != "" || m.Replication != "" {
		if kind != "FUND" && kind != "ETF" && kind != "BOND_ETF" {
			return errors.New("fund details require ETF, BOND_ETF or FUND")
		}
		if m.ExpenseRatioPct != "" && !expenseRatio.MatchString(m.ExpenseRatioPct) {
			return errors.New("expense_ratio_pct must be 0 to 100 with at most five decimal places")
		}
		if m.Distribution != "" && m.Distribution != "ACCUMULATING" && m.Distribution != "DISTRIBUTING" {
			return errors.New("invalid distribution")
		}
	}
	return nil
}
