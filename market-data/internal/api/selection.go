package api

import (
	"net/http"

	"stockify/market-data/internal/market"
)

func (h handler) syncCatalog(w http.ResponseWriter, r *http.Request) {
	if r.URL.RawQuery != "" {
		problem(w, "unexpected query", 400)
		return
	}
	catalog, err := h.store.SyncCatalog(r.Context())
	if err != nil {
		fail(w, err)
		return
	}
	jsonResponse(w, catalog)
}

func (h handler) exportSelection(w http.ResponseWriter, r *http.Request) {
	if r.URL.RawQuery != "" {
		problem(w, "unexpected query", 400)
		return
	}
	var input market.ExportSelection
	if !decodeBody(w, r, &input) {
		return
	}
	if err := input.Validate(); err != nil {
		problem(w, err.Error(), 400)
		return
	}
	h.download(w, r, market.Filter{Selection: &input, UpdatedSince: input.UpdatedSince}, "market-data.zip")
}
