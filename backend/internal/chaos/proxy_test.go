package chaos

import (
	"bytes"
	"crypto/rand"
	"io"
	"net"
	"testing"
	"time"
)

// echoServer echoes every connection until EOF.
func echoServer(t *testing.T) string {
	t.Helper()
	l, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = l.Close() })
	go func() {
		for {
			c, err := l.Accept()
			if err != nil {
				return
			}
			go func() {
				_, _ = io.Copy(c, c)
				_ = c.Close()
			}()
		}
	}()
	return l.Addr().String()
}

func roundTrip(t *testing.T, proxy *Proxy, payload []byte) ([]byte, time.Duration) {
	t.Helper()
	c, err := net.Dial("tcp", proxy.Addr())
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	start := time.Now()
	go func() {
		_, _ = c.Write(payload)
		_ = c.(*net.TCPConn).CloseWrite()
	}()
	_ = c.SetReadDeadline(time.Now().Add(30 * time.Second))
	got, err := io.ReadAll(c)
	if err != nil {
		t.Fatal(err)
	}
	return got, time.Since(start)
}

func TestBytesSurviveLossAndBlackoutsIntactAndInOrder(t *testing.T) {
	profile := Profile{RateBitsPerSec: 2_000_000, OneWayDelay: 5 * time.Millisecond, Loss: 0.25,
		RetransmitTimeout: 10 * time.Millisecond, MaxRetransmits: 4, BlackoutEvery: 200 * time.Millisecond,
		BlackoutFor: 50 * time.Millisecond, Segment: 512, Seed: 1}
	proxy, err := Listen(profile, echoServer(t))
	if err != nil {
		t.Fatal(err)
	}
	defer proxy.Close()
	payload := make([]byte, 64*1024)
	_, _ = rand.Read(payload)
	got, _ := roundTrip(t, proxy, payload)
	if !bytes.Equal(got, payload) {
		t.Fatalf("payload corrupted: got %d bytes, want %d", len(got), len(payload))
	}
	stats := proxy.Stats()
	if stats.LostSegments == 0 || stats.BlackoutWaits == 0 {
		t.Fatalf("expected losses and blackout waits, got %+v", stats)
	}
}

func TestRateLimitsThroughput(t *testing.T) {
	profile := Profile{RateBitsPerSec: 64_000, Segment: 1400, Seed: 1}
	proxy, err := Listen(profile, echoServer(t))
	if err != nil {
		t.Fatal(err)
	}
	defer proxy.Close()
	// 4 KB up and 4 KB back at 64 kbps per direction: >= 2 x 0.5 s of serialisation, pipelined to >= ~0.5 s.
	_, elapsed := roundTrip(t, proxy, make([]byte, 4*1024))
	if elapsed < 500*time.Millisecond {
		t.Fatalf("4 KB echoed in %v at 64 kbps", elapsed)
	}
}

func TestDelayAddsRoundTripLatency(t *testing.T) {
	profile := Profile{RateBitsPerSec: 10_000_000, OneWayDelay: 100 * time.Millisecond, Segment: 1400, Seed: 1}
	proxy, err := Listen(profile, echoServer(t))
	if err != nil {
		t.Fatal(err)
	}
	defer proxy.Close()
	_, elapsed := roundTrip(t, proxy, []byte("ping"))
	if elapsed < 200*time.Millisecond {
		t.Fatalf("round trip %v, want >= 2 x 100 ms", elapsed)
	}
}

func TestNothingIsDeliveredDuringABlackout(t *testing.T) {
	profile := Profile{RateBitsPerSec: 10_000_000, Segment: 1400, BlackoutEvery: 600 * time.Millisecond,
		BlackoutFor: 400 * time.Millisecond, Seed: 1}
	proxy, err := Listen(profile, echoServer(t))
	if err != nil {
		t.Fatal(err)
	}
	defer proxy.Close()
	for !proxy.InBlackout() {
		time.Sleep(5 * time.Millisecond)
	}
	entered := time.Now()
	_, elapsed := roundTrip(t, proxy, []byte("during the outage"))
	if remaining := 400*time.Millisecond - time.Since(entered) + elapsed; elapsed < 300*time.Millisecond {
		t.Fatalf("delivered %v into a 400 ms blackout (remaining %v)", elapsed, remaining)
	}
}

func TestProfilesAreValidated(t *testing.T) {
	if err := TwoG.Validate(); err != nil {
		t.Fatal(err)
	}
	bad := TwoG
	bad.Loss = 1
	if bad.Validate() == nil {
		t.Fatal("loss of 1 accepted")
	}
	bad = TwoG
	bad.BlackoutEvery = bad.BlackoutFor
	if bad.Validate() == nil {
		t.Fatal("blackout as long as its period accepted")
	}
	if TwoG.RateBitsPerSec != 32_000 || TwoG.OneWayDelay*2 != 800*time.Millisecond || TwoG.Loss != 0.25 ||
		TwoG.BlackoutFor != 15*time.Second {
		t.Fatalf("TwoG drifted from the spec: %+v", TwoG)
	}
}
