package eodhd

import (
	"cmp"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"time"

	"stockify/market-data/internal/market"
)

// General and both financial periods share one billable request.
func (c *Client) Fundamentals(ctx context.Context, item market.Subscription, today time.Time, years int) (market.Fundamentals, error) {
	q := url.Values{"filter": {"General,Financials"}}
	b, err := c.get(ctx, "v1.1/fundamentals/"+url.PathEscape(item.ProviderSymbol), q, 10, 32<<20)
	if err != nil {
		return market.Fundamentals{}, err
	}
	return parseFundamentals(b, item, today, years)
}

type general struct {
	Code, Name, ISIN, CountryISO, Sector, GicSector, Industry, Description, WebURL, FiscalYearEnd string
	CIK                                                                                           json.RawMessage
}
type statement struct {
	Currency          string `json:"currency_symbol"`
	Yearly, Quarterly json.RawMessage
}
type entry struct {
	Date                                                                string
	Filed                                                               string `json:"filing_date"`
	Currency                                                            string `json:"currency_symbol"`
	TotalRevenue, OperatingIncome, NetIncome, TotalAssets, FreeCashFlow json.RawMessage
}

var sectors = map[string]string{
	"Information Technology": "TECHNOLOGY", "Technology": "TECHNOLOGY", "Health Care": "HEALTH_CARE", "Healthcare": "HEALTH_CARE",
	"Consumer Cyclical": "CONSUMER_DISCRETIONARY", "Consumer Discretionary": "CONSUMER_DISCRETIONARY",
	"Consumer Defensive": "CONSUMER_STAPLES", "Consumer Staples": "CONSUMER_STAPLES",
	"Real Estate": "REAL_ESTATE", "Communication Services": "COMMUNICATION_SERVICES", "Financial Services": "FINANCIALS",
	"Financials": "FINANCIALS", "Industrials": "INDUSTRIALS", "Basic Materials": "MATERIALS", "Materials": "MATERIALS", "Energy": "ENERGY", "Utilities": "UTILITIES",
}
var codePattern = regexp.MustCompile("^[A-Z]{3}$")
var errFundamentals = errors.New("invalid EODHD fundamentals response")

func parseFundamentals(b []byte, item market.Subscription, today time.Time, years int) (market.Fundamentals, error) {
	var data struct {
		General    general
		Financials map[string]statement
	}
	if json.Unmarshal(b, &data) != nil {
		return market.Fundamentals{}, errFundamentals
	}
	g := data.General
	profile, err := g.profile(item)
	if err != nil {
		return market.Fundamentals{}, err
	}
	type key struct{ end, period, currency string }
	rows := map[key]*market.Report{}
	earliest := today.AddDate(-years, 0, 0).Format(time.DateOnly)
	month, _ := time.Parse("January", g.FiscalYearEnd)
	for _, section := range []string{"Income_Statement", "Balance_Sheet", "Cash_Flow"} {
		s := data.Financials[section]
		for _, annual := range []bool{true, false} {
			raw := s.Quarterly
			if annual {
				raw = s.Yearly
			}
			if len(raw) == 0 || string(raw) == "[]" || string(raw) == "null" {
				continue
			}
			var entries map[string]entry
			if json.Unmarshal(raw, &entries) != nil {
				return market.Fundamentals{}, errFundamentals
			}
			for date, e := range entries {
				end, err := market.Date(date)
				if err != nil || (e.Date != "" && e.Date != date) {
					return market.Fundamentals{}, errFundamentals
				}
				if date < earliest || end.After(today) {
					continue
				}
				if e.Filed != "" && e.Filed != "0000-00-00" {
					filed, err := market.Date(e.Filed)
					if err != nil || filed.Before(end) || filed.After(today) {
						continue
					}
				} else {
					e.Filed = ""
				}
				currency := cmp.Or(e.Currency, s.Currency)
				if !codePattern.MatchString(currency) {
					return market.Fundamentals{}, errFundamentals
				}
				year, period := end.Year(), "FY"
				if !annual {
					year, period = quarter(end, month)
					if period == "" {
						continue
					}
				}
				k := key{date, period, currency}
				if rows[k] == nil {
					rows[k] = &market.Report{FiscalYear: year, FiscalPeriod: period, PeriodEnd: date, Currency: currency, Source: "EODHD." + item.ProviderSymbol}
				}
				r := rows[k]
				r.PublishedOn = max(r.PublishedOn, e.Filed)
				set := func(dst *string, raw json.RawMessage, positive bool) {
					if err == nil {
						*dst, err = market.Amount(strings.Trim(string(raw), "\""), positive)
					}
				}
				switch section {
				case "Income_Statement":
					set(&r.Revenue, e.TotalRevenue, true)
					set(&r.OperatingIncome, e.OperatingIncome, false)
					set(&r.NetIncome, e.NetIncome, false)
				case "Balance_Sheet":
					set(&r.TotalAssets, e.TotalAssets, true)
				case "Cash_Flow":
					set(&r.FreeCashFlow, e.FreeCashFlow, false)
				}
				if err != nil {
					return market.Fundamentals{}, errFundamentals
				}
			}
		}
	}
	out := market.Fundamentals{Profile: profile}
	seen := map[string]bool{}
	for _, r := range rows {
		if r.Empty() {
			continue
		}
		id := fmt.Sprint(r.FiscalYear, r.FiscalPeriod, r.Currency)
		if seen[id] {
			return market.Fundamentals{}, errors.New("ambiguous EODHD reporting period")
		}
		seen[id] = true
		out.Reports = append(out.Reports, *r)
	}
	return out, nil
}

