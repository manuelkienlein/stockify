package api

import (
	"errors"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"unicode/utf8"

	"stockify/market-data/internal/market"
)

// Paginate parents, never joined feed rows. A page contains complete mappings.
func catalogFilter(r *http.Request) (market.CatalogFilter, error) {
	f := market.CatalogFilter{Limit: 1000}
	id, err := identifier(r)
	if err != nil {
		return f, err
	}
	f.ID = id
	q, err := url.ParseQuery(r.URL.RawQuery)
	if err != nil || id != 0 && len(q) > 0 || q.Has("isin") && q.Has("assetCode") {
		return f, errors.New("invalid catalog filters")
	}
	for key, values := range q {
		if len(values) != 1 || strings.TrimSpace(values[0]) == "" {
			return f, errors.New("empty or duplicate filter")
		}
		value := values[0]
		switch key {
		case "limit":
			f.Limit, err = strconv.Atoi(value)
			if err != nil || f.Limit < 1 || f.Limit > 10000 {
				return f, errors.New("limit must be 1..10000")
			}
		case "offset":
			f.Offset, err = strconv.Atoi(value)
			if err != nil || f.Offset < 0 {
				return f, errors.New("invalid offset")
			}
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
