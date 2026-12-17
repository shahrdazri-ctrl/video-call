package auth

import (
	"bytes"
	"context"
	"crypto/ecdsa"
	"crypto/ed25519"
	"crypto/elliptic"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/binary"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"sort"
	"strings"
	"testing"
	"time"

	"github.com/golang-jwt/jwt/v5"
	"google.golang.org/protobuf/proto"

	"github.com/aether/backend/internal/store/memory"
	"github.com/aether/backend/internal/ulid"
	"github.com/aether/backend/internal/wire"
)

const (
	rpID   = "aether.local"
	origin = "android:apk-key-hash:test"
)

type env struct {
	t      *testing.T
	svc    *Service
	srv    *httptest.Server
	store  *memory.Store
	tokens *Tokens
}

func newEnv(t *testing.T, devOTP string, sender OTPSender) *env {
	t.Helper()
	_, key, _ := ed25519.GenerateKey(rand.Reader)
	st := memory.New()
	tokens := NewTokens(key, "aether-test", time.Hour, nil)
	svc := NewService(Config{
		Accounts: st, Keys: st, Tokens: tokens, Phones: NewPhoneHasher([]byte("pepper-pepper-pepper-pepper-0123")),
		DevOTP: devOTP, Sender: sender, RP: RelyingParty{ID: rpID, Origins: []string{origin}},
	})
	mux := http.NewServeMux()
	svc.Routes(mux)
	srv := httptest.NewServer(mux)
	t.Cleanup(srv.Close)
	return &env{t: t, svc: svc, srv: srv, store: st, tokens: tokens}
}

func (e *env) do(method, path, token string, body any) (int, []byte) {
	e.t.Helper()
	var r io.Reader
	ct := "application/json"
	switch b := body.(type) {
	case nil:
	case proto.Message:
		raw, _ := proto.Marshal(b)
		r, ct = bytes.NewReader(raw), "application/x-protobuf"
	default:
		raw, _ := json.Marshal(b)
		r = bytes.NewReader(raw)
	}
	req, _ := http.NewRequest(method, e.srv.URL+path, r)
	req.Header.Set("Content-Type", ct)
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		e.t.Fatal(err)
	}
	defer resp.Body.Close()
	out, _ := io.ReadAll(resp.Body)
	return resp.StatusCode, out
}

type deviceKeys struct {
	identity ed25519.PrivateKey
	auth     ed25519.PrivateKey
}

func newKeys() deviceKeys {
	_, id, _ := ed25519.GenerateKey(rand.Reader)
	_, au, _ := ed25519.GenerateKey(rand.Reader)
	return deviceKeys{identity: id, auth: au}
}

func (k deviceKeys) reg(regID uint32) map[string]any {
	return map[string]any{
		"identity_key":    k.identity.Public().(ed25519.PublicKey),
		"auth_key":        k.auth.Public().(ed25519.PublicKey),
		"registration_id": regID,
	}
}

func jsonMap(t *testing.T, b []byte) map[string]any {
	t.Helper()
	var m map[string]any
	if err := json.Unmarshal(b, &m); err != nil {
		t.Fatalf("%s: %v", b, err)
	}
	return m
}

// registerPhone runs start+verify with the dev OTP and returns the user id.
func (e *env) registerPhone(phone string, k deviceKeys) string {
	e.t.Helper()
	code, body := e.do("POST", "/v1/auth/phone/start", "", map[string]string{"phone": phone})
	if code != 200 {
		e.t.Fatalf("start: %d %s", code, body)
	}
	sid := jsonMap(e.t, body)["session_id"].(string)
	req := k.reg(77)
	req["session_id"], req["code"] = sid, "123456"
	code, body = e.do("POST", "/v1/auth/phone/verify", "", req)
	if code != 200 {
		e.t.Fatalf("verify: %d %s", code, body)
	}
	return jsonMap(e.t, body)["user_id"].(string)
}

// login performs the Ed25519 challenge-response.
func (e *env) login(user string, device uint8, key ed25519.PrivateKey) (int, string) {
	e.t.Helper()
	code, body := e.do("POST", "/v1/auth/challenge", "", map[string]any{"user_id": user, "device_id": device})
	if code != 200 {
		return code, ""
	}
	var ch struct{ Nonce []byte }
	_ = json.Unmarshal(body, &ch)
	uid, _ := ulid.Parse(user)
	sig := ed25519.Sign(key, DeviceAuthMessage(ch.Nonce, uid, device))
	code, body = e.do("POST", "/v1/auth/token", "", map[string]any{"user_id": user, "device_id": device, "nonce": ch.Nonce, "signature": sig})
	if code != 200 {
		return code, ""
	}
	return code, jsonMap(e.t, body)["access_token"].(string)
}

