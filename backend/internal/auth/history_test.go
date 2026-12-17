package auth

import (
	"bytes"
	"encoding/base64"
	"io"
	"net/http"
	"testing"
)

func (e *env) raw(method, path, token string, body []byte) (int, []byte) {
	e.t.Helper()
	req, _ := http.NewRequest(method, e.srv.URL+path, bytes.NewReader(body))
	req.Header.Set("Authorization", "Bearer "+token)
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		e.t.Fatal(err)
	}
	defer resp.Body.Close()
	out, _ := io.ReadAll(resp.Body)
	return resp.StatusCode, out
}

func TestHistoryRelayIsScopedToTheAccount(t *testing.T) {
	e := newEnv(t, "123456", nil)
	alice, bob := newKeys(), newKeys()
	aliceID := e.registerPhone("+14155550121", alice)
	_, aliceToken := e.login(aliceID, 1, alice.auth)
	bobID := e.registerPhone("+14155550122", bob)
	_, bobToken := e.login(bobID, 1, bob.auth)

	base := "/v1/history/" + base64.RawURLEncoding.EncodeToString(bytes.Repeat([]byte{3}, 16))
	if code, _ := e.raw("PUT", base+"/manifest", aliceToken, []byte("manifest")); code != 204 {
		t.Fatalf("manifest: %d", code)
	}
	if code, _ := e.raw("PUT", base+"/0", aliceToken, []byte("chunk0")); code != 204 {
		t.Fatalf("chunk: %d", code)
	}
	if code, body := e.raw("GET", base+"/manifest", aliceToken, nil); code != 200 || string(body) != "manifest" {
		t.Fatalf("get manifest: %d %s", code, body)
	}
	if code, body := e.raw("GET", base+"/0", aliceToken, nil); code != 200 || string(body) != "chunk0" {
		t.Fatalf("get chunk: %d %s", code, body)
	}
	if code, _ := e.raw("GET", base+"/0", bobToken, nil); code != 404 {
		t.Fatalf("another account read the chunk: %d", code)
	}
	if code, _ := e.raw("GET", base+"/0", "", nil); code != 401 {
		t.Fatalf("anonymous read: %d", code)
	}
	if code, _ := e.raw("PUT", base+"/4096", aliceToken, []byte("x")); code != 400 {
		t.Fatalf("index out of range: %d", code)
	}
	if code, _ := e.raw("DELETE", base, aliceToken, nil); code != 204 {
		t.Fatalf("delete: %d", code)
	}
	if code, _ := e.raw("GET", base+"/manifest", aliceToken, nil); code != 404 {
		t.Fatalf("deleted manifest: %d", code)
	}
}