// Match fiscal month ends, allowing for 52/53 week calendars. Never assume
// December when the company has not provided a fiscal year end.
func quarter(end, fiscalMonth time.Time) (int, string) {
	if fiscalMonth.IsZero() {
		return 0, ""
	}
	for year := end.Year() - 1; year <= end.Year()+1; year++ {
		for q := 1; q <= 4; q++ {
			target := time.Date(year, fiscalMonth.Month()+1-time.Month((4-q)*3), 0, 0, 0, 0, 0, time.UTC)
			if end.Sub(target).Abs() <= 20*24*time.Hour {
				return year, "Q" + strconv.Itoa(q)
			}
		}
	}
	return 0, ""
}

func (c *Client) Metadata(ctx context.Context, item market.Subscription) (market.Profile, error) {
	b, err := c.get(ctx, "v1.1/fundamentals/"+url.PathEscape(item.ProviderSymbol), url.Values{"filter": {"General"}}, 10, 4<<20)
	if err != nil {
		return market.Profile{}, err
	}
	// A single-section response can be either wrapped or returned directly.
	var data struct{ General *general }
	if json.Unmarshal(b, &data) != nil {
		return market.Profile{}, errFundamentals
	}
	if data.General != nil {
		return data.General.profile(item)
	}
	var g general
	if json.Unmarshal(b, &g) != nil {
		return market.Profile{}, errFundamentals
	}
	return g.profile(item)
}

func (g general) profile(item market.Subscription) (market.Profile, error) {
	if g.ISIN != "" && g.ISIN != item.ISIN {
		return market.Profile{}, errors.New("EODHD ISIN mismatch")
	}
	if g.ISIN == "" && (g.Code == "" || !strings.HasPrefix(item.ProviderSymbol, g.Code+".")) {
		return market.Profile{}, errors.New("unverified EODHD symbol")
	}
	cik := market.CIK(strings.Trim(string(g.CIK), "\""))
	if item.Organization.SECCIK != "" && cik != "" && item.Organization.SECCIK != cik {
		return market.Profile{}, errors.New("EODHD CIK mismatch")
	}
	name := strings.TrimSpace(g.Name)
	if name == "" {
		return market.Profile{}, errFundamentals
	}
	website := ""
	if u, err := url.Parse(g.WebURL); err == nil && u.Hostname() != "" && u.User == nil && (u.Scheme == "http" || u.Scheme == "https") {
		website = u.String()
	}
	country := strings.ToUpper(g.CountryISO)
	if len(country) != 2 {
		country = ""
	}
	profile := market.Profile{Name: name, CountryCode: country, SectorCode: cmp.Or(sectors[g.GicSector], sectors[g.Sector]),
		Organization: market.Organization{Name: name, SECCIK: cik, CountryCode: country, IndustryName: g.Industry, Description: g.Description, Website: website}}
	return profile, nil
}
