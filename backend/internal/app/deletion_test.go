package app

import (
	"bytes"
	"context"
	"crypto/ed25519"
	"crypto/rand"
	"crypto/sha256"
	"encoding/json"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"github.com/aether/backend/internal/auth"
	"github.com/aether/backend/internal/backup"
	"github.com/aether/backend/internal/config"
	"github.com/aether/backend/internal/media"
	"github.com/aether/backend/internal/store"
	"github.com/aether/backend/internal/ulid"
)

type gateway struct {
	t   *testing.T
	srv *httptest.Server
}

func (g gateway) call(method, path, token string, body any) (int, []byte) {
	g.t.Helper()
	var r io.Reader
	if raw, ok := body.([]byte); ok {
		r = bytes.NewReader(raw)
	} else if body != nil {
		raw, _ := json.Marshal(body)
		r = bytes.NewReader(raw)
	}
	req, _ := http.NewRequest(method, g.srv.URL+path, r)
	req.Header.Set("Content-Type", "application/json")
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		g.t.Fatal(err)
	}
	defer resp.Body.Close()
	out, _ := io.ReadAll(resp.Body)
	return resp.StatusCode, out
}

// register signs up phone with fresh keys and returns the account id, its auth key and an access token.
func (g gateway) register(phone string) (ulid.ID, ed25519.PrivateKey, string) {
	g.t.Helper()
	_, body := g.call("POST", "/v1/auth/phone/start", "", map[string]string{"phone": phone})
	var started struct {
		SessionID string `json:"session_id"`
	}
	_ = json.Unmarshal(body, &started)
	identity, _, _ := ed25519.GenerateKey(rand.Reader)
	authPub, authKey, _ := ed25519.GenerateKey(rand.Reader)
	code, body := g.call("POST", "/v1/auth/phone/verify", "", map[string]any{
		"session_id": started.SessionID, "code": "123456", "identity_key": []byte(identity), "auth_key": []byte(authPub), "registration_id": 11,
	})
	if code != 200 {
		g.t.Fatalf("verify: %d %s", code, body)
	}
	var reg struct {
		UserID string `json:"user_id"`
	}
	_ = json.Unmarshal(body, &reg)
	user, _ := ulid.Parse(reg.UserID)
	_, body = g.call("POST", "/v1/auth/challenge", "", map[string]any{"user_id": reg.UserID, "device_id": 1})
	var ch struct{ Nonce []byte }
	_ = json.Unmarshal(body, &ch)
	code, body = g.call("POST", "/v1/auth/token", "", map[string]any{
		"user_id": reg.UserID, "device_id": 1, "nonce": ch.Nonce, "signature": ed25519.Sign(authKey, auth.DeviceAuthMessage(ch.Nonce, user, 1)),
	})
	if code != 200 {
		g.t.Fatalf("token: %d %s", code, body)
	}
	var tok struct {
		AccessToken string `json:"access_token"`
	}
	_ = json.Unmarshal(body, &tok)
	return user, authKey, tok.AccessToken
}

// The wired gateway erases the account's backups and uploaded media and serves the web deletion page.
func TestGatewayAccountDeletionPurgesObjectStorage(t *testing.T) {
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
	g := gateway{t: t, srv: httptest.NewServer(gw.Handler)}
	defer g.srv.Close()
	blobs := st.Blobs.(*media.MemoryBlobs)

	user, key, tok := g.register("+15558880001")
	other, _, otherTok := g.register("+15558880002")
	for _, tk := range []string{tok, otherTok} {
		if code, _ := g.call("PUT", "/v1/backup/objects/chunk/ab12", tk, []byte("ciphertext")); code != 204 {
			t.Fatalf("backup put: %d", code)
		}
	}
	ctx := context.Background()
	upload := ulid.New()
	chunkKey := "media/" + upload.String() + "/0"
	now := time.Now()
	if err := st.Media.CreateMedia(ctx, store.MediaObject{ID: upload, OwnerID: user, TotalSize: 4, ChunkSize: media.ChunkSize, ChunkCount: 1, CreatedAt: now, ExpiresAt: now.Add(time.Hour)}); err != nil {
		t.Fatal(err)
	}
	if err := blobs.Put(ctx, chunkKey, []byte("blob")); err != nil {
		t.Fatal(err)
	}
	sum := sha256.Sum256([]byte("blob"))
	if _, err := st.Media.PutChunk(ctx, store.MediaChunk{MediaID: upload, Index: 0, Size: 4, SHA256: sum[:], ObjectKey: chunkKey}, now); err != nil {
		t.Fatal(err)
	}

	_, body := g.call("POST", "/v1/account/delete/challenge", tok, nil)
	var ch struct{ Nonce []byte }
	_ = json.Unmarshal(body, &ch)
	proof := map[string]any{"nonce": ch.Nonce, "signature": ed25519.Sign(key, auth.AccountDeletionMessage(ch.Nonce, user, 1))}
	if code, body := g.call("DELETE", "/v1/account", tok, proof); code != 204 {
		t.Fatalf("delete: %d %s", code, body)
	}
	if left, _ := blobs.List(ctx, backup.Namespace(user), 10); len(left) != 0 {
		t.Fatalf("backup objects left: %v", left)
	}
	if left, _ := blobs.List(ctx, backup.Namespace(other), 10); len(left) != 1 {
		t.Fatalf("other account's backup: %v", left)
	}
	if _, err := blobs.Get(ctx, chunkKey); err == nil {
		t.Fatal("uploaded media chunk survived")
	}
	if code, _ := g.call("GET", "/v1/backup/list", tok, nil); code != 401 {
		t.Fatalf("deleted account still reads backups: %d", code)
	}
	if code, _ := g.call("GET", "/account/delete", "", nil); code != 200 {
		t.Fatalf("web deletion page: %d", code)
	}
}
