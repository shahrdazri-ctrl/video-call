package server

import (
	"encoding/hex"
	"encoding/json"
	"fmt"
	"net/http"
	"strings"
)

// AndroidApp identifies a signed Android build that may open the deployment's HTTPS links and use its passkeys.
type AndroidApp struct {
	// Package is the applicationId (e.g. com.aether.messenger).
	Package string
	// CertSHA256 are the SHA-256 fingerprints of the signing certificates, as printed by apksigner / keytool
	// ("AA:BB:..."); upper-case colon-separated form is produced regardless of the input spelling.
	CertSHA256 []string
}

type assetStatement struct {
	Relation []string    `json:"relation"`
	Target   assetTarget `json:"target"`
}

type assetTarget struct {
	Namespace    string   `json:"namespace"`
	PackageName  string   `json:"package_name"`
	Fingerprints []string `json:"sha256_cert_fingerprints"`
}

// Digital Asset Links relations: verified App Links (Phase 179) and passkeys/credential sharing (Phase 082).
var assetRelations = []string{
	"delegate_permission/common.handle_all_urls",
	"delegate_permission/common.get_login_creds",
}

// NormalizeFingerprint turns a SHA-256 certificate fingerprint into the "AA:BB:..." form Android verifies against.
func NormalizeFingerprint(fp string) (string, error) {
	raw := strings.NewReplacer(":", "", " ", "").Replace(strings.TrimSpace(fp))
	b, err := hex.DecodeString(raw)
	if err != nil || len(b) != 32 {
		return "", fmt.Errorf("not a SHA-256 certificate fingerprint: %q", fp)
	}
	parts := make([]string, len(b))
	for i, v := range b {
		parts[i] = fmt.Sprintf("%02X", v)
	}
	return strings.Join(parts, ":"), nil
}

// AssetLinksHandler serves /.well-known/assetlinks.json for the configured Android builds. With no app configured
// it answers 404, so Android never verifies links against an empty statement list.
func AssetLinksHandler(apps []AndroidApp) (http.Handler, error) {
	statements := make([]assetStatement, 0, len(apps))
	for _, app := range apps {
		if app.Package == "" || len(app.CertSHA256) == 0 {
			return nil, fmt.Errorf("android app %q needs a package name and at least one certificate fingerprint", app.Package)
		}
		fps := make([]string, 0, len(app.CertSHA256))
		for _, fp := range app.CertSHA256 {
			n, err := NormalizeFingerprint(fp)
			if err != nil {
				return nil, err
			}
			fps = append(fps, n)
		}
		statements = append(statements, assetStatement{
			Relation: assetRelations,
			Target:   assetTarget{Namespace: "android_app", PackageName: app.Package, Fingerprints: fps},
		})
	}
	body, err := json.Marshal(statements)
	if err != nil {
		return nil, err
	}
	return http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		if len(statements) == 0 {
			http.NotFound(w, nil)
			return
		}
		w.Header().Set("Content-Type", "application/json")
		w.Header().Set("Cache-Control", "public, max-age=3600")
		_, _ = w.Write(body)
	}), nil
}
