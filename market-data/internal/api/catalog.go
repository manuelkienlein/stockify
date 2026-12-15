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
		http.Error(w, "expected application/json", http.StatusUnsupportedMediaType)
		return false
	}
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1<<20))
	dec.DisallowUnknownFields()
	if err := dec.Decode(&v); err != nil || v == nil || dec.Decode(new(any)) != io.EOF {
		http.Error(w, "expected one JSON object with valid fields", http.StatusBadRequest)
		return false
	}
	return true
}

func writeResult(w http.ResponseWriter, r *http.Request, id int64, code string, err error) {
	switch {
	case errors.Is(err, market.ErrNotFound):
		http.NotFound(w, r)
	case errors.Is(err, market.ErrBusy), errors.Is(err, market.ErrConflict):
		http.Error(w, err.Error(), http.StatusConflict)
	case errors.Is(err, market.ErrInvalid):
		http.Error(w, err.Error(), http.StatusBadRequest)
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
		http.Error(w, "expected a valid path without query parameters", http.StatusBadRequest)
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
			http.Error(w, err.Error(), http.StatusBadRequest)
			return
		}
		if i.Name == "" {
			http.Error(w, "name required", http.StatusBadRequest)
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
			http.Error(w, "expected a valid organization with name and without id", http.StatusBadRequest)
			return
		}
		id, err = h.store.SaveOrganization(ctx, id, o)
	case strings.HasPrefix(r.URL.Path, "/api/v1/listings"):
		if del {
			err = h.store.DeleteListing(ctx, id)
			break
		}
		l := market.ListingInput{Enabled: true}
		if !decodeBody(w, r, &l) {
			return
		}
		if l.InstrumentID < 1 || l.Validate() != nil {
			http.Error(w, "expected instrumentId, symbol, exchange, currency and optional EODHD providerSymbol", http.StatusBadRequest)
			return
		}
		id, err = h.store.SaveListing(ctx, id, l)
	}
	writeResult(w, r, id, "", err)
}

func (h handler) writeSource(w http.ResponseWriter, r *http.Request) {
	id, err := identifier(r)
	if err != nil || r.URL.RawQuery != "" {
		http.Error(w, "invalid source path or query", http.StatusBadRequest)
		return
	}
	source := market.SourceInput{Enabled: true}
	if !decodeBody(w, r, &source) {
		return
	}
	provider := r.PathValue("provider")
	if !source.Valid(provider) {
		http.Error(w, "expected provider eodhd and a valid providerSymbol", http.StatusBadRequest)
		return
	}
	if strings.HasPrefix(r.URL.Path, "/api/v1/listings/") {
		err = h.store.SavePriceSource(r.Context(), id, provider, source)
	} else {
		err = h.store.SaveFundamentalsSource(r.Context(), id, provider, source)
	}
	writeResult(w, r, id, "", err)
}

func (h handler) currencies(w http.ResponseWriter, r *http.Request) {
	code := r.PathValue("code")
	if (code != "" && !market.ValidCurrency(code)) || r.URL.RawQuery != "" {
		http.Error(w, "invalid currency path or query", http.StatusBadRequest)
		return
	}
	switch r.Method {
	case http.MethodGet, http.MethodHead:
		items, err := h.store.Currencies(r.Context(), code)
		catalogResponse(w, r, items, code != "", err)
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
			http.Error(w, "currency code is immutable", http.StatusConflict)
			return
		}
		c.Name = strings.TrimSpace(c.Name)
		if err := c.Validate(); err != nil {
			http.Error(w, err.Error(), http.StatusBadRequest)
			return
		}
		writeResult(w, r, 0, c.Code, h.store.SaveCurrency(r.Context(), r.Method == http.MethodPost, c))
	}
}
