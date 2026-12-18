package config

import (
	"encoding/base64"
	"strings"
	"testing"
)

func TestReleasePreflight(t *testing.T) {
	secret := base64.StdEncoding.EncodeToString(make([]byte, 32))
	values := map[string]string{
		"AETHER_PUBLIC_URL": "https://chat.example.ir", "AETHER_TLS_CERT": "cert", "AETHER_TLS_KEY": "key",
		"AETHER_DATABASE_URL": "postgres://db/verify", "AETHER_S3_ENDPOINT": "s3", "AETHER_S3_ACCESS_KEY": "a",
		"AETHER_S3_SECRET_KEY": "s", "AETHER_JWT_SEED": secret, "AETHER_PHONE_PEPPER": secret,
		"AETHER_URL_SIGNING_KEY": secret, "AETHER_OTP_WEBHOOK_URL": "https://sms.example.ir/otp", "AETHER_OTP_WEBHOOK_SECRET": secret,
		"AETHER_WEBAUTHN_RP_ID": "chat.example.ir", "AETHER_ANDROID_PACKAGES": "com.aether.messenger",
		"AETHER_ANDROID_CERT_SHA256": "digest", "AETHER_TURN_SECRET": "s", "AETHER_TURN_URIS": "turn:relay.example.ir:3478?transport=udp",
		"AETHER_LIVEKIT_URL": "wss://rooms.example.ir", "AETHER_LIVEKIT_API_KEY": "k", "AETHER_LIVEKIT_API_SECRET": "s",
	}
	if err := checkProduction(env(values)); err != nil {
		t.Fatal(err)
	}
	for _, tc := range []struct{ key, value string }{
		{"AETHER_DEV_OTP", "123456"}, {"AETHER_PHONE_PEPPER", ""}, {"AETHER_JWT_SEED", "invalid"},
		{"AETHER_TURN_URIS", "turn:localhost:3478"}, {"AETHER_OTP_WEBHOOK_URL", "http://sms.example.ir"},
		{"AETHER_LIVEKIT_URL", "ws://127.0.0.1"}, {"AETHER_PUBLIC_URL", "https://chat.example.org"},
		{"AETHER_PUBLIC_URL", "https://192.168.0.1"}, {"AETHER_WEBAUTHN_RP_ID", "aether.local"},
	} {
		old := values[tc.key]
		values[tc.key] = tc.value
		if err := checkProduction(env(values)); err == nil || strings.Contains(err.Error(), secret) || strings.Contains(err.Error(), "123456") {
			t.Fatalf("unexpected result for %s", tc.key)
		}
		values[tc.key] = old
	}
}
