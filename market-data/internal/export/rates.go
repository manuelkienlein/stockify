package export

import (
	"context"
	"encoding/csv"
	"errors"
	"io"

	"github.com/shopspring/decimal"
	"stockify/market-data/internal/market"
)

func writeRates(ctx context.Context, w io.Writer, db Source, f market.Filter) error {
	out := csv.NewWriter(w)
	if err := out.Write([]string{"currency", "rate_date", "eur_per_unit", "source"}); err != nil {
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
		return out.Write([]string{row.Quote, row.Date, perUnit.String(), row.Source})
	})
	if err != nil {
		return err
	}
	out.Flush()
	return out.Error()
}
