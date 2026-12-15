package market

import (
	"fmt"
	"testing"
)

func TestSplitRatios(t *testing.T) {
	for _, tc := range []struct {
		newer, older string
		n, d         int32
	}{
		{"4.0000", "1", 4, 1},
		{"010", "02", 5, 1},
		{"0.000000000000000003", "0.000000000000000002", 3, 2},
		{"4294967294", "2", 2147483647, 1},
		{"1", "2147483648", 0, 0},
		{"1", "1.00", 0, 0},
		{"1e2", "5", 0, 0},
		{"1", "0", 0, 0},
		{"-1", "1", 0, 0},
		{"1/2", "3", 0, 0},
		{"0.0000000000000000001", "2", 0, 0},
	} {
		t.Run(tc.newer+"_"+tc.older, func(t *testing.T) {
			got, err := NewSplit("US0378331005", "2024-02-29", tc.newer, tc.older, "MANUAL")
			if (tc.n == 0) != (err != nil) || got.NewUnits != tc.n || got.OldUnits != tc.d {
				t.Fatalf("got %d/%d, err=%v, want %d/%d", got.NewUnits, got.OldUnits, err, tc.n, tc.d)
			}
		})
	}
}

func FuzzSplitRatio(f *testing.F) {
	f.Add(int32(3), int32(2))
	f.Add(int32(1), int32(1000))
	f.Add(int32(2147483647), int32(14))
	f.Fuzz(func(t *testing.T, n, d int32) {
		if n <= 0 || d <= 0 || n == d {
			return
		}
		got, err := NewSplit("US0378331005", "2024-01-02", fmt.Sprintf("%d.000", n), fmt.Sprintf("%d.0", d), "EODHD")
		if err != nil || got.NewUnits <= 0 || got.OldUnits <= 0 || int64(got.NewUnits)*int64(d) != int64(got.OldUnits)*int64(n) {
			t.Fatalf("ratio changed: %d/%d to %d/%d, err=%v", n, d, got.NewUnits, got.OldUnits, err)
		}
	})
}
