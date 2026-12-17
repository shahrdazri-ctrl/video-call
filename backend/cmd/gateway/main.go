// Command gateway is the Aether companion backend: auth & device registry, relay gateway, chunked media,
// call signalling and TURN/LiveKit credential brokering.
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

	"github.com/aether/backend/internal/config"
	"github.com/aether/backend/internal/server"
	"github.com/aether/backend/internal/store/postgres"
	"github.com/aether/backend/migrations"
)

func main() {
	logger := slog.New(slog.NewJSONHandler(os.Stdout, nil))
	if err := run(logger); err != nil {
		logger.Error("gateway stopped", "err", err)
		os.Exit(1)
	}
}

func run(logger *slog.Logger) error {
	cfg, err := config.Load()
	if err != nil {
		return err
	}
	ctx, stop := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
	defer stop()

	var checks []server.Check
	if cfg.DatabaseURL != "" {
		pool, err := postgres.Open(ctx, cfg.DatabaseURL)
		if err != nil {
			return err
		}
		defer pool.Close()
		ms, err := postgres.LoadMigrations(migrations.FS)
		if err != nil {
			return err
		}
		applied, err := postgres.Migrate(ctx, pool, ms)
		if err != nil {
			return err
		}
		logger.Info("database migrated", "applied", applied)
		if len(os.Args) > 1 && os.Args[1] == "migrate" {
			return nil
		}
		checks = append(checks, server.Check{Name: "postgres", Ping: pool.Ping})
	}

	tlsCfg, err := server.LoadTLS(cfg.TLSCertFile, cfg.TLSKeyFile)
	if err != nil {
		return err
	}
	srv := &http.Server{
		Addr:              cfg.HTTPAddr,
		Handler:           server.HealthHandler(checks),
		TLSConfig:         tlsCfg,
		ReadHeaderTimeout: 10 * time.Second,
	}
	errc := make(chan error, 1)
	go func() { errc <- srv.ListenAndServeTLS("", "") }()
	logger.Info("gateway listening", "addr", cfg.HTTPAddr)
	select {
	case err := <-errc:
		return err
	case <-ctx.Done():
	}
	shutdownCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	if err := srv.Shutdown(shutdownCtx); err != nil && !errors.Is(err, http.ErrServerClosed) {
		return err
	}
	return nil
}
