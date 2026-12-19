// Package marketdata embeds the API contract shared by the service and its clients.
package marketdata

import (
	_ "embed"
	"sync"

	"github.com/getkin/kin-openapi/openapi3"
)

//go:embed openapi.yaml
var contract []byte

// Input describes a matched ServeMux route. Schemas are read-only.
type Input struct {
	Query map[string]*openapi3.Schema
	JSON  *openapi3.Schema
}

// Parse once and only when serving HTTP. The contract is compiled into the
// binary, so a malformed document is a build defect caught by the route tests.
var inputs = sync.OnceValue(func() map[string]Input {
	doc, err := openapi3.NewLoader().LoadFromData(contract)
	if err != nil {
		panic(err)
	}
	schemas := make(map[string]Input)
	for path, item := range doc.Paths.Map() {
		for method, op := range item.Operations() {
			input := Input{Query: make(map[string]*openapi3.Schema)}
			for _, ref := range op.Parameters {
				if p := ref.Value; p.In == "query" {
					input.Query[p.Name] = p.Schema.Value
				}
			}
			if op.RequestBody != nil {
				if media := op.RequestBody.Value.Content["application/json"]; media != nil {
					input.JSON = media.Schema.Value
				}
			}
			schemas[method+" "+path] = input
		}
	}
	return schemas
})

func InputFor(pattern string) Input { return inputs()[pattern] }
