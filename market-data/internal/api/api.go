// Package api serves local reads. Only authenticated admins can queue a provider sync.
package api

import (
	"context"
	"crypto/subtle"
	"encoding/json"
	"errors"
	"io"
	"log/slog"
	"net/http"
	"os"
	"path"
	"strconv"
	"strings"
	"time"

	"stockify/market-data/internal/export"
	"stockify/market-data/internal/market"
)

type Store interface {
	Import(context.Context, market.Import, bool) (market.ImportResult, error)
	CancelJob(context.Context, int64) error
	Enqueue(context.Context, market.SyncRequest) (market.Job, error)
	Jobs(context.Context, int64, string, int, int) ([]market.Job, error)
	Runs(context.Context, int64, int, int) ([]market.Run, error)
	Status(context.Context) (market.Status, error)
	export.Source
	SyncCatalog(context.Context) (market.SyncCatalog, error)
	DeleteInstrumentWithFeeds(context.Context, int64) error
	PingContext(context.Context) error
	Organizations(context.Context, market.CatalogFilter) ([]market.Organization, error)
	Instruments(context.Context, market.CatalogFilter) ([]market.Instrument, error)
	Listings(context.Context, market.CatalogFilter) ([]market.Listing, error)
	SaveOrganization(context.Context, int64, market.Organization) (int64, error)
	SaveInstrument(context.Context, int64, market.InstrumentInput) (int64, error)
	CreateListing(context.Context, market.ListingInput) (int64, error)
	SavePriceSource(context.Context, int64, string, market.SourceInput) (bool, error)
	SaveFundamentalsSource(context.Context, int64, string, market.SourceInput) (bool, error)
	SaveCurrency(context.Context, bool, market.Currency) error
	DeleteOrganization(context.Context, int64) error
	DeleteInstrument(context.Context, int64) error
	DeleteListing(context.Context, int64) error
	DeletePriceSource(context.Context, int64, string, string) error
	DeleteFundamentalsSource(context.Context, int64, string) error
	DeleteCurrency(context.Context, string) error
}

type Options struct {
	Schedule                           func(string) (bool, *time.Time)
	Check                              func(market.SyncRequest) error
	Daily, Minute, Reserve, MaxExports int
}

type handler struct {
	store   Store
	options Options
	exports chan struct{}
	metrics *httpMetrics
}

func New(store Store, key, adminKey string, opts Options) http.Handler {
	if opts.MaxExports <= 0 {
		opts.MaxExports = 2
	}
	h := handler{store, opts, make(chan struct{}, opts.MaxExports), newHTTPMetrics()}
	mux := http.NewServeMux()
	api := http.NewServeMux()
	h.registerRoutes(mux, api)
	mux.Handle("/api/", http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Cache-Control", "no-store")
		auth := []byte(bearerToken(r.Header))
		admin := adminKey != "" && adminKey != key && subtle.ConstantTimeCompare(auth, []byte(adminKey)) == 1
		if !admin && (key == "" || subtle.ConstantTimeCompare(auth, []byte(key)) != 1) {
			w.Header().Set("WWW-Authenticate", "Bearer")
			problem(w, "unauthorized", 401)
			return
		}
		// This POST is a read-only export with a potentially large filter body.
		selection := r.Method == http.MethodPost && r.URL.Path == "/api/exports/market-data.zip"
		if !admin && !selection && r.Method != http.MethodGet && r.Method != http.MethodHead {
			problem(w, "admin key required", http.StatusForbidden)
			return
		}
		api.ServeHTTP(w, r)
	}))
	return h.metrics.wrap(mux)
}

func bearerToken(header http.Header) string {
	auth := header.Values("Authorization")
	if len(auth) != 1 {
		return ""
	}
	scheme, token, ok := strings.Cut(auth[0], " ")
	if !ok || !strings.EqualFold(scheme, "Bearer") {
		return ""
	}
	return strings.TrimLeft(token, " ")
}

type routeRegistrar interface {
	HandleFunc(string, func(http.ResponseWriter, *http.Request))
}

