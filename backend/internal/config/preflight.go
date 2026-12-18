package config

import (
	"errors"
	"fmt"
	"net"
	"net/url"
	"os"
	"strings"
)

// CheckProduction validates the full messenger configuration without opening any
// connections or migrating storage. Development defaults remain available to local tests.
func CheckProduction() error { return checkProduction(os.Getenv) }

func checkProduction(get func(string) string) error {
	var problems []error
	if get("AETHER_DEV_OTP") != "" {
		problems = append(problems, errors.New("unset AETHER_DEV_OTP before release"))
	}
	for _, key := range []string{
		"AETHER_PUBLIC_URL", "AETHER_TLS_CERT", "AETHER_TLS_KEY", "AETHER_DATABASE_URL",
		"AETHER_S3_ENDPOINT", "AETHER_S3_ACCESS_KEY", "AETHER_S3_SECRET_KEY",
		"AETHER_JWT_SEED", "AETHER_PHONE_PEPPER", "AETHER_URL_SIGNING_KEY",
		"AETHER_OTP_WEBHOOK_URL", "AETHER_OTP_WEBHOOK_SECRET",
		"AETHER_WEBAUTHN_RP_ID", "AETHER_ANDROID_PACKAGES", "AETHER_ANDROID_CERT_SHA256",
		"AETHER_TURN_SECRET", "AETHER_TURN_URIS", "AETHER_LIVEKIT_URL",
		"AETHER_LIVEKIT_API_KEY", "AETHER_LIVEKIT_API_SECRET",
	} {
		if strings.TrimSpace(get(key)) == "" {
			problems = append(problems, fmt.Errorf("missing %s", key))
		}
	}
	if err := errors.Join(problems...); err != nil {
		return err
	}
	c, err := load(get)
	if err != nil {
		// Do not echo a parser error containing the value of an environment variable.
		return errors.New("invalid gateway settings, check encodings, durations and related options")
	}
	if !externalURL(c.PublicURL, "https") || !externalURL(c.OTPWebhookURL, "https") {
		problems = append(problems, errors.New("the gateway and SMS webhook need HTTPS endpoints"))
	}
	if !externalURL(c.LiveKitURL, "wss") {
		problems = append(problems, errors.New("AETHER_LIVEKIT_URL must use secure WebSockets"))
	}
	if !publicHost(c.WebAuthnRPID) || len(c.AndroidPackages) == 0 || len(c.AndroidCertSHA256) == 0 {
		problems = append(problems, errors.New("configure the passkey domain and Android app association"))
	}
	if len(c.TURNURIs) == 0 {
		problems = append(problems, errors.New("configure at least one TURN server"))
	}
	for _, endpoint := range c.TURNURIs {
		scheme, rest, _ := strings.Cut(endpoint, ":")
		u, err := url.Parse("https://" + rest)
		if (scheme != "turn" && scheme != "turns") || err != nil || u.User != nil || !publicHost(u.Hostname()) {
			problems = append(problems, errors.New("configure publicly reachable TURN endpoints"))
			break
		}
	}
	return errors.Join(problems...)
}

func externalURL(raw, scheme string) bool {
	u, err := url.Parse(raw)
	return err == nil && u.User == nil && u.Scheme == scheme && publicHost(u.Hostname())
}

func publicHost(name string) bool {
	name = strings.ToLower(strings.TrimSuffix(name, "."))
	if ip := net.ParseIP(name); ip != nil {
		return ip.IsGlobalUnicast() && !ip.IsPrivate()
	}
	if !strings.Contains(name, ".") || strings.ContainsAny(name, "/@: ") {
		return false
	}
	for _, suffix := range []string{"localhost", "local", "invalid", "example", "test", "example.com", "example.net", "example.org"} {
		if name == suffix || strings.HasSuffix(name, "."+suffix) {
			return false
		}
	}
	return true
}
