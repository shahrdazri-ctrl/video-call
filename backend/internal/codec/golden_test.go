package codec

import (
	"bytes"
	"encoding/binary"
	"os"
	"testing"
)

// goldenPath holds frames produced by this Go codec, consumed by the Android client's WireFrameCodec test
// (core/network/src/test/resources/zdict/go_frames_v1.bin is a byte-identical copy). Regenerate with
// AETHER_UPDATE_GOLDEN=1 go test ./internal/codec -run TestGoldenInteropFrames and copy the file over.
const goldenPath = "testdata/go_frames_v1.bin"

func goldenPayloads(t *testing.T) [][]byte {
	t.Helper()
	b := bursts(t)
	payloads := [][]byte{
		[]byte("ping"),                 // raw: below the 48-byte threshold
		bytes.Repeat([]byte{0x2a}, 48), // raw: exactly the threshold
		bytes.Repeat([]byte("ab"), 25), // 50 bytes: compressed
	}
	return append(payloads, b[:8]...)
}

// encodeGolden serializes (payload, frame) pairs as uvarint-length-prefixed byte strings.
func encodeGolden(c *Codec, payloads [][]byte) []byte {
	var out []byte
	for _, p := range payloads {
		out = binary.AppendUvarint(out, uint64(len(p)))
		out = append(out, p...)
		f := c.Encode(p)
		out = binary.AppendUvarint(out, uint64(len(f)))
		out = append(out, f...)
	}
	return out
}

func TestGoldenInteropFrames(t *testing.T) {
	c := mustCodec(t)
	got := encodeGolden(c, goldenPayloads(t))
	if os.Getenv("AETHER_UPDATE_GOLDEN") == "1" {
		if err := os.WriteFile(goldenPath, got, 0o644); err != nil {
			t.Fatal(err)
		}
	}
	want, err := os.ReadFile(goldenPath)
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(got, want) {
		t.Fatal("Go codec output drifted from the committed golden frames (client interop vectors)")
	}
	// Every golden frame decodes back to its payload, and compressed ones really are compressed.
	rest := want
	for i := 0; len(rest) > 0; i++ {
		n, k := binary.Uvarint(rest)
		payload := rest[k : k+int(n)]
		rest = rest[k+int(n):]
		n, k = binary.Uvarint(rest)
		frame := rest[k : k+int(n)]
		rest = rest[k+int(n):]
		dec, err := c.Decode(frame)
		if err != nil || !bytes.Equal(dec, payload) {
			t.Fatalf("golden frame %d does not round-trip: %v", i, err)
		}
		if len(payload) > MinCompressSize && frame[0]>>4 != CodecZstdDict {
			t.Fatalf("golden frame %d should be dictionary-compressed", i)
		}
	}
}
