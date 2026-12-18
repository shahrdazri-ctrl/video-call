package codec

import (
	"bytes"
	"encoding/binary"
	"errors"
	"os"
	"runtime"
	"sync"
	"testing"
)

func mustCodec(t *testing.T) *Codec {
	t.Helper()
	c, err := New()
	if err != nil {
		t.Fatal(err)
	}
	return c
}

func bursts(t *testing.T) [][]byte {
	t.Helper()
	raw, err := os.ReadFile("testdata/chat_bursts_v1.bin")
	if err != nil {
		t.Fatal(err)
	}
	var out [][]byte
	for len(raw) > 0 {
		n, k := binary.Uvarint(raw)
		if k <= 0 {
			t.Fatal("bad fixture")
		}
		out = append(out, raw[k:k+int(n)])
		raw = raw[k+int(n):]
	}
	return out
}

func TestSmallPayloadsAreRaw(t *testing.T) {
	c := mustCodec(t)
	for _, n := range []int{0, 1, 47, 48} {
		p := bytes.Repeat([]byte("a"), n)
		f := c.Encode(p)
		if f[0] != 0x00 || !bytes.Equal(f[1:], p) {
			t.Fatalf("payload of %d bytes should be raw, header %#x", n, f[0])
		}
		back, err := c.Decode(f)
		if err != nil || !bytes.Equal(back, p) {
			t.Fatalf("raw round trip failed: %v", err)
		}
	}
}

func TestIncompressiblePayloadFallsBackToRaw(t *testing.T) {
	c := mustCodec(t)
	p := make([]byte, 300)
	for i := range p {
		p[i] = byte(i*131 + i*i*7)
	}
	// Ciphertext-like: make it high entropy via a simple LCG.
	x := uint32(1)
	for i := range p {
		x = x*1664525 + 1013904223
		p[i] = byte(x >> 24)
	}
	f := c.Encode(p)
	if f[0] != 0x00 {
		t.Fatalf("expected raw header for random data, got %#x", f[0])
	}
}

func TestChatBurstsRoundTripAndSave(t *testing.T) {
	c := mustCodec(t)
	var raw, framed int
	for _, b := range bursts(t) {
		f := c.Encode(b)
		back, err := c.Decode(f)
		if err != nil {
			t.Fatal(err)
		}
		if !bytes.Equal(back, b) {
			t.Fatal("round trip mismatch")
		}
		raw += len(b)
		framed += len(f)
	}
	savings := 1 - float64(framed)/float64(raw)
	t.Logf("Go encoder: %d -> %d bytes (%.1f%% saved)", raw, framed, 100*savings)
	// The server encodes at SpeedBetterCompression (~0.2ms/frame on the relay hot path), which is weaker than
	// libzstd level 19 on tiny inputs; the Android client clears 55% on the same fixture
	// (core/network ZstdDictionaryCompressorTest).
	if savings < 0.46 {
		t.Fatalf("savings %.3f below 46%%", savings)
	}
}

func TestDecodesLibzstdFrame(t *testing.T) {
	// Produced by reference libzstd (level 19, magicless, no dict id, no checksum) — the same library and
	// settings zstd-jni uses on Android.
	f, err := os.ReadFile("testdata/libzstd_frame.bin")
	if err != nil {
		t.Fatal(err)
	}
	got, err := mustCodec(t).Decode(f)
	if err != nil {
		t.Fatal(err)
	}
	want := "hey! running a bit late, be there in 10 min. sorry 😅 see you soon"
	if string(got) != want {
		t.Fatalf("got %q", got)
	}
}

func TestFrameLayoutIsMagiclessWithoutDictID(t *testing.T) {
	c := mustCodec(t)
	b := bursts(t)[0]
	f := c.Encode(b)
	if f[0] != 0x11 {
		t.Fatalf("header %#x, want 0x11", f[0])
	}
	if f[1]&0x03 != 0 {
		t.Fatal("frame carries a dictionary id")
	}
	if f[1]&0x04 != 0 {
		t.Fatal("frame carries a checksum")
	}
	if binary.LittleEndian.Uint32(f[1:]) == zstdMagic {
		t.Fatal("frame carries the zstd magic")
	}
}

