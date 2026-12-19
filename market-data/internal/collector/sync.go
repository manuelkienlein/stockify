package collector

import (
	"context"
	"errors"
	"fmt"
	"slices"
	"strings"
	"sync"
	"time"

	"github.com/shopspring/decimal"

	"stockify/market-data/internal/config"
	"stockify/market-data/internal/market"
	"stockify/market-data/internal/observability"
)

type Provider interface {
	Prices(context.Context, string, time.Time, time.Time) ([]market.Price, error)
}

type SplitProvider interface {
	Splits(context.Context, string, string, time.Time) ([]market.Split, error)
}

type Collector struct {
	Splits   SplitProvider
	Store    PriceStore
	Provider Provider
	Schedule config.Schedule
}

type Request struct {
	Symbol, ISIN string
	From, To     time.Time
}

// Consume the ordered queue within the price scope. Stop issuing new work
// when the provider budget is exhausted.
func (c Collector) Sync(ctx context.Context, req Request) error {
	feeds, err := c.Store.Feeds(ctx, req.Symbol)
	if err != nil {
		return err
	}
	if req.Symbol != "" && len(feeds) == 0 {
		return fmt.Errorf("unknown enabled feed %s", req.Symbol)
	}
	feeds, actions := c.plan(feeds, time.Now().UTC().Truncate(24*time.Hour))
	if err := c.Store.Plan(ctx, len(feeds)); err != nil {
		return err
	}
	var mu sync.Mutex
	var failures []error
	var wg sync.WaitGroup
	halted := false
	for range min(c.Schedule.Concurrency, len(feeds)) {
		wg.Go(func() {
			for {
				mu.Lock()
				if halted || len(feeds) == 0 || ctx.Err() != nil {
					mu.Unlock()
					return
				}
				feed := feeds[0]
				feeds = feeds[1:]
				mu.Unlock()
				if err := c.run(ctx, feed, req, actions[feed.ISIN]); err != nil {
					mu.Lock()
					failures = append(failures, fmt.Errorf("%s: %w", feed.Symbol, err))
					if errors.Is(err, market.ErrCredentials) || errors.Is(err, market.ErrDailyLimit) || errors.Is(err, market.ErrBlocked) {
						halted = true
					}
					mu.Unlock()
				}
			}
		})
	}
	wg.Wait()
	return errors.Join(append(failures, ctx.Err())...)
}

// A split check belongs to the security, even if several listings are due.
// Keep one split-only task when its listing has a longer price interval.
func (c Collector) plan(feeds []market.Feed, today time.Time) ([]market.Feed, map[string]*splitRun) {
	actions := make(map[string]*splitRun)
	if c.Schedule.Splits && c.Splits != nil {
		for _, f := range feeds {
			if f.ISIN == "" {
				continue
			}
			if existing := actions[f.ISIN]; existing != nil && (!existing.only || f.SplitOnly) {
				continue
			}
			due := f.SplitChecked == nil || !today.Before(f.SplitChecked.AddDate(0, 0, c.Schedule.SplitIntervalDays))
			actions[f.ISIN] = &splitRun{symbol: f.Symbol, only: f.SplitOnly, due: due, today: today}
		}
	}
	work := feeds[:0]
	for _, f := range feeds {
		a := actions[f.ISIN]
		if !f.SplitOnly || (a != nil && a.only && a.due && a.symbol == f.Symbol) {
			work = append(work, f)
		}
	}
	return work, actions
}

func (c Collector) bounds(feed market.Feed, r Request) (time.Time, time.Time) {
	to := r.To
	if to.IsZero() {
		to = time.Now().UTC().Truncate(24 * time.Hour)
	}
	from := r.From
	if from.IsZero() {
		from = to.AddDate(0, 0, 1-c.Schedule.InitialDays)
		if feed.Last != nil {
			from = feed.Last.UTC().AddDate(0, 0, -c.Schedule.Overlap)
		}
	}
	return from, to
}

