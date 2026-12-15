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

	"stockify/market-data/internal/buildinfo"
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
	Next                               func(string) *time.Time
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
	h := handler{store, opts, make(chan struct{}, opts.MaxExports), new(httpMetrics)}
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
		if !admin && r.Method != http.MethodGet && r.Method != http.MethodHead {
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
	mux.HandleFunc("GET /health/live", func(w http.ResponseWriter, r *http.Request) { jsonResponse(w, map[string]string{"status": "live"}) })
	mux.HandleFunc("GET /health/ready", func(w http.ResponseWriter, r *http.Request) {
		ctx, cancel := context.WithTimeout(r.Context(), 2*time.Second)
		defer cancel()
		if h.store.PingContext(ctx) != nil {
			problem(w, "unavailable", 503)
			return
		}
		jsonResponse(w, map[string]string{"status": "ready"})
	})
	api.HandleFunc("POST /api/v1/imports/{dataset}", h.importCSV)
	api.HandleFunc("GET /api/v1/version", func(w http.ResponseWriter, r *http.Request) {
		if r.URL.RawQuery != "" {
			problem(w, "unexpected query", http.StatusBadRequest)
			return
		}
		jsonResponse(w, buildinfo.Current())
	})
	api.HandleFunc("POST /api/v1/sync-jobs/{id}/cancel", h.cancel)
	api.HandleFunc("POST /api/v1/sync-jobs", h.enqueue)
	api.HandleFunc("GET /api/v1/sync-jobs", h.jobs)
	api.HandleFunc("GET /api/v1/sync-jobs/{id}", h.jobs)
	api.HandleFunc("GET /api/v1/sync-jobs/{id}/runs", h.runs)
	api.HandleFunc("GET /api/v1/status", h.status)
	api.HandleFunc("GET /api/v1/metrics", h.status)
	for _, resource := range []string{"instruments", "organizations", "listings"} {
		base := "/api/v1/" + resource
		api.HandleFunc("GET "+base, h.catalog)
		api.HandleFunc("GET "+base+"/{id}", h.catalog)
		api.HandleFunc("POST "+base, h.writeCatalog)
		if resource != "listings" {
			api.HandleFunc("PUT "+base+"/{id}", h.writeCatalog)
		}
		api.HandleFunc("DELETE "+base+"/{id}", h.writeCatalog)
	}
	for _, method := range []string{"GET", "PUT", "DELETE"} {
		api.HandleFunc(method+" /api/v1/listings/{id}/feeds/{provider}/{symbol}", h.source)
		api.HandleFunc(method+" /api/v1/instruments/{id}/fundamentals/{provider}", h.source)
	}
	api.HandleFunc("GET /api/v1/currencies", h.currencies)
	api.HandleFunc("GET /api/v1/currencies/{code}", h.currencies)
	api.HandleFunc("POST /api/v1/currencies", h.currencies)
	api.HandleFunc("PUT /api/v1/currencies/{code}", h.currencies)
	api.HandleFunc("DELETE /api/v1/currencies/{code}", h.currencies)
	api.HandleFunc("GET /api/v1/listings/{id}/prices", h.marketData)
	api.HandleFunc("GET /api/v1/listings/{id}/prices/latest", h.marketData)
	api.HandleFunc("GET /api/v1/splits", h.marketData)
	api.HandleFunc("GET /api/v1/exports/splits.csv", h.marketData)
	api.HandleFunc("GET /api/v1/reports", h.marketData)
	api.HandleFunc("GET /api/v1/exports/reports.csv", h.marketData)
	api.HandleFunc("GET /api/v1/prices", h.marketData)
	api.HandleFunc("GET /api/v1/fx-rates", h.marketData)
	api.HandleFunc("GET /api/v1/exports/fx-rates.csv", h.marketData)
	api.HandleFunc("GET /api/v1/exports/market-data.zip", h.marketData)
	api.HandleFunc("GET /api/v1/exports/instruments.csv", h.marketData)
	api.HandleFunc("GET /api/v1/exports/organizations.csv", h.marketData)
	api.HandleFunc("GET /api/v1/exports/prices.zip", h.marketData)
	api.HandleFunc("GET /api/v1/exports/prices.csv", h.marketData)
}

func jsonResponse(w http.ResponseWriter, v any) {
	w.Header().Set("Content-Type", "application/json")
	if err := json.NewEncoder(w).Encode(v); err != nil {
		slog.Warn("write JSON", "error", err)
	}
}

func fail(w http.ResponseWriter, err error) {
	slog.Error("API request failed", "error", err)
	problem(w, "request failed", 500)
}