func TestRejectsBadFrames(t *testing.T) {
	c := mustCodec(t)
	cases := map[string]struct {
		frame []byte
		want  error
	}{
		"empty":           {nil, ErrEmpty},
		"unknown codec":   {[]byte{0x70, 1, 2}, ErrUnknownCodec},
		"unknown dict":    {[]byte{0x1F, 0x20, 0x00}, ErrUnknownDict},
		"raw with dict":   {[]byte{0x01, 'a'}, ErrUnknownDict},
		"truncated zstd":  {[]byte{0x11}, ErrMalformed},
		"garbage zstd":    {[]byte{0x11, 0x20, 0x44, 0xFF, 0xFF, 0xFF}, ErrMalformed},
		"dict id present": {[]byte{0x11, 0x21, 0x01, 0x44}, ErrMalformed},
	}
	for name, tc := range cases {
		if _, err := c.Decode(tc.frame); !errors.Is(err, tc.want) {
			t.Errorf("%s: got %v want %v", name, err, tc.want)
		}
	}
}

func TestDecodedSizeLimit(t *testing.T) {
	small, err := NewWithLimit(1024)
	if err != nil {
		t.Fatal(err)
	}
	big := bytes.Repeat([]byte("haha ok see you soon "), 500)
	f := mustCodec(t).Encode(big)
	if _, err := small.Decode(f); !errors.Is(err, ErrTooLarge) && !errors.Is(err, ErrMalformed) {
		t.Fatalf("expected size rejection, got %v", err)
	}
}

func TestConcurrentUse(t *testing.T) {
	c := mustCodec(t)
	bs := bursts(t)
	var wg sync.WaitGroup
	for w := range 8 {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for i := w; i < len(bs); i += 8 {
				back, err := c.Decode(c.Encode(bs[i]))
				if err != nil || !bytes.Equal(back, bs[i]) {
					t.Errorf("concurrent round trip failed: %v", err)
					return
				}
			}
		}()
	}
	wg.Wait()
}

func TestEmbeddedDictionaryHeader(t *testing.T) {
	d := ChatV1Dictionary()
	if binary.LittleEndian.Uint32(d) != 0xEC30A437 {
		t.Fatal("not a zstd dictionary")
	}
	if id := binary.LittleEndian.Uint32(d[4:]); id != 1 {
		t.Fatalf("dictionary id %d, want 1", id)
	}
}

func TestRawFramesRespectDecodeLimit(t *testing.T) {
	c, err := NewWithLimit(1024)
	if err != nil {
		t.Fatal(err)
	}
	if _, err = c.Decode(make([]byte, 1026)); err != ErrTooLarge {
		t.Fatalf("expected limit for raw frame, got %v", err)
	}
}

// BenchmarkChatBurst measures allocations and the codec's retained heap after a
// parallel burst. Run alone with -run '^$' so background tests do not skew heap.
func BenchmarkChatBurst(b *testing.B) {
	payload := bytes.Repeat([]byte("قرار ما ساعت شش جلوی باغ نگارستان، منتظرت می‌مانم.\n"), 8)
	b.SetBytes(int64(len(payload)))
	b.ReportAllocs()
	var before, after runtime.MemStats
	runtime.GC()
	runtime.ReadMemStats(&before)
	c, err := New()
	if err != nil {
		b.Fatal(err)
	}
	b.ResetTimer()
	b.RunParallel(func(pb *testing.PB) {
		for pb.Next() {
			decoded, err := c.Decode(c.Encode(payload))
			if err != nil || !bytes.Equal(payload, decoded) {
				b.Error("failed to round trip chat burst")
				return
			}
		}
	})
	b.StopTimer()
	runtime.GC()
	runtime.ReadMemStats(&after)
	runtime.KeepAlive(c)
	if after.HeapAlloc > before.HeapAlloc {
		b.ReportMetric(float64(after.HeapAlloc-before.HeapAlloc), "retained-B")
	}
}
