package directory

import (
	"bytes"
	"context"
	"crypto/ecdh"
	"crypto/elliptic"
	"crypto/rand"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"math/big"
	"net/http"
	"testing"

	"github.com/aether/backend/internal/ulid"
)

// client simulates the app's side of the OPRF with x-only arithmetic (the app uses full points; results agree).
type client struct {
	r, rInv *ecdh.PrivateKey
}

func newClient(t *testing.T) client {
	t.Helper()
	n := elliptic.P256().Params().N
	for {
		k, err := ecdh.P256().GenerateKey(rand.Reader)
		if err != nil {
			t.Fatal(err)
		}
		inv := new(big.Int).ModInverse(new(big.Int).SetBytes(k.Bytes()), n)
		buf := make([]byte, 32)
		inv.FillBytes(buf)
		if kInv, err := ecdh.P256().NewPrivateKey(buf); err == nil {
			return client{r: k, rInv: kInv}
		}
	}
}

func (c client) blind(t *testing.T, e164 string) []byte {
	t.Helper()
	p, err := ecdh.P256().NewPublicKey(HashToCurve(e164))
	if err != nil {
		t.Fatal(err)
	}
	x, err := c.r.ECDH(p)
	if err != nil {
		t.Fatal(err)
	}
	return append([]byte{2}, x...)
}

func (c client) unblind(t *testing.T, evaluated []byte) []byte {
	t.Helper()
	q, err := liftX(evaluated, false)
	if err != nil {
		t.Fatal(err)
	}
	x, err := c.rInv.ECDH(q)
	if err != nil {
		t.Fatal(err)
	}
	return Tag(x)
}

func TestHashToCurveIsDeterministicAndOnCurve(t *testing.T) {
	a, b := HashToCurve("+447400123456"), HashToCurve("+447400123456")
	if !bytes.Equal(a, b) || bytes.Equal(a, HashToCurve("+447400123457")) {
		t.Fatal("hash to curve must be a function of the number")
	}
	if _, err := ecdh.P256().NewPublicKey(a); err != nil {
		t.Fatalf("not on curve: %v", err)
	}
	if a[64]&1 != 0 {
		t.Fatal("y must be even")
	}
}

// TestCrossLanguageVectors pins the outputs the Android client (core:crypto DiscoveryOprfTest) checks against.
func TestCrossLanguageVectors(t *testing.T) {
	key, err := NewOPRFKey([]byte("test-pepper"))
	if err != nil {
		t.Fatal(err)
	}
	const e164 = "+447400123456"
	point := hex.EncodeToString(HashToCurve(e164))
	bucket, tag, err := key.Entry(e164)
	if err != nil {
		t.Fatal(err)
	}
	want := map[string]string{
		"point":  "04dede15bc12541459f1bdab57753d8a6c00a4af6e31d1f8eb8c059484d6ccd9e907870aac22e293a9e6d7c13d32a79a0529a5fc5d695a04c9eaf3bdc056ddeaf0",
		"tag":    "f0d599473a011ed50405da73553dbbe19c5d8bdda78ba9db65b6147d0ed9a2e7",
		"scalar": "8d49956a6e383415dda119965c7bb7d111825fdde4b75bc52a75f3f035de7c10",
	}
	got := map[string]string{"point": point, "tag": hex.EncodeToString(tag), "scalar": hex.EncodeToString(key.priv.Bytes())}
	for k, v := range want {
		if got[k] != v {
			t.Errorf("%s = %s, want %s", k, got[k], v)
		}
	}
	if bucket != 30166 {
		t.Errorf("bucket = %d", bucket)
	}
}

func TestBlindedEvaluationMatchesTheStoredTag(t *testing.T) {
	key, err := NewOPRFKey([]byte("pepper"))
	if err != nil {
		t.Fatal(err)
	}
	_, stored, err := key.Entry("+15551234567")
	if err != nil {
		t.Fatal(err)
	}
	c := newClient(t)
	blinded := c.blind(t, "+15551234567")
	evaluated, err := key.Evaluate(blinded)
	if err != nil {
		t.Fatal(err)
	}
	if got := c.unblind(t, evaluated); !bytes.Equal(got, stored) {
		t.Fatal("unblinded OPRF output does not match the registration tag")
	}
	other := newClient(t)
	if bytes.Equal(other.blind(t, "+15551234567"), blinded) {
		t.Fatal("blinding must be randomized")
	}
	if _, err := key.Evaluate([]byte{2, 1, 2, 3}); err == nil {
		t.Fatal("malformed point accepted")
	}
}

