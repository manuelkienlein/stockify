package main

import (
	"context"
	"encoding/json"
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
	"syscall"
	"time"
	_ "time/tzdata"

	"stockify/market-data/internal/api"
	"stockify/market-data/internal/archive"
	"stockify/market-data/internal/collector"
	"stockify/market-data/internal/config"
	"stockify/market-data/internal/ecb"
	"stockify/market-data/internal/eodhd"
	"stockify/market-data/internal/export"
	"stockify/market-data/internal/importcsv"
	"stockify/market-data/internal/jobs"
	"stockify/market-data/internal/market"
	"stockify/market-data/internal/postgres"
	"stockify/market-data/internal/scheduler"
	"stockify/market-data/internal/sec"
)

func main() {
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	env, err := config.LoadEnvironment()
	if err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(2)
	}
	slog.SetDefault(slog.New(slog.NewJSONHandler(os.Stderr, &slog.HandlerOptions{Level: env.LogLevel})))
	if err := run(ctx, os.Args[1:], env); err != nil && !errors.Is(err, flag.ErrHelp) {
		slog.Error("market-data", "error", err)
		os.Exit(1)
	}
}

func run(ctx context.Context, args []string, env config.Environment) error {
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
	if o.command == "serve" && env.AdminKey != "" && env.AdminKey == env.APIKey {
		return errors.New("MARKET_DATA_ADMIN_KEY must be different from MARKET_DATA_API_KEY")
	}
	if o.command == "serve" && env.APIKey == "" {
		return errors.New("MARKET_DATA_API_KEY is required")
	}
	if o.provider == "eodhd" && !slices.Contains(c.Sync.Fundamentals.Providers, "eodhd") {
		return errors.New("EODHD fundamentals require explicit configuration in sync.fundamentals.providers")
	}
	if o.provider != "" {
		c.Sync.Fundamentals.Providers = []string{o.provider}
	}
	useEODHD := selected.Fundamentals && slices.Contains(c.Sync.Fundamentals.Providers, "eodhd")
	if useEODHD && !c.Providers.EODHD.Enabled {
		return errors.New("EODHD is disabled")
	}
	if selected.Fundamentals && slices.Contains(c.Sync.Fundamentals.Providers, "sec") {
		if _, err := sec.New(env.SECContact); err != nil {
			return err
		}
	}
	if (selected.Prices || useEODHD) && env.EODHDToken == "" {
		return errors.New("set EODHD_API_TOKEN for EODHD synchronization")
	}
	initCtx, cancel := context.WithTimeout(ctx, 30*time.Second)
	defer cancel()
	db, err := postgres.Open(initCtx, env.DatabaseURL)
	if err != nil {
		return err
	}
	defer db.Close()
	db.DefaultInterval = c.Sync.Prices.DefaultInterval
	db.ReserveUnits = c.Providers.EODHD.Reserve
	if o.command == "import" {
		src := os.Stdin
		if o.input != "-" {
			src, err = os.Open(o.input)
			if err != nil {
				return err
			}
			defer src.Close()
		}
		batch, err := importcsv.Read(o.dataset, src)
		if err != nil {
			return err
		}
		result, err := db.Import(ctx, batch, o.preview)
		if err != nil {
			return err
		}
		return json.NewEncoder(os.Stdout).Encode(result)
	}
	if o.command == "export" {
		return export.Atomic(o.output, func(w io.Writer) error { return export.Write(ctx, w, db, o.filter, o.filename) })
	}
	client := eodhd.New(env.EODHDToken, c.Providers.EODHD, db)
	app := jobs.Service{Config: c, Store: db, EODHD: client, Contact: env.SECContact, HasToken: env.EODHDToken != ""}
	if c.Archive.Enabled && o.only != "fundamentals" && o.only != "catalog" {
		target, err := archive.Open(initCtx, c.Archive)
		if err != nil {
			return err
		}
		dest := c.Archive.Path
		if c.Archive.Storage == "s3" {
			dest = strings.Join([]string{c.Archive.Endpoint, c.Archive.Bucket, c.Archive.Prefix}, "/")
		}
		app.Archive = &archive.Writer{Target: target, Store: db, Destination: c.Archive.Storage + ":" + dest}
	}
	if o.command == "archive" {
		return app.Archive.Refresh(ctx, true)
	}
	app.Prices = collector.Collector{Store: db, Provider: client, Schedule: c.Sync.Prices}
	app.FX = collector.FX{Store: db, Provider: ecb.New(c.Sync.FX.Timeout), Schedule: c.Sync.FX}
	if app.Archive != nil && c.Archive.Raw {
		app.FX.Raw = app.Archive.RawFX
		app.Prices.Raw = app.Archive.Raw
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
		return nil
	}); err != nil {
		return err
	}
	cancel()
	if o.command == "sync" {
		return app.Sync(ctx, selected, o.request())
	}
	return serve(app, ctx, env.APIKey, env.AdminKey, selected)
}

func serve(a jobs.Service, ctx context.Context, key, adminKey string, selected jobs.Selection) error {
	ctx, cancel := context.WithCancel(ctx)
	defer cancel()
	timer, err := scheduler.New(ctx, a, selected)
	if err != nil {
		return err
	}
	workersDone := make(chan struct{})
	go func() { defer close(workersDone); a.Work(ctx) }()
	timer.Start()
	server := &http.Server{
		Addr: fmt.Sprintf(":%d", a.Config.Server.Port),
		Handler: api.New(a.Store, key, adminKey, api.Options{
			Check:      a.Available,
			MaxExports: a.Config.Server.MaxExports,
			Reserve:    a.Config.Providers.EODHD.Reserve,
			Daily:      a.Config.Providers.EODHD.Daily,
			Minute:     a.Config.Providers.EODHD.Minute,
		}),
		ReadHeaderTimeout: 5 * time.Second,
		ReadTimeout:       15 * time.Second,
		WriteTimeout:      5 * time.Minute,
		IdleTimeout:       time.Minute,
	}
	done := make(chan error, 1)
	go func() { done <- server.ListenAndServe() }()
	slog.Info("market-data started", "address", server.Addr, "prices", selected.Prices, "fx", selected.FX, "fundamentals", selected.Fundamentals)
	err = nil
	select {
	case <-ctx.Done():
	case err = <-done:
	}
	cancel()
	stopped := timer.Stop()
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
	select {
	case <-workersDone:
	case <-shutdown.Done():
		return shutdown.Err()
	}
	return err
}
