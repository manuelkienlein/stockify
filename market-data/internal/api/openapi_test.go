package api

import (
	"net/http"
	"net/http/httptest"
	"os"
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
	}
	var spec struct {
		Paths    map[string]map[string]yaml.Node
		Security security
	}
	data, err := os.ReadFile("../../openapi.yaml")
	if err != nil {
		t.Fatal(err)
	}
	if err := yaml.Unmarshal(data, &spec); err != nil {
		t.Fatal(err)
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
			allowed := map[string]bool{}
			for _, rule := range rules {
				if len(rule) != 1 {
					t.Errorf("%s: expected one scheme per security alternative", pattern)
				}
				for scheme := range rule {
					allowed[scheme] = true
				}
			}
			switch {
			case public[pattern]:
				if len(rules) != 0 {
					t.Errorf("%s must be public", pattern)
				}
			case method == "get":
				if !allowed["bearer"] || !allowed["admin"] || len(allowed) != 2 {
					t.Errorf("%s must accept read and admin tokens", pattern)
				}
			case !allowed["admin"] || len(allowed) != 1:
				t.Errorf("%s must require admin access", pattern)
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
		if method == http.MethodGet || method == http.MethodHead {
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
