package archive

import (
	"bytes"
	"compress/gzip"
	"context"
	"fmt"
	"io"
	"path"
	"path/filepath"
	"time"

	"github.com/aws/aws-sdk-go-v2/aws"
	awsconfig "github.com/aws/aws-sdk-go-v2/config"
	"github.com/aws/aws-sdk-go-v2/service/s3"

	"stockify/market-data/internal/config"
	"stockify/market-data/internal/export"
	"stockify/market-data/internal/market"
	"stockify/market-data/internal/postgres"
)

type Target interface {
	Put(context.Context, string, []byte) error
}

type filesystem string

func (d filesystem) Put(ctx context.Context, key string, data []byte) error {
	if err := ctx.Err(); err != nil {
		return err
	}
	return export.Atomic(filepath.Join(string(d), key), func(w io.Writer) error {
		_, err := w.Write(data)
		return err
	})
}

type bucket struct {
	client       *s3.Client
	name, prefix string
}

func (b bucket) Put(ctx context.Context, key string, data []byte) error {
	ctx, cancel := context.WithTimeout(ctx, 2*time.Minute)
	defer cancel()
	_, err := b.client.PutObject(ctx, &s3.PutObjectInput{
		Bucket: aws.String(b.name), Key: aws.String(path.Join(b.prefix, key)), Body: bytes.NewReader(data), ContentType: aws.String("application/gzip"),
	})
	return err
}

func Open(ctx context.Context, c config.Archive) (Target, error) {
	if c.Storage == "filesystem" {
		return filesystem(c.Path), nil
	}
	cfg, err := awsconfig.LoadDefaultConfig(ctx, awsconfig.WithRegion(c.Region))
	if err != nil {
		return nil, err
	}
	client := s3.NewFromConfig(cfg, func(o *s3.Options) {
		if c.Endpoint != "" {
			o.BaseEndpoint = aws.String(c.Endpoint)
			o.UsePathStyle = true
		}
	})
	return bucket{client, c.Bucket, c.Prefix}, nil
}

type Writer struct {
	Target      Target
	Destination string
	Store       *postgres.Store
}

// Only advance the checkpoint after the complete set has been published.
// A failed upload will be picked up on the next run even without new prices.
func (w Writer) Refresh(ctx context.Context, full bool) error {
	var since *time.Time
	var now time.Time
	err := w.Store.QueryRowContext(ctx, `SELECT now(),(SELECT through_time FROM archive_checkpoint WHERE destination=$1)`, w.Destination).Scan(&now, &since)
	if err != nil {
		return err
	}
	if full {
		since = nil
	}
	if err := w.writePartitions(ctx, since); err != nil {
		return err
	}
	_, err = w.Store.ExecContext(ctx, `INSERT INTO archive_checkpoint(destination,through_time) VALUES($1,$2)
 ON CONFLICT(destination) DO UPDATE SET through_time=excluded.through_time`, w.Destination, now)
	return err
}

// Each normalized file is bounded to one calendar year of one daily feed.
// Rebuild whole years so late corrections replace any stale rows.
func (w Writer) writePartitions(ctx context.Context, since *time.Time) error {
	parts, err := w.Store.Partitions(ctx, since)
	if err != nil {
		return err
	}
	for _, part := range parts {
		key := fmt.Sprintf("prices/%s/%04d.csv.gz", part.Source, part.Year)
		f := market.Filter{FeedID: part.FeedID, From: fmt.Sprintf("%04d-01-01", part.Year), To: fmt.Sprintf("%04d-12-31", part.Year)}
		if err := w.put(ctx, key, func(dest io.Writer) error {
			return export.Write(ctx, dest, w.Store, f, "prices.csv")
		}); err != nil {
			return err
		}
	}
	years, err := w.Store.RateYears(ctx, since)
	if err != nil {
		return err
	}
	for _, year := range years {
		key := fmt.Sprintf("fx/ECB/%04d.csv.gz", year)
		f := market.Filter{From: fmt.Sprintf("%04d-01-01", year), To: fmt.Sprintf("%04d-12-31", year)}
		if err := w.put(ctx, key, func(dest io.Writer) error { return export.Write(ctx, dest, w.Store, f, "fx-rates.csv") }); err != nil {
			return err
		}
	}
	return nil
}

func (w Writer) Raw(ctx context.Context, symbol string, data []byte) error {
	key := "raw/EODHD/" + symbol + "/" + time.Now().UTC().Format("2006/01/20060102T150405.000000000Z") + ".json.gz"
	return w.put(ctx, key, func(dest io.Writer) error { _, err := dest.Write(data); return err })
}

func (w Writer) put(ctx context.Context, key string, write func(io.Writer) error) error {
	var b bytes.Buffer
	zipped := gzip.NewWriter(&b)
	if err := write(zipped); err != nil {
		return err
	}
	if err := zipped.Close(); err != nil {
		return err
	}
	return w.Target.Put(ctx, key, b.Bytes())
}

func (w Writer) RawFX(ctx context.Context, data []byte) error {
	key := "raw/ECB/" + time.Now().UTC().Format("2006/01/20060102T150405.000000000Z") + ".csv.gz"
	return w.put(ctx, key, func(dest io.Writer) error { _, err := dest.Write(data); return err })
}
