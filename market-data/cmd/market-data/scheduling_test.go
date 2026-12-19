package main

import (
	"context"
	"errors"
	"fmt"
	"strings"
	"testing"
	"time"

	"stockify/market-data/internal/collector"
	"stockify/market-data/internal/config"
	"stockify/market-data/internal/importcsv"
	"stockify/market-data/internal/jobs"
	"stockify/market-data/internal/market"
	"stockify/market-data/internal/postgres"
	"stockify/market-data/internal/scheduler"
)

func TestPriceIntervalsAndCatalogPages(t *testing.T) {
	ctx := t.Context()
	db := isolated(t)
	db.DefaultInterval = "WEEKLY"
	items := testInstruments()
	items[1].Interval = "MANUAL"
	initialize(t, db, items)
	provider := &fakeProvider{close: "93"}
	app := jobs.Service{Store: db, Prices: collector.Collector{Provider: provider, Schedule: config.Schedule{InitialDays: 365, Concurrency: 1}}}
	cron := market.Job{Origin: "cron", Request: market.SyncRequest{Dataset: "prices", Provider: "eodhd"}}
	for range 2 {
		if err := app.Execute(ctx, cron); err != nil {
			t.Fatal(err)
		}
	}
	if provider.calls != 1 {
		t.Fatal("not due or manual feed fetched", provider.calls)
	}
	matches, err := db.Listings(ctx, market.CatalogFilter{Search: "apple", Kind: "STOCK", Limit: 1})
	if err != nil || len(matches) != 1 || len(matches[0].Feeds) != 1 {
		t.Fatal(matches, err)
	}
	feed := matches[0].Feeds[0]
	if feed.Interval != "WEEKLY" || feed.LastSuccess == nil || feed.LastAttempt == nil || feed.NextSync == nil || feed.NextSync.Sub(*feed.LastSuccess) < 6*24*time.Hour {
		t.Fatal(feed)
	}
	if err := app.Sync(ctx, jobs.Selection{Prices: true}, collector.Request{Symbol: "AMZN.US"}); err != nil || provider.calls != 2 {
		t.Fatal(provider.calls, err)
	}
	if _, err := db.SavePriceSource(ctx, matches[0].ID, "eodhd", market.SourceInput{ProviderSymbol: "AAPL.US", Interval: "DISABLED"}); err != nil {
		t.Fatal(err)
	}
	// A replay without explicit flags must preserve the disabled state.
	if _, err := db.SavePriceSource(ctx, matches[0].ID, "eodhd", market.SourceInput{ProviderSymbol: "AAPL.US"}); err != nil {
		t.Fatal(err)
	}
	off := false
	page, err := db.Instruments(ctx, market.CatalogFilter{Search: "aap", Enabled: &off, Limit: 1})
	if err != nil || len(page) != 1 || page[0].ISIN != items[0].ISIN {
		t.Fatal(page, err)
	}
	if _, err := db.SaveInstrument(ctx, page[0].ID, market.InstrumentInput{ISIN: items[0].ISIN, Kind: "ETF", Name: "Apple"}); !errors.Is(err, market.ErrConflict) {
		t.Fatal(err)
	}
	if err := app.Sync(ctx, jobs.Selection{Prices: true}, collector.Request{Symbol: "AAPL.US"}); err == nil || provider.calls != 2 {
		t.Fatal(provider.calls, err)
	}
	batch, err := importcsv.Read("instruments", strings.NewReader("isin,name,kind,symbol,exchange,currency,provider,provider_symbol\n,Bitcoin,CRYPTO,BTC,XOFF,USD,eodhd,BTC-USD.CC"))
	if err != nil {
		t.Fatal(err)
	}
	db.DefaultInterval = "DISABLED"
	if _, err := db.Import(ctx, batch, true); err != nil {
		t.Fatal(err)
	}
	db.DefaultInterval = "MONTHLY"
	if _, err := db.Import(ctx, batch, false); err != nil {
		t.Fatal(err)
	}
	page2, err := db.Listings(ctx, market.CatalogFilter{Search: "btc-usd.cc", Limit: 1})
	if err != nil || len(page2) != 1 || len(page2[0].Feeds) != 1 || page2[0].Feeds[0].Interval != "MONTHLY" {
		t.Fatal(page2, err)
	}
}

