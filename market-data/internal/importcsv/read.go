// Package importcsv validates explicit uploads independently of the startup seed.
package importcsv

import (
	"bytes"
	"encoding/csv"
	"errors"
	"fmt"
	"io"
	"strconv"
	"strings"
	"unicode/utf8"

	"github.com/shopspring/decimal"

	"stockify/market-data/internal/config"
	"stockify/market-data/internal/market"
)

const MaxBytes = 16 << 20
const maxRows = 50000

var ErrTooLarge = errors.New("CSV exceeds 16 MiB")

type schema struct{ required, optional string }

var formats = map[string]schema{
	"organizations": {"organization_name", "sec_cik country_code industry_name description website"},
	"prices":        {"quote_date currency close_price", "isin asset_code venue listing_symbol symbol open_price high_price low_price adjusted_close volume source"},
	"fx_rates":      {"rate_date", "base_currency quote_currency rate currency eur_per_unit source"},
	"reports":       {"isin fiscal_year fiscal_period period_end currency", "period_start published_on source revenue operating_income net_income total_assets free_cash_flow eps"},
}

func Read(dataset string, src io.Reader) (market.Import, error) {
	b := market.Import{Dataset: dataset}
	data, err := io.ReadAll(io.LimitReader(src, MaxBytes+1))
	if err != nil {
		return b, err
	}
	if len(data) > MaxBytes {
		return b, ErrTooLarge
	}
	if !utf8.Valid(data) || bytes.IndexByte(data, 0) >= 0 {
		return b, errors.New("expected UTF-8 CSV without NUL bytes")
	}
	in := bytes.NewReader(bytes.TrimPrefix(data, []byte("\ufeff")))
	switch dataset {
	case "instruments":
		b.Instruments, err = config.ReadInstruments(in, "instruments.csv", maxRows)
		return b, err
	case "currencies":
		b.Currencies, err = config.ReadCurrencies(in, "currencies.csv")
		return b, err
	}
	spec, ok := formats[dataset]
	if !ok {
		return b, errors.New("expected instruments, organizations, currencies, prices, fx_rates or reports")
	}
	r := csv.NewReader(in)
	header, err := r.Read()
	if err != nil {
		return b, errors.New("missing CSV header")
	}
	allowed := map[string]bool{}
	for _, k := range strings.Fields(spec.required + " " + spec.optional) {
		allowed[k] = true
	}
	for n, key := range header {
		key = strings.TrimSpace(key)
		if !allowed[key] {
			return b, fmt.Errorf("unknown or duplicate column %q", key)
		}
		delete(allowed, key)
		header[n] = key
	}
	for _, key := range strings.Fields(spec.required) {
		if allowed[key] {
			return b, fmt.Errorf("missing column %s", key)
		}
	}
	seen := map[string]bool{}
	storedRates := map[string]bool{}
	for n := 2; ; n++ {
		values, err := r.Read()
		if errors.Is(err, io.EOF) {
			return b, nil
		}
		if err != nil {
			return b, err
		}
		if n > maxRows+1 {
			return b, fmt.Errorf("more than %d records", maxRows)
		}
		row := make(record, len(header))
		for j, k := range header {
			row[k] = strings.TrimSpace(values[j])
		}
		for _, k := range strings.Fields(spec.required) {
			if row[k] == "" {
				return b, fmt.Errorf("record %d: missing %s", n, k)
			}
		}
		key, err := row.add(&b)
		if err != nil {
			return b, fmt.Errorf("record %d: %w", n, err)
		}
		if dataset == "fx_rates" {
			r := b.Rates[len(b.Rates)-1]
			stored := r.Base + r.Quote + r.Date
			if storedRates[stored] {
				return b, fmt.Errorf("record %d: duplicate exchange rate", n)
			}
			storedRates[stored] = true
		}
		if seen[key] {
			return b, fmt.Errorf("record %d: duplicate entry", n)
		}
		seen[key] = true
	}
}

type record map[string]string

