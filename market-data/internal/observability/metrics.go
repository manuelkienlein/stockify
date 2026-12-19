// Package observability holds process-wide counters shared by the scheduler,
// its workers and the provider clients. Labels come from fixed internal sets.
package observability

import (
	"time"

	"github.com/prometheus/client_golang/prometheus"
)

var (
	requests = prometheus.NewCounterVec(prometheus.CounterOpts{
		Name: "market_data_provider_requests_total", Help: "Outbound HTTP attempts by provider and result.",
	}, []string{"provider", "result"})
	duration = prometheus.NewHistogramVec(prometheus.HistogramOpts{
		Name: "market_data_provider_request_duration_seconds", Help: "Provider attempt duration including response reads.",
		Buckets: []float64{.05, .1, .25, .5, 1, 2.5, 5, 10, 30, 60, 120},
	}, []string{"provider"})
	retries = prometheus.NewCounterVec(prometheus.CounterOpts{
		Name: "market_data_provider_retries_total", Help: "Additional attempts after retryable failures.",
	}, []string{"provider"})
	slots = prometheus.NewCounterVec(prometheus.CounterOpts{
		Name: "market_data_scheduler_events_total", Help: "Scheduler events by scope and event type.",
	}, []string{"scope", "event"})
)

func Register(reg prometheus.Registerer) {
	// Expose zero before the first incident so increase() can see that event.
	for _, provider := range []string{"EODHD", "ECB", "SEC"} {
		requests.WithLabelValues(provider, "429")
		requests.WithLabelValues(provider, "5xx")
		requests.WithLabelValues(provider, "transport_error")
	}
	retries.WithLabelValues("EODHD")
	reg.MustRegister(requests, duration, retries, slots)
}

func ProviderAttempt(provider, result string, elapsed time.Duration) {
	requests.WithLabelValues(provider, result).Inc()
	duration.WithLabelValues(provider).Observe(elapsed.Seconds())
}

func Retry(provider string) { retries.WithLabelValues(provider).Inc() }
func InitSchedule(scope string) {
	for _, event := range []string{"catch_up", "busy", "expired"} {
		slots.WithLabelValues(scope, event)
	}
}

func ScheduleEvent(scope, event string) { slots.WithLabelValues(scope, event).Inc() }
