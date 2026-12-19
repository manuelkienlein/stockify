package eodhd

import (
	"context"
	"io"
	"net/http"
	"os"
	"strings"
	"testing"
	"time"

	"stockify/market-data/internal/config"
	"stockify/market-data/internal/market"
)

func TestFundamentals(t *testing.T) {
	b, err := os.ReadFile("testdata/fundamentals.json")
	if err != nil {
		t.Fatal(err)
	}
	item := market.Subscription{ISIN: "US0231351067", ProviderSymbol: "AMZN.US"}
	today, _ := market.Date("2026-02-20")
	q := new(allowance)
	c := New("secret-token", config.Provider{}, q)
	c.http.Transport = transport(func(r *http.Request) (*http.Response, error) {
		if r.URL.Host != "eodhd.com" || r.URL.Path != "/api/v1.1/fundamentals/AMZN.US" || r.URL.Query().Get("filter") != "General,Financials" {
			t.Fatal("unexpected fundamentals request")
		}
		return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader(string(b)))}, nil
	})
	out, err := c.Fundamentals(t.Context(), item, today, 5)
	if err != nil || q.calls != 10 || out.Profile.Organization.SECCIK != "0001018724" || out.Profile.SectorCode != "CONSUMER_DISCRETIONARY" || len(out.Reports) != 3 {
		t.Fatal(out, err, q.calls)
	}
	for _, r := range out.Reports {
		if r.FiscalYear != 2025 || r.Currency != "USD" || r.Source != "EODHD.AMZN.US" {
			t.Fatal(r)
		}
		switch r.FiscalPeriod {
		case "FY":
			if r.Revenue != "123456789012345678.12345" || r.OperatingIncome != "-30" || r.NetIncome != "0" || r.TotalAssets != "1000" || r.FreeCashFlow != "-104" || r.PublishedOn != "2025-11-02" {
				t.Fatal(r)
			}
		case "Q1":
			if r.Revenue != "100" || r.NetIncome != "-12.5" {
				t.Fatal(r)
			}
		case "Q4":
			if r.Revenue != "33" || r.NetIncome != "" {
				t.Fatal(r)
			}
		default:
			t.Fatal(r)
		}
	}
	for _, bad := range []string{"{}", strings.Replace(string(b), "US0231351067", "US0378331005", 1), strings.Replace(string(b), "-12.5", "1e999", 1)} {
		if _, err := parseFundamentals([]byte(bad), item, today, 5); err == nil {
			t.Error("accepted invalid response")
		}
	}
	item.Organization.SECCIK = "0000000001"
	if _, err := parseFundamentals(b, item, today, 5); err == nil {
		t.Fatal("accepted contradictory CIK")
	}
}

func TestFundamentalsTokenRedaction(t *testing.T) {
	c := New("hidden", config.Provider{}, new(allowance))
	ctx, cancel := context.WithCancel(t.Context())
	cancel()
	_, err := c.Fundamentals(ctx, market.Subscription{}, time.Time{}, 5)
	if err == nil || strings.Contains(err.Error(), "hidden") {
		t.Fatal("invalid error")
	}
}

func TestMetadata(t *testing.T) {
	item := market.Subscription{ISIN: "US0231351067", ProviderSymbol: "AMZN.US"}
	for _, data := range []string{`{"Name":"Amazon","ISIN":"US0231351067"}`, `{"General":{"Name":"Amazon","Code":"AMZN"}}`, `{"Name":"Other","ISIN":"US0378331005"}`} {
		q := new(allowance)
		c := New("secret-token", config.Provider{}, q)
		c.http.Transport = transport(func(r *http.Request) (*http.Response, error) {
			if r.URL.Query().Get("filter") != "General" || r.URL.Path != "/api/v1.1/fundamentals/AMZN.US" {
				t.Fatal("unexpected metadata request")
			}
			return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader(data))}, nil
		})
		p, err := c.Metadata(t.Context(), item)
		if q.calls != 10 || (err != nil) != strings.Contains(data, "Other") || err == nil && p.Name != "Amazon" {
			t.Fatal(p, err, q.calls)
		}
	}
}
