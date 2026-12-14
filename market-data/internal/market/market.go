// Package market contains the provider-independent identifiers and daily bars.
package market

import (
	"errors"
	"regexp"
	"time"
)

type Instrument struct {
	ID   int64  `json:"id"`
	ISIN string `json:"isin"`
	Name string `json:"name"`
}

type Listing struct {
	ID           int64  `json:"id"`
	InstrumentID int64  `json:"instrumentId"`
	ISIN         string `json:"isin"`
	Symbol       string `json:"symbol"`
	Exchange     string `json:"exchange"`
	Currency     string `json:"currency"`
}

type Feed struct {
	ID     int64
	Symbol string
	Last   *time.Time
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

type Quote struct {
	ListingID int64  `json:"listingId"`
	ISIN      string `json:"isin"`
	Symbol    string `json:"symbol"`
	Exchange  string `json:"exchange"`
	Currency  string `json:"currency"`
	Source    string `json:"source"`
	Price
	Updated time.Time `json:"updatedAt"`
}

type Filter struct {
	ISIN              string
	ListingID, FeedID int64
	From, To          string
	UpdatedSince      *time.Time
	Limit, Offset     int
	Latest            bool
}

var isinFormat = regexp.MustCompile("^[A-Z]{2}[A-Z0-9]{9}[0-9]$")

func ValidISIN(s string) bool { return isinFormat.MatchString(s) }

func Date(s string) (time.Time, error) {
	t, err := time.Parse(time.DateOnly, s)
	if err != nil || t.Year() < 1900 || t.Year() > 2100 {
		return time.Time{}, errors.New("expected YYYY-MM-DD between 1900 and 2100")
	}
	return t, nil
}

func (f Filter) Validate() error {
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
