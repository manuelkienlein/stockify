package sec

import (
	"encoding/json"
	"strconv"
	"strings"
	"time"

	"github.com/shopspring/decimal"

	"stockify/market-data/internal/market"
)

// Keep the other (often very large) taxonomies encoded. Only consolidated
// observations from the filing's own period are eligible.
type facts map[string]map[string]json.RawMessage
type observation struct {
	Accn, Start, End, FP, Filed string
	FY                          int
	Val                         json.Number
}
type filing struct {
	end, filed string
	annual     bool
}
type period struct {
	year, quarter int
	currency      string
} // 0 = full year
type reading struct{ value, start, filed string }
type values struct {
	end  string
	data map[string]reading
}

const (
	revenue = iota
	operatingIncome
	netIncome
	assets
	operatingCash
	capex
	eps
)

var concepts = [...][]string{
	revenue:         {"RevenueFromContractWithCustomerExcludingAssessedTax", "Revenues", "SalesRevenueNet", "Revenue"},
	operatingIncome: {"OperatingIncomeLoss", "ProfitLossFromOperatingActivities"},
	netIncome:       {"NetIncomeLoss", "ProfitLossAttributableToOwnersOfParent", "ProfitLoss"},
	assets:          {"Assets"},
	operatingCash:   {"NetCashProvidedByUsedInOperatingActivities", "CashFlowsFromUsedInOperatingActivities"},
	capex:           {"PaymentsToAcquirePropertyPlantAndEquipment", "PurchaseOfPropertyPlantAndEquipmentClassifiedAsInvestingActivities"},
	eps:             {"EarningsPerShareDiluted", "DilutedEarningsLossPerShare", "EarningsPerShareBasic", "BasicEarningsLossPerShare"},
}

func filings(r recent, today time.Time, years int) map[string]filing {
	out := map[string]filing{}
	for i := 0; i < min(len(r.Form), len(r.FilingDate), len(r.ReportDate), len(r.AccessionNumber)); i++ {
		form := strings.TrimSuffix(r.Form[i], "/A")
		annual := form == "10-K" || form == "20-F" || form == "40-F"
		if !annual && form != "10-Q" {
			continue
		}
		end, e := market.Date(r.ReportDate[i])
		filed, f := market.Date(r.FilingDate[i])
		if e != nil || f != nil || filed.After(today) || filed.Before(end) || end.Before(today.AddDate(-years-1, 0, 0)) || r.AccessionNumber[i] == "" {
			continue
		}
		out[r.AccessionNumber[i]] = filing{r.ReportDate[i], r.FilingDate[i], annual}
	}
	return out
}

func spans(start, end string, quarters int) bool {
	a, e := market.Date(start)
	b, f := market.Date(end)
	days := int(b.Sub(a).Hours()/24) + 1
	return e == nil && f == nil && days >= 75*quarters && days <= 105*quarters
}

func parse(eligible map[string]filing, data facts, cik string, today time.Time, years int) []market.Report {
	all := map[period]*values{}
	for _, taxonomy := range []string{"us-gaap", "ifrs-full"} {
		for metric, tags := range concepts {
			for _, tag := range tags {
				addSeries(all, eligible, data[taxonomy][tag], metric, tag)
			}
		}
	}
	var out []market.Report
	for k, v := range all {
		if v.end < today.AddDate(-years, 0, 0).Format(time.DateOnly) {
			continue
		}
		if r := buildReport(k, v, all, cik); !r.Empty() {
			out = append(out, r)
		}
		if k.quarter == 0 {
			k.quarter = 4
			if r := buildReport(k, v, all, cik); !r.Empty() {
				out = append(out, r)
			}
		}
	}
	return out
}

