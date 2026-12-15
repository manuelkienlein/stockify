package export

import (
	"context"
	"encoding/csv"
	"errors"
	"io"

	"github.com/shopspring/decimal"
	"stockify/market-data/internal/market"
)

func writeRates(ctx context.Context, w io.Writer, db Source, f market.Filter, refs *references) error {
	out := csv.NewWriter(w)
	columns := []string{"currency", "rate_date", "eur_per_unit", "source"}
	if refs != nil {
		columns = append(columns, "source_updated_at")
	}
	if err := out.Write(columns); err != nil {
		return err
	}
	err := db.Rates(ctx, f, func(row market.Rate) error {
		rate, err := decimal.NewFromString(row.Rate)
		if err != nil || !rate.IsPositive() || row.Base != "EUR" || !market.ValidForeignCurrency(row.Quote) {
			return errors.New("invalid exchange rate for Stockify")
		}
		// ECB publishes foreign units per EUR. Stockify needs EUR per foreign unit.
		perUnit := decimal.NewFromInt(1).DivRound(rate, 18)
		if perUnit.IsZero() {
			return errors.New("exchange rate outside Stockify precision")
		}
		exact := perUnit.String()
		if row.EURPerUnit != "" {
			exact = row.EURPerUnit
		}
		values := []string{row.Quote, row.Date, exact, row.Source}
		if refs != nil {
			refs.currencies[row.Quote] = true
			stamp := ""
			if row.Source == "ECB" {
				stamp = revision(row.Updated)
			}
			values = append(values, stamp)
		}
		return out.Write(values)
	})
	if err != nil {
		return err
	}
	out.Flush()
	return out.Error()
}