func identifier(r *http.Request) (int64, error) {
	raw := r.PathValue("id")
	if raw == "" {
		return 0, nil
	}
	id, err := strconv.ParseInt(raw, 10, 64)
	if err != nil || id < 1 || raw[0] == '+' {
		return 0, errors.New("invalid id")
	}
	return id, nil
}

func (h handler) catalog(w http.ResponseWriter, r *http.Request) {
	f, err := catalogFilter(r)
	if err != nil {
		problem(w, err.Error(), 400)
		return
	}
	p := pagination{f.Limit, f.Offset}
	f.Limit++
	switch {
	case strings.HasPrefix(r.URL.Path, "/api/v1/listings"):
		items, err := h.store.Listings(r.Context(), f)
		respond(w, r, items, f.ID != 0, err, p)
	case strings.HasPrefix(r.URL.Path, "/api/v1/organizations"):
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

func filter(r *http.Request, file bool) (market.Filter, error) {
	q, err := parseQuery(r)
	if err != nil {
		return market.Filter{}, err
	}
	id, err := identifier(r)
	if err != nil {
		return market.Filter{}, err
	}
	fx := strings.HasPrefix(path.Base(r.URL.Path), "fx-rates")
	combined := path.Base(r.URL.Path) == "market-data.zip"
	if q.Has("assetCode") {
		switch path.Base(r.URL.Path) {
		case "prices", "prices.csv", "prices.zip", "latest", "instruments.csv", "market-data.zip":
		default:
			return market.Filter{}, errors.New("invalid assetCode filter")
		}
	}
	if !combined && (fx && q.Has("isin") || !fx && (q.Has("baseCurrency") || q.Has("quoteCurrency"))) {
		return market.Filter{}, errors.New("invalid filter for this dataset")
	}
	f := market.Filter{BaseCurrency: q.Get("baseCurrency"), QuoteCurrency: q.Get("quoteCurrency"), AssetCode: q.Get("assetCode"), ListingID: id, ISIN: q.Get("isin"), From: q.Get("from"), To: q.Get("to"), Latest: strings.HasSuffix(r.URL.Path, "/latest")}
	if t := q.Get("updatedSince"); t != "" {
		since, err := time.Parse(time.RFC3339, t)
		if err != nil {
			return f, errors.New("expected RFC3339 updatedSince")
		}
		f.UpdatedSince = &since
	}
	if !file && !f.Latest {
		p, err := parsePage(q, 1000, 10000)
		if err != nil {
			return f, err
		}
		f.Limit, f.Offset = p.limit, p.offset
	}
	for name := range q {
		switch name {
		case "isin", "assetCode", "baseCurrency", "quoteCurrency", "from", "to", "updatedSince":
		case "limit", "offset":
			if file || f.Latest {
				return f, errors.New("pagination is only available for data lists")
			}
		default:
			return f, errors.New("unknown query parameter")
		}
	}
	return f, f.Validate()
}

func (h handler) marketData(w http.ResponseWriter, r *http.Request) {
	file := strings.Contains(r.URL.Path, "/exports/")
	f, err := filter(r, file)
	if err != nil {
		problem(w, err.Error(), 400)
		return
	}
	if file {
		h.download(w, r, f, path.Base(r.URL.Path))
		return
	}
	switch r.URL.Path {
	case "/api/v1/splits":
		series(w, r, f, h.store.Splits)
	case "/api/v1/reports":
		series(w, r, f, h.store.Reports)
	case "/api/v1/fx-rates":
		series(w, r, f, h.store.Rates)
	default:
		var rows []market.Quote
		p := pagination{f.Limit, f.Offset}
		f.Limit++
		err := h.store.Quotes(r.Context(), f, func(row market.Quote) error { rows = append(rows, row); return nil })
		// Only empty pages need an extra lookup to distinguish a missing parent.
		if err == nil && len(rows) == 0 && f.ListingID != 0 && !f.Latest {
			var listings []market.Listing
			listings, err = h.store.Listings(r.Context(), market.CatalogFilter{ID: f.ListingID, Limit: 1})
			if err == nil && len(listings) == 0 {
				problem(w, "listing not found", http.StatusNotFound)
				return
			}
		}
		respond(w, r, rows, f.Latest, err, p)
	}
}

func series[T any](w http.ResponseWriter, r *http.Request, f market.Filter, read func(context.Context, market.Filter, func(T) error) error) {
	p := pagination{f.Limit, f.Offset}
	f.Limit++
	var rows []T
	err := read(r.Context(), f, func(row T) error { rows = append(rows, row); return nil })
	respond(w, r, rows, false, err, p)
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
