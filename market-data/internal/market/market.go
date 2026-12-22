// Package market contains the provider-independent identifiers and daily bars.
package market

import (
	"errors"
	"regexp"
	"time"

	"github.com/shopspring/decimal"
)

// An issuer may have multiple share classes. Its headquarters and description
// are independent of the instrument's domicile and product description.
type Organization struct {
	ID           int64  `json:"id,omitempty"`
	Name         string `json:"name"`
	SECCIK       string `json:"secCik,omitempty"`
	CountryCode  string `json:"countryCode,omitempty"`
	IndustryName string `json:"industryName,omitempty"`
	Description  string `json:"description,omitempty"`
	Website      string `json:"website,omitempty"`
}

type Metadata struct {
	InstrumentFields
	Organization Organization `json:"organization,omitzero"`
}

type InstrumentFields struct {
	WKN             string `json:"wkn,omitempty"`
	Ticker          string `json:"ticker,omitempty"`
	CountryCode     string `json:"countryCode,omitempty"`
	SectorCode      string `json:"sectorCode,omitempty"`
	Description     string `json:"description,omitempty"`
	Benchmark       string `json:"benchmark,omitempty"`
	ExpenseRatioPct string `json:"expenseRatioPct,omitempty"`
	Distribution    string `json:"distribution,omitempty"`
	Replication     string `json:"replication,omitempty"`
}

type Instrument struct {
	AssetCode string `json:"assetCode,omitempty"`
	Metadata
	Fundamentals []ProviderMapping `json:"fundamentals"`
	ID           int64             `json:"id"`
	ISIN         string            `json:"isin,omitempty"`
	Name         string            `json:"name"`
	Kind         string            `json:"kind"`
}

type ProviderMapping struct {
	Interval       string     `json:"interval,omitempty"`
	LastAttempt    *time.Time `json:"lastAttemptAt,omitempty"`
	LastSuccess    *time.Time `json:"lastSuccessAt,omitempty"`
	NextSync       *time.Time `json:"nextSyncAt,omitempty"`
	Failures       int        `json:"consecutiveFailures,omitempty"`
	Provider       string     `json:"provider"`
	ProviderSymbol string     `json:"providerSymbol,omitempty"`
	Enabled        bool       `json:"enabled"`
}

type Listing struct {
	AssetCode    string            `json:"assetCode,omitempty"`
	Feeds        []ProviderMapping `json:"feeds"`
	ID           int64             `json:"id"`
	InstrumentID int64             `json:"instrumentId"`
	ISIN         string            `json:"isin,omitempty"`
	Symbol       string            `json:"symbol"`
	Exchange     string            `json:"exchange"`
	Currency     string            `json:"currency"`
}

// Subscription describes an instrument with an optional listing and provider.
type Subscription struct {
	Interval  string `json:"interval"`
	AssetCode string `json:"assetCode,omitempty"`
	Metadata
	ISIN           string `json:"isin"`
	Name           string `json:"name"`
	Kind           string `json:"kind"`
	Symbol         string `json:"symbol"`
	Exchange       string `json:"mic"`
	Currency       string `json:"currency"`
	Provider       string `json:"provider"`
	ProviderSymbol string `json:"provider_symbol"`
}

type Feed struct {
	LastAttempt  *time.Time
	LastClose    string
	SplitChecked *time.Time
	SplitOnly    bool
	RefreshFirst bool
	ISIN         string
	ID           int64
	Symbol       string
	Last         *time.Time
}

// Prices are decimal strings throughout the HTTP and file formats.
// Empty optional values mean "unknown", distinct from a volume of zero.
type Price struct {
	Date          string `json:"date"`
	Open          string `json:"open,omitempty"`
	High          string `json:"high,omitempty"`
	Low           string `json:"low,omitempty"`
	Close         string `json:"close"`
	AdjustedClose string `json:"adjustedClose,omitempty"`
	Volume        string `json:"volume,omitempty"`
}

// ValidRange checks the optional OHLC group after decimal validation.
func (p Price) ValidRange() bool {
	if p.Open == "" && p.Low == "" && p.High == "" {
		return true
	}
	low, err := decimal.NewFromString(p.Low)
	if err != nil {
		return false
	}
	high, err := decimal.NewFromString(p.High)
	if err != nil {
		return false
	}
	for _, v := range []string{p.Open, p.Close} {
		d, err := decimal.NewFromString(v)
		if err != nil || low.GreaterThan(d) || high.LessThan(d) {
			return false
		}
	}
	return true
}

