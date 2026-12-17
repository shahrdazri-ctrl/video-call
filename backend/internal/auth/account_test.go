package auth

import (
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"testing"

	"github.com/aether/backend/internal/store"
	"github.com/aether/backend/internal/ulid"
)

func TestRegistrationLockGuardsPhoneReRegistration(t *testing.T) {
	e := newEnv(t, "123456", nil)
	e.svc.otpRate = newLimiter(0) // several OTP sends to the same number in one test
	k := newKeys()
	user := e.registerPhone("+15551230001", k)
	_, tok := e.login(user, 1, k.auth)

	token := make([]byte, 32)
	_, _ = rand.Read(token)
	if code, body := e.do("PUT", "/v1/account/registration-lock", tok, map[string]any{"token": token[:5]}); code != 400 {
		t.Fatalf("short token accepted: %d %s", code, body)
	}
	if code, body := e.do("PUT", "/v1/account/registration-lock", tok, map[string]any{"token": token}); code != 204 {
		t.Fatalf("set lock: %d %s", code, body)
	}

	verify := func(lock []byte) int {
		_, body := e.do("POST", "/v1/auth/phone/start", "", map[string]string{"phone": "+15551230001"})
		req := newKeys().reg(78)
		req["session_id"], req["code"] = jsonMap(t, body)["session_id"].(string), "123456"
		if lock != nil {
			req["registration_lock"] = lock
		}
		code, _ := e.do("POST", "/v1/auth/phone/verify", "", req)
		return code
	}
	if code := verify(nil); code != 423 {
		t.Fatalf("locked account re-registered without PIN token: %d", code)
	}
	wrong := append([]byte(nil), token...)
	wrong[0] ^= 1
	if code := verify(wrong); code != 423 {
		t.Fatalf("wrong token accepted: %d", code)
	}
	if code := verify(token); code != 200 {
		t.Fatalf("correct token rejected: %d", code)
	}
	// A different, unlocked number is unaffected.
	e.registerPhone("+15551230002", newKeys())
}

func TestRegistrationLockOnlyFromPrimaryAndClearable(t *testing.T) {
	e := newEnv(t, "123456", nil)
	k := newKeys()
	user := e.registerPhone("+15551230003", k)
	_, tok := e.login(user, 1, k.auth)
	token := make([]byte, 32)
	if code, _ := e.do("PUT", "/v1/account/registration-lock", tok, map[string]any{"token": token}); code != 204 {
		t.Fatal("set lock")
	}
	if code, _ := e.do("DELETE", "/v1/account/registration-lock", tok, nil); code != 204 {
		t.Fatal("clear lock")
	}
	u, _ := e.store.UserByPhoneHash(t.Context(), mustUser(t, e, user).PhoneHash)
	if len(u.RegistrationLock) != 0 {
		t.Fatal("lock not cleared")
	}
	if code, _ := e.do("PUT", "/v1/account/registration-lock", "", map[string]any{"token": token}); code != 401 {
		t.Fatal("unauthenticated lock change")
	}
}

func TestAddedPasskeyLifecycleAndRecovery(t *testing.T) {
	e := newEnv(t, "123456", nil)
	k := newKeys()
	user := e.registerPhone("+15551230004", k)
	_, tok := e.login(user, 1, k.auth)
	a := newAuthenticator(false)

	_, body := e.do("POST", "/v1/account/passkeys/start", tok, nil)
	ch := challengeOf(t, body)
	if jsonMap(t, body)["user_id"] != user {
		t.Fatal("challenge not bound to the account")
	}
	b64 := base64.RawURLEncoding.EncodeToString
	finish := map[string]any{
		"challenge": b64(ch), "credential_id": b64(a.cred),
		"client_data_json":   b64(clientDataJSON("webauthn.create", ch, origin)),
		"attestation_object": b64(a.attestation(rpID)),
	}
	if code, body := e.do("POST", "/v1/account/passkeys/finish", tok, finish); code != 201 {
		t.Fatalf("finish: %d %s", code, body)
	}
	if code, _ := e.do("POST", "/v1/account/passkeys/finish", tok, finish); code != 401 {
		t.Fatal("add challenge reused")
	}
	code, body := e.do("GET", "/v1/account/passkeys", tok, nil)
	list, _ := jsonMap(t, body)["passkeys"].([]any)
	if code != 200 || len(list) != 1 {
		t.Fatalf("list: %d %s", code, body)
	}

	// The added passkey recovers the account onto a new primary device.
	_, body = e.do("POST", "/v1/auth/passkey/login/start", "", nil)
	lch := challengeOf(t, body)
	cd := clientDataJSON("webauthn.get", lch, origin)
	ad := a.authData(rpID, false)
	h := sha256.Sum256(cd)
	sig := a.sign(append(append([]byte(nil), ad...), h[:]...))
	k2 := newKeys()
	req := k2.reg(90)
	req["challenge"], req["credential_id"] = lch, a.cred
	req["client_data_json"], req["authenticator_data"], req["signature"] = cd, ad, sig
	code, body = e.do("POST", "/v1/auth/passkey/login/finish", "", req)
	if code != 200 || jsonMap(t, body)["user_id"] != user {
		t.Fatalf("recovery with added passkey: %d %s", code, body)
	}
	_, tok2 := e.login(user, 1, k2.auth)

	if code, _ := e.do("DELETE", "/v1/account/passkeys/"+b64(a.cred), tok2, nil); code != 204 {
		t.Fatal("revoke")
	}
	_, body = e.do("GET", "/v1/account/passkeys", tok2, nil)
	if list, _ := jsonMap(t, body)["passkeys"].([]any); len(list) != 0 {
		t.Fatal("revoked passkey still listed")
	}
}

func mustUser(t *testing.T, e *env, id string) store.User {
	t.Helper()
	uid, err := ulid.Parse(id)
	if err != nil {
		t.Fatal(err)
	}
	u, err := e.store.GetUser(t.Context(), uid)
	if err != nil {
		t.Fatal(err)
	}
	return u
}
