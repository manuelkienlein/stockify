package market

import (
	"errors"
	"strings"
	"time"
)

// ExportSelection uses portable identifiers, never database IDs from a particular server.
type ExportSelection struct {
	All          bool       `json:"all"`
	Dataset      string     `json:"dataset"`
	Instruments  []string   `json:"instruments"`
	Pairs        []string   `json:"pairs"`
	Currencies   []string   `json:"currencies"`
	UpdatedSince *time.Time `json:"updatedSince,omitempty"`
}

func (s ExportSelection) Validate() error {
	n := len(s.Instruments) + len(s.Pairs) + len(s.Currencies)
	if s.All != (n == 0) {
		return errors.New("choose all or a non-empty selection")
	}
	for _, key := range s.Instruments {
		if !ValidISIN(key) && !(strings.HasPrefix(key, "crypto:") && ValidAssetCode(strings.TrimPrefix(key, "crypto:"))) {
			return errors.New("invalid instrument key")
		}
	}
	for _, pair := range s.Pairs {
		base, quote, ok := strings.Cut(pair, "/")
		if !ok || !ValidCurrency(base) || !ValidCurrency(quote) || base == quote {
			return errors.New("invalid currency pair")
		}
	}
	for _, code := range s.Currencies {
		if !ValidCurrency(code) {
			return errors.New("invalid currency")
		}
	}
	switch s.Dataset {
	case "ALL":
	case "CATALOG":
		if len(s.Pairs) > 0 {
			return errors.New("catalog does not include FX rates")
		}
	case "FX":
		if len(s.Instruments)+len(s.Currencies) > 0 {
			return errors.New("choose currency pairs only")
		}
	case "PRICES", "SPLITS", "REPORTS":
		if len(s.Pairs)+len(s.Currencies) > 0 {
			return errors.New("choose instruments only")
		}
	default:
		return errors.New("unknown dataset")
	}
	return nil
}

// NULL means unrestricted. An empty string represents the empty set to string_to_array.
func (f Filter) Scope(dataset string) any {
	s := f.Selection
	if s == nil {
		return nil
	}
	if s.Dataset != "ALL" && dataset != s.Dataset && !(dataset == "SPLITS" && s.Dataset == "PRICES") &&
		!(dataset == "CATALOG" && s.Dataset != "FX") {
		return ""
	}
	if s.All {
		return nil
	}
	if dataset == "FX" {
		return strings.Join(s.Pairs, ",")
	}
	return strings.Join(s.Instruments, ",")
}

// SyncQuote describes the stored close, which may be on a different listing
// than the one used for the instrument's reference currency.
type SyncQuote struct {
	Close     string    `json:"close"`
	Date      string    `json:"date"`
	Currency  string    `json:"currency"`
	Exchange  string    `json:"exchange"`
	Source    string    `json:"source"`
	UpdatedAt time.Time `json:"updatedAt"`
}

type SyncInstrument struct {
	ID             int64      `json:"id"`
	Key            string     `json:"key"`
	Name           string     `json:"name"`
	Kind           string     `json:"kind"`
	Symbol         string     `json:"symbol"`
	Currency       string     `json:"currency"`
	WKN            string     `json:"wkn,omitempty"`
	OrganizationID *int64     `json:"organizationId,omitempty"`
	Exchange       string     `json:"exchange,omitempty"`
	ActiveFeeds    int        `json:"activeFeeds"`
	LastPriceSync  *time.Time `json:"lastPriceSync,omitempty"`
	LatestQuote    *SyncQuote `json:"latestQuote,omitempty"`
}

type SyncPair struct {
	Pair   string `json:"pair"`
	Date   string `json:"date"`
	Rate   string `json:"rate"`
	Source string `json:"source"`
}
type SyncCatalog struct {
	Instruments []SyncInstrument `json:"instruments"`
	Pairs       []SyncPair       `json:"pairs"`
	Currencies  []Currency       `json:"currencies"`
}
