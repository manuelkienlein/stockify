package api

import (
	"encoding/json"
	"errors"
	"io"
	"mime"
	"net/http"
	"strconv"
	"strings"

	"stockify/market-data/internal/market"
)

func decodeBody[T any](w http.ResponseWriter, r *http.Request, v *T) bool {
	if media, _, err := mime.ParseMediaType(r.Header.Get("Content-Type")); err != nil || media != "application/json" {
		problem(w, "expected application/json", http.StatusUnsupportedMediaType)
		return false
	}
	const maxJSON = 1 << 20
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, maxJSON))
	dec.DisallowUnknownFields()
	err := dec.Decode(&v)
	if err == nil && v != nil {
		err = dec.Decode(new(any))
		if err == io.EOF {
			return true
		}
	}
	var tooLarge *http.MaxBytesError
	if errors.As(err, &tooLarge) || r.ContentLength > maxJSON {
		problem(w, "JSON body exceeds 1 MiB", http.StatusRequestEntityTooLarge)
	} else {
		problem(w, "expected one JSON object with valid fields", http.StatusBadRequest)
	}
	return false
}

func writeResult(w http.ResponseWriter, r *http.Request, id int64, code string, err error) {
	switch {
	case errors.Is(err, market.ErrNotFound):
		problem(w, "not found", 404)
	case errors.Is(err, market.ErrBusy), errors.Is(err, market.ErrConflict):
		problem(w, err.Error(), http.StatusConflict)
	case errors.Is(err, market.ErrInvalid):
		problem(w, err.Error(), http.StatusBadRequest)
	case err != nil:
		fail(w, err)
	case r.Method == http.MethodPost:
		ref := strconv.FormatInt(id, 10)
		result := map[string]any{"id": id}
		if code != "" {
			ref = code
			result = map[string]any{"code": code}
		}
		w.Header().Set("Location", r.URL.Path+"/"+ref)
		w.Header().Set("Content-Type", "application/json")
		w.WriteHeader(http.StatusCreated)
		jsonResponse(w, result)
	default:
		w.WriteHeader(http.StatusNoContent)
	}
}

func (h handler) writeCatalog(w http.ResponseWriter, r *http.Request) {
	id, err := identifier(r)
	if err != nil || r.URL.RawQuery != "" {
		problem(w, "expected a valid path without query parameters", http.StatusBadRequest)
		return
	}
	ctx := r.Context()
	del := r.Method == http.MethodDelete
	switch {
	case strings.HasPrefix(r.URL.Path, "/api/v1/instruments"):
		if del {
			err = h.store.DeleteInstrument(ctx, id)
			break
		}
		var i market.InstrumentInput
		if !decodeBody(w, r, &i) {
			return
		}
		if err := i.Normalize(); err != nil {
			problem(w, err.Error(), http.StatusBadRequest)
			return
		}
		if i.Name == "" {
			problem(w, "name required", http.StatusBadRequest)
			return
		}
		id, err = h.store.SaveInstrument(ctx, id, i)
	case strings.HasPrefix(r.URL.Path, "/api/v1/organizations"):
		if del {
			err = h.store.DeleteOrganization(ctx, id)
			break
		}
		var o market.Organization
		if !decodeBody(w, r, &o) {
			return
		}
		if o.Normalize() != nil || o.Name == "" || o.ID != 0 {
			problem(w, "expected a valid organization with name and without id", http.StatusBadRequest)
			return
		}
		id, err = h.store.SaveOrganization(ctx, id, o)
	case strings.HasPrefix(r.URL.Path, "/api/v1/listings"):
		if del {
			err = h.store.DeleteListing(ctx, id)
			break
		}
		var l market.ListingInput
		if !decodeBody(w, r, &l) {
			return
		}
		if l.InstrumentID < 1 || l.Validate() != nil {
			problem(w, "expected instrumentId, symbol, exchange and currency", http.StatusBadRequest)
			return
		}
		id, err = h.store.CreateListing(ctx, l)
	}
	writeResult(w, r, id, "", err)
}

