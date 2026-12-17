// Command smoke runs the phase-195 end-to-end smoke test against a running gateway and prints a pass/fail summary.
//
//	go run ./cmd/smoke -url https://localhost:8443 -otp "$AETHER_DEV_OTP" -insecure-loopback-tls -require-sfu -require-turn
package main

import (
	"context"
	"flag"
	"fmt"
	"os"
	"time"

	"github.com/aether/backend/internal/smoke"
)

func main() {
	cfg := smoke.Config{}
	flag.StringVar(&cfg.BaseURL, "url", "https://localhost:8443", "gateway origin")
	flag.StringVar(&cfg.OTP, "otp", os.Getenv("AETHER_DEV_OTP"), "development OTP accepted by the gateway (AETHER_DEV_OTP)")
	flag.BoolVar(&cfg.InsecureLoopbackTLS, "insecure-loopback-tls", false, "accept the stack's self-signed certificate (loopback hosts only)")
	flag.BoolVar(&cfg.RequireSFU, "require-sfu", false, "fail instead of skipping when LiveKit is not configured")
	flag.BoolVar(&cfg.RequireTURN, "require-turn", false, "fail instead of skipping when TURN is not configured")
	flag.DurationVar(&cfg.Timeout, "step-timeout", 15*time.Second, "timeout per step")
	flag.Parse()
	if cfg.OTP == "" {
		fmt.Fprintln(os.Stderr, "smoke: -otp (or AETHER_DEV_OTP) is required")
		os.Exit(2)
	}
	report := smoke.Run(context.Background(), cfg)
	fmt.Print(report.Summary())
	if !report.OK() {
		os.Exit(1)
	}
}
