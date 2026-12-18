// Command gateway is the Aether companion backend: auth & device registry, relay gateway, chunked media,
// call signalling and TURN/LiveKit credential brokering.
//
//	gateway           serve
//	gateway migrate   apply database migrations and exit
//	gateway check     validate release settings without contacting services
package main

import (
	"context"
	"errors"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"

	"github.com/aether/backend/internal/app"
	"github.com/aether/backend/internal/config"
	"github.com/aether/backend/internal/server"
)

func main() {
	logger := slog.New(slog.NewJSONHandler(os.Stdout, nil))
	if err := run(logger); err != nil {
		logger.Error("gateway stopped", "err", err)
		os.Exit(1)
	}
}

func run(logger *slog.Logger) error {
	if len(os.Args) > 1 && os.Args[1] == "check" {
		if err := config.CheckProduction(); err != nil {
			return err
		}
		logger.Info("release configuration check passed")
		return nil
	}
	cfg, err := config.Load()
	if err != nil {
		return err
	}
	ctx, stop := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
	defer stop()

	stores, checks, closeStores, err := app.OpenStores(ctx, cfg, logger)
	if err != nil {
		return err
	}
	defer closeStores()
	if len(os.Args) > 1 && os.Args[1] == "migrate" {
		return nil
	}
	if cfg.DevOTP != "" {
		logger.Warn("AETHER_DEV_OTP is set: phone verification accepts a fixed code (development only)")
	}
	gw, err := app.New(cfg, stores, checks, app.OTPSender(cfg))
	if err != nil {
		return err
	}
	defer gw.Close()

	tlsCfg, err := server.LoadTLS(cfg.TLSCertFile, cfg.TLSKeyFile)
	if err != nil {
		return err
	}
	// HTTP/3 over QUIC (UDP) is the primary transport; TCP (HTTP/2, HTTP/1.1 + WebSocket) is the TLS fallback
	// and advertises the QUIC endpoint via Alt-Svc.
	h3 := server.NewHTTP3(cfg.HTTPAddr, gw.Handler, tlsCfg)
	srv := &http.Server{
		Addr:              cfg.HTTPAddr,
		Handler:           server.AltSvc(h3, gw.Handler),
		TLSConfig:         tlsCfg,
		ReadHeaderTimeout: server.ReadHeaderTimeout,
	}
	errc := make(chan error, 2)
	go func() { errc <- h3.ListenAndServe() }()
	go func() { errc <- srv.ListenAndServeTLS("", "") }()
	logger.Info("gateway listening", "addr", cfg.HTTPAddr, "transports", "h3/udp, h2+ws/tcp")
	select {
	case err := <-errc:
		return err
	case <-ctx.Done():
	}
	shutdownCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	if err := h3.Shutdown(shutdownCtx); err != nil {
		logger.Warn("http3 shutdown", "err", err)
	}
	if err := srv.Shutdown(shutdownCtx); err != nil && !errors.Is(err, http.ErrServerClosed) {
		return err
	}
	return nil
}
