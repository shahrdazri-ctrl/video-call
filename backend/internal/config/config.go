// Package config loads the gateway configuration from AETHER_* environment variables.
package config

import (
	"crypto/ed25519"
	"crypto/rand"
	"encoding/base64"
	"errors"
	"fmt"
	"os"
	"strconv"
	"strings"
	"time"
)

// Config is the complete gateway configuration.
type Config struct {
	// Optional content-free Android wake-ups. An empty setting disables that provider.
	FCMProject       string
	UnifiedPushHosts []string

	// HTTPAddr is the listen address for HTTPS (TCP, HTTP/1.1 + HTTP/2 + WebSocket) and HTTP/3 (UDP).
	HTTPAddr string
	// PublicURL is the externally reachable base URL (used in signed media URLs and tus Location headers).
	PublicURL string
	// TLSCertFile / TLSKeyFile; when empty a self-signed development certificate is generated at startup.
	TLSCertFile string
	TLSKeyFile  string

	// DatabaseURL selects PostgreSQL; empty means the in-memory store (tests / single-process dev).
	DatabaseURL string
	// RedisAddr selects Redis Streams fan-out; empty means the in-process bus.
	RedisAddr     string
	RedisPassword string

	// S3* select MinIO/S3 chunk storage; empty endpoint means in-memory blobs.
	S3Endpoint  string
	S3AccessKey string
	S3SecretKey string
	S3Bucket    string
	S3UseSSL    bool

	// JWTSigningKey signs EdDSA access tokens (derived from AETHER_JWT_SEED, 32-byte base64 seed).
	JWTSigningKey ed25519.PrivateKey
	JWTIssuer     string
	AccessTTL     time.Duration

	// URLSigningKey authenticates ephemeral media URLs (HMAC-SHA256).
	URLSigningKey []byte
	MediaURLTTL   time.Duration

	// DevOTP, when non-empty, is the only accepted OTP code (development verifier). Never set in production.
	DevOTP string
	// OTPWebhookURL receives {"to","code","ttl_s"} POSTs (HMAC-signed with OTPWebhookSecret) for SMS delivery.
	OTPWebhookURL    string
	OTPWebhookSecret []byte
	// PhonePepper keys the HMAC that turns phone numbers into stored hashes; must be shared by all replicas.
	PhonePepper []byte

	// WebAuthn relying party for passkey registration/recovery.
	WebAuthnRPID    string
	WebAuthnOrigins []string

	// AndroidPackages / AndroidCertSHA256 publish /.well-known/assetlinks.json (verified App Links and passkeys) for
	// every listed applicationId signed by any listed certificate. Empty disables the document.
	AndroidPackages   []string
	AndroidCertSHA256 []string

	// TURN (Coturn use-auth-secret REST credentials).
	TURNSecret string
	TURNURIs   []string
	TURNTTL    time.Duration

	// LiveKit SFU.
	LiveKitURL       string
	LiveKitAPIKey    string
	LiveKitAPISecret string
}

// Load reads the environment. Missing secrets are generated randomly (single-process development) except
// where the value must be shared with another service (TURN secret, LiveKit credentials), which must be set
// explicitly for those features to be enabled.
func Load() (*Config, error) { return load(os.Getenv) }