func TestNormalizePhone(t *testing.T) {
	good := map[string]string{"+1 (415) 555-0100": "+14155550100", "+44 20 7946 0958": "+442079460958"}
	for in, want := range good {
		if got, err := NormalizePhone(in); err != nil || got != want {
			t.Errorf("%q -> %q %v", in, got, err)
		}
	}
	for _, bad := range []string{"4155550100", "+0123456789", "+1 415 abc", "+1234567", "+12345678901234567"} {
		if _, err := NormalizePhone(bad); err == nil {
			t.Errorf("%q accepted", bad)
		}
	}
}

func TestPhoneRegistrationLoginAndDeviceRegistry(t *testing.T) {
	e := newEnv(t, "123456", nil)
	k := newKeys()

	// Wrong code first.
	_, body := e.do("POST", "/v1/auth/phone/start", "", map[string]string{"phone": "+14155550100"})
	sid := jsonMap(t, body)["session_id"].(string)
	req := k.reg(1)
	req["session_id"], req["code"] = sid, "000000"
	if code, _ := e.do("POST", "/v1/auth/phone/verify", "", req); code != 401 {
		t.Fatalf("wrong code: %d", code)
	}
	// Rate limit on immediate resend for the same number.
	if code, _ := e.do("POST", "/v1/auth/phone/start", "", map[string]string{"phone": "+1 415 555 0100"}); code != 429 {
		t.Fatalf("resend not limited: %d", code)
	}
	req["code"] = "123456"
	code, body := e.do("POST", "/v1/auth/phone/verify", "", req)
	if code != 200 {
		t.Fatalf("verify: %d %s", code, body)
	}
	user := jsonMap(t, body)["user_id"].(string)
	// Session is single use.
	if code, _ := e.do("POST", "/v1/auth/phone/verify", "", req); code != 401 {
		t.Fatalf("session reused: %d", code)
	}

	// Challenge-response with the wrong key fails, with the right key yields a usable EdDSA JWT.
	if code, _ := e.login(user, 1, k.identity); code != 401 {
		t.Fatalf("wrong key: %d", code)
	}
	code, token := e.login(user, 1, k.auth)
	if code != 200 {
		t.Fatalf("login: %d", code)
	}
	parsed, _, _ := jwt.NewParser().ParseUnverified(token, jwt.MapClaims{})
	if parsed.Method.Alg() != "EdDSA" {
		t.Fatalf("alg %s", parsed.Method.Alg())
	}
	if code, _ := e.do("GET", "/v1/devices", "", nil); code != 401 {
		t.Fatal("unauthenticated device list allowed")
	}

	// Link five companions; the sixth is refused.
	companions := map[uint8]ed25519.PrivateKey{}
	for i := range 6 {
		ck := newKeys()
		code, body := e.do("POST", "/v1/devices", token, map[string]any{"auth_key": ck.auth.Public().(ed25519.PublicKey), "registration_id": 100 + i})
		if i < 5 {
			if code != 201 {
				t.Fatalf("link %d: %d %s", i, code, body)
			}
			companions[uint8(jsonMap(t, body)["device_id"].(float64))] = ck.auth
		} else if code != 409 {
			t.Fatalf("sixth companion: %d", code)
		}
	}
	code, body = e.do("GET", "/v1/devices", token, nil)
	var list struct{ Devices []deviceResponse }
	_ = json.Unmarshal(body, &list)
	if code != 200 || len(list.Devices) != 6 {
		t.Fatalf("devices: %d %d", code, len(list.Devices))
	}

	// A companion cannot link or remove others, but can remove itself; its token then stops working.
	_, ctoken := e.login(user, 2, companions[2])
	if code, _ := e.do("POST", "/v1/devices", ctoken, map[string]any{"auth_key": make([]byte, 32), "registration_id": 5}); code != 403 {
		t.Fatalf("companion linking: %d", code)
	}
	if code, _ := e.do("DELETE", "/v1/devices/3", ctoken, nil); code != 403 {
		t.Fatalf("companion removing another: %d", code)
	}
	if code, _ := e.do("DELETE", "/v1/devices/2", ctoken, nil); code != 204 {
		t.Fatalf("self removal: %d", code)
	}
	if code, _ := e.do("GET", "/v1/devices", ctoken, nil); code != 401 {
		t.Fatalf("removed device token still valid: %d", code)
	}
	if code, _ := e.do("DELETE", "/v1/devices/1", token, nil); code != 403 {
		t.Fatalf("primary removal: %d", code)
	}
	if code, _ := e.do("DELETE", "/v1/devices/4", token, nil); code != 204 {
		t.Fatalf("primary removing companion: %d", code)
	}
}

