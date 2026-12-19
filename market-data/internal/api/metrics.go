package api

import (
	"net/http"
	"runtime"

	"github.com/prometheus/client_golang/prometheus"
	"github.com/prometheus/client_golang/prometheus/collectors"
	"github.com/prometheus/client_golang/prometheus/promhttp"

	"stockify/market-data/internal/buildinfo"
	"stockify/market-data/internal/market"
	"stockify/market-data/internal/observability"
)

// Keep counters local to each server. A scrape uses its own immutable database
// snapshot so concurrent requests cannot mix samples or mutate shared gauges.
type httpMetrics struct {
	registry *prometheus.Registry
	requests *prometheus.CounterVec
	duration prometheus.Histogram
	active   prometheus.Gauge
	imports  prometheus.Gauge
	limited  prometheus.Counter
	panics   prometheus.Counter
}

func newHTTPMetrics() *httpMetrics {
	m := &httpMetrics{
		registry: prometheus.NewRegistry(),
		requests: prometheus.NewCounterVec(prometheus.CounterOpts{Name: "market_data_http_requests_total", Help: "Completed HTTP requests by response class."}, []string{"class"}),
		duration: prometheus.NewHistogram(prometheus.HistogramOpts{Name: "market_data_http_request_duration_seconds", Help: "HTTP handler duration in seconds.", Buckets: []float64{.005, .025, .1, .5, 1, 5, 30, 120, 300}}),
		active:   prometheus.NewGauge(prometheus.GaugeOpts{Name: "market_data_http_requests_in_flight", Help: "HTTP requests currently being served, including scrapes."}),
		imports:  prometheus.NewGauge(prometheus.GaugeOpts{Name: "market_data_active_imports", Help: "HTTP CSV imports being parsed or applied."}),
		limited:  prometheus.NewCounter(prometheus.CounterOpts{Name: "market_data_http_rate_limited_total", Help: "HTTP requests answered with 429."}),
		panics:   prometheus.NewCounter(prometheus.CounterOpts{Name: "market_data_http_panics_total", Help: "Unexpected panics in HTTP handlers."}),
	}
	for _, class := range []string{"1xx", "2xx", "3xx", "4xx", "5xx"} {
		m.requests.WithLabelValues(class)
	}
	build := prometheus.NewGauge(prometheus.GaugeOpts{Name: "market_data_build_info", Help: "Service build information.", ConstLabels: prometheus.Labels{
		"version": buildinfo.Version, "revision": buildinfo.Revision, "go_version": runtime.Version(),
	}})
	build.Set(1)
	m.registry.MustRegister(m.requests, m.duration, m.active, m.imports, m.limited, m.panics, build, collectors.NewGoCollector(), collectors.NewProcessCollector(collectors.ProcessCollectorOpts{}))
	observability.Register(m.registry)
	return m
}

func (h handler) serveMetrics(w http.ResponseWriter, r *http.Request, v market.Status) {
	registry := prometheus.NewRegistry()
	registry.MustRegister(statusMetrics{v, len(h.exports)})
	promhttp.HandlerFor(prometheus.Gatherers{h.metrics.registry, registry}, promhttp.HandlerOpts{}).ServeHTTP(w, r)
}

// A collector for a single scrape. Const metrics keep job counts as gauges
// because retention removes old jobs. Never use symbols or IDs as labels.
type statusMetrics struct {
	market.Status
	exports int
}

func (statusMetrics) Describe(ch chan<- *prometheus.Desc) {}

func (v statusMetrics) Collect(ch chan<- prometheus.Metric) {
	gauge := func(name, help string, value float64, labels prometheus.Labels) {
		ch <- prometheus.MustNewConstMetric(prometheus.NewDesc("market_data_"+name, help, nil, labels), prometheus.GaugeValue, value)
	}
	q := v.EODHD
	gauge("instruments", "Instruments in the catalog.", float64(v.Instruments), nil)
	gauge("listings", "Listings in the catalog.", float64(v.Listings), nil)
	gauge("active_price_feeds", "Enabled EODHD price feeds.", float64(v.ActiveFeeds), nil)
	gauge("fx_currencies", "Currencies enabled for ECB rates.", float64(v.FXCurrencies), nil)
	gauge("due_price_feeds", "Automatic feeds due for a price update.", float64(v.DueFeeds), nil)
	gauge("due_split_checks", "Instruments due for a split check.", float64(v.DueSplits), nil)
	gauge("stale_price_feeds", "Automatic feeds missing recent prices.", float64(v.StaleFeeds), nil)
	gauge("pending_price_refreshes", "Feeds with outstanding historical corrections.", float64(v.PendingRefreshes), nil)
	gauge("db_connections_open", "Open connections in the database pool.", float64(v.DBOpen), nil)
	gauge("db_connections_in_use", "Checked out database connections.", float64(v.DBInUse), nil)
	gauge("db_connections_max", "Database pool capacity.", float64(v.DBMax), nil)
	ch <- prometheus.MustNewConstMetric(prometheus.NewDesc("market_data_db_wait_duration_seconds_total", "Seconds spent waiting for database connections.", nil, nil), prometheus.CounterValue, v.DBWaitDuration.Seconds())
	ch <- prometheus.MustNewConstMetric(prometheus.NewDesc("market_data_db_wait_total", "Waits for database connections.", nil, nil), prometheus.CounterValue, float64(v.DBWaitCount))
	gauge("active_exports", "HTTP export slots in use.", float64(v.exports), nil)
	gauge("eodhd_units_today", "Units used today including reconciliation.", float64(q.Used), nil)
	gauge("eodhd_daily_limit", "Effective EODHD daily limit.", float64(q.Daily), nil)
	gauge("eodhd_requests_last_minute", "Requests reserved in the last 60 seconds.", float64(q.LastMinute), nil)
	gauge("eodhd_minute_limit", "EODHD requests allowed in 60 seconds.", float64(q.Minute), nil)
	gauge("eodhd_blocked_until_seconds", "Unix time when the EODHD block expires, or zero.", float64(unix(q.BlockedUntil)), nil)
	gauge("eodhd_units_remaining", "Available EODHD units after reserve.", float64(q.Remaining), nil)
	gauge("eodhd_units_reserved", "Configured EODHD budget reserve.", float64(q.Reserve), nil)
	gauge("eodhd_price_units_today", "Units reserved for prices and splits.", float64(q.PriceUnits), nil)
	gauge("eodhd_fundamental_units_today", "Units reserved for reports and metadata.", float64(q.FundamentalUnits), nil)
	for _, s := range v.Sync {
		scope := prometheus.Labels{"scope": s.Scope}
		gauge("sync_last_duration_seconds", "Duration of the last finished job.", s.Duration, scope)
		gauge("sync_last_success_seconds", "Unix time of the last successful job, or zero.", float64(unix(s.LastSuccess)), scope)
		gauge("sync_last_failure_seconds", "Unix time of the last failed or partial job, or zero.", float64(unix(s.LastFailure)), scope)
		gauge("sync_last_successful_run_seconds", "Unix time of the last successful individual run, or zero.", float64(unix(s.LastRunSuccess)), scope)
		gauge("sync_next_scheduled_seconds", "Unix time of the next cron slot, or zero.", float64(unix(s.Next)), scope)
		for status, n := range map[string]int64{"queued": s.Queued, "running": s.Running, "ok": s.Succeeded, "failed": s.Failed, "deferred": s.Deferred, "partial": s.Partial, "cancelled": s.Cancelled} {
			gauge("sync_jobs", "Jobs retained in the database by state.", float64(n), prometheus.Labels{"scope": s.Scope, "status": status})
		}
	}
}
