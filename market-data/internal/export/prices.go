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
	"strings"
	"time"

	"stockify/market-data/internal/market"
)

type Source interface {
	Splits(context.Context, market.Filter, func(market.Split) error) error
	Currencies(context.Context, string) ([]market.Currency, error)
	Reports(context.Context, market.Filter, func(market.Report) error) error
	Catalog(context.Context, market.Filter, func(market.Subscription) error) error
	Rates(context.Context, market.Filter, func(market.Rate) error) error
	Quotes(context.Context, market.Filter, func(market.Quote) error) error
}

type snapshotSource interface {
	Snapshot(context.Context, func(Source) error) error
}

func revision(t time.Time) string {
	if t.IsZero() {
		return ""
	}
	return t.UTC().Format(time.RFC3339Nano)
}

var header = []string{"isin", "symbol", "quote_date", "currency", "close_price", "source", "venue", "listing_symbol", "open_price", "high_price", "low_price", "adjusted_close", "volume", "recorded_at"}

func fields(q market.Quote) []string {
	symbol := q.Symbol
	if q.AssetCode != "" {
		symbol = q.AssetCode
	}
	return []string{q.ISIN, symbol, q.Date, q.Currency, q.Close, q.Source, q.Exchange, q.Symbol, q.Open, q.High, q.Low, q.AdjustedClose, q.Volume, ""}
}

var ErrSize = errors.New("export exceeds the Stockify size limit, narrow the date range or select an ISIN")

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

// Write uses the requested public filename to select datasets.
func Write(ctx context.Context, w io.Writer, db Source, f market.Filter, filename string) error {
	if snapshot, ok := db.(snapshotSource); ok && filename == "market-data.zip" {
		return snapshot.Snapshot(ctx, func(src Source) error { return write(ctx, w, src, f, filename) })
	}
	return write(ctx, w, db, f, filename)
}

func write(ctx context.Context, w io.Writer, db Source, f market.Filter, filename string) error {
	out := &budget{w, 512 << 20}
	expanded := &budget{out, 4 << 30}
	switch filename {
	case "splits.csv":
		return writeSplits(ctx, expanded, db, f)
	case "reports.csv":
		return writeReports(ctx, expanded, db, f, nil)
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
		return writeRates(ctx, expanded, db, f, nil)
	case "prices.zip", "market-data.zip":
		archive := zip.NewWriter(out)
		var refs *references
		if filename == "market-data.zip" {
			refs = &references{issuers: map[string]market.Organization{}, venues: map[string]bool{}, currencies: map[string]bool{}}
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
			if err := zipReports(ctx, archive, expanded, db, f, refs); err != nil {
				return err
			}
			splits, err := archive.Create("stockify-data/splits.csv")
			if err != nil {
				return err
			}
			expanded.w = splits
			splitFilter := f
			splitFilter.CatalogOnly = true
			if err := writeSplits(ctx, expanded, db, splitFilter); err != nil {
				return err
			}
			rates, err := archive.Create("stockify-data/fx_rates.csv")
			if err != nil {
				return err
			}
			expanded.w = rates
			if err := writeRates(ctx, expanded, db, f, refs); err != nil {
				return err
			}
			currencies, err := db.Currencies(ctx, "")
			if err != nil {
				return err
			}
			allCurrencies := f.InstrumentKey() == "" && f.ListingID == 0 && f.From == "" && f.To == ""
			if selection := f.Selection; selection != nil {
				for _, code := range selection.Currencies {
					refs.currencies[code] = true
				}
				allCurrencies = selection.All && (selection.Dataset == "ALL" || selection.Dataset == "CATALOG")
			}
			if allCurrencies {
				for _, c := range currencies {
					refs.currencies[c.Code] = true
				}
			}
			if err := refs.writeZip(archive, expanded, currencies); err != nil {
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
		columns := header
		if refs != nil {
			columns = append(columns, "source_updated_at")
		}
		return csvOut.Write(columns)
	}
	if err := start(); err != nil {
		return err
	}
	f.RawOnly = true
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
		row := fields(q)
		if refs != nil {
			refs.currencies[q.Currency] = true
			stamp := ""
			if strings.HasPrefix(q.Source, "EODHD.") {
				stamp = revision(q.Updated)
			}
			row = append(row, stamp)
		}
		return csvOut.Write(row)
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
