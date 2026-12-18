package auth

import (
	"context"
	"crypto/ed25519"
	"encoding/json"
	"errors"
	"net/http"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/aether/backend/internal/store"
	"github.com/aether/backend/internal/ulid"
)

type recordingPurger struct {
	mu    sync.Mutex
	users []ulid.ID
	err   error
}

func (p *recordingPurger) PurgeAccount(_ context.Context, user ulid.ID) (int, error) {
	p.mu.Lock()
	defer p.mu.Unlock()
	p.users = append(p.users, user)
	return 3, p.err
}

func (p *recordingPurger) calls() []ulid.ID {
	p.mu.Lock()
	defer p.mu.Unlock()
	return append([]ulid.ID(nil), p.users...)
}

type recordingRevoker struct {
	mu      sync.Mutex
	revoked map[ulid.ID][]uint8
}

func (r *recordingRevoker) RevokeSessions(_ context.Context, user ulid.ID, devices []uint8) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.revoked[user] = append([]uint8(nil), devices...)
	return nil
}

// deletionEnv is an auth env with a controllable clock, unthrottled OTP sends and recording deletion hooks.
func deletionEnv(t *testing.T) (*env, *recordingPurger, *recordingRevoker, func(time.Duration)) {
	t.Helper()
	e := newEnv(t, "123456", nil)
	e.svc.otpRate = newLimiter(0)
	var mu sync.Mutex
	now := time.Now()
	e.svc.cfg.Now = func() time.Time {
		mu.Lock()
		defer mu.Unlock()
		return now
	}
	advance := func(d time.Duration) {
		mu.Lock()
		defer mu.Unlock()
		now = now.Add(d)
	}
	purger := &recordingPurger{}
	revoker := &recordingRevoker{revoked: map[ulid.ID][]uint8{}}
	e.svc.SetDeletionHooks(revoker, purger)
	return e, purger, revoker, advance
}

// deletionProof fetches a deletion challenge with tok and signs it with key.
func (e *env) deletionProof(tok, user string, device uint8, key ed25519.PrivateKey) map[string]any {
	e.t.Helper()
	code, body := e.do("POST", "/v1/account/delete/challenge", tok, nil)
	if code != 200 {
		e.t.Fatalf("deletion challenge: %d %s", code, body)
	}
	var ch struct{ Nonce []byte }
	if err := json.Unmarshal(body, &ch); err != nil || len(ch.Nonce) != nonceSize {
		e.t.Fatalf("challenge %s: %v", body, err)
	}
	uid, _ := ulid.Parse(user)
	return map[string]any{"nonce": ch.Nonce, "signature": ed25519.Sign(key, AccountDeletionMessage(ch.Nonce, uid, device))}
}

func mustID(t *testing.T, s string) ulid.ID {
	t.Helper()
	id, err := ulid.Parse(s)
	if err != nil {
		t.Fatal(err)
	}
	return id
}