func (h handler) source(w http.ResponseWriter, r *http.Request) {
	id, err := identifier(r)
	provider, symbol := r.PathValue("provider"), r.PathValue("symbol")
	source := market.SourceInput{ProviderSymbol: symbol}
	if err != nil || r.URL.RawQuery != "" || provider != "eodhd" || (symbol != "" && !source.Valid(provider)) {
		problem(w, "invalid source path or query", http.StatusBadRequest)
		return
	}
	ctx := r.Context()
	switch r.Method {
	case http.MethodGet, http.MethodHead:
		h.readSource(w, r, id, provider, symbol)
		return
	case http.MethodDelete:
		if symbol != "" {
			err = h.store.DeletePriceSource(ctx, id, provider, symbol)
		} else {
			err = h.store.DeleteFundamentalsSource(ctx, id, provider)
		}
	case http.MethodPut:
		var created bool
		if symbol != "" {
			var input struct {
				Interval string `json:"interval"`
			}
			if !decodeBody(w, r, &input) {
				return
			}
			if !market.ValidInterval(input.Interval) {
				problem(w, "expected a valid interval", http.StatusBadRequest)
				return
			}
			source.Interval = input.Interval
			created, err = h.store.SavePriceSource(ctx, id, provider, source)
		} else {
			var input struct {
				ProviderSymbol string `json:"providerSymbol"`
				Enabled        *bool  `json:"enabled"`
			}
			if !decodeBody(w, r, &input) {
				return
			}
			source.ProviderSymbol, source.Enabled = input.ProviderSymbol, input.Enabled
			if !source.Valid(provider) {
				problem(w, "expected a valid providerSymbol", http.StatusBadRequest)
				return
			}
			created, err = h.store.SaveFundamentalsSource(ctx, id, provider, source)
		}
		if err == nil && created {
			w.Header().Set("Location", r.URL.EscapedPath())
			w.WriteHeader(http.StatusCreated)
			return
		}
	}
	writeResult(w, r, id, "", err)
}

func (h handler) feeds(w http.ResponseWriter, r *http.Request) {
	id, err := identifier(r)
	if err != nil || r.URL.RawQuery != "" {
		problem(w, "invalid listing id or query", 400)
		return
	}
	listings, err := h.store.Listings(r.Context(), market.CatalogFilter{ID: id, Limit: 1})
	if err != nil {
		fail(w, err)
	} else if len(listings) == 0 {
		problem(w, "listing not found", 404)
	} else {
		listResponse(w, r, listings[0].Feeds, pagination{})
	}
}

// Reuse the same projection as the parent resource, including disabled feeds.
func (h handler) readSource(w http.ResponseWriter, r *http.Request, id int64, provider, symbol string) {
	ctx := r.Context()
	f := market.CatalogFilter{ID: id, Limit: 1}
	var err error
	var mappings []market.ProviderMapping
	if symbol != "" {
		var listings []market.Listing
		listings, err = h.store.Listings(ctx, f)
		if len(listings) > 0 {
			mappings = listings[0].Feeds
		}
	} else {
		var instruments []market.Instrument
		instruments, err = h.store.Instruments(ctx, f)
		if len(instruments) > 0 {
			mappings = instruments[0].Fundamentals
		}
	}
	if err != nil {
		fail(w, err)
		return
	}
	for _, mapping := range mappings {
		if strings.EqualFold(provider, mapping.Provider) && (symbol == "" || symbol == mapping.ProviderSymbol) {
			jsonResponse(w, mapping)
			return
		}
	}
	problem(w, "source not found", http.StatusNotFound)
}

func (h handler) currencies(w http.ResponseWriter, r *http.Request) {
	code := r.PathValue("code")
	if (code != "" && !market.ValidCurrency(code)) || r.URL.RawQuery != "" {
		problem(w, "invalid currency path or query", http.StatusBadRequest)
		return
	}
	switch r.Method {
	case http.MethodGet, http.MethodHead:
		items, err := h.store.Currencies(r.Context(), code)
		respond(w, r, items, code != "", err, pagination{})
	case http.MethodDelete:
		writeResult(w, r, 0, code, h.store.DeleteCurrency(r.Context(), code))
	default:
		var c market.Currency
		if !decodeBody(w, r, &c) {
			return
		}
		if c.Code == "" {
			c.Code = code
		}
		if code != "" && code != c.Code {
			problem(w, "currency code is immutable", http.StatusConflict)
			return
		}
		c.Name = strings.TrimSpace(c.Name)
		if err := c.Validate(); err != nil {
			problem(w, err.Error(), http.StatusBadRequest)
			return
		}
		writeResult(w, r, 0, c.Code, h.store.SaveCurrency(r.Context(), r.Method == http.MethodPost, c))
	}
}
