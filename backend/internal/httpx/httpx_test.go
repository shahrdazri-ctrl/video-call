package httpx

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestBytesAcceptsEveryBase64Flavor(t *testing.T) {
	want := []byte{0xfb, 0xff, 0x01}
	for _, s := range []string{`"+/8B"`, `"-_8B"`, `"+/8B"`} {
		var b Bytes
		if err := json.Unmarshal([]byte(s), &b); err != nil || string(b) != string(want) {
			t.Fatalf("%s: %v %v", s, b, err)
		}
	}
	out, _ := json.Marshal(Bytes(want))
	if string(out) != `"+/8B"` {
		t.Fatal(string(out))
	}
}

func TestDecodeJSONIsStrict(t *testing.T) {
	var v struct{ A int }
	for _, body := range []string{`{"A":1,"B":2}`, `{"A":1}{"A":2}`, strings.Repeat(" ", MaxJSONBody+1) + "{}"} {
		r := httptest.NewRequest(http.MethodPost, "/", strings.NewReader(body))
		if err := DecodeJSON(httptest.NewRecorder(), r, &v); err == nil {
			t.Errorf("accepted %.20q", body)
		}
	}
}

func TestRejectDotSegments(t *testing.T) {
	h := RejectDotSegments(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) { w.WriteHeader(http.StatusNoContent) }))
	cases := map[string]int{
		"/v1/backup/objects/chunk/ab12": http.StatusNoContent,
		"/v1/backup/objects/chunk/../x": http.StatusBadRequest,
		"/v1/./media":                   http.StatusBadRequest,
		"/v1/media/..":                  http.StatusBadRequest,
		"/v1/media/a..b":                http.StatusNoContent,
	}
	for p, want := range cases {
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, httptest.NewRequest(http.MethodPut, "http://gw"+p, nil))
		if rec.Code != want {
			t.Errorf("%s: got %d want %d", p, rec.Code, want)
		}
	}
}