func (h handler) registerRoutes(mux, api routeRegistrar) {
	mux.HandleFunc("GET /health", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Cache-Control", "no-store")
		if r.URL.RawQuery != "" {
			problem(w, "unexpected query", http.StatusBadRequest)
			return
		}
		ctx, cancel := context.WithTimeout(r.Context(), 2*time.Second)
		defer cancel()
		if h.store.PingContext(ctx) != nil {
			problem(w, "unavailable", 503)
			return
		}
		jsonResponse(w, map[string]string{"status": "ready"})
	})
	api.HandleFunc("POST /api/imports/{dataset}", h.importCSV)
	api.HandleFunc("POST /api/sync-jobs/{id}/cancel", h.cancel)
	api.HandleFunc("POST /api/sync-jobs", h.enqueue)
	api.HandleFunc("GET /api/sync-jobs", h.jobs)
	api.HandleFunc("GET /api/sync-jobs/{id}", h.jobs)
	api.HandleFunc("GET /api/sync-jobs/{id}/runs", h.runs)
	api.HandleFunc("GET /api/status", h.status)
	api.HandleFunc("GET /api/metrics", h.status)
	for _, resource := range []string{"instruments", "organizations", "listings"} {
		base := "/api/" + resource
		api.HandleFunc("GET "+base, h.catalog)
		api.HandleFunc("GET "+base+"/{id}", h.catalogItem)
		api.HandleFunc("POST "+base, h.writeCatalog)
		if resource != "listings" {
			api.HandleFunc("PUT "+base+"/{id}", h.writeCatalog)
		}
		api.HandleFunc("DELETE "+base+"/{id}", h.writeCatalog)
	}
	for _, method := range []string{"GET", "PUT", "DELETE"} {
		api.HandleFunc(method+" /api/listings/{id}/feeds/{provider}/{symbol}", h.source)
		api.HandleFunc(method+" /api/instruments/{id}/fundamentals/{provider}", h.source)
	}
	api.HandleFunc("GET /api/currencies", h.currencies)
	api.HandleFunc("GET /api/currencies/{code}", h.currencies)
	api.HandleFunc("POST /api/currencies", h.currencies)
	api.HandleFunc("PUT /api/currencies/{code}", h.currencies)
	api.HandleFunc("DELETE /api/currencies/{code}", h.currencies)
	api.HandleFunc("GET /api/instruments/{id}/listings", h.catalog)
	api.HandleFunc("GET /api/instruments/{id}/reports", h.marketData)
	api.HandleFunc("GET /api/instruments/{id}/splits", h.marketData)
	api.HandleFunc("GET /api/listings/{id}/feeds", h.feeds)
	api.HandleFunc("GET /api/listings/{id}/prices", h.marketData)
	api.HandleFunc("GET /api/listings/{id}/prices/latest", h.marketData)
	api.HandleFunc("GET /api/splits", h.marketData)
	api.HandleFunc("GET /api/exports/splits.csv", h.marketData)
	api.HandleFunc("GET /api/reports", h.marketData)
	api.HandleFunc("GET /api/exports/reports.csv", h.marketData)
	api.HandleFunc("GET /api/prices", h.marketData)
	api.HandleFunc("GET /api/fx-rates", h.marketData)
	api.HandleFunc("GET /api/exports/fx-rates.csv", h.marketData)
	api.HandleFunc("GET /api/exports/market-data.zip", h.marketData)
	api.HandleFunc("POST /api/exports/market-data.zip", h.exportSelection)
	api.HandleFunc("GET /api/sync-catalog", h.syncCatalog)
	api.HandleFunc("DELETE /api/instruments/{id}/with-feeds", h.writeCatalog)
	api.HandleFunc("GET /api/exports/instruments.csv", h.marketData)
	api.HandleFunc("GET /api/exports/organizations.csv", h.marketData)
	api.HandleFunc("GET /api/exports/prices.zip", h.marketData)
	api.HandleFunc("GET /api/exports/prices.csv", h.marketData)
}

func jsonResponse(w http.ResponseWriter, v any) {
	w.Header().Set("Content-Type", "application/json")
	if err := json.NewEncoder(w).Encode(v); err != nil {
		slog.Warn("write JSON", "error", err)
	}
}

