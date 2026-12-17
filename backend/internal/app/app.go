// Package app assembles the gateway from configuration: stores, services and the HTTP routing table.
package app

import (
	"context"
	"log/slog"
	"net/http"

	"github.com/aether/backend/internal/auth"
	"github.com/aether/backend/internal/config"
	"github.com/aether/backend/internal/server"
	"github.com/aether/backend/internal/store"
	"github.com/aether/backend/internal/store/memory"
	"github.com/aether/backend/internal/store/postgres"
	"github.com/aether/backend/migrations"
)

// Stores groups every persistence dependency.
type Stores struct {
	Accounts store.AccountStore
	Keys     store.KeyStore
}

// App is a fully wired gateway.
type App struct {
	Handler http.Handler
	Auth    *auth.Service
	Checks  []server.Check
	closers []func()
}

// Close releases every resource opened by New.
func (a *App) Close() {
	for i := len(a.closers) - 1; i >= 0; i-- {
		a.closers[i]()
	}
}

// OpenStores connects PostgreSQL (migrating it) when configured, else returns in-memory stores.
func OpenStores(ctx context.Context, cfg *config.Config, logger *slog.Logger) (Stores, []server.Check, func(), error) {
	if cfg.DatabaseURL == "" {
		logger.Warn("AETHER_DATABASE_URL not set: using in-memory stores (data is lost on restart)")
		m := memory.New()
		return Stores{Accounts: m, Keys: m}, nil, func() {}, nil
	}
	pool, err := postgres.Open(ctx, cfg.DatabaseURL)
	if err != nil {
		return Stores{}, nil, nil, err
	}
	ms, err := postgres.LoadMigrations(migrations.FS)
	if err != nil {
		pool.Close()
		return Stores{}, nil, nil, err
	}
	applied, err := postgres.Migrate(ctx, pool, ms)
	if err != nil {
		pool.Close()
		return Stores{}, nil, nil, err
	}
	logger.Info("database migrated", "applied", applied)
	pg := postgres.New(pool)
	return Stores{Accounts: pg, Keys: pg}, []server.Check{{Name: "postgres", Ping: pool.Ping}}, pool.Close, nil
}

// New wires services and routes on top of stores.
func New(cfg *config.Config, st Stores, checks []server.Check, sender auth.OTPSender) *App {
	a := &App{Checks: checks}
	a.Auth = auth.NewService(auth.Config{
		Accounts: st.Accounts,
		Keys:     st.Keys,
		Tokens:   auth.NewTokens(cfg.JWTSigningKey, cfg.JWTIssuer, cfg.AccessTTL, nil),
		Phones:   auth.NewPhoneHasher(cfg.PhonePepper),
		DevOTP:   cfg.DevOTP,
		Sender:   sender,
		RP:       auth.RelyingParty{ID: cfg.WebAuthnRPID, Origins: cfg.WebAuthnOrigins},
	})
	mux := http.NewServeMux()
	health := server.HealthHandler(checks)
	mux.Handle("GET /healthz", health)
	mux.Handle("GET /readyz", health)
	a.Auth.Routes(mux)
	a.Handler = mux
	return a
}

// OTPSender returns the configured SMS webhook sender, or nil.
func OTPSender(cfg *config.Config) auth.OTPSender {
	if cfg.OTPWebhookURL == "" {
		return nil
	}
	return auth.WebhookSender{URL: cfg.OTPWebhookURL, Secret: cfg.OTPWebhookSecret}
}
