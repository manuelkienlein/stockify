package market

import "time"

type Status struct {
	PendingRefreshes int64         `json:"pendingPriceRefreshes"`
	DBWaitCount      int64         `json:"-"`
	DBWaitDuration   time.Duration `json:"-"`
	DueFeeds         int64         `json:"duePriceFeeds"`
	DueSplits        int64         `json:"dueSplitChecks"`
	StaleFeeds       int64         `json:"stalePriceFeeds"`
	DBOpen           int           `json:"dbOpen"`
	DBInUse          int           `json:"dbInUse"`
	DBMax            int           `json:"dbMax"`
	AsOf             time.Time     `json:"asOf"`
	Instruments      int64         `json:"instruments"`
	Listings         int64         `json:"listings"`
	ActiveFeeds      int64         `json:"activePriceFeeds"`
	FXCurrencies     int64         `json:"fxCurrencies"`
	LatestPrice      string        `json:"latestPriceDate,omitempty"`
	LatestFX         string        `json:"latestRateDate,omitempty"`
	LatestReport     string        `json:"latestReportEnd,omitempty"`
	EODHD            Quota         `json:"eodhd"`
	Sync             []SyncStatus  `json:"sync"`
}

type Quota struct {
	Reserve          int        `json:"reserve"`
	Remaining        int        `json:"remaining"`
	RemoteDaily      int        `json:"remoteDailyLimit,omitempty"`
	Checked          *time.Time `json:"checkedAt,omitempty"`
	PriceUnits       int        `json:"priceUnits"`
	FundamentalUnits int        `json:"fundamentalUnits"`
	Used             int        `json:"unitsUsedToday"`
	Daily            int        `json:"dailyLimit"`
	Minute           int        `json:"requestsPerMinute"`
	LastMinute       int        `json:"requestsLastMinute"`
	BlockedUntil     *time.Time `json:"blockedUntil,omitempty"`
}

type SyncStatus struct {
	Dataset        string     `json:"dataset"`
	Provider       string     `json:"provider"`
	Enabled        bool       `json:"enabled"`
	Next           *time.Time `json:"nextScheduledAt,omitempty"`
	LastRunSuccess *time.Time `json:"lastSuccessfulRun,omitempty"`
	FailedRuns     int64      `json:"failedRuns"`
	Cancelled      int64      `json:"cancelled"`
	Partial        int64      `json:"partial"`
	Duration       float64    `json:"lastDurationSeconds"`
	Scope          string     `json:"-"` // Internal job key for scheduling and metrics.
	Queued         int64      `json:"queued"`
	Running        int64      `json:"running"`
	Succeeded      int64      `json:"succeeded"`
	Failed         int64      `json:"failed"`
	Deferred       int64      `json:"deferred"`
	LastSuccess    *time.Time `json:"lastSuccess,omitempty"`
	LastFailure    *time.Time `json:"lastFailure,omitempty"`
}
