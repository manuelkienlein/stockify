package archive

import (
	"compress/gzip"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"stockify/market-data/internal/config"
	"strings"
	"testing"
)

func TestFilesystem(t *testing.T) {
	dir := t.TempDir()
	w := Writer{Target: filesystem(dir)}
	if err := w.Raw(t.Context(), "AAPL.US", []byte("[]")); err != nil {
		t.Fatal(err)
	}
	files, _ := filepath.Glob(filepath.Join(dir, "raw", "EODHD", "AAPL.US", "*", "*", "*.json.gz"))
	if len(files) != 1 {
		t.Fatal(files)
	}
	f, err := os.Open(files[0])
	if err != nil {
		t.Fatal(err)
	}
	defer f.Close()
	z, err := gzip.NewReader(f)
	if err != nil {
		t.Fatal(err)
	}
	defer z.Close()
	b, err := io.ReadAll(z)
	if err != nil || string(b) != "[]" {
		t.Fatal(string(b), err)
	}
}

func TestS3CompatibleTarget(t *testing.T) {
	t.Setenv("AWS_ACCESS_KEY_ID", "example")
	t.Setenv("AWS_SECRET_ACCESS_KEY", "test-only")
	t.Setenv("AWS_CONFIG_FILE", os.DevNull)
	t.Setenv("AWS_SHARED_CREDENTIALS_FILE", os.DevNull)
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != "PUT" || r.URL.Path != "/example/archive/data.gz" || !strings.HasPrefix(r.Header.Get("Authorization"), "AWS4-HMAC-SHA256") {
			t.Error("wrong S3 request")
		}
		data, _ := io.ReadAll(r.Body)
		if string(data) != "test" {
			t.Error("wrong S3 body")
		}
		w.WriteHeader(200)
	}))
	defer server.Close()
	target, err := Open(t.Context(), config.Archive{Storage: "s3", Region: "us-east-1", Endpoint: server.URL, Bucket: "example", Prefix: "archive"})
	if err != nil {
		t.Fatal(err)
	}
	if err := target.Put(t.Context(), "data.gz", []byte("test")); err != nil {
		t.Fatal(err)
	}
}
