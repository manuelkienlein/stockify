package config

import (
	"os"
	"strings"
	"testing"
)

func TestConfiguration(t *testing.T) {
	data, err := os.ReadFile("../../config.example.yaml")
	if err != nil {
		t.Fatal(err)
	}
	good := string(data)
	c, err := decode(strings.NewReader(good))
	if err != nil || len(c.Instruments) != 2 || c.Instruments[0].ProviderSymbol != "AAPL.US" {
		t.Fatal(c, err)
	}
	for _, bad := range []string{
		"{}", good + "\nunknown: true", good + "\n---\nx: 1",
		strings.Replace(good, "XNAS", "../", 1),
		strings.Replace(good, "AAPL.US", "MSFT.US", 1),
		strings.Replace(good, "UTC", "bad/zone", 1),
		strings.Replace(good, "30 22 * * *", "* *", 1),
		strings.Replace(good, "concurrency: 2", "concurrency: 0", 1),
		strings.Replace(strings.Replace(good, "storage: filesystem", "storage: s3", 1), "enabled: false", "enabled: true", 1),
	} {
		if _, err := decode(strings.NewReader(bad)); err == nil {
			t.Error("invalid configuration accepted")
		}
	}
}