type Quote struct {
	FeedID             int64     `json:"-"`
	SourceUpdated      time.Time `json:"sourceUpdatedAt"`
	SplitAdjustedClose string    `json:"splitAdjustedClose,omitempty"`
	AssetCode          string    `json:"assetCode,omitempty"`
	ListingID          int64     `json:"listingId"`
	ISIN               string    `json:"isin,omitempty"`
	Symbol             string    `json:"symbol"`
	Exchange           string    `json:"exchange"`
	Currency           string    `json:"currency"`
	Source             string    `json:"-"`
	Price
	Updated time.Time `json:"updatedAt"`
}

// Position contains the last emitted row's complete ordering key. A zero
// position starts at the beginning, including for unpaginated file exports.
type Position struct {
	Date     string `json:"date"`
	FeedID   int64  `json:"feed,omitempty"`
	ISIN     string `json:"isin,omitempty"`
	Source   string `json:"source,omitempty"`
	Year     int    `json:"year,omitempty"`
	Period   string `json:"period,omitempty"`
	Currency string `json:"currency,omitempty"`
	Base     string `json:"base,omitempty"`
	Quote    string `json:"quote,omitempty"`
}

type Filter struct {
	Selection                *ExportSelection `json:"-"`
	AssetCode, BaseCurrency  string
	QuoteCurrency            string
	ISIN                     string
	ListingID                int64
	From, To                 string
	UpdatedSince             *time.Time
	Limit                    int
	Provider, ProviderSymbol string
	InstrumentID             int64
	After                    Position
	Latest                   bool
	CatalogOnly              bool // Combined ZIP files must be self-contained.
	RawOnly                  bool // The CSV contract exports actions separately from traded prices.
}

var isinFormat = regexp.MustCompile("^[A-Z]{2}[A-Z0-9]{9}[0-9]$")

var assetCodeFormat = regexp.MustCompile("^[A-Z0-9][A-Z0-9.-]{0,15}$")

func InstrumentKey(isin, assetCode string) string {
	if assetCode != "" {
		return "crypto:" + assetCode
	}
	return isin
}

func (f Filter) InstrumentKey() string { return InstrumentKey(f.ISIN, f.AssetCode) }

func ValidAssetCode(code string) bool { return assetCodeFormat.MatchString(code) }

func ValidISIN(s string) bool { return isinFormat.MatchString(s) }

func Date(s string) (time.Time, error) {
	t, err := time.Parse(time.DateOnly, s)
	if err != nil || t.Year() < 1900 || t.Year() > 2100 {
		return time.Time{}, errors.New("expected YYYY-MM-DD between 1900 and 2100")
	}
	return t, nil
}

func (f Filter) Validate() error {
	if f.AssetCode != "" && (!ValidAssetCode(f.AssetCode) || f.ISIN != "") {
		return errors.New("expected either a crypto asset code or ISIN")
	}
	if f.BaseCurrency != "" && (!ValidCurrency(f.BaseCurrency) || f.BaseCurrency == f.QuoteCurrency) {
		return errors.New("invalid base currency")
	}
	if f.QuoteCurrency != "" && !ValidCurrency(f.QuoteCurrency) {
		return errors.New("invalid quote currency")
	}
	if f.ISIN != "" && !ValidISIN(f.ISIN) {
		return errors.New("invalid ISIN")
	}
	for _, s := range []string{f.From, f.To} {
		if s != "" {
			if _, err := Date(s); err != nil {
				return err
			}
		}
	}
	if f.From != "" && f.To != "" && f.From > f.To {
		return errors.New("from must not be after to")
	}
	return nil
}

var (
	ErrDailyLimit = errors.New("EODHD daily limit reached")
	ErrBlocked    = errors.New("EODHD has paused requests")
)

// Rate is the number of quote currency units for one unit of the base.
type Rate struct {
	Base    string    `json:"baseCurrency"`
	Quote   string    `json:"quoteCurrency"`
	Date    string    `json:"date"`
	Rate    string    `json:"rate"`
	Source  string    `json:"provider"`
	Updated time.Time `json:"updatedAt"`
}

var currencyCode = regexp.MustCompile("^[A-Z]{3}$")

func ValidCurrency(code string) bool { return currencyCode.MatchString(code) }
