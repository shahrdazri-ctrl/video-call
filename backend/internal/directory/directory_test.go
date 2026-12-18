package directory

import (
	"bytes"
	"context"
	"crypto/rand"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"github.com/aether/backend/internal/auth"
	"github.com/aether/backend/internal/store"
	"github.com/aether/backend/internal/store/memory"
	"github.com/aether/backend/internal/ulid"
)

type env struct {
	mux   *http.ServeMux
	store *memory.Store
	now   time.Time
	key   OPRFKey
}

func newEnv(t *testing.T) *env {
	t.Helper()
	key, err := NewOPRFKey([]byte("test-pepper"))
	if err != nil {
		t.Fatal(err)
	}
	e := &env{store: memory.New(), now: time.Unix(1_700_000_000, 0), key: key}
	svc := &Service{Store: e.store, LookupsPerMinute: 3, OPRF: &e.key, DiscoveryPerDay: 600, Now: func() time.Time { return e.now }}
	e.mux = http.NewServeMux()
	// Test middleware: the principal's user id comes from a header (the real one verifies a bearer token).
	authed := func(next http.Handler) http.Handler {
		return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			id, err := ulid.Parse(r.Header.Get("X-User"))
			if err != nil {
				w.WriteHeader(http.StatusUnauthorized)
				return
			}
			next.ServeHTTP(w, r.WithContext(auth.WithPrincipal(r.Context(), auth.Principal{UserID: id, DeviceID: 1})))
		})
	}
	svc.Routes(e.mux, authed)
	return e
}

func (e *env) user(t *testing.T) ulid.ID {
	t.Helper()
	u, err := e.store.Register(context.Background(), store.Registration{
		User:        store.User{ID: ulid.New(), PhoneHash: randomBytes(32)},
		IdentityKey: bytes.Repeat([]byte{7}, 32),
		Primary:     store.Device{AuthKey: bytes.Repeat([]byte{9}, 32), RegistrationID: 1},
	})
	if err != nil {
		t.Fatal(err)
	}
	return u.ID
}

func (e *env) do(user ulid.ID, method, path string, body any) *httptest.ResponseRecorder {
	var buf bytes.Buffer
	if body != nil {
		_ = json.NewEncoder(&buf).Encode(body)
	}
	req := httptest.NewRequest(method, path, &buf)
	req.Header.Set("X-User", user.String())
	req.Header.Set("Content-Type", "application/json")
	rec := httptest.NewRecorder()
	e.mux.ServeHTTP(rec, req)
	return rec
}

func randomBytes(n int) []byte {
	b := make([]byte, n)
	_, _ = rand.Read(b)
	return b
}

func TestNormalizeUsername(t *testing.T) {
	good := map[string]string{"@Ada_Lovelace": "ada_lovelace", " grace7 ": "grace7", "abc": "abc"}
	for in, want := range good {
		if got, err := NormalizeUsername(in); err != nil || got != want {
			t.Errorf("NormalizeUsername(%q) = %q, %v", in, got, err)
		}
	}
	for _, bad := range []string{"ab", "7ada", "ada__l", "ada_", "ada-l", "ädä", "admin", "a234567890123456789012345678901234"} {
		if _, err := NormalizeUsername(bad); err == nil {
			t.Errorf("NormalizeUsername(%q) accepted", bad)
		}
	}
}

func TestClaimLookupAndRelease(t *testing.T) {
	e := newEnv(t)
	ada, grace := e.user(t), e.user(t)
	if rec := e.do(ada, "PUT", "/v1/account/username", map[string]string{"username": "@Ada_L"}); rec.Code != http.StatusOK {
		t.Fatalf("claim: %d %s", rec.Code, rec.Body)
	}
	if rec := e.do(grace, "PUT", "/v1/account/username", map[string]string{"username": "ada_l"}); rec.Code != http.StatusConflict {
		t.Fatalf("duplicate claim: %d", rec.Code)
	}
	if rec := e.do(grace, "PUT", "/v1/account/username", map[string]string{"username": "x"}); rec.Code != http.StatusBadRequest {
		t.Fatalf("invalid claim: %d", rec.Code)
	}
	rec := e.do(grace, "GET", "/v1/usernames/ADA_L", nil)
	var found struct {
		UserID string `json:"user_id"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &found); err != nil || rec.Code != http.StatusOK || found.UserID != ada.String() {
		t.Fatalf("lookup: %d %s", rec.Code, rec.Body)
	}
	if rec := e.do(ada, "DELETE", "/v1/account/username", nil); rec.Code != http.StatusNoContent {
		t.Fatalf("release: %d", rec.Code)
	}
	if rec := e.do(grace, "GET", "/v1/usernames/ada_l", nil); rec.Code != http.StatusNotFound {
		t.Fatalf("released lookup: %d", rec.Code)
	}
}

func TestLookupsAreRateLimitedPerAccount(t *testing.T) {
	e := newEnv(t)
	me := e.user(t)
	for i := 0; i < 3; i++ {
		if rec := e.do(me, "GET", "/v1/usernames/nobody_here", nil); rec.Code != http.StatusNotFound {
			t.Fatalf("lookup %d: %d", i, rec.Code)
		}
	}
	if rec := e.do(me, "GET", "/v1/usernames/nobody_here", nil); rec.Code != http.StatusTooManyRequests {
		t.Fatalf("over the limit: %d", rec.Code)
	}
	e.now = e.now.Add(time.Minute)
	if rec := e.do(me, "GET", "/v1/usernames/nobody_here", nil); rec.Code != http.StatusNotFound {
		t.Fatalf("after the window: %d", rec.Code)
	}
}

func TestPersianHandles(t *testing.T) {
	if name, err := NormalizeUsername("@كيان_۱۲"); err != nil || name != "کیان_12" {
		t.Fatalf("got %q, %v", name, err)
	}
	for _, raw := range []string{"کیaن", "پشتیبانی", "۱سارا", "سارا__رضا", "سارا_"} {
		if _, err := NormalizeUsername(raw); err == nil {
			t.Errorf("accepted %q", raw)
		}
	}
}
