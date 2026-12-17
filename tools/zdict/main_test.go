package main

import (
	"bytes"
	"os"
	"testing"

	"github.com/aether/tools/zdict/train"
)

// The committed dictionaries and fixtures must be exactly what the trainer produces, twice in a row.
func TestBuildIsReproducibleAndCommittedCopiesAreCurrent(t *testing.T) {
	if testing.Short() {
		t.Skip("trains two 32KB dictionaries")
	}
	o := train.Defaults()
	a, err := train.Build(o)
	if err != nil {
		t.Fatal(err)
	}
	b, err := train.Build(o)
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(a, b) {
		t.Fatal("two builds differ")
	}
	if len(a) < 32*1024 || len(a) > 33*1024 {
		t.Fatalf("dictionary size %d outside 32KiB content + tables", len(a))
	}
	for _, p := range []string{"../../core/network/src/main/assets/zdict/chat_v1.zdict", "../../backend/internal/codec/chat_v1.zdict"} {
		got, err := os.ReadFile(p)
		if err != nil {
			t.Fatal(err)
		}
		if !bytes.Equal(got, a) {
			t.Errorf("%s is stale: run `make` in tools/zdict", p)
		}
	}
	fx := train.Fixture(o)
	for _, p := range []string{"../../core/network/src/test/resources/zdict/chat_bursts_v1.bin", "../../backend/internal/codec/testdata/chat_bursts_v1.bin"} {
		got, err := os.ReadFile(p)
		if err != nil {
			t.Fatal(err)
		}
		if !bytes.Equal(got, fx) {
			t.Errorf("%s is stale: run `make` in tools/zdict", p)
		}
	}
}
