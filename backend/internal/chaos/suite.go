package chaos

import (
	"context"
	"errors"
	"fmt"
	"net"
	"net/http"
	"net/url"
	"strings"
	"time"

	"github.com/aether/backend/internal/smoke"
)

// SuiteConfig runs the end-to-end smoke flow (registration, prekeys, relay WebSocket, E2EE message delivery,
// chunked media upload with resume and ranged download, TURN, call signalling, SFU grant) through a chaos link.
type SuiteConfig struct {
	// GatewayURL is the real gateway origin, e.g. https://localhost:8443.
	GatewayURL string
	OTP        string
	Profile    Profile
	// FirstBlackoutAfter moves the first outage this far into the run, so even a short run crosses one.
	FirstBlackoutAfter time.Duration
	// StepTimeout per smoke step; a 2G step legitimately takes minutes (64 KiB chunks at 32 kbps, outages, RTOs).
	StepTimeout time.Duration
	// HTTPClient (tests) trusts the gateway's certificate; otherwise loopback self-signed TLS is accepted.
	HTTPClient  *http.Client
	RequireSFU  bool
	RequireTURN bool
}

// SuiteReport is the smoke report plus what the link did to it.
type SuiteReport struct {
	Smoke    smoke.Report
	Stats    Stats
	Duration time.Duration
}

// OK requires every smoke step to pass *and* the run to have actually suffered loss and at least one blackout.
func (r SuiteReport) OK() bool {
	return r.Smoke.OK() && r.Stats.LostSegments > 0 && r.Stats.BlackoutWaits > 0
}

// Summary renders the smoke table and the link counters.
func (r SuiteReport) Summary() string {
	var b strings.Builder
	b.WriteString(r.Smoke.Summary())
	fmt.Fprintf(&b, "chaos link: %d connections, %d B up, %d B down, %d lost segments retransmitted, %d blackout waits, %s total\n",
		r.Stats.Connections, r.Stats.BytesUp, r.Stats.BytesDown, r.Stats.LostSegments, r.Stats.BlackoutWaits,
		r.Duration.Round(time.Second))
	if r.Smoke.OK() && !r.OK() {
		b.WriteString("chaos: the run did not experience both loss and a blackout; the profile was not exercised\n")
	}
	return b.String()
}

// RunSuite starts a proxy in front of the gateway and runs the smoke flow through it.
func RunSuite(ctx context.Context, cfg SuiteConfig) (SuiteReport, error) {
	gw, err := url.Parse(cfg.GatewayURL)
	if err != nil || gw.Host == "" {
		return SuiteReport{}, errors.New("chaos: gateway URL must be absolute")
	}
	upstream := gw.Host
	if gw.Port() == "" {
		upstream = net.JoinHostPort(gw.Hostname(), map[string]string{"https": "443", "http": "80"}[gw.Scheme])
	}
	proxy, err := Listen(cfg.Profile, upstream)
	if err != nil {
		return SuiteReport{}, err
	}
	defer proxy.Close()
	if cfg.FirstBlackoutAfter > 0 && cfg.Profile.BlackoutFor > 0 {
		proxy.shiftSchedule(cfg.FirstBlackoutAfter)
	}
	through := *gw
	through.Host = proxy.Addr()
	if cfg.StepTimeout == 0 {
		cfg.StepTimeout = 5 * time.Minute
	}
	start := time.Now()
	report := smoke.Run(ctx, smoke.Config{
		BaseURL:             through.String(),
		OTP:                 cfg.OTP,
		InsecureLoopbackTLS: cfg.HTTPClient == nil,
		HTTPClient:          cfg.HTTPClient,
		RequireSFU:          cfg.RequireSFU,
		RequireTURN:         cfg.RequireTURN,
		Timeout:             cfg.StepTimeout,
	})
	return SuiteReport{Smoke: report, Stats: proxy.Stats(), Duration: time.Since(start)}, nil
}

// shiftSchedule makes the first outage begin `after` from now.
func (p *Proxy) shiftSchedule(after time.Duration) {
	p.start = time.Now().Add(after - (p.profile.BlackoutEvery - p.profile.BlackoutFor))
}