func TestAccountDeletionInAppRemovesTheAccountAndRevokesAccess(t *testing.T) {
	e, purger, revoker, _ := deletionEnv(t)
	ctx := context.Background()
	k, otherKeys := newKeys(), newKeys()
	user := e.registerPhone("+15557770001", k)
	other := e.registerPhone("+15557770002", otherKeys)
	uid := mustID(t, user)
	_, tok := e.login(user, 1, k.auth)
	_, otherTok := e.login(other, 1, otherKeys.auth)
	companionKey := newKeys().auth
	companion, err := e.store.AddDevice(ctx, store.Device{UserID: uid, AuthKey: companionKey.Public().(ed25519.PublicKey), RegistrationID: 9})
	if err != nil {
		t.Fatal(err)
	}
	_, companionTok := e.login(user, companion.DeviceID, companionKey)
	if code, body := e.do("PUT", "/v1/devices/self/push", tok, map[string]string{"kind": "fcm", "address": "token-1"}); code != 204 {
		t.Fatalf("push: %d %s", code, body)
	}

	if code, body := e.do("DELETE", "/v1/account", tok, e.deletionProof(tok, user, 1, k.auth)); code != 204 {
		t.Fatalf("delete: %d %s", code, body)
	}

	// Data gone, deletion audited, hooks ran.
	if _, err := e.store.GetUser(ctx, uid); !errors.Is(err, store.ErrNotFound) {
		t.Fatalf("user survived: %v", err)
	}
	if devs, _ := e.store.ListDevices(ctx, uid); len(devs) != 0 {
		t.Fatalf("devices survived: %d", len(devs))
	}
	if d, err := e.store.AccountDeletion(ctx, uid); err != nil || d.Channel != store.DeletedInApp {
		t.Fatalf("audit record: %+v %v", d, err)
	}
	if calls := purger.calls(); len(calls) != 1 || calls[0] != uid {
		t.Fatalf("purger calls %v", calls)
	}
	if got := revoker.revoked[uid]; len(got) != 2 || got[0] != 1 || got[1] != companion.DeviceID {
		t.Fatalf("revoked sessions %v", got)
	}

	// Every token of the account is rejected and no new one can be issued.
	for _, token := range []string{tok, companionTok} {
		if code, _ := e.do("GET", "/v1/devices", token, nil); code != 401 {
			t.Fatalf("token still accepted: %d", code)
		}
	}
	if code, _ := e.login(user, 1, k.auth); code != 401 {
		t.Fatalf("login after deletion: %d", code)
	}
	if code, _ := e.do("POST", "/v1/account/delete/challenge", tok, nil); code != 401 {
		t.Fatalf("challenge after deletion: %d", code)
	}

	// A retried request with the old token is answered as done (and finishes the purge again).
	if code, body := e.do("DELETE", "/v1/account", tok, map[string]any{}); code != 204 {
		t.Fatalf("retry: %d %s", code, body)
	}
	if calls := purger.calls(); len(calls) != 2 {
		t.Fatalf("retry did not re-run the purge: %v", calls)
	}
	// A forged or missing token is not.
	if code, _ := e.do("DELETE", "/v1/account", "", map[string]any{}); code != 401 {
		t.Fatalf("anonymous delete: %d", code)
	}

	// The other account is unaffected.
	if code, body := e.do("GET", "/v1/devices", otherTok, nil); code != 200 {
		t.Fatalf("other account: %d %s", code, body)
	}

	// The number can register again, as a new account.
	again := newKeys()
	fresh := e.registerPhone("+15557770001", again)
	if fresh == user {
		t.Fatal("re-registration reused the deleted account id")
	}
	if code, _ := e.login(fresh, 1, again.auth); code != 200 {
		t.Fatalf("login of the new account: %d", code)
	}
}

func TestAccountDeletionRequiresAFreshProofFromThePrimary(t *testing.T) {
	e, purger, _, _ := deletionEnv(t)
	ctx := context.Background()
	k := newKeys()
	user := e.registerPhone("+15557770003", k)
	uid := mustID(t, user)
	_, tok := e.login(user, 1, k.auth)
	companionKey := newKeys().auth
	companion, _ := e.store.AddDevice(ctx, store.Device{UserID: uid, AuthKey: companionKey.Public().(ed25519.PublicKey), RegistrationID: 9})
	_, companionTok := e.login(user, companion.DeviceID, companionKey)

	// A bearer token alone is not enough.
	if code, _ := e.do("DELETE", "/v1/account", tok, map[string]any{}); code != 401 {
		t.Fatalf("delete without proof: %d", code)
	}
	// A companion can neither get a challenge nor delete.
	if code, _ := e.do("POST", "/v1/account/delete/challenge", companionTok, nil); code != 403 {
		t.Fatalf("companion challenge: %d", code)
	}
	if code, _ := e.do("DELETE", "/v1/account", companionTok, e.deletionProof(tok, user, 1, k.auth)); code != 403 {
		t.Fatalf("companion delete: %d", code)
	}
	// A signature by another key, over another purpose, or a replayed challenge is rejected.
	proof := e.deletionProof(tok, user, 1, newKeys().auth)
	if code, _ := e.do("DELETE", "/v1/account", tok, proof); code != 401 {
		t.Fatalf("foreign key: %d", code)
	}
	proof = e.deletionProof(tok, user, 1, k.auth)
	nonce := proof["nonce"].([]byte)
	proof["signature"] = ed25519.Sign(k.auth, DeviceAuthMessage(nonce, uid, 1))
	if code, _ := e.do("DELETE", "/v1/account", tok, proof); code != 401 {
		t.Fatalf("login-domain signature: %d", code)
	}
	if code, _ := e.do("DELETE", "/v1/account", tok, map[string]any{"nonce": nonce, "signature": ed25519.Sign(k.auth, AccountDeletionMessage(nonce, uid, 1))}); code != 401 {
		t.Fatalf("replayed challenge: %d", code)
	}
	// A device-login challenge cannot be used as a deletion challenge.
	code, body := e.do("POST", "/v1/auth/challenge", "", map[string]any{"user_id": user, "device_id": 1})
	if code != 200 {
		t.Fatal(code)
	}
	var login struct{ Nonce []byte }
	_ = json.Unmarshal(body, &login)
	if code, _ := e.do("DELETE", "/v1/account", tok, map[string]any{"nonce": login.Nonce, "signature": ed25519.Sign(k.auth, AccountDeletionMessage(login.Nonce, uid, 1))}); code != 401 {
		t.Fatalf("login challenge accepted: %d", code)
	}
	if _, err := e.store.GetUser(ctx, uid); err != nil || len(purger.calls()) != 0 {
		t.Fatalf("account touched by rejected requests: %v %v", err, purger.calls())
	}
}

