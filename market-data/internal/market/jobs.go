package market

import (
	"errors"
	"time"
)

const (
	FillMissing = "fill_missing"
	Overwrite   = "overwrite"
)

// Each request operates on one source and consumes only its own quota.
type SyncRequest struct {
	Dataset  string `json:"dataset"`
	Mode     string `json:"mode,omitempty"`
	Provider string `json:"provider,omitempty"`
	Symbol   string `json:"symbol,omitempty"`
	ISIN     string `json:"isin,omitempty"`
	From     string `json:"from,omitempty"`
	To       string `json:"to,omitempty"`
}

func (r SyncRequest) Scope() string {
	if r.Dataset == "metadata" {
		return "metadata_" + r.Provider
	}
	if r.Dataset == "fundamentals" {
		return r.Provider
	}
	return r.Dataset
}

func (r *SyncRequest) Normalize(today time.Time) error {
	if err := (Filter{From: r.From, To: r.To, ISIN: r.ISIN}).Validate(); err != nil {
		return err
	}
	if r.Symbol != "" && !providerSymbol.MatchString(r.Symbol) {
		return errors.New("invalid provider symbol")
	}
	if r.To != "" && r.From == "" {
		return errors.New("to requires from")
	}
	now := today.UTC().Format(time.DateOnly)
	if r.To > now || r.From > now {
		return errors.New("cannot sync future dates")
	}
	if r.Dataset != "metadata" && r.Mode != "" {
		return errors.New("mode requires metadata")
	}
	switch r.Dataset {
	case "prices":
		if r.Provider == "" {
			r.Provider = "eodhd"
		}
		if r.Provider != "eodhd" || r.ISIN != "" {
			return errors.New("prices require eodhd and an optional symbol")
		}
	case "fx":
		if r.Provider == "" {
			r.Provider = "ecb"
		}
		if r.Provider != "ecb" || r.ISIN != "" || r.Symbol != "" {
			return errors.New("fx requires ecb without instrument filters")
		}
	case "metadata":
		if r.Mode == "" {
			r.Mode = FillMissing
		}
		if r.Mode != FillMissing && r.Mode != Overwrite {
			return errors.New("expected fill_missing or overwrite")
		}
		if r.Provider == "" {
			return errors.New("metadata requires an explicit provider")
		}
		fallthrough
	case "fundamentals":
		if r.Provider == "" {
			r.Provider = "sec"
		}
		if (r.Provider != "sec" && r.Provider != "eodhd") || r.From != "" || (r.Symbol != "" && r.ISIN != "") {
			return errors.New("choose sec or eodhd with at most one symbol or isin and no dates")
		}
	default:
		return errors.New("expected dataset prices, fx, fundamentals or metadata")
	}
	return nil
}

var ErrCredentials = errors.New("provider credentials rejected")
var ErrAlreadyScheduled = errors.New("cron slot already claimed")
var ErrCancelled = errors.New("job cancelled")

type Job struct {
	ScheduledFor time.Time `json:"-"` // UTC cron slot. Zero for unscheduled jobs.

	Planned         int         `json:"plannedRuns"`
	Completed       int         `json:"completedRuns"`
	CancelRequested bool        `json:"cancelRequested"`
	ID              int64       `json:"id"`
	Request         SyncRequest `json:"request"`
	Origin          string      `json:"origin"`
	Status          string      `json:"status"`
	Created         time.Time   `json:"createdAt"`
	Started         *time.Time  `json:"startedAt,omitempty"`
	Finished        *time.Time  `json:"finishedAt,omitempty"`
	Error           string      `json:"error,omitempty"`
	Runs            int         `json:"runs"`
	Failed          int         `json:"failedRuns"`
	Rows            int64       `json:"rowsWritten"`
}

type Run struct {
	ID       int64      `json:"id"`
	ISIN     string     `json:"isin,omitempty"`
	Symbol   string     `json:"symbol,omitempty"`
	Status   string     `json:"status"`
	Started  time.Time  `json:"startedAt"`
	Finished *time.Time `json:"finishedAt,omitempty"`
	Rows     int        `json:"rowsWritten"`
}

var ErrLimited = errors.New("SEC access limited")
