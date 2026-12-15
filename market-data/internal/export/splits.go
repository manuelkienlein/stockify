package export

import (
	"context"
	"encoding/csv"
	"io"
	"strconv"

	"stockify/market-data/internal/market"
)

func writeSplits(ctx context.Context, w io.Writer, db Source, f market.Filter) error {
	out := csv.NewWriter(w)
	if err := out.Write([]string{"isin", "ex_date", "new_units", "old_units", "source"}); err != nil {
		return err
	}
	err := db.Splits(ctx, f, func(a market.Split) error {
		return out.Write([]string{a.ISIN, a.ExDate, strconv.Itoa(int(a.NewUnits)), strconv.Itoa(int(a.OldUnits)), a.Source})
	})
	if err != nil {
		return err
	}
	out.Flush()
	return out.Error()
}
