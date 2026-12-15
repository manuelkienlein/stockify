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
	columns := []string{"base_currency", "quote_currency", "rate_date", "rate", "source"}
	if refs != nil {
		columns = append(columns, "source_updated_at")
	}
	if err := out.Write(columns); err != nil {
		return err
	}
	err := db.Rates(ctx, f, func(row market.Rate) error {
		rate, err := decimal.NewFromString(row.Rate)
		if err != nil || !rate.IsPositive() || !market.ValidCurrency(row.Base) || !market.ValidCurrency(row.Quote) || row.Base == row.Quote {
			return errors.New("invalid exchange rate for Stockify")
		}
		base, quote, value := row.Base, row.Quote, rate.String()
		// Preserve the key and exact amount of previously imported ECB and manual EUR rates.
		if row.Base == "EUR" && (row.Source == "ECB" || row.EURPerUnit != "") {
			base, quote = row.Quote, row.Base
			value = row.EURPerUnit
			if value == "" {
				inverse := decimal.NewFromInt(1).DivRound(rate, 18)
				if !inverse.IsPositive() {
					return errors.New("rate outside Stockify precision")
				}
				value = inverse.String()
			}
		}
		values := []string{base, quote, row.Date, value, row.Source}
		if refs != nil {
			refs.currencies[base] = true
			refs.currencies[quote] = true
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
