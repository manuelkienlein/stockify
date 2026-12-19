package market

import (
	"errors"
	"net/url"
	"regexp"
	"strings"
	"unicode/utf8"
)

var (
	wkn     = regexp.MustCompile("^[A-Z0-9]{6}$")
	country = regexp.MustCompile("^[A-Z]{2}$")
	sector  = regexp.MustCompile("^[A-Z][A-Z0-9_]{0,99}$")

	expenseRatio = regexp.MustCompile(`^(?:[0-9]{1,2}(?:\.[0-9]{1,5})?|100(?:\.0{1,5})?)$`)
)

func (o *Organization) Normalize() error {
	o.Name = strings.TrimSpace(o.Name)
	if *o != (Organization{}) && o.Name == "" {
		return errors.New("organization_name required for issuer details")
	}
	if o.SECCIK != "" {
		o.SECCIK = CIK(o.SECCIK)
		if o.SECCIK == "" {
			return errors.New("invalid sec_cik")
		}
	}
	if o.CountryCode != "" && !country.MatchString(o.CountryCode) {
		return errors.New("country codes must have two uppercase letters")
	}
	if o.Website != "" {
		u, err := url.Parse(o.Website)
		if err != nil || u.Hostname() == "" || u.User != nil || (u.Scheme != "https" && u.Scheme != "http") {
			return errors.New("invalid organization website")
		}
	}
	if utf8.RuneCountInString(o.Name) > 200 || utf8.RuneCountInString(o.IndustryName) > 100 {
		return errors.New("organization name or industry too long")
	}
	return nil
}

func (m InstrumentFields) Validate(kind string) error {
	if m.WKN != "" && !wkn.MatchString(m.WKN) {
		return errors.New("expected a six-character WKN (A-Z, 0-9)")
	}
	if m.Ticker != "" && !symbol.MatchString(m.Ticker) {
		return errors.New("invalid ticker")
	}
	if m.CountryCode != "" && !country.MatchString(m.CountryCode) {
		return errors.New("invalid country code")
	}
	if m.SectorCode != "" && !sector.MatchString(m.SectorCode) {
		return errors.New("invalid sector code")
	}
	if utf8.RuneCountInString(m.Benchmark) > 200 || utf8.RuneCountInString(m.Replication) > 100 {
		return errors.New("benchmark or replication too long")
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

type InstrumentInput struct {
	AssetCode string `json:"assetCode,omitempty"`
	InstrumentFields
	ISIN           string `json:"isin"`
	Name           string `json:"name"`
	Kind           string `json:"kind"`
	OrganizationID int64  `json:"organizationId"`
}

func (i *InstrumentInput) Normalize() error {
	if i.Kind == "CRYPTO" && i.ISIN == "" {
		if i.WKN != "" {
			return errors.New("WKN requires a security with an ISIN")
		}
		if !ValidAssetCode(i.AssetCode) || i.OrganizationID != 0 {
			return errors.New("crypto requires an assetCode and no issuer")
		}
	} else if !ValidISIN(i.ISIN) || i.AssetCode != "" || i.OrganizationID < 0 {
		return errors.New("invalid ISIN or organizationId")
	}
	i.Name = strings.TrimSpace(i.Name)
	if utf8.RuneCountInString(i.Name) > 200 {
		return errors.New("instrument name too long")
	}
	if i.Kind == "" {
		i.Kind = "STOCK"
	}
	if !ValidKind(i.Kind) {
		return errors.New("invalid instrument kind")
	}
	return i.InstrumentFields.Validate(i.Kind)
}

func ValidKind(kind string) bool {
	switch kind {
	case "STOCK", "ETF", "BOND_ETF", "FUND", "ETC", "CRYPTO":
		return true
	}
	return false
}

func ValidInterval(value string) bool {
	switch value {
	case "DAILY", "WEEKLY", "MONTHLY", "MANUAL", "DISABLED":
		return true
	}
	return false
}

type CatalogFilter struct {
	InstrumentID  int64
	Key           string
	ID            int64
	Search, Kind  string
	WKN, Ticker   string
	Enabled       *bool
	Limit, Offset int
}

type ListingInput struct {
	InstrumentID int64  `json:"instrumentId"`
	Symbol       string `json:"symbol"`
	Exchange     string `json:"exchange"`
	Currency     string `json:"currency"`
}

var (
	symbol         = regexp.MustCompile("^[A-Z0-9][A-Z0-9._-]{0,39}$")
	providerSymbol = regexp.MustCompile("^[A-Z0-9][A-Z0-9._-]{0,40}[.][A-Z0-9]{1,10}$")
	mic            = regexp.MustCompile("^[A-Z0-9]{4}$")
)

func ValidListingFilter(ticker, exchange string) bool {
	return (ticker == "" || symbol.MatchString(ticker)) && (exchange == "" || mic.MatchString(exchange))
}

func (l ListingInput) Validate() error {
	if !mic.MatchString(l.Exchange) || !ValidCurrency(l.Currency) || !symbol.MatchString(l.Symbol) {
		return errors.New("invalid symbol, MIC or currency")
	}
	return nil
}

// A source can be configured independently of the listing or instrument.
type SourceInput struct {
	Interval       string `json:"interval,omitempty"`
	ProviderSymbol string `json:"providerSymbol"`
	Enabled        *bool  `json:"enabled,omitempty"`
}

func (s SourceInput) Valid(provider string) bool {
	return provider == "eodhd" && providerSymbol.MatchString(s.ProviderSymbol)
}

// An EODHD crypto pair identifies the asset and its quote currency explicitly.
// A stock exchange suffix alone cannot establish the trading currency.
func (s SourceInput) ValidPrice(provider, asset, currency string) bool {
	if !s.Valid(provider) || s.Enabled != nil || (s.Interval != "" && !ValidInterval(s.Interval)) {
		return false
	}
	if asset != "" || strings.HasSuffix(s.ProviderSymbol, ".CC") {
		return asset != "" && s.ProviderSymbol == asset+"-"+currency+".CC"
	}
	return true
}

const MaxFXCurrencies = 50

type Currency struct {
	Code      string `json:"code"`
	Name      string `json:"name,omitempty"`
	FXEnabled bool   `json:"fxEnabled"`
}

func (c Currency) Validate() error {
	if !ValidCurrency(c.Code) || utf8.RuneCountInString(c.Name) > 100 {
		return errors.New("expected a three-letter currency code and at most 100 characters for name")
	}
	if c.FXEnabled && c.Code == "EUR" {
		return errors.New("EUR is the ECB base currency")
	}
	return nil
}

type Seed struct {
	Instruments []Subscription
	Currencies  []Currency
}

var (
	ErrBusy     = errors.New("another market data operation is running")
	ErrNotFound = errors.New("catalog entry not found")
	ErrConflict = errors.New("catalog conflict")
	ErrInvalid  = errors.New("invalid catalog entry")
)
