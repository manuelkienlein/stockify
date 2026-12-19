// Package sec reads the SEC ticker directory, EDGAR submissions and company facts.
package sec

import (
	"context"
	"encoding/json"
	"errors"
	"maps"
	"net/http"
	"net/mail"
	"regexp"
	"strings"
	"time"

	"stockify/market-data/internal/market"
	"stockify/market-data/internal/providerhttp"
)

// One client per serial sync. Requests are spaced even for different issuers.
type Client struct {
	http      *providerhttp.Client
	next      time.Time
	tickers   map[string]string
	companies map[string]market.Fundamentals
	profiles  map[string]market.Profile
}

var ErrLimited = market.ErrLimited
var historyName = regexp.MustCompile(`^CIK[0-9]{10}-submissions-[0-9]{3}\.json$`)
var errMissing = errors.New("no SEC data for this issuer")

func New(contact string) (*Client, error) {
	addr, err := mail.ParseAddress(contact)
	_, domain, _ := strings.Cut(contact, "@")
	if err != nil || addr.Address != contact || !strings.Contains(domain, ".") || strings.ContainsAny(contact, " \r\n\t") {
		return nil, errors.New("set SEC_CONTACT to a contact email for SEC EDGAR")
	}
	return &Client{
		companies: map[string]market.Fundamentals{}, profiles: map[string]market.Profile{},
		http: providerhttp.New("SEC", 45*time.Second, "application/json", "Stockify Market Data "+contact),
	}, nil
}

func (c *Client) get(ctx context.Context, url string, dst any) error {
	if err := providerhttp.Wait(ctx, time.Until(c.next)); err != nil {
		return err
	}
	c.next = time.Now().Add(200 * time.Millisecond)
	b, err := c.http.Fetch(ctx, url, 48<<20)
	if status, ok := errors.AsType[*providerhttp.StatusError](err); ok {
		switch status.Code {
		case http.StatusForbidden, http.StatusTooManyRequests:
			return ErrLimited
		case http.StatusNotFound:
			return errMissing
		}
	}
	if err != nil {
		return err
	}
	if json.Unmarshal(b, dst) != nil {
		return errors.New("invalid SEC response")
	}
	return nil
}

func (c *Client) lookup(ctx context.Context, s market.Subscription) (string, error) {
	if cik := s.Organization.SECCIK; cik != "" {
		if market.CIK(cik) == "" {
			return "", errors.New("invalid SEC CIK")
		}
		return market.CIK(cik), nil
	}
	if !strings.HasPrefix(s.ISIN, "US") || !strings.HasSuffix(s.ProviderSymbol, ".US") {
		return "", errors.New("explicit SEC CIK required for non-US listings")
	}
	if c.tickers == nil {
		var data map[string]struct {
			Ticker string
			CIK    json.RawMessage `json:"cik_str"`
		}
		if err := c.get(ctx, "https://www.sec.gov/files/company_tickers.json", &data); err != nil {
			return "", err
		}
		c.tickers = map[string]string{}
		for _, v := range data {
			key := ticker(v.Ticker)
			cik := market.CIK(strings.Trim(string(v.CIK), "\""))
			if prior, ok := c.tickers[key]; ok && prior != cik {
				cik = ""
			}
			c.tickers[key] = cik
		}
	}
	cik := c.tickers[ticker(strings.TrimSuffix(s.ProviderSymbol, ".US"))]
	if cik == "" {
		return "", errors.New("no unique SEC ticker match")
	}
	return cik, nil
}

func ticker(s string) string { return strings.ReplaceAll(strings.ToUpper(s), ".", "-") }

type recent struct{ AccessionNumber, Form, ReportDate, FilingDate []string }

func (c *Client) Fundamentals(ctx context.Context, s market.Subscription, today time.Time, years int) (market.Fundamentals, error) {
	return c.fetch(ctx, s, today, years, false)
}

func (c *Client) Metadata(ctx context.Context, s market.Subscription) (market.Profile, error) {
	data, err := c.fetch(ctx, s, time.Time{}, 0, true)
	return data.Profile, err
}

func (c *Client) fetch(ctx context.Context, s market.Subscription, today time.Time, years int, profileOnly bool) (market.Fundamentals, error) {
	cik, err := c.lookup(ctx, s)
	if err != nil {
		return market.Fundamentals{}, err
	}
	if cached, ok := c.companies[cik]; ok {
		return cached, nil
	}
	if p, ok := c.profiles[cik]; profileOnly && ok {
		return market.Fundamentals{Profile: p}, nil
	}
	file := "CIK" + cik + ".json"
	var company struct {
		CIK                  json.RawMessage
		Name, SicDescription string
		Filings              struct {
			Recent recent
			Files  []struct{ Name, FilingTo string }
		}
		Addresses struct {
			Business struct{ CountryCode string }
		}
	}
	if err = c.get(ctx, "https://data.sec.gov/submissions/"+file, &company); err != nil {
		return market.Fundamentals{}, err
	}
	if market.CIK(strings.Trim(string(company.CIK), "\"")) != cik || strings.TrimSpace(company.Name) == "" {
		return market.Fundamentals{}, errors.New("SEC submissions identity mismatch")
	}
	address := company.Addresses.Business
	country := ""
	// State codes such as CA must never be treated as ISO country codes.
	if address.CountryCode == "US" || address.CountryCode == "USA" {
		country = "US"
	}

	out := market.Fundamentals{Profile: market.Profile{Name: company.Name, CountryCode: country, Organization: market.Organization{Name: company.Name, SECCIK: cik, IndustryName: company.SicDescription, CountryCode: country}}}
	if profileOnly {
		c.profiles[cik] = out.Profile
		return out, nil
	}
	var data struct {
		CIK   json.RawMessage
		Facts facts
	}
	err = c.get(ctx, "https://data.sec.gov/api/xbrl/companyfacts/"+file, &data)
	if err == nil {
		if market.CIK(strings.Trim(string(data.CIK), "\"")) != cik || data.Facts == nil {
			return market.Fundamentals{}, errors.New("SEC company facts identity mismatch")
		}
		eligible := filings(company.Filings.Recent, today, years)
		// The recent index can cover much less than the requested history.
		for _, part := range company.Filings.Files {
			if part.FilingTo < today.AddDate(-years-1, 0, 0).Format(time.DateOnly) {
				continue
			}
			if !historyName.MatchString(part.Name) || !strings.HasPrefix(part.Name, "CIK"+cik+"-") {
				return market.Fundamentals{}, errors.New("invalid SEC history reference")
			}
			var older recent
			if err := c.get(ctx, "https://data.sec.gov/submissions/"+part.Name, &older); err != nil {
				return market.Fundamentals{}, err
			}
			maps.Copy(eligible, filings(older, today, years))
		}
		out.Reports = parse(eligible, data.Facts, cik, today, years)
	} else if !errors.Is(err, errMissing) {
		return market.Fundamentals{}, err
	}
	c.companies[cik] = out
	return out, nil
}