func TestOTPAttemptsAndDelivery(t *testing.T) {
	var got struct {
		To, Code string
		TTL      int `json:"ttl_s"`
	}
	secret := []byte("webhook-secret-webhook-secret-01")
	hook := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		body, _ := io.ReadAll(r.Body)
		mac := hmac.New(sha256.New, secret)
		mac.Write(body)
		if r.Header.Get("X-Aether-Signature") != hex.EncodeToString(mac.Sum(nil)) {
			w.WriteHeader(http.StatusForbidden)
			return
		}
		_ = json.Unmarshal(body, &got)
	}))
	defer hook.Close()
	e := newEnv(t, "", WebhookSender{URL: hook.URL, Secret: secret})
	_, body := e.do("POST", "/v1/auth/phone/start", "", map[string]string{"phone": "+447700900123"})
	sid := jsonMap(t, body)["session_id"].(string)
	if got.To != "+447700900123" || len(got.Code) != 6 || got.TTL != 600 {
		t.Fatalf("webhook payload %+v", got)
	}
	k := newKeys()
	req := k.reg(3)
	req["session_id"] = sid
	wrong := "000000"
	if got.Code == wrong {
		wrong = "111111"
	}
	req["code"] = wrong
	for range otpMaxAttempts {
		if code, _ := e.do("POST", "/v1/auth/phone/verify", "", req); code != 401 {
			t.Fatalf("wrong code: %d", code)
		}
	}
	req["code"] = got.Code
	if code, _ := e.do("POST", "/v1/auth/phone/verify", "", req); code != 429 {
		t.Fatalf("attempt limit not enforced: %d", code)
	}

	none := newEnv(t, "", nil)
	if code, _ := none.do("POST", "/v1/auth/phone/start", "", map[string]string{"phone": "+447700900123"}); code != 503 {
		t.Fatalf("no verifier configured: %d", code)
	}
}

func TestReRegistrationRevokesOldDevices(t *testing.T) {
	e := newEnv(t, "123456", nil)
	k1 := newKeys()
	user := e.registerPhone("+15550001111", k1)
	_, oldToken := e.login(user, 1, k1.auth)
	e.svc.otpRate = newLimiter(0)
	k2 := newKeys()
	if again := e.registerPhone("+15550001111", k2); again != user {
		t.Fatal("user id changed")
	}
	if code, _ := e.do("GET", "/v1/devices", oldToken, nil); code != 401 {
		t.Fatal("old device still authorized")
	}
	if code, _ := e.login(user, 1, k1.auth); code != 401 {
		t.Fatal("old auth key still accepted")
	}
}

func signedUpload(k deviceKeys, otks, pqs int) *wire.PreKeyUpload {
	spk := make([]byte, 32)
	_, _ = rand.Read(spk)
	up := &wire.PreKeyUpload{
		IdentityKey:  k.identity.Public().(ed25519.PublicKey),
		SignedPrekey: &wire.SignedPreKey{KeyId: 1, PublicKey: spk, Signature: ed25519.Sign(k.identity, spk)},
	}
	for i := range otks {
		pk := make([]byte, 32)
		_, _ = rand.Read(pk)
		up.OneTimePrekeys = append(up.OneTimePrekeys, &wire.OneTimePreKey{KeyId: uint32(10 + i), PublicKey: pk})
	}
	mk := func(id uint32) *wire.PqPreKey {
		pk := make([]byte, 1184)
		_, _ = rand.Read(pk)
		return &wire.PqPreKey{KeyId: id, PublicKey: pk, Signature: ed25519.Sign(k.identity, pk)}
	}
	for i := range pqs {
		up.PqPrekeys = append(up.PqPrekeys, mk(uint32(100+i)))
	}
	up.LastResortPqPrekey = mk(999)
	return up
}

