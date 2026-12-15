package importcsv

import (
	"errors"
	"strings"
	"testing"
)

func TestManualFiles(t *testing.T) {
	for _, tc := range []struct{ dataset, content string }{
		{"instruments", "isin,name,symbol,exchange,currency\nUS0231351067,Example,EX,XNAS,USD\n"},
		{"currencies", "code,name,fx_enabled\nUSD,Dollar,false\n"},
		{"organizations", "\ufefforganization_name,sec_cik,industry_name\n\"Example, Inc.\",1018724,Software\n"},
		{"prices", "isin,quote_date,currency,close_price,volume,venue,listing_symbol\nUS0231351067,2025-01-03,USD,3.012345678901234567,0,XNAS,EX\n"},
		{"reports", "isin,fiscal_year,fiscal_period,period_end,currency,revenue,net_income,eps\nUS0231351067,2025,FY,2025-12-31,USD,100,-3,-0.001\n"},
		{"fx_rates", "rate_date,base_currency,quote_currency,rate\n2025-01-02,USD,EUR,0.812345678901234567\n"},
	} {
		b, err := Read(tc.dataset, strings.NewReader(tc.content))
		if err != nil {
			t.Fatal(tc.dataset, err)
		}
		if b.Dataset != tc.dataset || len(b.Organizations)+len(b.Currencies)+len(b.Instruments)+len(b.Prices)+len(b.Reports)+len(b.Rates) != 1 {
			t.Fatal(b)
		}
		switch tc.dataset {
		case "organizations":
			if b.Organizations[0].SECCIK != "0001018724" {
				t.Fatal(b)
			}
		case "prices":
			if b.Prices[0].Close != "3.012345678901234567" || b.Prices[0].Volume != "0" || b.Prices[0].Source != "MANUAL" {
				t.Fatal(b)
			}
		case "reports":
			if b.Reports[0].NetIncome != "-3" || b.Reports[0].Source != "MANUAL" {
				t.Fatal(b)
			}
		case "fx_rates":
			if b.Rates[0].Rate != "0.812345678901234567" || b.Rates[0].Base != "USD" || b.Rates[0].Source != "MANUAL" {
				t.Fatal(b)
			}
		}
		_, row, _ := strings.Cut(tc.content, "\n")
		if _, err := Read(tc.dataset, strings.NewReader(tc.content+row)); err == nil {
			t.Error("accepted duplicate in", tc.dataset)
		}
	}
}

func TestRejectInvalidFiles(t *testing.T) {
	const price = "isin,quote_date,currency,close_price,open_price,high_price,low_price,source\nUS0231351067,2025-01-03,USD,"
	const report = "isin,fiscal_year,fiscal_period,period_end,currency,revenue,eps\nUS0231351067,"
	for _, bad := range []struct{ dataset, body string }{
		{"unknown", "isin\nUS0231351067"},
		{"organizations", "organization_name,foo\nExample,x"},
		{"organizations", "organization_name,organization_name\nA,A"},
		{"organizations", "organization_name\nA\x00B"},
		{"prices", price + "1,2,3,,MANUAL"},
		{"prices", price + "1,2,3,2,MANUAL"},
		{"prices", price + "0,,,,"},
		{"prices", price + "1.1234567890123456789,,,,"},
		{"prices", price + "1,,,,EODHD.EX.US"},
		{"fx_rates", "rate_date,base_currency,quote_currency,rate\n2025-02-29,USD,EUR,0.95"},
		{"fx_rates", "rate_date,currency,eur_per_unit\n2025-01-02,USD,1"},
		{"fx_rates", "rate_date,base_currency,quote_currency,rate\n2025-01-02,JPY,EUR,0"},
		{"reports", report + "2025,FY,2025-12-31,USD,,"},
		{"reports", report + "2025,Q5,2025-12-31,USD,0,1"},
		{"reports", report + "2025,FY,2025-12-31,USD,-10,1"},
	} {
		if _, err := Read(bad.dataset, strings.NewReader(bad.body)); err == nil {
			t.Error("accepted", bad)
		}
	}
	if _, err := Read("prices", strings.NewReader(strings.Repeat("x", MaxBytes+1))); !errors.Is(err, ErrTooLarge) {
		t.Error(err)
	}
}

