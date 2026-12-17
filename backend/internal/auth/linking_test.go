package auth

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"testing"
)

func TestCompanionLinkingRelaysOneEnvelopeAndOneCode(t *testing.T) {
	e := newEnv(t, "123456", nil)
	primary := newKeys()
	user := e.registerPhone("+14155550111", primary)
	_, token := e.login(user, 1, primary.auth)

	id := bytes.Repeat([]byte{7}, 16)
	path := "/v1/provisioning/" + base64.RawURLEncoding.EncodeToString(id)
	if code, _ := e.do("GET", path, "", nil); code != 404 {
		t.Fatalf("nothing parked yet: %d", code)
	}
	if code, _ := e.do("PUT", path, "", map[string]any{"envelope": []byte("sealed")}); code != 401 {
		t.Fatalf("anonymous put: %d", code)
	}
	if code, body := e.do("PUT", path, token, map[string]any{"envelope": []byte("sealed")}); code != 204 {
		t.Fatalf("put: %d %s", code, body)
	}
	if code, _ := e.do("PUT", path, token, map[string]any{"envelope": []byte("again")}); code != 409 {
		t.Fatalf("second envelope under one id: %d", code)
	}
	code, body := e.do("GET", path, "", nil)
	var got struct{ Envelope []byte }
	_ = json.Unmarshal(body, &got)
	if code != 200 || string(got.Envelope) != "sealed" {
		t.Fatalf("take: %d %s", code, body)
	}
	if code, _ := e.do("GET", path, "", nil); code != 404 {
		t.Fatalf("envelope is single use: %d", code)
	}

	code, body = e.do("POST", "/v1/devices/link-code", token, nil)
	if code != 200 {
		t.Fatalf("mint: %d %s", code, body)
	}
	var minted struct{ Code []byte }
	_ = json.Unmarshal(body, &minted)

	companion := newKeys()
	req := companion.reg(91)
	req["identity_key"] = primary.identity.Public()
	req["code"] = []byte("forged-code-forged-code-forged-c")
	if code, _ := e.do("POST", "/v1/devices/link", "", req); code != 401 {
		t.Fatalf("forged code: %d", code)
	}
	wrongIdentity := companion.reg(91)
	wrongIdentity["code"] = minted.Code
	if code, _ := e.do("POST", "/v1/devices/link", "", wrongIdentity); code == 201 {
		t.Fatal("a companion must present the account identity")
	}
	// The failed attempt consumed the code; mint another.
	_, body = e.do("POST", "/v1/devices/link-code", token, nil)
	_ = json.Unmarshal(body, &minted)
	req["code"] = minted.Code
	code, body = e.do("POST", "/v1/devices/link", "", req)
	if code != 201 || jsonMap(t, body)["device_id"].(float64) != 2 || jsonMap(t, body)["user_id"] != user {
		t.Fatalf("link: %d %s", code, body)
	}
	if code, _ := e.do("POST", "/v1/devices/link", "", req); code != 401 {
		t.Fatalf("code reuse: %d", code)
	}
	if code, _ := e.login(user, 2, companion.auth); code != 200 {
		t.Fatalf("companion login: %d", code)
	}

	// Only the primary mints codes or parks envelopes.
	_, companionToken := e.login(user, 2, companion.auth)
	if code, _ := e.do("POST", "/v1/devices/link-code", companionToken, nil); code != 403 {
		t.Fatalf("companion mint: %d", code)
	}
	if code, _ := e.do("PUT", path, companionToken, map[string]any{"envelope": []byte("x")}); code != 403 {
		t.Fatalf("companion put: %d", code)
	}
}
