// Command zdict trains Aether's static Zstandard dictionary (chat_v1.zdict) from a deterministic synthetic
// corpus of chat payloads and writes it, plus the held-out benchmark fixture, to their destinations.
// Output is byte-for-byte reproducible.
//
//	go run . -out <dict paths> -fixture <fixture paths>
//	go run . -check <dict paths>            # verify committed dictionaries are current
package main

import (
	"bytes"
	"crypto/sha256"
	"flag"
	"fmt"
	"os"
	"path/filepath"
	"strings"

	"github.com/aether/tools/zdict/corpus"
	"github.com/aether/tools/zdict/train"
)

func main() {
	out := flag.String("out", "", "comma-separated dictionary output paths")
	fixture := flag.String("fixture", "", "comma-separated benchmark fixture output paths")
	check := flag.String("check", "", "comma-separated dictionary paths that must equal a fresh build")
	flag.Parse()
	if *out == "" && *check == "" && *fixture == "" {
		fmt.Fprintln(os.Stderr, "usage: zdict [-out a.zdict,b.zdict] [-fixture f.bin] [-check a.zdict]")
		os.Exit(2)
	}
	opts := train.Defaults()
	dict, err := train.Build(opts)
	if err != nil {
		fail(err)
	}
	raw, compressed, err := train.Evaluate(dict, corpus.TextBursts(opts.FixtureSeed, opts.FixtureBursts))
	if err != nil {
		fail(err)
	}
	fmt.Printf("chat_v1.zdict: %d bytes sha256=%x; held-out text bursts %d -> %d bytes (%.1f%% saved, Go encoder)\n",
		len(dict), sha256.Sum256(dict), raw, compressed, 100*(1-float64(compressed)/float64(raw)))
	stale := false
	for _, p := range split(*check) {
		existing, err := os.ReadFile(p)
		if err != nil || !bytes.Equal(existing, dict) {
			fmt.Fprintf(os.Stderr, "zdict: %s is stale or missing\n", p)
			stale = true
		}
	}
	write(split(*out), dict)
	write(split(*fixture), train.Fixture(opts))
	if stale {
		os.Exit(1)
	}
}

func write(paths []string, data []byte) {
	for _, p := range paths {
		if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
			fail(err)
		}
		if err := os.WriteFile(p, data, 0o644); err != nil {
			fail(err)
		}
		fmt.Println("wrote", p)
	}
}

func fail(err error) {
	fmt.Fprintln(os.Stderr, "zdict:", err)
	os.Exit(1)
}

func split(s string) []string {
	var out []string
	for _, p := range strings.Split(s, ",") {
		if p = strings.TrimSpace(p); p != "" {
			out = append(out, p)
		}
	}
	return out
}
