package ecb

import (
	"io"
	"net/http"
	"strings"
	"testing"
	"time"

	"stockify/market-data/internal/market"
)

const header = "KEY,FREQ,CURRENCY,CURRENCY_DENOM,EXR_TYPE,EXR_SUFFIX,TIME_PERIOD,OBS_VALUE,OBS_STATUS,UNIT_MULT\r\n"
const usd = "EXR.D.USD.EUR.SP00.A,D,USD,EUR,SP00,A,2025-01-02,1.2500,A,0\r\n"

func TestParseSeries(t *testing.T) {
	day, _ := market.Date("2025-01-02")
	rates, err := parse([]byte(header+usd), []string{"USD"}, day, day)
	if err != nil || len(rates) != 1 || rates[0].Base != "EUR" || rates[0].Quote != "USD" || rates[0].Rate != "1.25" || rates[0].Source != "ECB" {
		t.Fatal(rates, err)
	}
	for _, bad := range []string{
		"broken", header + usd + usd, header + strings.ReplaceAll(usd, "USD", "GBP"),
		header + strings.Replace(usd, ",EUR,", ",JPY,", 1),
		header + strings.Replace(usd, "1.2500", "0", 1),
		header + strings.Replace(usd, "1.2500", "-1", 1),
		header + strings.Replace(usd, "1.2500", "1e-20", 1),
		header + strings.Replace(usd, "2025-01-02", "2025-01-03", 1),
		header + strings.Replace(usd, ",A,0", ",A,2", 1),
	} {
		if _, err := parse([]byte(bad), []string{"USD"}, day, day); err == nil {
			t.Errorf("accepted %q", bad)
		}
	}
}

type transport func(*http.Request) (*http.Response, error)

func (f transport) RoundTrip(req *http.Request) (*http.Response, error) { return f(req) }

func TestECBRequest(t *testing.T) {
	day, _ := market.Date("2025-01-02")
	for _, code := range []int{200, 204, 503} {
		c := New(time.Second)
		c.http.Transport = transport(func(req *http.Request) (*http.Response, error) {
			q := req.URL.Query()
			if req.URL.Host != "data-api.ecb.europa.eu" || req.URL.Path != "/service/data/EXR/D.USD+GBP.EUR.SP00.A" || q.Get("format") != "csvdata" || q.Get("startPeriod") != "2025-01-02" || q.Get("endPeriod") != "2025-01-02" {
				t.Error(req.URL)
			}
			return &http.Response{StatusCode: code, Body: io.NopCloser(strings.NewReader(header + usd))}, nil
		})
		rows, raw, err := c.Rates(t.Context(), []string{"USD", "GBP"}, day, day)
		if (code == 503) != (err != nil) || code == 200 && (len(rows) != 1 || string(raw) != header+usd) || code == 204 && len(rows) != 0 {
			t.Fatal(code, rows, err)
		}
	}
}