func (c Collector) run(ctx context.Context, f market.Feed, r Request, actions *splitRun) (cause error) {
	from, to := c.bounds(f, r)
	start := c.Store.Start
	if f.SplitOnly {
		start = c.Store.StartSplit
	}
	id, err := start(ctx, f.ID)
	if err != nil {
		return err
	}
	count := 0
	received := false
	defer func() {
		finish, cancel := context.WithTimeout(context.WithoutCancel(ctx), 5*time.Second)
		defer cancel()
		cause = errors.Join(cause, c.Store.FinishPrice(finish, id, count, cause, received))
		observability.Logger(ctx).Debug("price run finished", "run", id, "symbol", f.Symbol, "changed", count, "error", cause)
	}()
	if f.SplitOnly {
		return c.checkSplits(ctx, actions, f.ISIN, &count)
	}
	// After a deferred refresh, spend at most one request on corrections
	// before regular work. Explicit backfills keep their requested range.
	if f.RefreshFirst && r.From.IsZero() && r.To.IsZero() {
		if err := c.refreshHistory(ctx, f, to.AddDate(0, 0, 1), nil, &count); err != nil {
			return err
		}
	}
	// A split can spend the last credit before a price request. FinishPrice
	// leaves LastAttempt unchanged in that case, so give the feed first
	// turn next time, even if its shared split check is already due again.
	priceFirst := f.Last == nil || f.SplitChecked != nil &&
		(f.LastAttempt == nil || f.LastAttempt.Before(*f.SplitChecked))
	check := actions != nil && actions.due && priceFirst
	if actions != nil && actions.due && !priceFirst {
		err := c.checkSplits(ctx, actions, f.ISIN, &count)
		if errors.Is(err, market.ErrDailyLimit) || errors.Is(err, market.ErrBlocked) || errors.Is(err, market.ErrCredentials) {
			return err
		}
		// An unavailable split history must not suppress the price request.
		if err != nil {
			defer func() { cause = errors.Join(cause, err) }()
		}
	}
	// A successful HTTP response may omit a previously stored trading day.
	// Only skip dates actually received when processing a pending restatement.
	var fresh map[string]bool
	if f.ISIN != "" && r.To.IsZero() {
		fresh = make(map[string]bool)
	}
	for !from.After(to) {
		end := from.AddDate(0, 0, 729)
		if end.After(to) {
			end = to
		}
		rows, err := c.Provider.Prices(ctx, f.Symbol, from, end)
		if err != nil {
			return err
		}
		received = true
		if actions != nil && !actions.due && !check && largeMove(f, rows) {
			check = true
		}
		if fresh != nil {
			for _, row := range rows {
				fresh[row.Date] = true
			}
		}
		n, err := c.Store.Save(ctx, f.ID, rows)
		count += n
		if err != nil {
			return err
		}
		if check {
			if err := c.checkSplits(ctx, actions, f.ISIN, &count); err != nil {
				return err
			}
			check = false
		}
		from = end.AddDate(0, 0, 1)
	}
	// Keep explicitly bounded runs in their window. A later regular run
	// will pick up pending revisions outside it.
	if fresh == nil {
		return nil
	}
	return c.refreshHistory(ctx, f, to.AddDate(0, 0, 1), fresh, &count)
}

// Work backwards from the last affected bar, excluding the fresh tail.
// Checkpoint only after every previously known trading day has been returned.
// A nil fresh set is the one-window priority pass before the regular fetch.
func (c Collector) refreshHistory(ctx context.Context, f market.Feed, before time.Time, fresh map[string]bool, count *int) error {
	for {
		days, err := c.Store.RefreshWindow(ctx, f.ID, before)
		if err != nil {
			return err
		}
		if len(days) == 0 {
			return c.Store.AdvanceRefresh(ctx, f.ID, before, true)
		}
		if fresh[days[0].Format(time.DateOnly)] {
			// Requery below the confirmed prefix to preserve the store's
			// look-ahead even when the entire page is already current.
			for _, day := range days {
				if !fresh[day.Format(time.DateOnly)] {
					break
				}
				before = day
			}
			continue
		}
		end := days[0]
		earliest := end.AddDate(0, 0, -729)
		size := 1
		for size < len(days) && !days[size].Before(earliest) {
			size++
		}
		begin := days[size-1]
		n, err := c.downloadHistory(ctx, f, begin, end, days[:size])
		*count += n
		if err != nil {
			return err
		}
		done := size == len(days)
		if err := c.Store.AdvanceRefresh(ctx, f.ID, begin, done); err != nil {
			return err
		}
		if done || fresh == nil {
			return nil
		}
		before = begin
	}
}

type splitRun struct {
	once      sync.Once
	symbol    string
	only, due bool
	today     time.Time
	err       error
}

// All listings share one request, including an early check after a large move.
func (c Collector) checkSplits(ctx context.Context, a *splitRun, isin string, count *int) error {
	a.once.Do(func() {
		if !a.due {
			// If quota runs out after saving the jump, retry on the next run.
			if a.err = c.Store.InvalidateSplitCheck(ctx, isin); a.err != nil {
				return
			}
		}
		rows, err := c.Splits.Splits(ctx, a.symbol, isin, a.today)
		if err != nil {
			a.err = err
			return
		}
		var n int
		n, a.err = c.Store.SaveSplitCheck(ctx, isin, a.today, rows)
		*count += n
	})
	if a.err != nil {
		return fmt.Errorf("splits: %w", a.err)
	}
	return nil
}

// Only new trading days can trigger a check. Replaying a large move in the
// overlap must not spend credits every day. Never infer a ratio from prices.
func largeMove(f market.Feed, rows []market.Price) bool {
	if f.Last == nil || f.LastClose == "" {
		return false
	}
	last := f.Last.Format(time.DateOnly)
	previous, err := decimal.NewFromString(f.LastClose)
	if err != nil {
		return false
	}
	slices.SortFunc(rows, func(a, b market.Price) int { return strings.Compare(a.Date, b.Date) })
	for _, row := range rows {
		if row.Date < last {
			continue
		}
		close, err := decimal.NewFromString(row.Close)
		if err != nil {
			continue
		}
		if row.Date > last && close.Sub(previous).Abs().Mul(decimal.NewFromInt(10)).GreaterThanOrEqual(previous.Mul(decimal.NewFromInt(3))) {
			return true
		}
		previous = close
	}
	return false
}

func (c Collector) downloadHistory(ctx context.Context, f market.Feed, from, to time.Time, expected []time.Time) (int, error) {
	rows, err := c.Provider.Prices(ctx, f.Symbol, from, to)
	if err != nil {
		return 0, err
	}
	received := make(map[string]bool, len(rows))
	for _, row := range rows {
		received[row.Date] = true
	}
	for _, day := range expected {
		date := day.Format(time.DateOnly)
		if !received[date] {
			return 0, fmt.Errorf("incomplete price refresh: missing %s", date)
		}
	}
	return c.Store.Save(ctx, f.ID, rows)
}