func TestAccountDeletionWithRegistrationLockNeedsThePinToken(t *testing.T) {
	e, _, _, advance := deletionEnv(t)
	k := newKeys()
	user := e.registerPhone("+15557770004", k)
	_, tok := e.login(user, 1, k.auth)
	lock := make([]byte, registrationLockTokenSize)
	lock[0] = 7
	if code, _ := e.do("PUT", "/v1/account/registration-lock", tok, map[string]any{"token": lock}); code != 204 {
		t.Fatal("set lock")
	}
	if code, _ := e.do("DELETE", "/v1/account", tok, e.deletionProof(tok, user, 1, k.auth)); code != 423 {
		t.Fatalf("delete without lock token: %d", code)
	}
	// One lock attempt per interval: an immediate retry is throttled even with the right token.
	proof := e.deletionProof(tok, user, 1, k.auth)
	proof["registration_lock"] = lock
	if code, _ := e.do("DELETE", "/v1/account", tok, proof); code != 429 {
		t.Fatalf("throttled attempt: %d", code)
	}
	advance(time.Minute)
	wrong := append([]byte(nil), lock...)
	wrong[1] = 1
	proof = e.deletionProof(tok, user, 1, k.auth)
	proof["registration_lock"] = wrong
	if code, _ := e.do("DELETE", "/v1/account", tok, proof); code != 423 {
		t.Fatalf("wrong lock token: %d", code)
	}
	advance(time.Minute)
	proof = e.deletionProof(tok, user, 1, k.auth)
	proof["registration_lock"] = lock
	if code, body := e.do("DELETE", "/v1/account", tok, proof); code != 204 {
		t.Fatalf("delete with lock token: %d %s", code, body)
	}
}

func TestAccountDeletionFailedPurgeKeepsTheAccount(t *testing.T) {
	e, purger, _, _ := deletionEnv(t)
	purger.err = errors.New("object store down")
	k := newKeys()
	user := e.registerPhone("+15557770005", k)
	_, tok := e.login(user, 1, k.auth)
	if code, _ := e.do("DELETE", "/v1/account", tok, e.deletionProof(tok, user, 1, k.auth)); code != 500 {
		t.Fatalf("delete with a failing purge: %d", code)
	}
	if code, _ := e.do("GET", "/v1/devices", tok, nil); code != 200 {
		t.Fatalf("account should survive a failed purge: %d", code)
	}
	purger.err = nil
	if code, _ := e.do("DELETE", "/v1/account", tok, e.deletionProof(tok, user, 1, k.auth)); code != 204 {
		t.Fatalf("retry after the store recovered: %d", code)
	}
}

func (e *env) startWebDeletion(phone string) string {
	e.t.Helper()
	code, body := e.do("POST", "/v1/account/delete/web/start", "", map[string]string{"phone": phone})
	if code != 200 {
		e.t.Fatalf("web start: %d %s", code, body)
	}
	return jsonMap(e.t, body)["session_id"].(string)
}

