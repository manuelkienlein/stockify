package export

import (
	"errors"
	"io"
	"os"
	"path/filepath"
	"testing"
)

func TestAtomicKeepsPreviousFileOnFailure(t *testing.T) {
	path := filepath.Join(t.TempDir(), "prices.csv")
	if err := os.WriteFile(path, []byte("existing"), 0600); err != nil {
		t.Fatal(err)
	}
	err := Atomic(path, func(w io.Writer) error {
		if _, err := io.WriteString(w, "partial"); err != nil {
			return err
		}
		return errors.New("database interrupted")
	})
	if err == nil {
		t.Fatal("missing error")
	}
	b, err := os.ReadFile(path)
	if err != nil || string(b) != "existing" {
		t.Fatal(string(b), err)
	}
}
