package chaos

import (
	"context"
	"io"
	"log/slog"
	"net/http/httptest"
	"os"
	"testing"
	"time"

	"github.com/aether/backend/internal/app"
	"github.com/aether/backend/internal/config"
	"github.com/aether/backend/internal/server"
)

// gateway serves the real gateway handler in-process with the production TCP timeouts.
func gateway(t *testing.T) *httptest.Server {
	t.Helper()
	t.Setenv("AETHER_DEV_OTP", "246810")
	t.Setenv("AETHER_TURN_SECRET", "chaos-turn-secret")
	t.Setenv("AETHER_TURN_URIS", "turn:127.0.0.1:3478?transport=udp")
	t.Setenv("AETHER_LIVEKIT_URL", "ws://127.0.0.1:7880")
	t.Setenv("AETHER_LIVEKIT_API_KEY", "chaos-key")
	t.Setenv("AETHER_LIVEKIT_API_SECRET", "chaos-livekit-secret-0123456789abcdef")
	cfg, err := config.Load()
	if err != nil {
		t.Fatal(err)
	}
	logger := slog.New(slog.NewTextHandler(io.Discard, nil))
	st, checks, closeFn, err := app.OpenStores(context.Background(), cfg, logger)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(closeFn)
	gw, err := app.New(cfg, st, checks, app.OTPSender(cfg))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(gw.Close)
	srv := httptest.NewUnstartedServer(gw.Handler)
	srv.Config.ReadHeaderTimeout = server.ReadHeaderTimeout
	srv.StartTLS()
	t.Cleanup(srv.Close)
	return srv
}

// A time-compressed version of the 2G profile (same loss and outage shape, 8x faster link) keeps `go test ./...`
// quick while still pushing every smoke step through loss, retransmission stalls and two outages.
func TestSmokeSurvivesACompressedChaosLink(t *testing.T) {
	srv := gateway(t)
	profile := Profile{RateBitsPerSec: 256_000, OneWayDelay: 50 * time.Millisecond, Loss: 0.25,
		RetransmitTimeout: 125 * time.Millisecond, MaxRetransmits: 6, BlackoutEvery: 2 * time.Second,
		BlackoutFor: 750 * time.Millisecond, Segment: 1400, Seed: 187}
	report, err := RunSuite(context.Background(), SuiteConfig{GatewayURL: srv.URL, OTP: "246810", Profile: profile,
		FirstBlackoutAfter: 300 * time.Millisecond, StepTimeout: time.Minute, HTTPClient: srv.Client(),
		RequireSFU: true, RequireTURN: true})
	if err != nil {
		t.Fatal(err)
	}
	t.Log("\n" + report.Summary())
	if !report.OK() {
		t.Fatal("chaos suite failed")
	}
}

// The spec's real-time 2G profile (32 kbps, 800 ms RTT, 25 % loss, 15 s blackouts): several minutes, so it runs
// only with AETHER_CHAOS_FULL=1 (the chaos workflow sets it).
func TestSmokeSurvivesTheTwoGProfile(t *testing.T) {
	if os.Getenv("AETHER_CHAOS_FULL") != "1" {
		t.Skip("set AETHER_CHAOS_FULL=1 to run the real-time 2G chaos suite")
	}
	srv := gateway(t)
	report, err := RunSuite(context.Background(), SuiteConfig{GatewayURL: srv.URL, OTP: "246810", Profile: TwoG,
		FirstBlackoutAfter: 20 * time.Second, StepTimeout: 5 * time.Minute, HTTPClient: srv.Client(),
		RequireSFU: true, RequireTURN: true})
	if err != nil {
		t.Fatal(err)
	}
	t.Log("\n" + report.Summary())
	if !report.OK() {
		t.Fatal("2G chaos suite failed")
	}
}
