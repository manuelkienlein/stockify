package market

import "testing"

func TestExportScope(t *testing.T) {
	const isin = "US0231351067"
	for _, tc := range []struct {
		input                                ExportSelection
		catalog, prices, splits, reports, fx any
	}{
		{ExportSelection{Dataset: "ALL", All: true}, nil, nil, nil, nil, nil},
		{ExportSelection{Dataset: "ALL", Instruments: []string{isin, "crypto:BTC"}, Pairs: []string{"EUR/USD"}}, isin + ",crypto:BTC", isin + ",crypto:BTC", isin + ",crypto:BTC", isin + ",crypto:BTC", "EUR/USD"},
		{ExportSelection{Dataset: "PRICES", Instruments: []string{isin}}, isin, isin, isin, "", ""},
		{ExportSelection{Dataset: "SPLITS", All: true}, nil, "", nil, "", ""},
		{ExportSelection{Dataset: "REPORTS", Instruments: []string{isin}}, isin, "", "", isin, ""},
		{ExportSelection{Dataset: "CATALOG", Currencies: []string{"CHF"}}, "", "", "", "", ""},
		{ExportSelection{Dataset: "FX", Pairs: []string{"EUR/CHF"}}, "", "", "", "", "EUR/CHF"},
	} {
		if err := tc.input.Validate(); err != nil {
			t.Fatal(err)
		}
		f := Filter{Selection: &tc.input}
		for dataset, want := range map[string]any{"CATALOG": tc.catalog, "PRICES": tc.prices, "SPLITS": tc.splits, "REPORTS": tc.reports, "FX": tc.fx} {
			if got := f.Scope(dataset); got != want {
				t.Errorf("%s scope for %s: got %v, want %v", tc.input.Dataset, dataset, got, want)
			}
		}
	}
}

func TestInvalidSelectionCannotExpandToFullExport(t *testing.T) {
	for _, s := range []ExportSelection{
		{Dataset: "ALL"},
		{Dataset: "ALL", All: true, Currencies: []string{"EUR"}},
		{Dataset: "ALL", Instruments: []string{"crypto:BTC,crypto:ETH"}},
		{Dataset: "FX", Pairs: []string{"USD/USD"}},
		{Dataset: "FX", Instruments: []string{"crypto:ETH"}},
		{Dataset: "CATALOG", Pairs: []string{"EUR/USD"}},
		{Dataset: "PRICES", Currencies: []string{"USD"}},
		{Dataset: "OTHER", All: true},
	} {
		if s.Validate() == nil {
			t.Errorf("accepted invalid selection %+v", s)
		}
	}
}