func TestCancellationAndRetention(t *testing.T) {
	ctx, cancel := context.WithTimeout(t.Context(), 10*time.Second)
	defer cancel()
	db := isolated(t)
	req := market.SyncRequest{Dataset: "fx", Provider: "ecb"}
	for _, queued := range []bool{true, false} {
		j, err := db.Enqueue(ctx, req)
		if err != nil {
			t.Fatal(err)
		}
		if queued {
			if err := db.CancelJob(ctx, j.ID); err != nil {
				t.Fatal(err)
			}
		} else {
			err = db.RunJob(ctx, j, func(child context.Context, s *postgres.Store) error {
				if err := s.Plan(child, 2); err != nil {
					return err
				}
				id, err := s.StartFX(child)
				if err != nil {
					return err
				}
				if err := s.Finish(child, id, 7, nil); err != nil {
					return err
				}
				if err := db.CancelJob(ctx, j.ID); err != nil {
					return err
				}
				<-child.Done()
				return child.Err()
			})
			if !errors.Is(err, market.ErrCancelled) || ctx.Err() != nil {
				t.Fatal(err)
			}
		}
		if err := db.CancelJob(ctx, j.ID); !errors.Is(err, market.ErrConflict) {
			t.Fatal(err)
		}
		if _, err := db.ExecContext(ctx, "UPDATE sync_job SET finished_at=now()-interval '100 days' WHERE id=$1", j.ID); err != nil {
			t.Fatal(err)
		}
		if err := db.Prune(ctx, 90, 365); err != nil {
			t.Fatal(err)
		}
		rows, err := db.Jobs(ctx, j.ID, "", 1, 0)
		if err != nil || len(rows) != 1 || rows[0].Status != "cancelled" || !rows[0].CancelRequested {
			t.Fatal(rows, err)
		}
		if !queued && (rows[0].Rows != 7 || rows[0].Completed != 1 || rows[0].Planned != 2) {
			t.Fatal(rows)
		}
		if runs, err := db.Runs(ctx, j.ID, 10, 0); err != nil || len(runs) != 0 {
			t.Fatal(runs, err)
		}
	}
	if err := db.Prune(ctx, 90, 90); err != nil {
		t.Fatal(err)
	}
	if list, err := db.Jobs(ctx, 0, "", 10, 0); err != nil || len(list) != 0 {
		t.Fatal(list, err)
	}
}

func TestPrunePreservesJobTotalsAcrossBatches(t *testing.T) {
	ctx := t.Context()
	db := isolated(t)
	initialize(t, db, testInstruments()[:1])
	// One more run than a cleanup batch, with failures and partial writes.
	if _, err := db.ExecContext(ctx, `WITH job AS (
        INSERT INTO sync_job(scope, request, origin, status, planned, finished_at)
        VALUES ('prices', '{"dataset":"prices","provider":"eodhd"}', 'cron', 'partial', 5001, now()-interval '100 days')
        RETURNING id, finished_at
    )
    INSERT INTO sync_run(job_id, feed_id, status, rows_written, finished_at)
    SELECT job.id, f.id, CASE WHEN n IN (1,5001) THEN 'failed' ELSE 'ok' END, 2, job.finished_at
    FROM job CROSS JOIN price_feed f CROSS JOIN generate_series(1,5001) n`); err != nil {
		t.Fatal(err)
	}
	for pass := range 3 {
		if pass > 0 {
			if err := db.Prune(ctx, 90, 365); err != nil {
				t.Fatal(err)
			}
		}
		jobs, err := db.Jobs(ctx, 0, "", 1, 0)
		if err != nil || len(jobs) != 1 {
			t.Fatal(jobs, err)
		}
		job := jobs[0]
		if job.Runs != 5001 || job.Completed != 5001 || job.Failed != 2 || job.Rows != 10002 {
			t.Fatalf("after %d cleanup passes: %+v", pass, job)
		}
	}
	var remaining int
	if err := db.QueryRowContext(ctx, "SELECT count(*) FROM sync_run").Scan(&remaining); err != nil || remaining != 0 {
		t.Fatal(remaining, err)
	}
}

