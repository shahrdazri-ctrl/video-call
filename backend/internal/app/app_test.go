package app

import (
	"context"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/aether/backend/internal/config"
	"github.com/aether/backend/internal/ulid"
)

func TestInMemoryGatewayServesHealthAndAuth(t *testing.T) {
	t.Setenv("AETHER_DEV_OTP", "123456")
	cfg, err := config.Load()
	if err != nil {
		t.Fatal(err)
	}
	st, checks, closeFn, err := OpenStores(context.Background(), cfg, slog.New(slog.NewTextHandler(io.Discard, nil)))
	if err != nil {
		t.Fatal(err)
	}
	defer closeFn()
	gw, err := New(cfg, st, checks, OTPSender(cfg))
	if err != nil {
		t.Fatal(err)
	}
	defer gw.Close()
	srv := httptest.NewServer(gw.Handler)
	defer srv.Close()
	for path, want := range map[string]int{"/healthz": 200, "/readyz": 200, "/v1/devices": 401, "/v1/relay/ws": 401, "/v1/media/" + ulid.New().String(): 403} {
		resp, err := http.Get(srv.URL + path)
		if err != nil {
			t.Fatal(err)
		}
		resp.Body.Close()
		if resp.StatusCode != want {
			t.Errorf("%s: %d want %d", path, resp.StatusCode, want)
		}
	}
	resp, err := http.Post(srv.URL+"/v1/auth/phone/start", "application/json", strings.NewReader(`{"phone":"+15551234567"}`))
	if err != nil {
		t.Fatal(err)
	}
	resp.Body.Close()
	if resp.StatusCode != 200 {
		t.Fatalf("phone start: %d", resp.StatusCode)
	}
}
