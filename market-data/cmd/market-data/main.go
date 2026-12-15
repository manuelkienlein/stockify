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
	"slices"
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
	"stockify/market-data/internal/market"
	"stockify/market-data/internal/postgres"
	"stockify/market-data/internal/sec"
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
	loadSeed := func(includeInstruments bool) (market.Seed, error) {
		return config.LoadSeed(o.initDir(), includeInstruments)
	}
	if o.command == "validate-config" {
		if _, err := loadSeed(true); err != nil {
			return err
		}
		fmt.Println("Valid configuration")
		return nil
	}
	if o.command == "export" {
		if err := o.checkOutput(); err != nil {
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
	adminKey := strings.TrimSpace(os.Getenv("MARKET_DATA_ADMIN_KEY"))
	if o.command == "serve" && adminKey != "" && adminKey == key {
		return errors.New("MARKET_DATA_ADMIN_KEY must be different from MARKET_DATA_API_KEY")
	}
	token := strings.TrimSpace(os.Getenv("EODHD_API_TOKEN"))
	if o.command == "serve" && key == "" {
		return errors.New("MARKET_DATA_API_KEY is required")
	}
	if o.provider != "" {
		c.Sync.Fundamentals.Providers = []string{o.provider}
	}
	contact := strings.TrimSpace(os.Getenv("SEC_CONTACT"))
	useEODHD := selected.fundamentals && slices.Contains(c.Sync.Fundamentals.Providers, "eodhd")
	if useEODHD && !c.Providers.EODHD.Enabled {
		return errors.New("EODHD is disabled")
	}
	if selected.fundamentals && slices.Contains(c.Sync.Fundamentals.Providers, "sec") {
		if _, err := sec.New(contact); err != nil {
			return err
		}
	}
	if (selected.prices || useEODHD) && token == "" {
		return errors.New("set EODHD_API_TOKEN for EODHD synchronization")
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
	client := eodhd.New(token, c.Providers.EODHD, db)
	app := application{cfg: c, store: db, eodhd: client, contact: contact}
	if c.Archive.Enabled && o.only != "fundamentals" && o.only != "catalog" {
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
	app.collector = collector.Collector{Store: db, Provider: client, Schedule: c.Sync.Prices}
	app.fx = collector.FX{Store: db, Provider: ecb.New(c.Sync.FX.Timeout), Schedule: c.Sync.FX}
	if app.archive != nil && c.Archive.Raw {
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
		if err := db.Initialize(initCtx, loadSeed); err != nil {
			return err
		}
		if o.only == "catalog" {
			return nil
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
	return app.serve(ctx, key, adminKey, selected)
}

type application struct {
	cfg       config.Config
	store     *postgres.Store
	collector collector.Collector
	eodhd     *eodhd.Client
	contact   string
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
	if selected.fundamentals {
		err = errors.Join(err, a.fundamentals(ctx, req.Symbol))
	}
	if a.archive != nil && (selected.prices || selected.fx) {
		err = errors.Join(err, a.archive.Refresh(ctx, false))
	}
	return err
}

func (a application) serve(ctx context.Context, key, adminKey string, selected jobs) error {
	ctx, cancel := context.WithCancel(ctx)
	defer cancel()
	zone, _ := time.LoadLocation(a.cfg.Scheduler.Timezone)
	scheduler := cron.New(cron.WithLocation(zone), cron.WithChain(cron.SkipIfStillRunning(cron.DefaultLogger)))
	// Serialize scheduled writers, including jobs in the same minute.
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
	if selected.fundamentals {
		if err := add(a.cfg.Sync.Fundamentals.Cron, jobs{fundamentals: true}); err != nil {
			return err
		}
	}
	scheduler.Start()
	server := &http.Server{
		Addr:              fmt.Sprintf(":%d", a.cfg.Server.Port),
		Handler:           api.New(a.store, key, adminKey),
		ReadHeaderTimeout: 5 * time.Second,
		ReadTimeout:       15 * time.Second,
		WriteTimeout:      5 * time.Minute,
		IdleTimeout:       time.Minute,
	}
	done := make(chan error, 1)
	go func() { done <- server.ListenAndServe() }()
	slog.Info("market-data started", "address", server.Addr, "prices", selected.prices, "fx", selected.fx, "fundamentals", selected.fundamentals)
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