func (r record) add(b *market.Import) (string, error) {
	if r["source"] != "" && r["source"] != "MANUAL" {
		return "", errors.New("only MANUAL observations can be imported")
	}
	if b.Dataset == "organizations" {
		o := market.Organization{Name: r["organization_name"], SECCIK: r["sec_cik"], CountryCode: r["country_code"], IndustryName: r["industry_name"], Description: r["description"], Website: r["website"]}
		if err := o.Normalize(); err != nil {
			return "", err
		}
		b.Organizations = append(b.Organizations, o)
		return o.Name, nil
	}
	code := r["currency"]
	if b.Dataset == "fx_rates" && (r["base_currency"] != "" || r["quote_currency"] != "" || r["rate"] != "") {
		base, quote := r["base_currency"], r["quote_currency"]
		value, err := market.Amount(r["rate"], true)
		if err != nil || value == "" || value == "0" || !market.ValidCurrency(base) || !market.ValidCurrency(quote) || base == quote ||
			code != "" || r["eur_per_unit"] != "" || decimal.RequireFromString(value).GreaterThanOrEqual(decimal.New(1, 18)) {
			return "", errors.New("expected distinct currency codes and a positive rate")
		}
		if _, err := market.Date(r["rate_date"]); err != nil {
			return "", err
		}
		b.Rates = append(b.Rates, market.Rate{Base: base, Quote: quote, Date: r["rate_date"], Source: "MANUAL", Rate: value})
		return base + quote + r["rate_date"], nil
	}
	if !market.ValidCurrency(code) {
		return "", errors.New("invalid currency")
	}
	for _, k := range []string{"rate_date", "quote_date", "period_start", "period_end", "published_on"} {
		if r[k] != "" {
			if _, err := market.Date(r[k]); err != nil {
				return "", fmt.Errorf("invalid %s", k)
			}
		}
	}
	if b.Dataset == "fx_rates" {
		v, err := market.Amount(r["eur_per_unit"], true)
		if err != nil || v == "" || v == "0" || code == "EUR" {
			return "", errors.New("expected positive eur_per_unit and foreign currency")
		}
		inverse := decimal.NewFromInt(1).DivRound(decimal.RequireFromString(v), 18)
		if !inverse.IsPositive() || inverse.GreaterThanOrEqual(decimal.New(1, 18)) {
			return "", errors.New("rate outside supported precision")
		}
		b.Rates = append(b.Rates, market.Rate{Base: "EUR", Quote: code, Source: "MANUAL", Date: r["rate_date"], Rate: inverse.String(), EURPerUnit: v})
		return code + "EUR" + r["rate_date"], nil
	}
	if b.Dataset == "prices" && r["isin"] == "" {
		if r["asset_code"] == "" {
			r["asset_code"] = r["symbol"]
		}
		if !market.ValidAssetCode(r["asset_code"]) {
			return "", errors.New("missing or invalid crypto asset_code")
		}
	} else if !market.ValidISIN(r["isin"]) || r["asset_code"] != "" {
		return "", errors.New("invalid ISIN")
	}
	if b.Dataset == "prices" {
		q, err := r.quote()
		if err != nil {
			return "", err
		}
		b.Prices = append(b.Prices, q)
		return strings.Join([]string{market.InstrumentKey(q.ISIN, q.AssetCode), q.Currency, q.Exchange, q.Symbol, q.Date}, "/"), nil
	}
	year, err := strconv.Atoi(r["fiscal_year"])
	if err != nil || year < 1900 || year > 2100 || len(r["fiscal_year"]) != 4 {
		return "", errors.New("invalid fiscal_year")
	}
	switch r["fiscal_period"] {
	case "Q1", "Q2", "Q3", "Q4", "FY":
	default:
		return "", errors.New("invalid fiscal_period")
	}
	if r["period_start"] > r["period_end"] || (r["published_on"] != "" && r["published_on"] < r["period_end"]) {
		return "", errors.New("inconsistent report dates")
	}
	for _, k := range []string{"revenue", "operating_income", "net_income", "total_assets", "free_cash_flow", "eps"} {
		if r[k] == "" {
			continue
		}
		r[k], err = market.Amount(r[k], k == "revenue" || k == "total_assets")
		if err != nil || r[k] == "" {
			return "", fmt.Errorf("invalid %s", k)
		}
	}
	report := market.Report{ISIN: r["isin"], FiscalYear: year, FiscalPeriod: r["fiscal_period"], Currency: code, Source: "MANUAL",
		PeriodStart: r["period_start"], PeriodEnd: r["period_end"], PublishedOn: r["published_on"], Revenue: r["revenue"],
		OperatingIncome: r["operating_income"], NetIncome: r["net_income"], TotalAssets: r["total_assets"], FreeCashFlow: r["free_cash_flow"], EPS: r["eps"]}
	if report.Empty() {
		return "", errors.New("missing report figures")
	}
	b.Reports = append(b.Reports, report)
	return report.ISIN + r["fiscal_year"] + report.FiscalPeriod + code, nil
}

func (r record) quote() (market.Quote, error) {
	for _, k := range []string{"open_price", "high_price", "low_price", "close_price", "adjusted_close", "volume"} {
		if r[k] == "" {
			continue
		}
		v, err := market.Amount(r[k], true)
		if err != nil || v == "" || (v == "0" && k != "volume") {
			return market.Quote{}, fmt.Errorf("invalid %s", k)
		}
		r[k] = v
	}
	p := market.Price{Date: r["quote_date"], Open: r["open_price"], High: r["high_price"], Low: r["low_price"], Close: r["close_price"], AdjustedClose: r["adjusted_close"], Volume: r["volume"]}
	if !p.ValidRange() {
		return market.Quote{}, errors.New("incomplete or inconsistent open/high/low")
	}
	symbol := r["listing_symbol"]
	if symbol == "" {
		symbol = r["symbol"]
	}
	if !market.ValidListingFilter(symbol, r["venue"]) {
		return market.Quote{}, errors.New("invalid listing symbol or MIC")
	}
	return market.Quote{Price: p, Source: "MANUAL", ISIN: r["isin"], AssetCode: r["asset_code"], Exchange: r["venue"], Symbol: symbol, Currency: r["currency"]}, nil
}