type discoveryReply struct {
	Evaluated []string `json:"evaluated"`
	Entries   []struct {
		Bucket int    `json:"b"`
		Tag    string `json:"t"`
		UserID string `json:"u"`
	} `json:"entries"`
}

func (e *env) publish(t *testing.T, id ulid.ID, e164 string) {
	t.Helper()
	bucket, tag, err := e.key.Entry(e164)
	if err != nil {
		t.Fatal(err)
	}
	if err := (Index{Key: e.key, Store: e.store}).Publish(context.Background(), id, bucket, tag); err != nil {
		t.Fatal(err)
	}
}

func TestDiscoveryFindsRegisteredContactsWithoutSeeingNumbers(t *testing.T) {
	e := newEnv(t)
	me, ada, grace := e.user(t), e.user(t), e.user(t)
	e.publish(t, me, "+15550000001")
	e.publish(t, ada, "+15550000002")
	e.publish(t, grace, "+15550000003")

	contacts := []string{"+15550000002", "+15550000099", "+15550000001"}
	c := newClient(t)
	type item struct {
		B int    `json:"b"`
		P string `json:"p"`
	}
	var items []item
	for _, n := range contacts {
		items = append(items, item{B: Bucket(n), P: base64.StdEncoding.EncodeToString(c.blind(t, n))})
	}
	rec := e.do(me, http.MethodPost, "/v1/discovery", map[string]any{"items": items})
	if rec.Code != http.StatusOK {
		t.Fatalf("status %d %s", rec.Code, rec.Body)
	}
	var reply discoveryReply
	if err := json.Unmarshal(rec.Body.Bytes(), &reply); err != nil {
		t.Fatal(err)
	}
	if len(reply.Evaluated) != len(contacts) {
		t.Fatalf("evaluated %d", len(reply.Evaluated))
	}
	found := map[string]string{}
	for i, n := range contacts {
		x, _ := base64.StdEncoding.DecodeString(reply.Evaluated[i])
		tag := c.unblind(t, x)
		for _, entry := range reply.Entries {
			if entry.Tag == base64.StdEncoding.EncodeToString(tag) {
				found[n] = entry.UserID
			}
		}
	}
	if len(found) != 1 || found["+15550000002"] != ada.String() {
		t.Fatalf("found %v", found)
	}
	for _, entry := range reply.Entries {
		if entry.UserID == me.String() {
			t.Fatal("the caller's own entry is never returned")
		}
		if entry.UserID == grace.String() && entry.Bucket != Bucket("+15550000003") {
			t.Fatal("entry bucket mismatch")
		}
	}
	if bytes.Contains(rec.Body.Bytes(), []byte("5550000")) {
		t.Fatal("numbers must never appear on the wire")
	}
}

func TestDiscoveryValidatesAndRateLimits(t *testing.T) {
	e := newEnv(t)
	me := e.user(t)
	c := newClient(t)
	point := base64.StdEncoding.EncodeToString(c.blind(t, "+15550000002"))
	cases := []any{
		map[string]any{"items": []any{}},
		map[string]any{"items": []map[string]any{{"b": 70000, "p": point}}},
		map[string]any{"items": []map[string]any{{"b": 1, "p": base64.StdEncoding.EncodeToString([]byte{2, 0, 1})}}},
		map[string]any{"items": []map[string]any{{"b": 1, "p": "%%%"}}},
	}
	for i, body := range cases {
		if rec := e.do(me, http.MethodPost, "/v1/discovery", body); rec.Code != http.StatusBadRequest {
			t.Errorf("case %d: status %d", i, rec.Code)
		}
	}
	batch := make([]map[string]any, MaxDiscoveryBatch)
	for i := range batch {
		batch[i] = map[string]any{"b": 1, "p": point}
	}
	if rec := e.do(me, http.MethodPost, "/v1/discovery", map[string]any{"items": append(batch, batch[0])}); rec.Code != http.StatusBadRequest {
		t.Fatalf("oversized batch: %d", rec.Code)
	}
	// Quota is 600/day in the test env.
	if rec := e.do(me, http.MethodPost, "/v1/discovery", map[string]any{"items": batch}); rec.Code != http.StatusOK {
		t.Fatalf("first batch: %d", rec.Code)
	}
	if rec := e.do(me, http.MethodPost, "/v1/discovery", map[string]any{"items": batch[:200]}); rec.Code != http.StatusTooManyRequests {
		t.Fatalf("over quota: %d", rec.Code)
	}
	e.now = e.now.Add(25 * 60 * 60 * 1e9)
	if rec := e.do(me, http.MethodPost, "/v1/discovery", map[string]any{"items": batch[:200]}); rec.Code != http.StatusOK {
		t.Fatalf("next day: %d", rec.Code)
	}
}