func TestPreKeyUploadAndAtomicFetch(t *testing.T) {
	e := newEnv(t, "123456", nil)
	alice, bob := newKeys(), newKeys()
	aliceID := e.registerPhone("+15550002222", alice)
	e.svc.otpRate = newLimiter(0)
	bobID := e.registerPhone("+15550003333", bob)
	_, aliceTok := e.login(aliceID, 1, alice.auth)
	_, bobTok := e.login(bobID, 1, bob.auth)

	bad := signedUpload(alice, 2, 1)
	bad.SignedPrekey.Signature[0] ^= 1
	if code, _ := e.do("PUT", "/v1/keys", aliceTok, bad); code != 401 {
		t.Fatalf("bad signed prekey signature: %d", code)
	}
	wrongSize := signedUpload(alice, 0, 1)
	wrongSize.PqPrekeys[0].PublicKey = wrongSize.PqPrekeys[0].PublicKey[:800]
	if code, _ := e.do("PUT", "/v1/keys", aliceTok, wrongSize); code != 400 {
		t.Fatalf("short ML-KEM key: %d", code)
	}
	foreign := signedUpload(bob, 1, 0)
	if code, _ := e.do("PUT", "/v1/keys", aliceTok, foreign); code != 409 {
		t.Fatalf("foreign identity: %d", code)
	}
	if code, body := e.do("PUT", "/v1/keys", aliceTok, signedUpload(alice, 2, 1)); code != 204 {
		t.Fatalf("upload: %d %s", code, body)
	}
	code, body := e.do("GET", "/v1/keys/count", aliceTok, nil)
	if code != 200 || string(bytes.TrimSpace(body)) != `{"one_time":2,"pq":1}` {
		t.Fatalf("count: %d %s", code, body)
	}

	var ids []uint32
	for i := range 3 {
		code, body := e.do("GET", "/v1/keys/"+aliceID+"/1", bobTok, nil)
		if code != 200 {
			t.Fatalf("fetch %d: %d", i, code)
		}
		var b wire.PreKeyBundle
		if err := proto.Unmarshal(body, &b); err != nil {
			t.Fatal(err)
		}
		if !ed25519.Verify(b.IdentityKey, b.SignedPrekey.PublicKey, b.SignedPrekey.Signature) || !ed25519.Verify(b.IdentityKey, b.PqPrekey.PublicKey, b.PqPrekey.Signature) {
			t.Fatal("bundle signatures do not verify")
		}
		if b.OneTimePrekey != nil {
			ids = append(ids, b.OneTimePrekey.KeyId)
		}
		if i == 0 && b.PqPrekey.LastResort {
			t.Fatal("one-time PQ key not served first")
		}
		if i > 0 && !b.PqPrekey.LastResort {
			t.Fatal("last-resort PQ key not served after exhaustion")
		}
	}
	sort.Slice(ids, func(i, j int) bool { return ids[i] < ids[j] })
	if len(ids) != 2 || ids[0] == ids[1] {
		t.Fatalf("one-time keys %v", ids)
	}
	code, body = e.do("GET", "/v1/keys/"+aliceID+"/*", bobTok, nil)
	var all wire.PreKeyBundles
	if code != 200 || proto.Unmarshal(body, &all) != nil || len(all.Bundles) != 1 {
		t.Fatalf("all bundles: %d", code)
	}
	if code, _ := e.do("GET", "/v1/keys/"+bobID+"/1", aliceTok, nil); code != 404 {
		t.Fatalf("bundle without upload: %d", code)
	}
}

func TestTokensRejectTamperingAndExpiry(t *testing.T) {
	_, key, _ := ed25519.GenerateKey(rand.Reader)
	now := time.Now()
	tk := NewTokens(key, "iss", time.Minute, func() time.Time { return now })
	p := Principal{UserID: ulid.New(), DeviceID: 2}
	tok, _, err := tk.Issue(p, "fp")
	if err != nil {
		t.Fatal(err)
	}
	if got, fp, err := tk.Verify(tok); err != nil || got != p || fp != "fp" {
		t.Fatalf("%+v %v", got, err)
	}
	later := NewTokens(key, "iss", time.Minute, func() time.Time { return now.Add(2 * time.Minute) })
	if _, _, err := later.Verify(tok); err == nil {
		t.Fatal("expired token accepted")
	}
	other := NewTokens(key, "other", time.Minute, func() time.Time { return now })
	if _, _, err := other.Verify(tok); err == nil {
		t.Fatal("wrong issuer accepted")
	}
	hs, _ := jwt.NewWithClaims(jwt.SigningMethodHS256, jwt.MapClaims{"iss": "iss", "sub": p.UserID.String(), "dev": 2, "exp": now.Add(time.Hour).Unix()}).SignedString([]byte(key.Public().(ed25519.PublicKey)))
	if _, _, err := tk.Verify(hs); err == nil {
		t.Fatal("HS256 token accepted")
	}
	parts := strings.Split(tok, ".")
	parts[1] = base64.RawURLEncoding.EncodeToString([]byte(`{"iss":"iss","sub":"` + p.UserID.String() + `","dev":1,"exp":9999999999}`))
	if _, _, err := tk.Verify(strings.Join(parts, ".")); err == nil {
		t.Fatal("tampered token accepted")
	}
}

// --- WebAuthn test authenticator -------------------------------------------------------------------------------

type cborEnc struct{ bytes.Buffer }