func TestNullIsNotACSVNumber(t *testing.T) {
	for _, tc := range []struct{ dataset, body string }{
		{"prices", "isin,quote_date,currency,close_price\nUS0231351067,2025-01-03,USD,null"},
		{"reports", "isin,fiscal_year,fiscal_period,period_end,currency,revenue,eps\nUS0231351067,2025,FY,2025-12-31,USD,100,null"},
		{"fx_rates", "base_currency,quote_currency,rate_date,rate\nUSD,EUR,2025-01-03,null"},
	} {
		if _, err := Read(tc.dataset, strings.NewReader(tc.body)); err == nil || !strings.Contains(err.Error(), "record 2") {
			t.Errorf("%s: expected a validation error on record 2, got %v", tc.dataset, err)
		}
	}
}

func TestPairRatesAndNativeCoins(t *testing.T) {
	const header = "base_currency,quote_currency,rate_date,rate\n"
	rates, err := Read("fx_rates", strings.NewReader(header+"CHF,USD,2025-01-03,1.123456789012345678\n"))
	if err != nil || len(rates.Rates) != 1 {
		t.Fatal(rates, err)
	}
	rate := rates.Rates[0]
	if rate.Base != "CHF" || rate.Quote != "USD" || rate.Rate != "1.123456789012345678" {
		t.Fatal(rate)
	}
	for _, row := range []string{"USD,USD,2025-01-03,1", "USD,EUR,2025-01-03,0", "CHF,,2025-01-03,1"} {
		if _, err := Read("fx_rates", strings.NewReader(header+row)); err == nil {
			t.Errorf("accepted %s", row)
		}
	}
	prices, err := Read("prices", strings.NewReader("isin,symbol,quote_date,currency,close_price\n,BTC,2025-01-03,USD,90000\n,ETH,2025-01-03,USD,3000\nUS0231351067,AMZN,2025-01-03,USD,220\n"))
	if err != nil || len(prices.Prices) != 3 || prices.Prices[0].AssetCode != "BTC" || prices.Prices[1].AssetCode != "ETH" || prices.Prices[2].AssetCode != "" {
		t.Fatal(prices, err)
	}
}

func TestRejectDuplicateOrReversePairs(t *testing.T) {
	const file = "base_currency,quote_currency,rate,rate_date\nUSD,EUR,0.91,2025-01-03\n"
	for _, pair := range []string{"USD,EUR", "EUR,USD"} {
		if _, err := Read("fx_rates", strings.NewReader(file+pair+",0.92,2025-01-03")); err == nil {
			t.Fatal(pair)
		}
	}
}

func TestSplitImport(t *testing.T) {
	const header = "isin,ex_date,new_units,old_units,source\n"
	const good = "US0378331005,2020-08-31,1,10,MANUAL\n"
	b, err := Read("splits", strings.NewReader(header+good))
	if err != nil || len(b.Splits) != 1 || b.Splits[0].NewUnits != 1 || b.Splits[0].OldUnits != 10 || b.Splits[0].Source != "MANUAL" {
		t.Fatal(b, err)
	}
	for _, bad := range []string{good + good, "BAD,2020-08-31,1,2,", "US0378331005,2020-08-32,1,2,", "US0378331005,2020-08-31,1,2,EODHD"} {
		if _, err := Read("splits", strings.NewReader(header+bad)); err == nil {
			t.Error("accepted", bad)
		}
	}
	for _, ratio := range []string{"0,1", "1,0", "2,2.0", "2147483648,1", "-1,2", "1.2e3,1", "1/2,1", "1,NaN"} {
		if _, err := Read("splits", strings.NewReader(header+"US0378331005,2020-08-31,"+ratio+",")); err == nil {
			t.Error("accepted", ratio)
		}
	}
}