func TestReconciledQuotaAndFXConflict(t *testing.T) {
	ctx := t.Context()
	db := isolated(t)
	db.ReserveUnits = 2
	day := time.Now().UTC().Format(time.DateOnly)
	for _, n := range []int{7, 6} {
		if err := db.ReconcileUsage(ctx, day, n, 10); err != nil {
			t.Fatal(err)
		}
	}
	if _, err := db.Reserve(ctx, 20, 20, 1); err != nil {
		t.Fatal(err)
	}
	if _, err := db.Reserve(ctx, 20, 20, 1); !errors.Is(err, market.ErrDailyLimit) {
		t.Fatal(err)
	}
	state, err := db.Status(ctx)
	if err != nil || state.EODHD.Used != 8 || state.EODHD.PriceUnits != 1 || state.EODHD.RemoteDaily != 10 {
		t.Fatal(state, err)
	}
	for n, input := range []string{"base_currency,quote_currency,rate_date,rate\nUSD,EUR,2025-01-03,0.91", "base_currency,quote_currency,rate_date,rate\nEUR,USD,2025-01-03,0.92"} {
		b, err := importcsv.Read("fx_rates", strings.NewReader(input))
		if err != nil {
			t.Fatal(err)
		}
		if _, err = db.Import(ctx, b, false); n == 0 && err != nil || n == 1 && !errors.Is(err, market.ErrConflict) {
			t.Fatal(n, err)
		}
	}
}

type emptySplits struct{ calls int }

func (s *emptySplits) Splits(context.Context, string, string, time.Time) ([]market.Split, error) {
	s.calls++
	return []market.Split{}, nil
}

func TestIndependentWeeklySplitSchedule(t *testing.T) {
	ctx := t.Context()
	db := isolated(t)
	db.DefaultInterval = "MONTHLY"
	db.SplitIntervalDays = 7
	initialize(t, db, testInstruments()[:1])
	provider := &fakeProvider{close: "93"}
	splits := new(emptySplits)
	app := jobs.Service{Store: db, Prices: collector.Collector{
		Provider: provider, Splits: splits, Schedule: config.Schedule{Splits: true, SplitIntervalDays: 7, InitialDays: 365, Concurrency: 1},
	}}
	cron := market.Job{Origin: "cron", Request: market.SyncRequest{Dataset: "prices", Provider: "eodhd"}}
	checkDue := func(prices, checks int64) {
		t.Helper()
		status, err := db.Status(ctx)
		if err != nil || status.DueFeeds != prices || status.DueSplits != checks {
			t.Fatalf("due prices %d, checks %d: %v", status.DueFeeds, status.DueSplits, err)
		}
	}
	checkDue(1, 1)
	for range 2 {
		if err := app.Execute(ctx, cron); err != nil {
			t.Fatal(err)
		}
		checkDue(0, 0)
	}
	if provider.calls != 1 || splits.calls != 1 {
		t.Fatal(provider.calls, splits.calls)
	}
	var next time.Time
	if err := db.QueryRowContext(ctx, "SELECT next_sync_at FROM price_feed WHERE provider='EODHD'").Scan(&next); err != nil {
		t.Fatal(err)
	}
	if _, err := db.ExecContext(ctx, "UPDATE split_check SET checked_on=current_date-7"); err != nil {
		t.Fatal(err)
	}
	checkDue(0, 1)
	if err := app.Execute(ctx, cron); err != nil {
		t.Fatal(err)
	}
	checkDue(0, 0)
	if provider.calls != 1 || splits.calls != 2 {
		t.Fatal(provider.calls, splits.calls)
	}
	var same bool
	if err := db.QueryRowContext(ctx, "SELECT next_sync_at=$1 FROM price_feed WHERE provider='EODHD'", next).Scan(&same); err != nil || !same {
		t.Fatal("split check rescheduled prices", err)
	}
	if err := db.InvalidateSplitCheck(ctx, testInstruments()[0].ISIN); err != nil {
		t.Fatal(err)
	}
	checkDue(0, 1)
}

