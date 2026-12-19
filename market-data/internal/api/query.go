package api

import (
	"errors"
	"fmt"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"unicode/utf8"

	"stockify/market-data"
	"stockify/market-data/internal/market"
)

// Read one extra record to advertise a real next page without a count query.
type pagination struct {
	limit, offset int
}

func parseQuery(r *http.Request) (url.Values, error) {
	q, err := url.ParseQuery(r.URL.RawQuery)
	if err != nil {
		return nil, errors.New("malformed query")
	}
	// Resolve by matched pattern, including {id}, never by the concrete URL.
	allowed := marketdata.InputFor(r.Pattern).Query
	for name, values := range q {
		schema := allowed[name]
		if schema == nil {
			return nil, fmt.Errorf("unknown query parameter %.64q", name)
		}
		if len(values) != 1 || strings.TrimSpace(values[0]) == "" {
			return nil, fmt.Errorf("empty or duplicate query parameter %q", name)
		}
		value := values[0]
		// Pagination parses integer values and bounds together in parsePage.
		if !utf8.ValidString(value) || strings.ContainsRune(value, 0) ||
			schema.Type.Is("string") && schema.VisitJSON(value) != nil ||
			schema.Type.Is("boolean") && value != "true" && value != "false" {
			return nil, fmt.Errorf("invalid query parameter %q", name)
		}
	}
	return q, nil
}

func parsePage(q url.Values, defaultLimit, maxLimit int) (pagination, error) {
	p := pagination{limit: defaultLimit}
	var err error
	if q.Has("limit") {
		p.limit, err = strconv.Atoi(q.Get("limit"))
		if err != nil || p.limit < 1 || p.limit > maxLimit {
			return p, fmt.Errorf("limit must be 1..%d", maxLimit)
		}
	}
	if q.Has("offset") {
		p.offset, err = strconv.Atoi(q.Get("offset"))
		if err != nil || p.offset < 0 {
			return p, errors.New("invalid offset")
		}
	}
	return p, nil
}

func listResponse[T any](w http.ResponseWriter, r *http.Request, items []T, p pagination) {
	if p.limit > 0 && len(items) > p.limit {
		q := r.URL.Query()
		q.Set("offset", strconv.Itoa(p.offset+p.limit))
		setNext(w, r, q)
		items = items[:p.limit]
	}
	if items == nil {
		items = []T{}
	}
	jsonResponse(w, items)
}

// Paginate parents, never joined feed rows. A page contains complete mappings.
func catalogFilter(r *http.Request) (market.CatalogFilter, error) {
	var f market.CatalogFilter
	id, err := identifier(r)
	if err != nil {
		return f, err
	}
	q, err := parseQuery(r)
	if err != nil {
		return f, err
	}
	f.InstrumentID = id
	if q.Has("isin") && q.Has("assetCode") {
		return f, errors.New("use either isin or assetCode")
	}
	p, err := parsePage(q, 1000, 10000)
	if err != nil {
		return f, err
	}
	f.Limit, f.Offset = p.limit, p.offset
	f.Search = strings.TrimSpace(q.Get("q"))
	f.Kind, f.WKN, f.Ticker = q.Get("kind"), q.Get("wkn"), q.Get("ticker")
	f.Key = market.InstrumentKey(q.Get("isin"), q.Get("assetCode"))
	if q.Has("enabled") {
		f.Enabled = new(q.Get("enabled") == "true")
	}
	return f, nil
}

func setNext(w http.ResponseWriter, r *http.Request, q url.Values) {
	next := url.URL{Path: r.URL.Path, RawQuery: q.Encode()}
	w.Header().Set("Link", "<"+next.RequestURI()+`>; rel="next"`)
}
