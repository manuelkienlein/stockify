package api

import (
	"encoding/json"
	"errors"
	"io"
	"mime"
	"net/http"
	"unicode/utf8"

	"github.com/getkin/kin-openapi/openapi3"

	"stockify/market-data"
)

// Validate the wire representation before Go merges omitted, null and zero
// values. Decode the original bytes into the domain type to keep int64 IDs exact.
func decodeBody[T any](w http.ResponseWriter, r *http.Request, v *T) bool {
	if media, _, err := mime.ParseMediaType(r.Header.Get("Content-Type")); err != nil || media != "application/json" {
		problem(w, "expected application/json", http.StatusUnsupportedMediaType)
		return false
	}
	const maxJSON = 1 << 20
	data, err := io.ReadAll(http.MaxBytesReader(w, r.Body, maxJSON))
	if _, tooLarge := errors.AsType[*http.MaxBytesError](err); tooLarge || r.ContentLength > maxJSON {
		problem(w, "JSON body exceeds 1 MiB", http.StatusRequestEntityTooLarge)
		return false
	}
	var input map[string]any
	if err != nil || !utf8.Valid(data) || json.Unmarshal(data, &input) != nil || input == nil {
		problem(w, "expected one UTF-8 JSON object", http.StatusBadRequest)
		return false
	}
	schema := marketdata.InputFor(r.Pattern).JSON
	if schema == nil {
		fail(w, errors.New("missing JSON request schema for "+r.Pattern))
		return false
	}
	if err := schema.VisitJSON(input, openapi3.VisitAsRequest()); err != nil {
		detail := "invalid or missing JSON fields"
		if validation, ok := errors.AsType[*openapi3.SchemaError](err); ok {
			if path := validation.JSONPointer(); len(path) > 0 {
				detail = "invalid JSON field: " + path[0]
			}
		}
		problem(w, detail, http.StatusBadRequest)
		return false
	}
	if err := json.Unmarshal(data, v); err != nil {
		problem(w, "invalid JSON field type or number out of range", http.StatusBadRequest)
		return false
	}
	return true
}
