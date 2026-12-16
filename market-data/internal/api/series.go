package api

import (
	"context"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"errors"
	"net/http"
	"path"
	"strings"
	"time"

	"stockify/market-data/internal/market"
)

// Keep the file format's composite source private to the storage/export boundary.
type provenance struct {
	Provider       string `json:"provider"`
	ProviderSymbol string `json:"providerSymbol,omitempty"`
}

func origin(source string) provenance {
	provider, symbol, _ := strings.Cut(source, ".")
	return provenance{provider, symbol}
}

type quote struct {
	market.Quote
	provenance
}

type report struct {
	market.Report
	provenance
}

func validProvider(dataset, provider, symbol string) bool {
	switch provider {
	case "", "MANUAL":
		return symbol == ""
	case "ECB":
		return dataset == "fx-rates" && symbol == ""
	case "SEC":
		return dataset == "reports" && (symbol == "" || market.CIK(symbol) == symbol)
	case "EODHD":
		if dataset == "splits" {
			return symbol == ""
		}
		return (dataset == "prices" || dataset == "latest" || dataset == "reports") &&
			(symbol == "" || (market.SourceInput{ProviderSymbol: symbol}).Valid("eodhd"))
	default:
		return false
	}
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
	dataset := path.Base(r.URL.Path)
	f := market.Filter{
		ISIN: q.Get("isin"), AssetCode: q.Get("assetCode"),
		BaseCurrency: q.Get("baseCurrency"), QuoteCurrency: q.Get("quoteCurrency"),
		From: q.Get("from"), To: q.Get("to"), Latest: dataset == "latest",
		Provider: q.Get("provider"), ProviderSymbol: q.Get("providerSymbol"),
	}
	if dataset == "reports" || dataset == "splits" {
		f.InstrumentID = id
	} else {
		f.ListingID = id
	}
	for name := range q {
		switch name {
		case "from", "to", "updatedSince":
		case "isin":
			if id != 0 || strings.HasPrefix(dataset, "fx-rates") {
				return f, errors.New("invalid isin filter")
			}
		case "assetCode":
			if id != 0 || !(dataset == "prices" || dataset == "prices.csv" || dataset == "prices.zip" || dataset == "instruments.csv" || dataset == "market-data.zip") {
				return f, errors.New("invalid assetCode filter")
			}
		case "baseCurrency", "quoteCurrency":
			if !strings.HasPrefix(dataset, "fx-rates") && dataset != "market-data.zip" {
				return f, errors.New("invalid currency filter")
			}
		case "provider", "providerSymbol":
			if file || !validProvider(dataset, f.Provider, f.ProviderSymbol) {
				return f, errors.New("invalid provider or providerSymbol for dataset")
			}
		case "limit", "cursor":
			if file || f.Latest {
				return f, errors.New("pagination is only available for data lists")
			}
		default:
			return f, errors.New("unknown query parameter")
		}
	}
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
		f.Limit = p.limit
		if token := q.Get("cursor"); token != "" {
			if err := decodeCursor(r, token, &f.After); err != nil {
				return f, err
			}
		}
	}
	return f, f.Validate()
}

// Bind the position to the route and the original filters. The checksum
// detects accidental reuse or corruption. Authorization is checked on every page.
func cursor(r *http.Request, pos market.Position) string {
	q := r.URL.Query()
	q.Del("cursor")
	data, _ := json.Marshal(pos)
	sum := sha256.Sum256([]byte(r.URL.Path + "?" + q.Encode() + "\n" + string(data)))
	return base64.RawURLEncoding.EncodeToString(append(sum[:16:16], data...))
}