func (c *cborEnc) head(major byte, n uint64) {
	switch {
	case n < 24:
		c.WriteByte(major<<5 | byte(n))
	case n < 1<<8:
		c.WriteByte(major<<5 | 24)
		c.WriteByte(byte(n))
	case n < 1<<16:
		c.WriteByte(major<<5 | 25)
		_ = binary.Write(c, binary.BigEndian, uint16(n))
	default:
		c.WriteByte(major<<5 | 26)
		_ = binary.Write(c, binary.BigEndian, uint32(n))
	}
}

func (c *cborEnc) int(v int64) {
	if v >= 0 {
		c.head(0, uint64(v))
	} else {
		c.head(1, uint64(-1-v))
	}
}

func (c *cborEnc) bytes(b []byte) { c.head(2, uint64(len(b))); c.Write(b) }
func (c *cborEnc) text(s string)  { c.head(3, uint64(len(s))); c.WriteString(s) }

type authenticator struct {
	ec    *ecdsa.PrivateKey
	ed    ed25519.PrivateKey
	cred  []byte
	count uint32
}

func newAuthenticator(useEd bool) *authenticator {
	a := &authenticator{cred: []byte("credential-" + ulid.New().String())}
	if useEd {
		_, a.ed, _ = ed25519.GenerateKey(rand.Reader)
	} else {
		a.ec, _ = ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	}
	return a
}

func (a *authenticator) coseKey() []byte {
	var c cborEnc
	if a.ed != nil {
		c.head(5, 4)
		c.int(1)
		c.int(1)
		c.int(3)
		c.int(-8)
		c.int(-1)
		c.int(6)
		c.int(-2)
		c.bytes(a.ed.Public().(ed25519.PublicKey))
		return c.Bytes()
	}
	x, y := make([]byte, 32), make([]byte, 32)
	a.ec.X.FillBytes(x)
	a.ec.Y.FillBytes(y)
	c.head(5, 5)
	c.int(1)
	c.int(2)
	c.int(3)
	c.int(-7)
	c.int(-1)
	c.int(1)
	c.int(-2)
	c.bytes(x)
	c.int(-3)
	c.bytes(y)
	return c.Bytes()
}

func (a *authenticator) authData(rp string, attested bool) []byte {
	h := sha256.Sum256([]byte(rp))
	out := append([]byte(nil), h[:]...)
	flags := byte(flagUserPresent | flagUserVerified)
	if attested {
		flags |= flagAttested
	}
	a.count++
	out = append(out, flags)
	out = binary.BigEndian.AppendUint32(out, a.count)
	if attested {
		out = append(out, make([]byte, 16)...) // AAGUID
		out = binary.BigEndian.AppendUint16(out, uint16(len(a.cred)))
		out = append(out, a.cred...)
		out = append(out, a.coseKey()...)
	}
	return out
}

func clientDataJSON(typ string, challenge []byte, org string) []byte {
	b, _ := json.Marshal(map[string]any{"type": typ, "challenge": base64.RawURLEncoding.EncodeToString(challenge), "origin": org, "crossOrigin": false})
	return b
}

func (a *authenticator) attestation(rp string) []byte {
	var c cborEnc
	c.head(5, 3)
	c.text("fmt")
	c.text("none")
	c.text("attStmt")
	c.head(5, 0)
	c.text("authData")
	c.bytes(a.authData(rp, true))
	return c.Bytes()
}

func (a *authenticator) sign(msg []byte) []byte {
	if a.ed != nil {
		return ed25519.Sign(a.ed, msg)
	}
	d := sha256.Sum256(msg)
	sig, _ := ecdsa.SignASN1(rand.Reader, a.ec, d[:])
	return sig
}

func challengeOf(t *testing.T, body []byte) []byte {
	t.Helper()
	c, err := base64.RawURLEncoding.DecodeString(jsonMap(t, body)["challenge"].(string))
	if err != nil {
		t.Fatal(err)
	}
	return c
}

