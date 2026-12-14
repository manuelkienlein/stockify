// Package export writes the Stockify catalog exchange format.
package export

import (
	"archive/zip"
	"context"
	"encoding/csv"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"

	"stockify/market-data/internal/market"
)

type Source interface {
	Quotes(context.Context, market.Filter, func(market.Quote) error) error
}

var header = []string{"isin", "symbol", "quote_date", "currency", "close_price", "source", "venue", "listing_symbol", "open_price", "high_price", "low_price", "adjusted_close", "volume", "recorded_at"}

func fields(q market.Quote) []string {
	return []string{q.ISIN, q.Symbol, q.Date, q.Currency, q.Close, q.Source, q.Exchange, q.Symbol, q.Open, q.High, q.Low, q.AdjustedClose, q.Volume, ""}
}

var ErrSize = errors.New("Stockify export exceeds size limit, narrow the date range or select an ISIN")

type budget struct {
	w         io.Writer
	remaining int64
}

func (b *budget) Write(p []byte) (int, error) {
	if int64(len(p)) > b.remaining {
		return 0, ErrSize
	}
	n, err := b.w.Write(p)
	b.remaining -= int64(n)
	return n, err
}

func Write(ctx context.Context, w io.Writer, db Source, f market.Filter, format string) error {
	out := &budget{w, 512 << 20}
	expanded := &budget{out, 4 << 30}
	var archive *zip.Writer
	if format == "zip" {
		archive = zip.NewWriter(out)
	} else if format != "csv" {
		return errors.New("expected csv or zip")
	}
	var csvOut *csv.Writer
	part := 0
	var partStart int64
	start := func() error {
		if archive != nil {
			filename := "stockify-data/prices.csv"
			if part > 0 {
				filename = fmt.Sprintf("stockify-data/prices-%04d.csv", part)
			}
			entry, err := archive.Create(filename)
			if err != nil {
				return err
			}
			expanded.w = entry
			part++
		}
		partStart = expanded.remaining
		csvOut = csv.NewWriter(expanded)
		return csvOut.Write(header)
	}
	if err := start(); err != nil {
		return err
	}
	err := db.Quotes(ctx, f, func(q market.Quote) error {
		// Allow for csv.Writer's buffer and one last row before splitting.
		if archive != nil && partStart-expanded.remaining >= (256<<20)-8192 {
			csvOut.Flush()
			if err := csvOut.Error(); err != nil {
				return err
			}
			if err := start(); err != nil {
				return err
			}
		}
		return csvOut.Write(fields(q))
	})
	if err != nil {
		return err
	}
	csvOut.Flush()
	if err := csvOut.Error(); err != nil {
		return err
	}
	if archive != nil {
		return archive.Close()
	}
	return nil
}

// Atomic publishes only complete files. A failed operation leaves its
// predecessor intact, including when a cron job is interrupted.
func Atomic(filename string, write func(io.Writer) error) error {
	dir := filepath.Dir(filename)
	if err := os.MkdirAll(dir, 0750); err != nil {
		return err
	}
	f, err := os.CreateTemp(dir, ".market-data-*")
	if err != nil {
		return err
	}
	defer os.Remove(f.Name())
	err = write(f)
	closeErr := f.Close()
	if err != nil {
		return err
	}
	if closeErr != nil {
		return closeErr
	}
	return os.Rename(f.Name(), filename)
}
