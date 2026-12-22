package api

import (
	"net/http"
	"net/http/httptest"
	"os"
	"reflect"
	"strings"
	"testing"

	"go.yaml.in/yaml/v3"
)

type routeSet map[string]bool

func (routes routeSet) HandleFunc(pattern string, _ func(http.ResponseWriter, *http.Request)) {
	routes[pattern] = true
}

// Match the registrations used by the real router, including generated CRUD paths.
func TestOpenAPIRoutes(t *testing.T) {
	type security []map[string][]string
	type operation struct {
		ID       string   `yaml:"operationId"`
		Security security `yaml:"security"`
		Admin    bool     `yaml:"x-admin-required"`
	}
	var spec struct {
		Paths      map[string]map[string]yaml.Node
		Security   security
		Components struct {
			Schemes map[string]struct{ Type, Scheme string } `yaml:"securitySchemes"`
		}
	}
	data, err := os.ReadFile("../../openapi.yaml")
	if err != nil {
		t.Fatal(err)
	}
	if err := yaml.Unmarshal(data, &spec); err != nil {
		t.Fatal(err)
	}

	schemes := spec.Components.Schemes
	if len(schemes) != 1 || schemes["bearer"].Type != "http" || schemes["bearer"].Scheme != "bearer" {
		t.Fatal("OpenAPI must expose a single HTTP bearer scheme for both roles")
	}
	public, protected := routeSet{}, routeSet{}
	handler{}.registerRoutes(public, protected)
	ids := map[string]string{}
	for path, methods := range spec.Paths {
		for method, node := range methods {
			switch method {
			case "parameters", "summary", "description", "servers":
				continue
			}
			pattern := strings.ToUpper(method) + " " + path
			var op operation
			if err := node.Decode(&op); err != nil {
				t.Fatalf("%s: %v", pattern, err)
			}
			if first := ids[op.ID]; op.ID == "" || first != "" {
				t.Errorf("%s: missing or duplicate operationId %q (also used by %s)", pattern, op.ID, first)
			}
			ids[op.ID] = pattern
			if !public[pattern] && !protected[pattern] {
				t.Errorf("missing handler for %s", pattern)
			}
			rules := op.Security
			if rules == nil {
				rules = spec.Security
			}
			if public[pattern] {
				if len(rules) != 0 || op.Admin {
					t.Errorf("%s must be public", pattern)
				}
			} else {
				if !reflect.DeepEqual(rules, security{{"bearer": {}}}) {
					t.Errorf("%s must use the shared bearer scheme", pattern)
				}
				if op.Admin != (method != "get" && method != "head" && pattern != "POST /api/exports/market-data.zip") {
					t.Errorf("incorrect admin requirement for %s", pattern)
				}
			}
			delete(public, pattern)
			delete(protected, pattern)
		}
	}
	for _, routes := range []routeSet{public, protected} {
		for pattern := range routes {
			t.Errorf("undocumented route %s", pattern)
		}
	}
}

func TestProtectedRoutesRejectUnauthorizedRequests(t *testing.T) {
	protected := routeSet{}
	handler{}.registerRoutes(routeSet{}, protected)
	router := New(sample{}, "read", "admin", Options{})
	for pattern := range protected {
		method, path, _ := strings.Cut(pattern, " ")
		// Authorization must run before parsing path parameters or request bodies.
		req := httptest.NewRequest(method, path, nil)
		w := httptest.NewRecorder()
		router.ServeHTTP(w, req)
		if w.Code != http.StatusUnauthorized {
			t.Errorf("%s without credentials: got %d, want 401", pattern, w.Code)
		}
		if method == http.MethodGet || method == http.MethodHead || pattern == "POST /api/exports/market-data.zip" {
			continue
		}
		req = httptest.NewRequest(method, path, nil)
		req.Header.Set("Authorization", "Bearer read")
		w = httptest.NewRecorder()
		router.ServeHTTP(w, req)
		if w.Code != http.StatusForbidden {
			t.Errorf("%s with read token: got %d, want 403", pattern, w.Code)
		}
	}
}