func TestPasskeyRegistrationAndRecovery(t *testing.T) {
	for _, useEd := range []bool{false, true} {
		e := newEnv(t, "", nil)
		a := newAuthenticator(useEd)
		k := newKeys()

		_, body := e.do("POST", "/v1/auth/passkey/register/start", "", nil)
		ch := challengeOf(t, body)
		wantUser := jsonMap(t, body)["user_id"].(string)
		req := k.reg(11)
		req["challenge"] = base64.RawURLEncoding.EncodeToString(ch)
		req["credential_id"] = base64.RawURLEncoding.EncodeToString(a.cred)
		req["client_data_json"] = base64.RawURLEncoding.EncodeToString(clientDataJSON("webauthn.create", ch, origin))
		req["attestation_object"] = base64.RawURLEncoding.EncodeToString(a.attestation(rpID))
		code, body := e.do("POST", "/v1/auth/passkey/register/finish", "", req)
		if code != 200 || jsonMap(t, body)["user_id"] != wantUser {
			t.Fatalf("register (ed=%v): %d %s", useEd, code, body)
		}
		if code, _ := e.do("POST", "/v1/auth/passkey/register/finish", "", req); code != 401 {
			t.Fatal("registration challenge reused")
		}
		if code, _ := e.login(wantUser, 1, k.auth); code != 200 {
			t.Fatal("passkey-registered device cannot log in")
		}

		// Recovery onto a new primary device with an assertion.
		login := func(org string, tamper bool) int {
			_, body := e.do("POST", "/v1/auth/passkey/login/start", "", nil)
			ch := challengeOf(t, body)
			cd := clientDataJSON("webauthn.get", ch, org)
			ad := a.authData(rpID, false)
			h := sha256.Sum256(cd)
			sig := a.sign(append(append([]byte(nil), ad...), h[:]...))
			if tamper {
				ad[len(ad)-1] ^= 0xFF
			}
			k2 := newKeys()
			req := k2.reg(12)
			req["challenge"], req["credential_id"] = ch, a.cred
			req["client_data_json"], req["authenticator_data"], req["signature"] = cd, ad, sig
			code, _ := e.do("POST", "/v1/auth/passkey/login/finish", "", req)
			return code
		}
		if code := login("https://evil.example", false); code != 401 {
			t.Fatalf("foreign origin: %d", code)
		}
		if code := login(origin, true); code != 401 {
			t.Fatalf("tampered assertion: %d", code)
		}
		if code := login(origin, false); code != 200 {
			t.Fatalf("recovery: %d", code)
		}
		if code, _ := e.login(wantUser, 1, k.auth); code != 401 {
			t.Fatal("pre-recovery device still valid")
		}
		// Replaying an old counter is rejected.
		a.count = 1
		if code := login(origin, false); code != 401 {
			t.Fatalf("counter regression: %d", code)
		}
	}
}

func TestWebAuthnRejectsWrongRPAndType(t *testing.T) {
	rp := RelyingParty{ID: rpID, Origins: []string{origin}}
	a := newAuthenticator(false)
	ch := []byte("0123456789abcdef0123456789abcdef")
	if _, err := rp.VerifyRegistration(ch, clientDataJSON("webauthn.create", ch, origin), a.attestation("other.example"), nil); !errors.Is(err, ErrWebAuthn) {
		t.Fatalf("wrong rp: %v", err)
	}
	if _, err := rp.VerifyRegistration(ch, clientDataJSON("webauthn.get", ch, origin), a.attestation(rpID), nil); !errors.Is(err, ErrWebAuthn) {
		t.Fatalf("wrong type: %v", err)
	}
	if _, err := rp.VerifyRegistration(ch, clientDataJSON("webauthn.create", []byte("other"), origin), a.attestation(rpID), nil); !errors.Is(err, ErrWebAuthn) {
		t.Fatalf("wrong challenge: %v", err)
	}
	cred, err := rp.VerifyRegistration(ch, clientDataJSON("webauthn.create", ch, origin), a.attestation(rpID), a.cred)
	if err != nil || !bytes.Equal(cred.ID, a.cred) {
		t.Fatalf("valid registration rejected: %v", err)
	}
}

func TestCBORDecoderRejectsMalformed(t *testing.T) {
	for _, b := range [][]byte{
		{}, {0x1F}, {0x5F}, {0x59, 0x00}, {0x42, 0x01}, {0xA1, 0x01}, {0xA2, 0x01, 0x01, 0x01, 0x02},
		{0xA1, 0x41, 0x00, 0x01}, bytes.Repeat([]byte{0x81}, 40),
	} {
		if _, _, err := cborDecode(b); err == nil {
			t.Errorf("% x accepted", b)
		}
	}
	v, rest, err := cborDecode([]byte{0xA2, 0x01, 0x02, 0x20, 0xF5, 0xFF})
	m, _ := v.(map[any]any)
	if err != nil || m[int64(1)] != int64(2) || m[int64(-1)] != true || len(rest) != 1 {
		t.Fatalf("%v %v %v", v, rest, err)
	}
}

