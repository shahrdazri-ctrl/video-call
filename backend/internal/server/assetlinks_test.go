package server

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

const fp = "14:6D:E9:83:C5:73:06:50:D8:EE:B9:95:2F:34:FC:64:16:A0:83:42:E6:1D:BE:A8:8A:04:96:B2:3F:CF:44:E5"

func TestAssetLinksServesAppLinkAndPasskeyRelations(t *testing.T) {
	h, err := AssetLinksHandler([]AndroidApp{{Package: "com.aether.messenger", CertSHA256: []string{strings.ToLower(strings.ReplaceAll(fp, ":", ""))}}})
	if err != nil {
		t.Fatal(err)
	}
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/.well-known/assetlinks.json", nil))
	if rec.Code != http.StatusOK || rec.Header().Get("Content-Type") != "application/json" {
		t.Fatalf("status %d content-type %q", rec.Code, rec.Header().Get("Content-Type"))
	}
	var got []assetStatement
	if err := json.Unmarshal(rec.Body.Bytes(), &got); err != nil {
		t.Fatal(err)
	}
	if len(got) != 1 || got[0].Target.PackageName != "com.aether.messenger" || got[0].Target.Namespace != "android_app" {
		t.Fatalf("unexpected statements %+v", got)
	}
	if got[0].Target.Fingerprints[0] != fp {
		t.Fatalf("fingerprint not normalised: %s", got[0].Target.Fingerprints[0])
	}
	if len(got[0].Relation) != 2 || got[0].Relation[0] != "delegate_permission/common.handle_all_urls" {
		t.Fatalf("relations %v", got[0].Relation)
	}
}

func TestAssetLinksWithoutAppsIsNotFound(t *testing.T) {
	h, err := AssetLinksHandler(nil)
	if err != nil {
		t.Fatal(err)
	}
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/.well-known/assetlinks.json", nil))
	if rec.Code != http.StatusNotFound {
		t.Fatalf("status %d", rec.Code)
	}
}

func TestAssetLinksRejectsBadConfiguration(t *testing.T) {
	for _, apps := range [][]AndroidApp{
		{{Package: "", CertSHA256: []string{fp}}},
		{{Package: "com.aether.messenger"}},
		{{Package: "com.aether.messenger", CertSHA256: []string{"AA:BB"}}},
		{{Package: "com.aether.messenger", CertSHA256: []string{strings.Repeat("ZZ", 32)}}},
	} {
		if _, err := AssetLinksHandler(apps); err == nil {
			t.Fatalf("accepted %+v", apps)
		}
	}
}
