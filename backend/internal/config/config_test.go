package config

import (
	"encoding/base64"
	"strings"
	"testing"
	"time"
)

func env(m map[string]string) func(string) string { return func(k string) string { return m[k] } }

func TestDefaults(t *testing.T) {
	c, err := load(env(nil))
	if err != nil {
		t.Fatal(err)
	}
	if c.HTTPAddr != ":8443" || c.S3Bucket != "aether-media" || c.AccessTTL != 24*time.Hour {
		t.Fatalf("unexpected defaults %+v", c)
	}
	if len(c.JWTSigningKey) != 64 || len(c.URLSigningKey) != 32 {
		t.Fatal("random development secrets not generated")
	}
	if c.DevOTP != "" {
		t.Fatal("dev OTP must be off unless AETHER_DEV_OTP is set")
	}
}

func TestExplicitValues(t *testing.T) {
	seed := base64.StdEncoding.EncodeToString(make([]byte, 32))
	c, err := load(env(map[string]string{
		"AETHER_JWT_SEED":            seed,
		"AETHER_TURN_URIS":           "turn:a:3478?transport=udp, turns:a:443?transport=tcp",
		"AETHER_TURN_TTL":            "1h",
		"AETHER_PUBLIC_URL":          "https://x.example/",
		"AETHER_LIVEKIT_API_KEY":     "k",
		"AETHER_LIVEKIT_API_SECRET":  "s",
		"AETHER_ANDROID_PACKAGES":    "com.aether.messenger, com.aether.messenger.debug",
		"AETHER_ANDROID_CERT_SHA256": "14:6D:E9:83:C5:73:06:50:D8:EE:B9:95:2F:34:FC:64:16:A0:83:42:E6:1D:BE:A8:8A:04:96:B2:3F:CF:44:E5",
	}))
	if err != nil {
		t.Fatal(err)
	}
	if len(c.AndroidPackages) != 2 || len(c.AndroidCertSHA256) != 1 {
		t.Fatalf("android apps %v %v", c.AndroidPackages, c.AndroidCertSHA256)
	}
	if len(c.TURNURIs) != 2 || c.TURNTTL != time.Hour || c.PublicURL != "https://x.example" {
		t.Fatalf("%+v", c)
	}
	c2, _ := load(env(map[string]string{"AETHER_JWT_SEED": seed}))
	if !c.JWTSigningKey.Equal(c2.JWTSigningKey) {
		t.Fatal("seeded key not deterministic")
	}
}

func TestRejectsInvalid(t *testing.T) {
	for name, m := range map[string]map[string]string{
		"short seed":      {"AETHER_JWT_SEED": base64.StdEncoding.EncodeToString(make([]byte, 8))},
		"bad ttl":         {"AETHER_ACCESS_TTL": "-1s"},
		"half tls":        {"AETHER_TLS_CERT": "/x"},
		"s3 without keys": {"AETHER_S3_ENDPOINT": "minio:9000"},
		"half livekit":    {"AETHER_LIVEKIT_API_KEY": "k"},
		"half android":    {"AETHER_ANDROID_PACKAGES": "com.aether.messenger"},
		"short url key":   {"AETHER_URL_SIGNING_KEY": base64.StdEncoding.EncodeToString([]byte(strings.Repeat("a", 8)))},
	} {
		if _, err := load(env(m)); err == nil {
			t.Errorf("%s: accepted", name)
		}
	}
}