func TestPreKeyUploadAcceptsTypePrefixedSignatures(t *testing.T) {
	e := newEnv(t, "123456", nil)
	alice := newKeys()
	aliceID := e.registerPhone("+15550004444", alice)
	_, tok := e.login(aliceID, 1, alice.auth)

	up := signedUpload(alice, 1, 1)
	spk := up.SignedPrekey.PublicKey
	up.SignedPrekey.Signature = ed25519.Sign(alice.identity, append([]byte{keyTypeX25519}, spk...))
	for _, pq := range append(up.PqPrekeys, up.LastResortPqPrekey) {
		pq.Signature = ed25519.Sign(alice.identity, append([]byte{keyTypeMLKEM768}, pq.PublicKey...))
	}
	if code, body := e.do("PUT", "/v1/keys", tok, up); code != 204 {
		t.Fatalf("prefixed upload: %d %s", code, body)
	}

	wrongType := signedUpload(alice, 0, 0)
	wrongType.SignedPrekey.Signature = ed25519.Sign(alice.identity, append([]byte{keyTypeMLKEM768}, wrongType.SignedPrekey.PublicKey...))
	if code, _ := e.do("PUT", "/v1/keys", tok, wrongType); code != 401 {
		t.Fatalf("signature over the wrong key type accepted: %d", code)
	}
}

// agreement returns a fresh X25519-sized identity agreement key and the identity's signature over 0x05 || key.
func agreement(k deviceKeys) ([]byte, []byte) {
	key := make([]byte, 32)
	_, _ = rand.Read(key)
	return key, ed25519.Sign(k.identity, append([]byte{keyTypeX25519}, key...))
}

func TestIdentityAgreementKeyAtRegistrationReachesBundles(t *testing.T) {
	e := newEnv(t, "123456", nil)
	alice, bob := newKeys(), newKeys()
	e.svc.otpRate = newLimiter(0)

	// A forged binding is refused at registration.
	key, sig := agreement(alice)
	code, body := e.do("POST", "/v1/auth/phone/start", "", map[string]string{"phone": "+15550007777"})
	if code != 200 {
		t.Fatalf("start: %d", code)
	}
	req := alice.reg(77)
	req["session_id"], req["code"] = jsonMap(t, body)["session_id"].(string), "123456"
	req["identity_agreement_key"], req["identity_agreement_signature"] = key, ed25519.Sign(bob.identity, append([]byte{keyTypeX25519}, key...))
	if code, _ := e.do("POST", "/v1/auth/phone/verify", "", req); code != 401 {
		t.Fatalf("forged agreement binding: %d", code)
	}
	req["identity_agreement_signature"] = sig
	code, body = e.do("POST", "/v1/auth/phone/verify", "", req)
	if code != 200 {
		t.Fatalf("verify: %d %s", code, body)
	}
	aliceID := jsonMap(t, body)["user_id"].(string)
	bobID := e.registerPhone("+15550008888", bob)
	_, aliceTok := e.login(aliceID, 1, alice.auth)
	_, bobTok := e.login(bobID, 1, bob.auth)
	if code, _ := e.do("PUT", "/v1/keys", aliceTok, signedUpload(alice, 1, 1)); code != 204 {
		t.Fatalf("upload: %d", code)
	}
	code, body = e.do("GET", "/v1/keys/"+aliceID+"/1", bobTok, nil)
	if code != 200 {
		t.Fatalf("fetch: %d", code)
	}
	var b wire.PreKeyBundle
	if err := proto.Unmarshal(body, &b); err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(b.GetIdentityAgreementKey(), key) || !bytes.Equal(b.GetIdentityAgreementSignature(), sig) {
		t.Fatal("bundle lacks the registered identity agreement key")
	}
	if !ed25519.Verify(b.GetIdentityKey(), append([]byte{keyTypeX25519}, b.GetIdentityAgreementKey()...), b.GetIdentityAgreementSignature()) {
		t.Fatal("bundle agreement key does not verify against the bundle identity")
	}
}

