package media

import (
	"crypto/hmac"
	"crypto/sha256"
	"encoding/base64"
	"errors"
	"strconv"
	"time"

	"github.com/aether/backend/internal/ulid"
)

var (
	ErrURLExpired   = errors.New("media: signed URL expired")
	ErrURLSignature = errors.New("media: bad URL signature")
)

// Signer mints and checks ephemeral download URLs: exp (unix seconds) and
// sig = base64url(HMAC-SHA256(key, "aether-media-v1" ‖ 0 ‖ id ‖ 0 ‖ exp)).
type Signer struct {
	key []byte
	ttl time.Duration
	now func() time.Time
}

func NewSigner(key []byte, ttl time.Duration, now func() time.Time) *Signer {
	if now == nil {
		now = time.Now
	}
	return &Signer{key: key, ttl: ttl, now: now}
}

func (s *Signer) mac(id ulid.ID, exp int64) []byte {
	h := hmac.New(sha256.New, s.key)
	h.Write([]byte("aether-media-v1\x00"))
	h.Write([]byte(id.String()))
	h.Write([]byte{0})
	h.Write([]byte(strconv.FormatInt(exp, 10)))
	return h.Sum(nil)
}

// Sign returns the query string ("exp=…&sig=…") and expiry for id.
func (s *Signer) Sign(id ulid.ID) (string, time.Time) {
	exp := s.now().Add(s.ttl).Truncate(time.Second)
	sig := base64.RawURLEncoding.EncodeToString(s.mac(id, exp.Unix()))
	return "exp=" + strconv.FormatInt(exp.Unix(), 10) + "&sig=" + sig, exp
}

// Verify checks exp/sig query values for id (constant-time comparison).
func (s *Signer) Verify(id ulid.ID, expStr, sigStr string) error {
	exp, err := strconv.ParseInt(expStr, 10, 64)
	if err != nil {
		return ErrURLSignature
	}
	sig, err := base64.RawURLEncoding.DecodeString(sigStr)
	if err != nil || !hmac.Equal(sig, s.mac(id, exp)) {
		return ErrURLSignature
	}
	if s.now().Unix() > exp {
		return ErrURLExpired
	}
	return nil
}