func addSeries(all map[period]*values, eligible map[string]filing, raw json.RawMessage, metric int, tag string) {
	if raw == nil {
		return
	}
	var series struct{ Units map[string][]observation }
	if json.Unmarshal(raw, &series) != nil {
		return
	}
	for unit, rows := range series.Units {
		currency := unit
		if metric == eps {
			if !strings.HasSuffix(unit, "/shares") {
				continue
			}
			currency = strings.TrimSuffix(unit, "/shares")
		}
		if len(currency) != 3 || strings.Trim(currency, "ABCDEFGHIJKLMNOPQRSTUVWXYZ") != "" {
			continue
		}
		for _, r := range rows {
			f, ok := eligible[r.Accn]
			if !ok || r.End != f.end || r.FY < 1900 || r.FY > 2100 || (r.Filed != "" && r.Filed != f.filed) {
				continue
			}
			q := 0
			if !f.annual {
				if r.FP != "Q1" && r.FP != "Q2" && r.FP != "Q3" {
					continue
				}
				q = int(r.FP[1] - '0')
			} else if r.FP != "FY" {
				continue
			}
			amount, err := market.Amount(string(r.Val), metric == revenue || metric == assets || metric == capex)
			if err != nil || amount == "" {
				continue
			}
			kind := "direct"
			if metric == assets {
				if r.Start != "" {
					continue
				}
			} else if !spans(r.Start, r.End, 1) {
				if !spans(r.Start, r.End, []int{4, 1, 2, 3}[q]) {
					continue
				}
				kind = "ytd"
			}
			key := period{r.FY, q, currency}
			if all[key] == nil || r.End > all[key].end {
				all[key] = &values{r.End, map[string]reading{}}
			}
			v := all[key]
			if r.End != v.end {
				continue
			}
			k := tag + kind
			if old := v.data[k]; old.filed <= f.filed {
				v.data[k] = reading{amount, r.Start, f.filed}
			}
		}
	}
}

func metricValue(metric, q int, v, prev *values) reading {
	for _, tag := range concepts[metric] {
		kind := "direct"
		if q == 0 && metric != assets {
			kind = "ytd"
		}
		if direct, ok := v.data[tag+kind]; ok {
			return direct
		}
		// Only additive figures can be differenced. Never subtract EPS or assets.
		if q < 2 || prev == nil || metric == assets || metric == eps {
			continue
		}
		now, ok := v.data[tag+"ytd"]
		if !ok {
			continue
		}
		priorKind := "ytd"
		if q == 2 {
			priorKind = "direct"
		}
		old, ok := prev.data[tag+priorKind]
		if !ok || now.start != old.start {
			continue
		}
		end, _ := market.Date(prev.end)
		start := end.AddDate(0, 0, 1).Format(time.DateOnly)
		if !spans(start, v.end, 1) {
			continue
		}
		amount := decimal.RequireFromString(now.value).Sub(decimal.RequireFromString(old.value))
		value, err := market.Amount(amount.String(), metric == revenue || metric == capex)
		if err == nil {
			return reading{value, start, max(old.filed, now.filed)}
		}
	}
	return reading{}
}

func buildReport(k period, v *values, all map[period]*values, cik string) market.Report {
	fp := "FY"
	if k.quarter != 0 {
		fp = "Q" + strconv.Itoa(k.quarter)
	}
	r := market.Report{FiscalYear: k.year, FiscalPeriod: fp, Currency: k.currency, PeriodEnd: v.end, Source: "SEC." + cik}
	prev := all[period{k.year, k.quarter - 1, k.currency}]
	starts := map[string]bool{}
	for metric, dst := range map[int]*string{revenue: &r.Revenue, operatingIncome: &r.OperatingIncome, netIncome: &r.NetIncome, assets: &r.TotalAssets, eps: &r.EPS} {
		m := metricValue(metric, k.quarter, v, prev)
		*dst = m.value
		if m.start != "" {
			starts[m.start] = true
		}
		r.PublishedOn = max(r.PublishedOn, m.filed)
	}
	cash := metricValue(operatingCash, k.quarter, v, prev)
	spending := metricValue(capex, k.quarter, v, prev)
	if cash.value != "" && spending.value != "" && cash.start == spending.start {
		diff := decimal.RequireFromString(cash.value).Sub(decimal.RequireFromString(spending.value))
		if amount, err := market.Amount(diff.String(), false); err == nil {
			r.FreeCashFlow = amount
			starts[cash.start] = true
			r.PublishedOn = max(r.PublishedOn, cash.filed, spending.filed)
		}
	}
	if len(starts) == 1 {
		for date := range starts {
			r.PeriodStart = date
		}
	}
	if k.quarter == 4 && len(starts) == 0 {
		return market.Report{}
	}
	return r
}
