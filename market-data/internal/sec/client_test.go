package sec

import (
	"errors"
	"io"
	"net/http"
	"os"
	"strings"
	"testing"
	"time"

	"stockify/market-data/internal/market"
)

type transport func(*http.Request) (*http.Response, error)

func (f transport) RoundTrip(r *http.Request) (*http.Response, error) { return f(r) }

func TestCompanyFacts(t *testing.T) {
	c, err := New("qa@example.test")
	if err != nil {
		t.Fatal(err)
	}
	calls := 0
	c.http.Transport = transport(func(r *http.Request) (*http.Response, error) {
		calls++
		if !strings.Contains(r.UserAgent(), "qa@example.test") {
			t.Error("missing SEC contact")
		}
		c.next = time.Time{}
		var body io.ReadCloser
		var file string
		switch r.URL.String() {
		case "https://www.sec.gov/files/company_tickers.json":
			body = io.NopCloser(strings.NewReader(`{"0":{"ticker":"AMZN","cik_str":1018724}}`))
		case "https://data.sec.gov/submissions/CIK0001018724.json":
			file = "testdata/submissions.json"
		case "https://data.sec.gov/api/xbrl/companyfacts/CIK0001018724.json":
			file = "testdata/facts.json"
		default:
			t.Fatal("unexpected request")
		}
		if file != "" {
			f, err := os.Open(file)
			if err != nil {
				t.Fatal(err)
			}
			body = f
		}
		return &http.Response{StatusCode: 200, Body: body}, nil
	})
	item := market.Subscription{ISIN: "US0231351067", ProviderSymbol: "AMZN.US"}
	today, _ := market.Date("2026-04-20")
	for range 2 {
		out, err := c.Fundamentals(t.Context(), item, today, 5)
		if err != nil || len(out.Reports) != 5 || calls != 3 || out.Profile.Organization.SECCIK != "0001018724" || out.Profile.Organization.CountryCode != "US" {
			t.Fatal(out, err, calls)
		}
		for _, r := range out.Reports {
			want := map[string]string{"Q1": "10", "Q2": "15", "Q3": "20", "Q4": "30", "FY": "75"}
			if r.FiscalYear != 2025 || want[r.FiscalPeriod] != r.Revenue || r.Source != "SEC.0001018724" {
				t.Fatal(r)
			}
			if r.FiscalPeriod == "FY" && (r.PublishedOn != "2026-02-12" || r.EPS != "1.001" || r.FreeCashFlow != "44" || r.TotalAssets != "1200") {
				t.Fatal(r)
			}
			if r.FiscalPeriod == "Q4" && (r.EPS != "" || r.FreeCashFlow != "" || r.PeriodStart != "2025-10-01") {
				t.Fatal(r)
			}
		}
	}
}

func TestHistoricalSubmissions(t *testing.T) {
	c, _ := New("qa@example.test")
	c.http.Transport = transport(func(r *http.Request) (*http.Response, error) {
		c.next = time.Time{}
		body := ""
		switch r.URL.Path {
		case "/submissions/CIK0001018724.json":
			body = `{"cik":1018724,"name":"Example","filings":{"files":[{"name":"CIK0001018724-submissions-001.json","filingTo":"2026-03-01"},{"name":"CIK0001018724-submissions-002.json","filingTo":"2001-01-01"}]}}`
		case "/submissions/CIK0001018724-submissions-001.json":
			body = `{"accessionNumber":["a"],"form":["10-Q"],"filingDate":["2025-05-01"],"reportDate":["2025-03-31"]}`
		case "/api/xbrl/companyfacts/CIK0001018724.json":
			b, err := os.ReadFile("testdata/facts.json")
			if err != nil {
				t.Fatal(err)
			}
			body = string(b)
		default:
			t.Fatal("unexpected SEC history request")
		}
		return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader(body))}, nil
	})
	item := market.Subscription{}
	item.Organization.SECCIK = "1018724"
	today, _ := market.Date("2026-04-20")
	data, err := c.Fundamentals(t.Context(), item, today, 5)
	if err != nil || len(data.Reports) != 1 || data.Reports[0].Revenue != "10" {
		t.Fatal(data, err)
	}
}

func TestSECGuards(t *testing.T) {
	for _, bad := range []string{"", "no-at", "me@invalid", "unsafe@a.org\nX: bad"} {
		if _, err := New(bad); err == nil {
			t.Error("accepted bad SEC contact")
		}
	}
	c, _ := New("qa@example.test")
	c.http.Transport = transport(func(r *http.Request) (*http.Response, error) {
		if r.URL.Host != "data.sec.gov" {
			t.Error("ticker lookup despite explicit CIK")
		}
		return &http.Response{StatusCode: 429, Body: http.NoBody}, nil
	})
	item := market.Subscription{ISIN: "DE0000000123", ProviderSymbol: "EX.US"}
	if _, err := c.lookup(t.Context(), item); err == nil {
		t.Error("inferred CIK for non-US security")
	}
	item.Organization.SECCIK = "123"
	if _, err := c.Fundamentals(t.Context(), item, time.Now(), 5); !errors.Is(err, ErrLimited) {
		t.Error(err)
	}
}

func TestMetadataWithoutReports(t *testing.T) {
	c, err := New("qa@example.test")
	if err != nil {
		t.Fatal(err)
	}
	calls := 0
	c.http.Transport = transport(func(r *http.Request) (*http.Response, error) {
		calls++
		if r.URL.Path != "/submissions/CIK0001018724.json" {
			t.Fatal(r.URL.Path)
		}
		return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader(`{"cik":1018724,"name":"Amazon","sicDescription":"Retail"}`))}, nil
	})
	var item market.Subscription
	item.Organization.SECCIK = "0001018724"
	for range 2 {
		p, err := c.Metadata(t.Context(), item)
		if err != nil || p.Organization.IndustryName != "Retail" || calls != 1 {
			t.Fatal(p, err, calls)
		}
	}
}
