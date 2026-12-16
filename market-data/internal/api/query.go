package api

import (
	"errors"
	"fmt"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"unicode/utf8"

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
	for _, values := range q {
		if len(values) != 1 || strings.TrimSpace(values[0]) == "" {
			return nil, errors.New("empty or duplicate query parameter")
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
	f.ID = id
	q, err := parseQuery(r)
	if id != 0 && strings.HasSuffix(r.URL.Path, "/listings") {
		f.InstrumentID, f.ID = id, 0
		if q.Has("isin") || q.Has("assetCode") || q.Has("kind") {
			return f, errors.New("instrument already specified by path")
		}
	}
	if err != nil || f.ID != 0 && len(q) > 0 || q.Has("isin") && q.Has("assetCode") {
		return f, errors.New("invalid catalog filters")
	}
	p, err := parsePage(q, 1000, 10000)
	if err != nil {
		return f, err
	}
	f.Limit, f.Offset = p.limit, p.offset
	for key, values := range q {
		value := values[0]
		switch key {
		case "limit", "offset":
		case "q":
			if !utf8.ValidString(value) || strings.ContainsRune(value, 0) || utf8.RuneCountInString(value) > 200 {
				return f, errors.New("invalid search text")
			}
			f.Search = strings.TrimSpace(value)
		case "kind":
			if !market.ValidKind(value) {
				return f, errors.New("invalid instrument kind")
			}
			f.Kind = value
		case "enabled":
			if value != "true" && value != "false" {
				return f, errors.New("expected enabled=true or false")
			}
			active := value == "true"
			f.Enabled = &active
		case "isin":
			if !market.ValidISIN(value) {
				return f, errors.New("invalid ISIN")
			}
			f.Key = value
		case "assetCode":
			if !market.ValidAssetCode(value) || strings.Contains(r.URL.Path, "/organizations") {
				return f, errors.New("invalid assetCode")
			}
			f.Key = market.InstrumentKey("", value)
		default:
			return f, errors.New("unknown catalog filter")
		}
	}
	return f, nil
}

func setNext(w http.ResponseWriter, r *http.Request, q url.Values) {
	next := url.URL{Path: r.URL.Path, RawQuery: q.Encode()}
	w.Header().Set("Link", "<"+next.RequestURI()+`>; rel="next"`)
}