func TestWebDeletionVerifiesThePhoneWithADeletionCode(t *testing.T) {
	e, purger, _, advance := deletionEnv(t)
	ctx := context.Background()
	k := newKeys()
	user := e.registerPhone("+15557770006", k)
	uid := mustID(t, user)
	_, tok := e.login(user, 1, k.auth)

	// A registration session cannot confirm a deletion (codes are bound to their purpose), nor the other way round.
	_, body := e.do("POST", "/v1/auth/phone/start", "", map[string]string{"phone": "+15557770006"})
	regSession := jsonMap(t, body)["session_id"].(string)
	if code, _ := e.do("POST", "/v1/account/delete/web/confirm", "", map[string]any{"session_id": regSession, "code": "123456"}); code != 401 {
		t.Fatalf("registration session confirmed a deletion: %d", code)
	}
	delSession := e.startWebDeletion("+1 555 777 0006")
	req := newKeys().reg(5)
	req["session_id"], req["code"] = delSession, "123456"
	if code, _ := e.do("POST", "/v1/auth/phone/verify", "", req); code != 401 {
		t.Fatalf("deletion session registered a device: %d", code)
	}
	// Wrong code, then the right one.
	delSession = e.startWebDeletion("+15557770006")
	if code, _ := e.do("POST", "/v1/account/delete/web/confirm", "", map[string]any{"session_id": delSession, "code": "000000"}); code != 401 {
		t.Fatalf("wrong code: %d", code)
	}
	if code, body := e.do("POST", "/v1/account/delete/web/confirm", "", map[string]any{"session_id": delSession, "code": "123456"}); code != 204 {
		t.Fatalf("confirm: %d %s", code, body)
	}
	if d, err := e.store.AccountDeletion(ctx, uid); err != nil || d.Channel != store.DeletedOnWeb {
		t.Fatalf("audit record: %+v %v", d, err)
	}
	if code, _ := e.do("GET", "/v1/devices", tok, nil); code != 401 {
		t.Fatalf("token survived web deletion: %d", code)
	}
	if len(purger.calls()) != 1 {
		t.Fatalf("purge calls %v", purger.calls())
	}
	// The session is single use.
	if code, _ := e.do("POST", "/v1/account/delete/web/confirm", "", map[string]any{"session_id": delSession, "code": "123456"}); code != 401 {
		t.Fatalf("session reused: %d", code)
	}
	// A number without an account gets the same answer (no account enumeration).
	none := e.startWebDeletion("+15557770999")
	if code, _ := e.do("POST", "/v1/account/delete/web/confirm", "", map[string]any{"session_id": none, "code": "123456"}); code != 204 {
		t.Fatalf("unknown number: %d", code)
	}

	// A locked account needs the PIN token on the web too.
	locked := newKeys()
	lockedUser := e.registerPhone("+15557770007", locked)
	_, lockedTok := e.login(lockedUser, 1, locked.auth)
	lock := make([]byte, registrationLockTokenSize)
	lock[5] = 3
	if code, _ := e.do("PUT", "/v1/account/registration-lock", lockedTok, map[string]any{"token": lock}); code != 204 {
		t.Fatal("set lock")
	}
	sid := e.startWebDeletion("+15557770007")
	if code, _ := e.do("POST", "/v1/account/delete/web/confirm", "", map[string]any{"session_id": sid, "code": "123456"}); code != 423 {
		t.Fatalf("locked account deleted with a code alone: %d", code)
	}
	advance(time.Minute)
	sid = e.startWebDeletion("+15557770007")
	if code, _ := e.do("POST", "/v1/account/delete/web/confirm", "", map[string]any{"session_id": sid, "code": "123456", "registration_lock": lock}); code != 204 {
		t.Fatalf("locked account with token: %d", code)
	}
	if _, err := e.store.GetUser(ctx, mustID(t, lockedUser)); !errors.Is(err, store.ErrNotFound) {
		t.Fatalf("locked account survived: %v", err)
	}
}

func TestDeletionPageIsServedWithAStrictPolicy(t *testing.T) {
	e := newEnv(t, "123456", nil)
	for path, ctype := range map[string]string{
		"/account/delete":            "text/html",
		"/account/delete/delete.js":  "text/javascript",
		"/account/delete/delete.css": "text/css",
	} {
		resp, err := http.Get(e.srv.URL + path)
		if err != nil {
			t.Fatal(err)
		}
		resp.Body.Close()
		if resp.StatusCode != 200 || !strings.HasPrefix(resp.Header.Get("Content-Type"), ctype) {
			t.Fatalf("%s: %d %s", path, resp.StatusCode, resp.Header.Get("Content-Type"))
		}
		csp := resp.Header.Get("Content-Security-Policy")
		if !strings.Contains(csp, "default-src 'none'") || !strings.Contains(csp, "frame-ancestors 'none'") || strings.Contains(csp, "unsafe") {
			t.Fatalf("%s: weak CSP %q", path, csp)
		}
		if resp.Header.Get("X-Content-Type-Options") != "nosniff" {
			t.Fatalf("%s: missing nosniff", path)
		}
	}
	page, _ := web.ReadFile("web/delete.html")
	script, _ := web.ReadFile("web/delete.js")
	for _, want := range []string{"/v1/account/delete/web/start", "/v1/account/delete/web/confirm"} {
		if !strings.Contains(string(script), want) {
			t.Fatalf("script does not call %s", want)
		}
	}
	if strings.Contains(string(page), "<script>") || strings.Contains(string(page), "style=") {
		t.Fatal("inline script or style would be blocked by the CSP")
	}
}
