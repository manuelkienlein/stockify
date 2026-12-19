package observability

import (
	"testing"
	"time"

	"github.com/prometheus/client_golang/prometheus"
)

func TestProcessMetrics(t *testing.T) {
	reg := prometheus.NewPedanticRegistry()
	Register(reg)
	InitSchedule("prices")
	counters := func() map[string]float64 {
		t.Helper()
		families, err := reg.Gather()
		if err != nil {
			t.Fatal(err)
		}
		values := map[string]float64{}
		for _, family := range families {
			for _, m := range family.Metric {
				key := family.GetName()
				for _, label := range m.Label {
					key += "/" + label.GetValue()
				}
				values[key] = m.GetCounter().GetValue() + float64(m.GetHistogram().GetSampleCount())
			}
		}
		return values
	}
	before := counters()
	ProviderAttempt("EODHD", "429", time.Second)
	ScheduleEvent("prices", "expired")
	Retry("EODHD")
	after := counters()
	for _, key := range []string{
		"market_data_provider_requests_total/EODHD/429",
		"market_data_provider_request_duration_seconds/EODHD",
		"market_data_provider_retries_total/EODHD",
		"market_data_scheduler_events_total/expired/prices",
	} {
		if after[key]-before[key] != 1 {
			t.Errorf("%s: %v -> %v", key, before[key], after[key])
		}
	}
}
