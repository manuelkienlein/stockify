package export

import (
	"archive/zip"
	"context"
	"encoding/csv"
	"io"
	"strconv"

	"stockify/market-data/internal/market"
)

func writeReports(ctx context.Context, w io.Writer, db Source, f market.Filter, refs *references) error {
	out := csv.NewWriter(w)
	if err := out.Write([]string{"isin", "fiscal_year", "fiscal_period", "period_start", "period_end", "published_on", "currency", "source", "revenue", "operating_income", "net_income", "total_assets", "free_cash_flow", "eps"}); err != nil {
		return err
	}
	if err := db.Reports(ctx, f, func(r market.Report) error {
		if refs != nil {
			refs.currencies[r.Currency] = true
		}
		return out.Write([]string{r.ISIN, strconv.Itoa(r.FiscalYear), r.FiscalPeriod, r.PeriodStart, r.PeriodEnd, r.PublishedOn, r.Currency, r.Source, r.Revenue, r.OperatingIncome, r.NetIncome, r.TotalAssets, r.FreeCashFlow, r.EPS})
	}); err != nil {
		return err
	}
	out.Flush()
	return out.Error()
}

// Always include the header, even before the first fundamentals sync.
func zipReports(ctx context.Context, z *zip.Writer, b *budget, db Source, f market.Filter, refs *references) error {
	entry, err := z.Create("stockify-data/reports.csv")
	if err != nil {
		return err
	}
	b.w = entry
	return writeReports(ctx, b, db, f, refs)
}
