package market

import "testing"

func TestMetadataMerge(t *testing.T) {
	before := Profile{Name: "My stock", CountryCode: "DE", Organization: Organization{ID: 5, Name: "Company", SECCIK: "0001018724", Website: "https://example.org"}}
	incoming := Profile{Name: "Stock", SectorCode: "TECHNOLOGY", Organization: Organization{Name: "Company Inc.", IndustryName: "Retail", Website: " "}}
	for _, mode := range []string{FillMissing, Overwrite} {
		after, err := before.Merge(incoming, mode)
		if err != nil || after.CountryCode != "DE" || after.SectorCode != "TECHNOLOGY" || after.Organization.ID != 5 || after.Organization.SECCIK != before.Organization.SECCIK || after.Organization.Website != before.Organization.Website || after.Organization.IndustryName != "Retail" {
			t.Fatal(mode, after, err)
		}
		if mode == FillMissing && (after.Name != before.Name || after.Organization.Name != "Company") || mode == Overwrite && (after.Name != "Stock" || after.Organization.Name != "Company Inc.") {
			t.Fatal(mode, after)
		}
		if again, err := after.Merge(incoming, mode); err != nil || again != after {
			t.Fatal("not idempotent", again, err)
		}
	}
	incoming.Organization.SECCIK = "0000320193"
	if _, err := before.Merge(incoming, Overwrite); err == nil {
		t.Fatal("replaced CIK")
	}
}