func fail(w http.ResponseWriter, err error) {
	slog.Error("API request failed", "request_id", w.Header().Get("X-Request-ID"), "error", err)
	problem(w, "request failed", 500)
}

func identifier(r *http.Request) (int64, error) {
	raw := r.PathValue("id")
	if raw == "" {
		return 0, nil
	}
	id, err := strconv.ParseInt(raw, 10, 64)
	if err != nil || id < 1 || raw[0] == '+' {
		return 0, errors.New("expected a positive numeric id from the corresponding collection")
	}
	return id, nil
}

// Detail requests use the local database ID, never a search term or a page.
func (h handler) catalogItem(w http.ResponseWriter, r *http.Request) {
	id, err := identifier(r)
	if err != nil {
		problem(w, err.Error(), http.StatusBadRequest)
		return
	}
	if r.URL.RawQuery != "" {
		problem(w, "use the collection URL for filters", http.StatusBadRequest)
		return
	}
	h.readCatalog(w, r, market.CatalogFilter{ID: id, Limit: 1}, pagination{})
}

func (h handler) catalog(w http.ResponseWriter, r *http.Request) {
	f, err := catalogFilter(r)
	if err != nil {
		problem(w, err.Error(), 400)
		return
	}
	p := pagination{f.Limit, f.Offset}
	f.Limit++
	h.readCatalog(w, r, f, p)
}

func (h handler) readCatalog(w http.ResponseWriter, r *http.Request, f market.CatalogFilter, p pagination) {
	switch {
	case f.InstrumentID != 0 || strings.HasPrefix(r.URL.Path, "/api/listings"):
		items, err := h.store.Listings(r.Context(), f)
		if err == nil && len(items) == 0 && f.InstrumentID != 0 && !h.parentExists(w, r, market.Filter{InstrumentID: f.InstrumentID}) {
			return
		}
		respond(w, r, items, f.ID != 0, err, p)
	case strings.HasPrefix(r.URL.Path, "/api/organizations"):
		items, err := h.store.Organizations(r.Context(), f)
		respond(w, r, items, f.ID != 0, err, p)
	default:
		items, err := h.store.Instruments(r.Context(), f)
		respond(w, r, items, f.ID != 0, err, p)
	}
}

func respond[T any](w http.ResponseWriter, r *http.Request, items []T, single bool, err error, p pagination) {
	if err != nil {
		fail(w, err)
		return
	}
	if single {
		if len(items) == 0 {
			problem(w, "not found", 404)
			return
		}
		jsonResponse(w, items[0])
		return
	}
	listResponse(w, r, items, p)
}

// Stage to disk so failed exports cannot be mistaken for successful downloads.
func (h handler) download(w http.ResponseWriter, r *http.Request, f market.Filter, filename string) {
	select {
	case h.exports <- struct{}{}:
		defer func() { <-h.exports }()
	default:
		w.Header().Set("Retry-After", "5")
		problem(w, "all export slots are busy", http.StatusTooManyRequests)
		return
	}
	tmp, err := os.CreateTemp("", "market-export-*")
	if err != nil {
		fail(w, err)
		return
	}
	defer os.Remove(tmp.Name())
	defer tmp.Close()
	if err := export.Write(r.Context(), tmp, h.store, f, filename); err != nil {
		if errors.Is(err, export.ErrSize) {
			problem(w, err.Error(), 422)
		} else {
			fail(w, err)
		}
		return
	}
	w.Header().Set("Content-Disposition", "attachment; filename="+filename)
	if path.Ext(filename) == ".zip" {
		w.Header().Set("Content-Type", "application/zip")
	} else {
		w.Header().Set("Content-Type", "text/csv; charset=utf-8")
	}
	info, err := tmp.Stat()
	if err != nil {
		fail(w, err)
		return
	}
	// Read the exact, completed section even on systems without sendfile support.
	http.ServeContent(w, r, filename, time.Time{}, io.NewSectionReader(tmp, 0, info.Size()))
}
