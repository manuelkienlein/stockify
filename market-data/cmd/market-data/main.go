package main

import (
	"context"
	"errors"
	"flag"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"strings"
	"syscall"
	"time"
	_ "time/tzdata"

	"github.com/robfig/cron/v3"
	"stockify/market-data/internal/api"
	"stockify/market-data/internal/archive"
	"stockify/market-data/internal/collector"
	"stockify/market-data/internal/config"
	"stockify/market-data/internal/eodhd"
	"stockify/market-data/internal/export"
	"stockify/market-data/internal/market"
	"stockify/market-data/internal/postgres"
)

func main() {
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	var level slog.Level
	if v := os.Getenv("LOG_LEVEL"); v != "" {
		if err := level.UnmarshalText([]byte(v)); err != nil {
			fmt.Fprintln(os.Stderr, "invalid LOG_LEVEL")
			os.Exit(2)
		}
	}
	slog.SetDefault(slog.New(slog.NewJSONHandler(os.Stderr, &slog.HandlerOptions{Level: level})))
	if err := run(ctx, os.Args[1:]); err != nil && !errors.Is(err, flag.ErrHelp) {
		slog.Error("market-data", "error", err)
		os.Exit(1)
	}
}

func run(ctx context.Context, args []string) error {
	command := "serve"
	if len(args) > 0 {
		command = args[0]
		args = args[1:]
	}
	flags := flag.NewFlagSet(command, flag.ContinueOnError)
	file := flags.String("config", "config.yaml", "YAML configuration file")
	var filter market.Filter
	var symbol, format, output string
	switch command {
	case "serve", "archive", "validate-config":
	case "sync", "export":
		flags.StringVar(&filter.From, "from", "", "first date (YYYY-MM-DD)")
		flags.StringVar(&filter.To, "to", "", "last date (YYYY-MM-DD)")
		if command == "sync" {
			flags.StringVar(&symbol, "symbol", "", "only sync one EODHD symbol, e.g. AAPL.US")
		} else {
			flags.StringVar(&filter.ISIN, "isin", "", "export only this ISIN")
			flags.StringVar(&format, "format", "zip", "zip or csv")
			flags.StringVar(&output, "output", "", "output filename (default prices.<format>)")
		}
	default:
		fmt.Fprintln(os.Stderr, "Usage: market-data [serve|sync|export|archive|validate-config] [flags]")
		if command == "--help" || command == "-h" {
			return nil
		}
		return errors.New("unknown command")
	}
	if err := flags.Parse(args); err != nil {
		return err
	}
	if flags.NArg() > 0 {
		return errors.New("unexpected arguments")
	}
	if err := filter.Validate(); err != nil {
		return err
	}
	c, err := config.Load(*file)
	if err != nil {
		return err
	}
	if command == "validate-config" {
		fmt.Println("Valid configuration")
		return nil
	}
	if command == "export" {
		if format != "csv" && format != "zip" {
			return errors.New("expected csv or zip")
		}
		if output == "" {
			output = "prices." + format
		}
	}
	if command == "sync" && filter.To != "" && filter.From == "" {
		return errors.New("sync --to requires --from")
	}
	if command == "sync" && filter.From > time.Now().UTC().Format(time.DateOnly) {
		return errors.New("sync cannot start in the future")
	}
	if command == "archive" && !c.Archive.Enabled {
		return errors.New("archive is disabled")
	}
	key := strings.TrimSpace(os.Getenv("MARKET_DATA_API_KEY"))
	token := strings.TrimSpace(os.Getenv("EODHD_API_TOKEN"))
	schedule := c.Sync.Prices.Enabled && c.Providers.EODHD.Enabled
	if command == "serve" && key == "" {
		return errors.New("MARKET_DATA_API_KEY is required")
	}
	if command == "sync" || command == "serve" && schedule {
		if !c.Providers.EODHD.Enabled || token == "" {
			return errors.New("enable EODHD and set EODHD_API_TOKEN for synchronization")
		}
	}
	initCtx, cancel := context.WithTimeout(ctx, 30*time.Second)
	defer cancel()
	db, err := postgres.Open(initCtx, os.Getenv("DATABASE_URL"))
	if err != nil {
		return err
	}
	defer db.Close()
	if command == "export" {
		return export.Atomic(output, func(w io.Writer) error { return export.Write(ctx, w, db, filter, format) })
	}
	app := application{cfg: c, store: db}
	if c.Archive.Enabled {
		target, err := archive.Open(initCtx, c.Archive)
		if err != nil {
			return err
		}
		dest := c.Archive.Path
		if c.Archive.Storage == "s3" {
			dest = strings.Join([]string{c.Archive.Endpoint, c.Archive.Bucket, c.Archive.Prefix}, "/")
		}
		app.archive = &archive.Writer{Target: target, Store: db, Destination: c.Archive.Storage + ":" + dest}
	}
	if command == "archive" {
		return db.Exclusive(ctx, func() error { return app.archive.Refresh(ctx, true) })
	}
	app.collector = collector.Collector{Store: db, Provider: eodhd.New(token, c.Providers.EODHD, db), Schedule: c.Sync.Prices}
	if c.Archive.Enabled && c.Archive.Raw {
		app.collector.Raw = app.archive.Raw
	}
	if err := db.Exclusive(ctx, func() error {
		if err := db.Migrate(initCtx); err != nil {
			return err
		}
		if err := db.Configure(initCtx, c.Instruments); err != nil {
			return err
		}
		cancel()
		if command == "sync" {
			req := collector.Request{Symbol: symbol}
			if filter.From != "" {
				req.From, _ = market.Date(filter.From)
			}
			if filter.To != "" {
				req.To, _ = market.Date(filter.To)
			}
			return app.sync(ctx, req)
		}
		return nil
	}); err != nil {
		return err
	}
	if command == "sync" {
		return nil
	}
	return app.serve(ctx, key, schedule)
}