func decodeCursor(r *http.Request, token string, pos *market.Position) error {
	invalid := errors.New("invalid cursor for this query")
	if len(token) > 1024 {
		return invalid
	}
	data, err := base64.RawURLEncoding.DecodeString(token)
	if err != nil || len(data) <= 16 || json.Unmarshal(data[16:], pos) != nil || cursor(r, *pos) != token {
		return invalid
	}
	if _, err := market.Date(pos.Date); err != nil {
		return invalid
	}
	switch path.Base(r.URL.Path) {
	case "prices":
		if pos.FeedID < 1 {
			return invalid
		}
	case "splits":
		if !market.ValidISIN(pos.ISIN) {
			return invalid
		}
	case "fx-rates":
		if !market.ValidCurrency(pos.Base) || !market.ValidCurrency(pos.Quote) || (pos.Source != "MANUAL" && pos.Source != "ECB") {
			return invalid
		}
	case "reports":
		if !market.ValidISIN(pos.ISIN) || !market.ValidCurrency(pos.Currency) || pos.Year < 1900 || pos.Year > 2100 ||
			pos.Source == "" || pos.Period == "" || strings.ContainsRune(pos.Source+pos.Period, 0) {
			return invalid
		}
	}
	return nil
}

// An existing parent with no matching observations has an empty collection.
// A nonempty page proves existence without another round trip.
func (h handler) parentExists(w http.ResponseWriter, r *http.Request, f market.Filter) bool {
	if f.InstrumentID != 0 {
		items, err := h.store.Instruments(r.Context(), market.CatalogFilter{ID: f.InstrumentID, Limit: 1})
		if err != nil {
			fail(w, err)
			return false
		}
		if len(items) == 0 {
			problem(w, "instrument not found", 404)
			return false
		}
	} else if f.ListingID != 0 {
		items, err := h.store.Listings(r.Context(), market.CatalogFilter{ID: f.ListingID, Limit: 1})
		if err != nil {
			fail(w, err)
			return false
		}
		if len(items) == 0 {
			problem(w, "listing not found", 404)
			return false
		}
	}
	return true
}

func (h handler) marketData(w http.ResponseWriter, r *http.Request) {
	file := strings.Contains(r.URL.Path, "/exports/")
	f, err := filter(r, file)
	if err != nil {
		problem(w, err.Error(), 400)
		return
	}
	dataset := path.Base(r.URL.Path)
	if file {
		h.download(w, r, f, dataset)
		return
	}
	switch dataset {
	case "splits":
		series(h, w, r, f, h.store.Splits, func(a market.Split) (market.Split, market.Position) {
			a.Updated = a.Updated.UTC()
			return a, market.Position{ISIN: a.ISIN, Date: a.ExDate}
		})
	case "reports":
		series(h, w, r, f, h.store.Reports, func(a market.Report) (report, market.Position) {
			a.Updated = a.Updated.UTC()
			return report{a, origin(a.Source)}, market.Position{Date: a.PeriodEnd, ISIN: a.ISIN, Year: a.FiscalYear, Period: a.FiscalPeriod, Source: a.Source, Currency: a.Currency}
		})
	case "fx-rates":
		series(h, w, r, f, h.store.Rates, func(a market.Rate) (market.Rate, market.Position) {
			a.Updated = a.Updated.UTC()
			return a, market.Position{Base: a.Base, Quote: a.Quote, Date: a.Date, Source: a.Source}
		})
	default:
		series(h, w, r, f, h.store.Quotes, func(a market.Quote) (quote, market.Position) {
			a.Updated = a.Updated.UTC()
			a.SourceUpdated = a.SourceUpdated.UTC()
			return quote{a, origin(a.Source)}, market.Position{FeedID: a.FeedID, Date: a.Date}
		})
	}
}

func series[T, R any](h handler, w http.ResponseWriter, r *http.Request, f market.Filter,
	read func(context.Context, market.Filter, func(T) error) error,
	project func(T) (R, market.Position)) {
	limit := f.Limit
	f.Limit++
	rows := []R{}
	var last market.Position
	err := read(r.Context(), f, func(row T) error {
		value, pos := project(row)
		rows = append(rows, value)
		if len(rows) == limit {
			last = pos
		}
		return nil
	})
	if err != nil {
		fail(w, err)
		return
	}
	if f.Latest {
		respond(w, r, rows, true, nil, pagination{})
		return
	}
	if len(rows) == 0 && !h.parentExists(w, r, f) {
		return
	}
	if len(rows) > limit {
		q := r.URL.Query()
		q.Set("cursor", cursor(r, last))
		setNext(w, r, q)
		rows = rows[:limit]
	}
	jsonResponse(w, rows)
}
