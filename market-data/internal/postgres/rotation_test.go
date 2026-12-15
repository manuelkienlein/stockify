package postgres

import (
	"testing"
	"time"

	"stockify/market-data/internal/market"
)

func TestPriceRotationSixtyFeedsTwentyUnits(t *testing.T) {
	start := time.Date(2026, 1, 1, 0, 0, 0, 0, time.UTC)
	feeds := make([]market.Feed, 60)
	for i := range feeds {
		feeds[i].ID = int64(i + 1)
	}
	for cycle := 0; cycle < 3; cycle++ {
		seen := map[int64]bool{}
		for day := 0; day < 3; day++ {
			orderFeeds(feeds)
			for i := range 20 {
				f := &feeds[i]
				if seen[f.ID] {
					t.Fatalf("feed %d repeated before all 60 were visited in cycle %d", f.ID, cycle)
				}
				seen[f.ID] = true
				date := start.AddDate(0, 0, cycle*3+day)
				attempt := date.Add(22*time.Hour + time.Duration(i)*time.Second)
				f.LastAttempt = &attempt
				// One symbol never returns a quote, another stops updating.
				if f.ID != 1 && (f.ID != 2 || cycle == 0) {
					f.Last = &date
				}
			}
			// The 21st feed hit the limit and retains the old attempt.
		}
		if len(seen) != 60 {
			t.Fatalf("only %d distinct feeds", len(seen))
		}
	}
}

func TestOldestQuoteAndAttemptOrder(t *testing.T) {
	old := time.Date(2026, 1, 2, 0, 0, 0, 0, time.UTC)
	recent := old.AddDate(0, 0, 2)
	today := recent.AddDate(0, 0, 1)
	feeds := []market.Feed{
		{ID: 1, Last: &recent},
		{ID: 2, Last: &old, LastAttempt: &today},
		{ID: 3, Last: &old},
		{ID: 4},
		{ID: 5, Last: &old, SplitOnly: true, SplitChecked: &recent},
		{ID: 6, Last: &old, SplitOnly: true, LastAttempt: &today},
	}
	orderFeeds(feeds)
	for i, id := range []int64{4, 3, 1, 5, 6, 2} {
		if feeds[i].ID != id {
			t.Fatal(feeds)
		}
	}
}
