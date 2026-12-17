// Package train turns the synthetic corpus into a Zstandard dictionary, deterministically.
package train

import (
	"bytes"
	"encoding/binary"
	"errors"
	"fmt"

	"github.com/klauspost/compress/zstd"

	"github.com/aether/tools/zdict/corpus"
	"github.com/aether/tools/zdict/cover"
)

// Options configure a training run. Changing any value changes the output bytes.
type Options struct {
	Seed      uint64
	Samples   int
	DictSize  int
	DictID    uint32
	Cover     cover.Params
	StatsSeed uint64
	// StatsSamples text bursts drive the literal/sequence entropy tables.
	StatsSamples int
	// FixtureSeed/FixtureBursts generate the held-out benchmark bursts shipped as test fixtures.
	FixtureSeed   uint64
	FixtureBursts int
}

// Defaults are the parameters chat_v1.zdict is trained with.
func Defaults() Options {
	const size = 32 * 1024
	return Options{
		Seed:     corpus.DefaultSeed,
		Samples:  60_000,
		DictSize: size,
		// Ids below 256 cost one byte in a frame header (Aether frames omit it; the version byte names the dict).
		DictID:        1,
		Cover:         cover.Params{DictSize: size, K: 128, D: 8},
		StatsSeed:     corpus.DefaultSeed ^ 0x57A7_5000,
		StatsSamples:  3_000,
		FixtureSeed:   corpus.DefaultSeed ^ 0xF1C7_0E5D,
		FixtureBursts: 400,
	}
}

// Build produces the dictionary:
//  1. COVER selects DictSize-len(vocabulary) bytes of the most shared segments of the corpus;
//  2. the generator vocabulary (phrases, emoji, metadata tokens) is appended at the tail, where offsets are
//     cheapest;
//  3. zstd entropy tables are computed from text bursts (the payload that dominates traffic); for other
//     payloads the encoder transmits fresh tables per block when the dictionary's do not fit;
//  4. initial repeat offsets are pinned to 1, 4, 8.
func Build(o Options) ([]byte, error) {
	vocab := corpus.Vocabulary()
	p := o.Cover
	p.DictSize = o.DictSize - len(vocab)
	if p.DictSize < p.K {
		return nil, errors.New("train: vocabulary leaves no room for corpus segments")
	}
	content, err := cover.Train(corpus.Corpus(o.Seed, o.Samples), p)
	if err != nil {
		return nil, err
	}
	content = append(content, vocab...)
	stats := corpus.TextBursts(o.StatsSeed, o.StatsSamples)
	dict, err := zstd.BuildDict(zstd.BuildDictOptions{
		ID:         o.DictID,
		Contents:   stats,
		History:    content,
		Offsets:    [3]int{1, 4, 8},
		CompatV155: true,
		Level:      zstd.SpeedBestCompression,
	})
	if err != nil {
		return nil, err
	}
	return pinRepeatOffsets(dict, len(content))
}

// Fixture returns the held-out benchmark bursts (different seed from training) as one buffer of
// varint-length-delimited bursts. Both the Kotlin and Go codec tests measure savings on it.
func Fixture(o Options) []byte {
	var out []byte
	for _, b := range corpus.TextBursts(o.FixtureSeed, o.FixtureBursts) {
		out = binary.AppendUvarint(out, uint64(len(b)))
		out = append(out, b...)
	}
	return out
}

// pinRepeatOffsets overwrites the three initial repeat offsets (stored immediately before the content) with
// the zstd defaults 1, 4, 8. zstd.BuildDict picks them by sorting map entries whose ties fall back to map
// iteration order — the one non-deterministic step in the pipeline.
func pinRepeatOffsets(dict []byte, contentLen int) ([]byte, error) {
	at := len(dict) - contentLen - 12
	if at < 8 {
		return nil, errors.New("train: dictionary too small to hold repeat offsets")
	}
	for i, v := range []uint32{1, 4, 8} {
		binary.LittleEndian.PutUint32(dict[at+4*i:], v)
	}
	if _, err := zstd.NewReader(nil, zstd.WithDecoderDicts(dict)); err != nil {
		return nil, fmt.Errorf("train: dictionary rejected after pinning offsets: %w", err)
	}
	return dict, nil
}

// Evaluate compresses every sample independently with dict and returns (raw bytes, compressed bytes),
// verifying each round trip. Compressed sizes exclude the 4-byte zstd magic (Aether frames are magicless).
func Evaluate(dict []byte, samples [][]byte) (int, int, error) {
	enc, err := zstd.NewWriter(nil, zstd.WithEncoderDict(dict), zstd.WithEncoderLevel(zstd.SpeedBestCompression),
		zstd.WithEncoderCRC(false), zstd.WithEncoderConcurrency(1))
	if err != nil {
		return 0, 0, err
	}
	defer enc.Close()
	dec, err := zstd.NewReader(nil, zstd.WithDecoderDicts(dict), zstd.WithDecoderConcurrency(1))
	if err != nil {
		return 0, 0, err
	}
	defer dec.Close()
	var raw, compressed int
	for _, s := range samples {
		c := enc.EncodeAll(s, nil)
		back, err := dec.DecodeAll(c, nil)
		if err != nil {
			return 0, 0, err
		}
		if !bytes.Equal(back, s) {
			return 0, 0, errors.New("train: round trip mismatch")
		}
		raw += len(s)
		compressed += min(len(c)-4, len(s))
	}
	return raw, compressed, nil
}
