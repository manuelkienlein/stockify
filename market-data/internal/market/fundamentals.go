package market

import (
	"errors"
	"strings"
	"time"

	"github.com/shopspring/decimal"
)

// Profile contains only the fields supplied by external stock data providers.
type Profile struct {
	Name         string       `json:"name,omitempty"`
	CountryCode  string       `json:"countryCode,omitempty"`
	SectorCode   string       `json:"sectorCode,omitempty"`
	Organization Organization `json:"organization,omitzero"`
}

type Target struct {
	InstrumentID int64
	Item         Subscription
}

type Fundamentals struct {
	Profile Profile
	Reports []Report
}

type Report struct {
	ISIN            string    `json:"isin"`
	Source          string    `json:"source"`
	FiscalYear      int       `json:"fiscalYear"`
	FiscalPeriod    string    `json:"fiscalPeriod"`
	PeriodStart     string    `json:"periodStart,omitempty"`
	PeriodEnd       string    `json:"periodEnd"`
	PublishedOn     string    `json:"publishedOn,omitempty"`
	Currency        string    `json:"currency"`
	Revenue         string    `json:"revenue,omitempty"`
	OperatingIncome string    `json:"operatingIncome,omitempty"`
	NetIncome       string    `json:"netIncome,omitempty"`
	TotalAssets     string    `json:"totalAssets,omitempty"`
	FreeCashFlow    string    `json:"freeCashFlow,omitempty"`
	EPS             string    `json:"eps,omitempty"`
	Updated         time.Time `json:"updatedAt,omitzero"`
}

func (r Report) Empty() bool {
	return r.Revenue == "" && r.OperatingIncome == "" && r.NetIncome == "" && r.TotalAssets == "" && r.FreeCashFlow == "" && r.EPS == ""
}

// Keep Stockify's numeric(38,18) range. Never decode financial data through a float.
func Amount(raw string, nonnegative bool) (string, error) {
	raw = strings.TrimSpace(raw)
	if raw == "" || raw == "null" {
		return "", nil
	}
	invalid := errors.New("invalid financial amount")
	if len(raw) > 80 {
		return "", invalid
	}
	d, err := decimal.NewFromString(raw)
	if err != nil || d.Exponent() < -100 || d.Exponent() > 20 || (nonnegative && d.IsNegative()) || !d.Equal(d.Truncate(18)) || d.Abs().GreaterThanOrEqual(decimal.New(1, 20)) {
		return "", invalid
	}
	return d.String(), nil
}

func CIK(raw string) string {
	raw = strings.TrimSpace(raw)
	if len(raw) > 10 || strings.Trim(raw, "0") == "" || strings.Trim(raw, "0123456789") != "" {
		return ""
	}
	return strings.Repeat("0", 10-len(raw)) + raw
}
