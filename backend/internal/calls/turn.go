// Package calls implements Phase 012: ephemeral TURN credentials for Coturn's use-auth-secret mode, 1:1 call
// signalling routed through the relay, and a LiveKit room-token broker for group calls (≤64 participants).
package calls

import (
	"crypto/hmac"
	"crypto/sha1" //nolint:gosec // Coturn's TURN REST API mandates HMAC-SHA1.
	"encoding/base64"
	"strconv"
	"time"

	"github.com/aether/backend/internal/ulid"
	"github.com/aether/backend/internal/wire"
)

// TURN mints time-limited TURN credentials (draft-uberti-behave-turn-rest, as implemented by Coturn's
// use-auth-secret): username = "<expiry-unix>:<userId>", password = base64(HMAC-SHA1(secret, username)).
type TURN struct {
	Secret []byte
	URIs   []string
	TTL    time.Duration
	Now    func() time.Time
}

// Enabled reports whether a shared secret and at least one URI are configured.
func (t *TURN) Enabled() bool { return t != nil && len(t.Secret) > 0 && len(t.URIs) > 0 }

// Credentials returns credentials for user valid for TTL.
func (t *TURN) Credentials(user ulid.ID) *wire.TurnCredentials {
	now := time.Now
	if t.Now != nil {
		now = t.Now
	}
	expiry := now().Add(t.TTL).Unix()
	username := strconv.FormatInt(expiry, 10) + ":" + user.String()
	return &wire.TurnCredentials{
		Username: username,
		Password: TURNPassword(t.Secret, username),
		TtlS:     uint32(t.TTL / time.Second),
		Uris:     append([]string(nil), t.URIs...),
	}
}

// TURNPassword is base64(HMAC-SHA1(secret, username)), exactly what Coturn computes for use-auth-secret.
func TURNPassword(secret []byte, username string) string {
	mac := hmac.New(sha1.New, secret)
	mac.Write([]byte(username))
	return base64.StdEncoding.EncodeToString(mac.Sum(nil))
}