type application struct {
	cfg       config.Config
	store     *postgres.Store
	collector collector.Collector
	archive   *archive.Writer
}

func (a application) sync(ctx context.Context, req collector.Request) error {
	err := a.collector.Sync(ctx, req)
	if a.archive != nil {
		err = errors.Join(err, a.archive.Refresh(ctx, false))
	}
	return err
}

func (a application) serve(ctx context.Context, key string, schedule bool) error {
	ctx, cancel := context.WithCancel(ctx)
	defer cancel()
	zone, _ := time.LoadLocation(a.cfg.Scheduler.Timezone)
	scheduler := cron.New(cron.WithLocation(zone))
	if schedule {
		_, err := scheduler.AddFunc(a.cfg.Sync.Prices.Cron, func() {
			if err := a.store.Exclusive(ctx, func() error { return a.sync(ctx, collector.Request{}) }); err != nil {
				slog.Error("scheduled sync", "error", err)
			}
		})
		if err != nil {
			return err
		}
		scheduler.Start()
	}
	server := &http.Server{
		Addr:              fmt.Sprintf(":%d", a.cfg.Server.Port),
		Handler:           api.New(a.store, key),
		ReadHeaderTimeout: 5 * time.Second,
		ReadTimeout:       15 * time.Second,
		WriteTimeout:      5 * time.Minute,
		IdleTimeout:       time.Minute,
	}
	done := make(chan error, 1)
	go func() { done <- server.ListenAndServe() }()
	slog.Info("market-data started", "address", server.Addr, "scheduler", schedule)
	var err error
	select {
	case <-ctx.Done():
	case err = <-done:
	}
	cancel()
	stopped := scheduler.Stop()
	shutdown, stop := context.WithTimeout(context.Background(), 15*time.Second)
	defer stop()
	if shutdownErr := server.Shutdown(shutdown); shutdownErr != nil {
		server.Close()
		err = errors.Join(err, shutdownErr)
	}
	select {
	case <-stopped.Done():
	case <-shutdown.Done():
		return shutdown.Err()
	}
	return err
}
