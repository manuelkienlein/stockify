package market

import "time"

type Status struct {
	AsOf         time.Time    `json:"asOf"`
	Instruments  int64        `json:"instruments"`
	Listings     int64        `json:"listings"`
	ActiveFeeds  int64        `json:"activePriceFeeds"`
	FXCurrencies int64        `json:"fxCurrencies"`
	LatestPrice  string       `json:"latestPriceDate,omitempty"`
	LatestFX     string       `json:"latestRateDate,omitempty"`
	LatestReport string       `json:"latestReportEnd,omitempty"`
	EODHD        Quota        `json:"eodhd"`
	Sync         []SyncStatus `json:"sync"`
}

type Quota struct {
	Used         int        `json:"unitsUsedToday"`
	Daily        int        `json:"dailyLimit"`
	Minute       int        `json:"requestsPerMinute"`
	LastMinute   int        `json:"requestsLastMinute"`
	BlockedUntil *time.Time `json:"blockedUntil,omitempty"`
}

type SyncStatus struct {
	Scope       string     `json:"scope"`
	Queued      int64      `json:"queued"`
	Running     int64      `json:"running"`
	Succeeded   int64      `json:"succeeded"`
	Failed      int64      `json:"failed"`
	Deferred    int64      `json:"deferred"`
	LastSuccess *time.Time `json:"lastSuccess,omitempty"`
	LastFailure *time.Time `json:"lastFailure,omitempty"`
}