func load(get func(string) string) (*Config, error) {
	c := &Config{
		FCMProject:       get("AETHER_FCM_PROJECT"),
		UnifiedPushHosts: list(get("AETHER_UNIFIEDPUSH_HOSTS")),
		HTTPAddr:         or(get("AETHER_HTTP_ADDR"), ":8443"),
		PublicURL:        strings.TrimRight(or(get("AETHER_PUBLIC_URL"), "https://localhost:8443"), "/"),
		TLSCertFile:      get("AETHER_TLS_CERT"),
		TLSKeyFile:       get("AETHER_TLS_KEY"),
		DatabaseURL:      get("AETHER_DATABASE_URL"),
		RedisAddr:        get("AETHER_REDIS_ADDR"),
		RedisPassword:    get("AETHER_REDIS_PASSWORD"),
		S3Endpoint:       get("AETHER_S3_ENDPOINT"),
		S3AccessKey:      get("AETHER_S3_ACCESS_KEY"),
		S3SecretKey:      get("AETHER_S3_SECRET_KEY"),
		S3Bucket:         or(get("AETHER_S3_BUCKET"), "aether-media"),
		JWTIssuer:        or(get("AETHER_JWT_ISSUER"), "aether-gateway"),
		DevOTP:           get("AETHER_DEV_OTP"),
		OTPWebhookURL:    get("AETHER_OTP_WEBHOOK_URL"),
		WebAuthnRPID:     or(get("AETHER_WEBAUTHN_RP_ID"), "aether.local"),
		TURNSecret:       get("AETHER_TURN_SECRET"),
		LiveKitURL:       get("AETHER_LIVEKIT_URL"),
		LiveKitAPIKey:    get("AETHER_LIVEKIT_API_KEY"),
		LiveKitAPISecret: get("AETHER_LIVEKIT_API_SECRET"),
	}
	var err error
	if c.S3UseSSL, err = parseBool(get("AETHER_S3_USE_SSL"), false); err != nil {
		return nil, fmt.Errorf("AETHER_S3_USE_SSL: %w", err)
	}
	if c.AccessTTL, err = parseDuration(get("AETHER_ACCESS_TTL"), 24*time.Hour); err != nil {
		return nil, fmt.Errorf("AETHER_ACCESS_TTL: %w", err)
	}
	if c.MediaURLTTL, err = parseDuration(get("AETHER_MEDIA_URL_TTL"), 15*time.Minute); err != nil {
		return nil, fmt.Errorf("AETHER_MEDIA_URL_TTL: %w", err)
	}
	if c.TURNTTL, err = parseDuration(get("AETHER_TURN_TTL"), 24*time.Hour); err != nil {
		return nil, fmt.Errorf("AETHER_TURN_TTL: %w", err)
	}
	c.TURNURIs = list(get("AETHER_TURN_URIS"))
	c.AndroidPackages = list(get("AETHER_ANDROID_PACKAGES"))
	c.AndroidCertSHA256 = list(get("AETHER_ANDROID_CERT_SHA256"))
	if (len(c.AndroidPackages) == 0) != (len(c.AndroidCertSHA256) == 0) {
		return nil, errors.New("AETHER_ANDROID_PACKAGES and AETHER_ANDROID_CERT_SHA256 must be set together")
	}
	c.WebAuthnOrigins = list(or(get("AETHER_WEBAUTHN_ORIGINS"), "https://"+c.WebAuthnRPID))
	if c.PhonePepper, err = secretBytes(get("AETHER_PHONE_PEPPER")); err != nil {
		return nil, fmt.Errorf("AETHER_PHONE_PEPPER: %w", err)
	}
	if v := get("AETHER_OTP_WEBHOOK_SECRET"); v != "" {
		if c.OTPWebhookSecret, err = secretBytes(v); err != nil {
			return nil, fmt.Errorf("AETHER_OTP_WEBHOOK_SECRET: %w", err)
		}
	} else if c.OTPWebhookURL != "" {
		return nil, errors.New("AETHER_OTP_WEBHOOK_SECRET is required with AETHER_OTP_WEBHOOK_URL")
	}
	if c.JWTSigningKey, err = signingKey(get("AETHER_JWT_SEED")); err != nil {
		return nil, fmt.Errorf("AETHER_JWT_SEED: %w", err)
	}
	if c.URLSigningKey, err = secretBytes(get("AETHER_URL_SIGNING_KEY")); err != nil {
		return nil, fmt.Errorf("AETHER_URL_SIGNING_KEY: %w", err)
	}
	if (c.TLSCertFile == "") != (c.TLSKeyFile == "") {
		return nil, errors.New("AETHER_TLS_CERT and AETHER_TLS_KEY must be set together")
	}
	if c.S3Endpoint != "" && (c.S3AccessKey == "" || c.S3SecretKey == "") {
		return nil, errors.New("AETHER_S3_ACCESS_KEY and AETHER_S3_SECRET_KEY are required with AETHER_S3_ENDPOINT")
	}
	if (c.LiveKitAPIKey == "") != (c.LiveKitAPISecret == "") {
		return nil, errors.New("AETHER_LIVEKIT_API_KEY and AETHER_LIVEKIT_API_SECRET must be set together")
	}
	return c, nil
}

func or(v, def string) string {
	if v == "" {
		return def
	}
	return v
}

func list(v string) []string {
	var out []string
	for _, item := range strings.Split(v, ",") {
		if item = strings.TrimSpace(item); item != "" {
			out = append(out, item)
		}
	}
	return out
}

func parseBool(v string, def bool) (bool, error) {
	if v == "" {
		return def, nil
	}
	return strconv.ParseBool(v)
}

func parseDuration(v string, def time.Duration) (time.Duration, error) {
	if v == "" {
		return def, nil
	}
	d, err := time.ParseDuration(v)
	if err == nil && d <= 0 {
		err = errors.New("must be positive")
	}
	return d, err
}

func signingKey(seedB64 string) (ed25519.PrivateKey, error) {
	if seedB64 == "" {
		_, priv, err := ed25519.GenerateKey(rand.Reader)
		return priv, err
	}
	seed, err := base64.StdEncoding.DecodeString(seedB64)
	if err != nil {
		return nil, err
	}
	if len(seed) != ed25519.SeedSize {
		return nil, fmt.Errorf("seed must be %d bytes", ed25519.SeedSize)
	}
	return ed25519.NewKeyFromSeed(seed), nil
}

func secretBytes(b64 string) ([]byte, error) {
	if b64 == "" {
		k := make([]byte, 32)
		_, err := rand.Read(k)
		return k, err
	}
	k, err := base64.StdEncoding.DecodeString(b64)
	if err != nil {
		return nil, err
	}
	if len(k) < 32 {
		return nil, errors.New("must be at least 32 bytes")
	}
	return k, nil
}