func TestIdentityAgreementKeyPublishedWithPreKeyUpload(t *testing.T) {
	e := newEnv(t, "123456", nil)
	alice, bob := newKeys(), newKeys()
	aliceID := e.registerPhone("+15550004444", alice)
	e.svc.otpRate = newLimiter(0)
	bobID := e.registerPhone("+15550005555", bob)
	_, aliceTok := e.login(aliceID, 1, alice.auth)
	_, bobTok := e.login(bobID, 1, bob.auth)

	up := signedUpload(alice, 1, 1)
	key, sig := agreement(alice)
	up.IdentityAgreementKey, up.IdentityAgreementSignature = key, append([]byte(nil), sig...)
	up.IdentityAgreementSignature[3] ^= 0x40
	if code, _ := e.do("PUT", "/v1/keys", aliceTok, up); code != 401 {
		t.Fatalf("tampered agreement signature: %d", code)
	}
	up.IdentityAgreementSignature = sig
	up.IdentityAgreementKey = key[:31]
	if code, _ := e.do("PUT", "/v1/keys", aliceTok, up); code != 400 {
		t.Fatalf("short agreement key: %d", code)
	}
	up.IdentityAgreementKey = key
	if code, body := e.do("PUT", "/v1/keys", aliceTok, up); code != 204 {
		t.Fatalf("upload: %d %s", code, body)
	}
	code, body := e.do("GET", "/v1/keys/"+aliceID+"/*", bobTok, nil)
	if code != 200 {
		t.Fatalf("fetch: %d", code)
	}
	var all wire.PreKeyBundles
	if err := proto.Unmarshal(body, &all); err != nil || len(all.GetBundles()) != 1 {
		t.Fatalf("bundles: %v", err)
	}
	if !bytes.Equal(all.GetBundles()[0].GetIdentityAgreementKey(), key) {
		t.Fatal("published agreement key missing from bundle")
	}

	// A linked companion holds the same identity and may re-publish it; a forged binding is still refused.
	companion := newKeys()
	code, body = e.do("POST", "/v1/devices", aliceTok, map[string]any{"auth_key": companion.auth.Public().(ed25519.PublicKey), "registration_id": 5})
	if code != 201 {
		t.Fatalf("link: %d %s", code, body)
	}
	dev := uint8(jsonMap(t, body)["device_id"].(float64))
	_, compTok := e.login(aliceID, dev, companion.auth)
	if code, _ := e.do("PUT", "/v1/keys", compTok, up); code != 204 {
		t.Fatalf("companion publishing identity agreement: %d", code)
	}
	forged := signedUpload(alice, 0, 0)
	forged.IdentityAgreementKey, forged.IdentityAgreementSignature = agreement(newKeys())
	if code, _ := e.do("PUT", "/v1/keys", compTok, forged); code != 401 {
		t.Fatalf("companion publishing a foreign binding: %d", code)
	}
}

func TestPushEndpointRegistry(t *testing.T) {
	e := newEnv(t, "123456", nil)
	alice := newKeys()
	aliceID := e.registerPhone("+15550006666", alice)
	_, tok := e.login(aliceID, 1, alice.auth)
	uid, _ := ulid.Parse(aliceID)

	if code, _ := e.do("PUT", "/v1/devices/self/push", "", map[string]string{"kind": "fcm", "address": "tok"}); code != 401 {
		t.Fatalf("unauthenticated: %d", code)
	}
	for _, bad := range []map[string]string{
		{"kind": "apns", "address": "x"},
		{"kind": "fcm", "address": ""},
		{"kind": "unifiedpush", "address": "http://plain.example/up"},
	} {
		if code, _ := e.do("PUT", "/v1/devices/self/push", tok, bad); code != 400 {
			t.Fatalf("%v: %d", bad, code)
		}
	}
	if code, _ := e.do("PUT", "/v1/devices/self/push", tok, map[string]string{"kind": "unifiedpush", "address": "https://up.example/abc"}); code != 204 {
		t.Fatalf("set: %d", code)
	}
	d, err := e.store.GetDevice(t.Context(), uid, 1)
	if err != nil || d.Push == nil || d.Push.Kind != "unifiedpush" || d.Push.Address != "https://up.example/abc" {
		t.Fatalf("stored endpoint %+v %v", d.Push, err)
	}
	if code, _ := e.do("DELETE", "/v1/devices/self/push", tok, nil); code != 204 {
		t.Fatalf("clear: %d", code)
	}
	if d, _ := e.store.GetDevice(t.Context(), uid, 1); d.Push != nil {
		t.Fatal("endpoint not cleared")
	}
}

type fakeDiscovery struct {
	entries   []string
	published map[ulid.ID]int
}

func (f *fakeDiscovery) Entry(e164 string) (int, []byte, error) {
	f.entries = append(f.entries, e164)
	return len(e164), bytes.Repeat([]byte{byte(len(f.entries))}, 32), nil
}

func (f *fakeDiscovery) Publish(_ context.Context, id ulid.ID, bucket int, _ []byte) error {
	f.published[id] = bucket
	return nil
}

func TestVerifiedNumbersArePublishedForContactDiscovery(t *testing.T) {
	e := newEnv(t, "123456", nil)
	index := &fakeDiscovery{published: map[ulid.ID]int{}}
	e.svc.cfg.Discovery = index
	user := e.registerPhone("+14155550111", newKeys())
	id, err := ulid.Parse(user)
	if err != nil {
		t.Fatal(err)
	}
	if len(index.entries) != 1 || index.entries[0] != "+14155550111" {
		t.Fatalf("entry computed for %v", index.entries)
	}
	if index.published[id] != len("+14155550111") {
		t.Fatalf("published %v", index.published)
	}
	// An abandoned verification publishes nothing.
	if _, _, err := e.svc.StartPhone(context.Background(), "+14155550112"); err != nil {
		t.Fatal(err)
	}
	if len(index.published) != 1 {
		t.Fatalf("unverified number published: %v", index.published)
	}
}
