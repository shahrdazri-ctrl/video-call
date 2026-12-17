package auth

import (
	"crypto/ed25519"
	"crypto/sha256"
	"encoding/base64"
	"errors"
	"fmt"
	"strconv"
	"time"

	"github.com/golang-jwt/jwt/v5"

	"github.com/aether/backend/internal/ulid"
)

// Principal is an authenticated device.
type Principal struct {
	UserID   ulid.ID
	DeviceID uint8
}

type claims struct {
	jwt.RegisteredClaims
	Device uint8 `json:"dev"`
	// KeyFP binds the token to the device's auth key, so a re-registered or re-linked device slot with the
	// same id does not inherit tokens issued to its predecessor.
	KeyFP string `json:"dkf"`
}

// KeyFingerprint is the token binding for a device auth key.
func KeyFingerprint(authKey []byte) string {
	h := sha256.Sum256(authKey)
	return base64.RawURLEncoding.EncodeToString(h[:12])
}

// Tokens issues and verifies EdDSA (Ed25519) access tokens.
type Tokens struct {
	key    ed25519.PrivateKey
	issuer string
	ttl    time.Duration
	now    func() time.Time
}

func NewTokens(key ed25519.PrivateKey, issuer string, ttl time.Duration, now func() time.Time) *Tokens {
	if now == nil {
		now = time.Now
	}
	return &Tokens{key: key, issuer: issuer, ttl: ttl, now: now}
}

// Issue returns a signed token and its lifetime.
func (t *Tokens) Issue(p Principal, keyFP string) (string, time.Duration, error) {
	now := t.now()
	c := claims{
		RegisteredClaims: jwt.RegisteredClaims{
			Issuer:    t.issuer,
			Subject:   p.UserID.String(),
			IssuedAt:  jwt.NewNumericDate(now),
			NotBefore: jwt.NewNumericDate(now.Add(-30 * time.Second)),
			ExpiresAt: jwt.NewNumericDate(now.Add(t.ttl)),
			ID:        ulid.New().String(),
		},
		Device: p.DeviceID,
		KeyFP:  keyFP,
	}
	s, err := jwt.NewWithClaims(jwt.SigningMethodEdDSA, c).SignedString(t.key)
	return s, t.ttl, err
}

// Verify parses and validates a token (signature, algorithm, issuer, expiry) and returns its key binding.
func (t *Tokens) Verify(token string) (Principal, string, error) {
	var c claims
	_, err := jwt.ParseWithClaims(token, &c, func(*jwt.Token) (any, error) { return t.key.Public(), nil },
		jwt.WithValidMethods([]string{jwt.SigningMethodEdDSA.Alg()}),
		jwt.WithIssuer(t.issuer),
		jwt.WithExpirationRequired(),
		jwt.WithTimeFunc(t.now),
	)
	if err != nil {
		return Principal{}, "", err
	}
	id, err := ulid.Parse(c.Subject)
	if err != nil {
		return Principal{}, "", fmt.Errorf("token subject: %w", err)
	}
	if c.Device < 1 || c.Device > 6 {
		return Principal{}, "", errors.New("token device id out of range: " + strconv.Itoa(int(c.Device)))
	}
	return Principal{UserID: id, DeviceID: c.Device}, c.KeyFP, nil
}