func TestCronCatchUpAndRestart(t *testing.T) {
	ctx := t.Context()
	db := isolated(t)
	app := jobs.Service{Store: db}
	app.Config.Scheduler.Timezone = "UTC"
	app.Config.Scheduler.CatchUpOnStartup = true
	app.Config.Scheduler.CatchUpMaxAge = time.Hour
	app.Config.Sync.Prices.Cron = fmt.Sprintf("%d * * * *", time.Now().UTC().Add(-5*time.Minute).Minute())
	start := func(enabled bool) {
		t.Helper()
		timer, err := scheduler.New(ctx, app, jobs.Selection{Prices: enabled})
		if err != nil {
			t.Fatal(err)
		}
		timer.CatchUp()
	}
	stale := func() {
		t.Helper()
		if _, err := db.ExecContext(ctx, "UPDATE sync_schedule SET last_slot=now()-interval '10 minutes'"); err != nil {
			t.Fatal(err)
		}
	}
	count := func(want int) {
		t.Helper()
		list, err := db.Jobs(ctx, 0, "", 100, 0)
		if err != nil || len(list) != want {
			t.Fatal(list, err)
		}
		for _, j := range list {
			if j.Origin != "cron" || j.Status != "ok" {
				t.Fatal(j)
			}
		}
	}
	start(true)
	count(0)
	stale()
	app.Config.Scheduler.CatchUpOnStartup = false
	start(true)
	count(0)
	app.Config.Scheduler.CatchUpOnStartup = true
	start(true)
	count(1)
	start(true)
	count(1)
	stale()
	start(false)
	start(true)
	count(1)
	stale()
	app.Config.Sync.Prices.Cron = fmt.Sprintf("%d * * * *", time.Now().UTC().Add(-3*time.Minute).Minute())
	start(true)
	count(1)
}

func TestCronSlotClaims(t *testing.T) {
	ctx := t.Context()
	db := isolated(t)
	slots, err := db.ConfigureSchedules(ctx, map[string]string{"prices": "UTC * * * * *"})
	if err != nil {
		t.Fatal(err)
	}
	j := market.Job{Origin: "cron", Request: market.SyncRequest{Dataset: "prices", Provider: "eodhd"}, ScheduledFor: slots["prices"].Add(time.Minute)}
	queued, err := db.Enqueue(ctx, j.Request)
	if err != nil {
		t.Fatal(err)
	}
	calls := 0
	run := func(context.Context, *postgres.Store) error { calls++; return market.ErrDailyLimit }
	if err := db.RunJob(ctx, j, run); !errors.Is(err, market.ErrBusy) {
		t.Fatal(err)
	}
	if err := db.CancelJob(ctx, queued.ID); err != nil {
		t.Fatal(err)
	}
	if err := db.RunJob(ctx, j, run); !errors.Is(err, market.ErrDailyLimit) {
		t.Fatal(err)
	}
	if err := db.RunJob(ctx, j, run); !errors.Is(err, market.ErrAlreadyScheduled) || calls != 1 {
		t.Fatal(err, calls)
	}
}

func TestDeferredRefreshTurn(t *testing.T) {
	db := isolated(t)
	ctx := t.Context()
	initialize(t, db, testInstruments()[:1])
	if _, err := db.ExecContext(ctx, `INSERT INTO price_refresh(feed_id,effective_date,through_date)
        SELECT id,current_date,current_date-1 FROM price_feed WHERE provider='EODHD'`); err != nil {
		t.Fatal(err)
	}
	status, err := db.Status(ctx)
	if err != nil || status.PendingRefreshes != 1 {
		t.Fatal(status, err)
	}
	for _, step := range []struct{ want, received bool }{{false, true}, {true, false}, {false, true}} {
		feeds, err := db.Feeds(ctx, "AAPL.US")
		if err != nil || len(feeds) != 1 || feeds[0].RefreshFirst != step.want {
			t.Fatal(feeds, err)
		}
		run, err := db.Start(ctx, feeds[0].ID)
		if err != nil {
			t.Fatal(err)
		}
		if err := db.FinishPrice(ctx, run, 0, market.ErrDailyLimit, step.received); err != nil {
			t.Fatal(err)
		}
	}
}
