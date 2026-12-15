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
	Reports(context.Context, market.Filter, func(market.Report) error) error
	Catalog(context.Context, market.Filter, func(market.Subscription) error) error
	Rates(context.Context, market.Filter, func(market.Rate) error) error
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

// Write uses the requested public filename to select datasets. CSV files are
// also used for individual archive partitions.
func Write(ctx context.Context, w io.Writer, db Source, f market.Filter, filename string) error {
	out := &budget{w, 512 << 20}
	expanded := &budget{out, 4 << 30}
	switch filename {
	case "reports.csv":
		return writeReports(ctx, expanded, db, f)
	case "prices.csv":
		return writePrices(ctx, expanded, nil, db, f, nil)
	case "instruments.csv":
		return writeInstruments(ctx, expanded, db, f, nil)
	case "organizations.csv":
		refs := &references{issuers: map[string]market.Organization{}}
		if err := db.Catalog(ctx, f, func(i market.Subscription) error { refs.collect(i); return nil }); err != nil {
			return err
		}
		return refs.writeOrganizations(expanded)
	case "fx-rates.csv":
		return writeRates(ctx, expanded, db, f)
	case "prices.zip", "market-data.zip":
		archive := zip.NewWriter(out)
		var refs *references
		if filename == "market-data.zip" {
			refs = &references{issuers: map[string]market.Organization{}, venues: map[string]bool{}}
		}
		if err := writePrices(ctx, expanded, archive, db, f, refs); err != nil {
			return err
		}
		if refs != nil {
			instruments, err := archive.Create("stockify-data/instruments.csv")
			if err != nil {
				return err
			}
			expanded.w = instruments
			if err := writeInstruments(ctx, expanded, db, f, refs); err != nil {
				return err
			}
			if err := refs.writeZip(archive, expanded); err != nil {
				return err
			}
			if err := zipReports(ctx, archive, expanded, db, f); err != nil {
				return err
			}
			rates, err := archive.Create("stockify-data/fx_rates.csv")
			if err != nil {
				return err
			}
			expanded.w = rates
			if err := writeRates(ctx, expanded, db, f); err != nil {
				return err
			}
		}
		return archive.Close()
	default:
		return errors.New("unsupported export filename")
	}
}

func writePrices(ctx context.Context, expanded *budget, archive *zip.Writer, db Source, f market.Filter, refs *references) error {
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
		if refs != nil && q.Exchange != "" {
			refs.venues[q.Exchange] = true
		}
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
