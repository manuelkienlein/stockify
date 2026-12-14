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
	"sync"
	"syscall"
	"time"
	_ "time/tzdata"

	"github.com/robfig/cron/v3"

	"stockify/market-data/internal/api"
	"stockify/market-data/internal/archive"
	"stockify/market-data/internal/collector"
	"stockify/market-data/internal/config"
	"stockify/market-data/internal/ecb"
	"stockify/market-data/internal/eodhd"
	"stockify/market-data/internal/export"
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
	o, err := parseArgs(args)
	if err != nil {
		return err
	}
	c, err := config.Load(o.configFile)
	if err != nil {
		return err
	}
	if o.command == "validate-config" {
		fmt.Println("Valid configuration")
		return nil
	}
	if o.command == "export" {
		if err := o.checkOutput(c.InstrumentsFile); err != nil {
			return err
		}
	}
	if o.command == "archive" && !c.Archive.Enabled {
		return errors.New("archive is disabled")
	}
	selected, err := o.jobs(c)
	if err != nil {
		return err
	}
	key := strings.TrimSpace(os.Getenv("MARKET_DATA_API_KEY"))
	token := strings.TrimSpace(os.Getenv("EODHD_API_TOKEN"))
	if o.command == "serve" && key == "" {
		return errors.New("MARKET_DATA_API_KEY is required")
	}
	if selected.prices && token == "" {
		return errors.New("set EODHD_API_TOKEN for price synchronization")
	}
	initCtx, cancel := context.WithTimeout(ctx, 30*time.Second)
	defer cancel()
	db, err := postgres.Open(initCtx, os.Getenv("DATABASE_URL"))
	if err != nil {
		return err
	}
	defer db.Close()
	if o.command == "export" {
		return export.Atomic(o.output, func(w io.Writer) error { return export.Write(ctx, w, db, o.filter, o.filename) })
	}
	if o.only == "catalog" {
		return db.Exclusive(initCtx, func() error {
			if err := db.Migrate(initCtx); err != nil {
				return err
			}
			return db.Configure(initCtx, c.Instruments)
		})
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
	if o.command == "archive" {
		return db.Exclusive(ctx, func() error { return app.archive.Refresh(ctx, true) })
	}
	app.collector = collector.Collector{Store: db, Provider: eodhd.New(token, c.Providers.EODHD, db), Schedule: c.Sync.Prices}
	app.fx = collector.FX{Store: db, Provider: ecb.New(c.Sync.FX.Timeout), Schedule: c.Sync.FX}
	if c.Archive.Enabled && c.Archive.Raw {
		app.fx.Raw = app.archive.RawFX
		app.collector.Raw = app.archive.Raw
	}
	if err := db.Exclusive(ctx, func() error {
		if err := db.Migrate(initCtx); err != nil {
			return err
		}
		if err := db.Recover(initCtx); err != nil {
			return err
		}
		if o.command == "serve" || selected.prices {
			if err := db.Configure(initCtx, c.Instruments); err != nil {
				return err
			}
		}
		cancel()
		if o.command == "sync" {
			return app.sync(ctx, selected, o.request())
		}
		return nil
	}); err != nil {
		return err
	}
	if o.command == "sync" {
		return nil
	}
	return app.serve(ctx, key, selected)
}

type application struct {
	cfg       config.Config
	store     *postgres.Store
	collector collector.Collector
	fx        collector.FX
	archive   *archive.Writer
}

func (a application) sync(ctx context.Context, selected jobs, req collector.Request) error {
	var err error
	if selected.fx {
		err = a.fx.Sync(ctx, req)
	}
	if selected.prices {
		err = errors.Join(err, a.collector.Sync(ctx, req))
	}
	if a.archive != nil {
		err = errors.Join(err, a.archive.Refresh(ctx, false))
	}
	return err
}

func (a application) serve(ctx context.Context, key string, selected jobs) error {
	ctx, cancel := context.WithCancel(ctx)
	defer cancel()
	zone, _ := time.LoadLocation(a.cfg.Scheduler.Timezone)
	scheduler := cron.New(cron.WithLocation(zone), cron.WithChain(cron.SkipIfStillRunning(cron.DefaultLogger)))
	// If both jobs share a minute, let the second one run once the first completes.
	var writer sync.Mutex
	add := func(spec string, job jobs) error {
		_, err := scheduler.AddFunc(spec, func() {
			writer.Lock()
			defer writer.Unlock()
			if ctx.Err() != nil {
				return
			}
			if err := a.store.Exclusive(ctx, func() error { return a.sync(ctx, job, collector.Request{}) }); err != nil {
				slog.Error("scheduled sync", "error", err)
			}
		})
		return err
	}
	if selected.prices {
		if err := add(a.cfg.Sync.Prices.Cron, jobs{prices: true}); err != nil {
			return err
		}
	}
	if selected.fx {
		if err := add(a.cfg.Sync.FX.Cron, jobs{fx: true}); err != nil {
			return err
		}
	}
	scheduler.Start()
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
	slog.Info("market-data started", "address", server.Addr, "prices", selected.prices, "fx", selected.fx)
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
