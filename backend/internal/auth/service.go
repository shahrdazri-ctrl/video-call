package auth

import (
	"context"
	"crypto/ed25519"
	"crypto/rand"
	"errors"
	"fmt"
	"time"

	"github.com/aether/backend/internal/store"
	"github.com/aether/backend/internal/ulid"
	"github.com/aether/backend/internal/wire"
)

var (
	ErrInvalid       = errors.New("auth: invalid request")
	ErrUnauthorized  = errors.New("auth: unauthorized")
	ErrForbidden     = errors.New("auth: forbidden")
	ErrBadSignature  = errors.New("auth: signature verification failed")
	ErrIdentityMatch = errors.New("auth: identity key does not match the registered identity")
)

const (
	otpTTL         = 10 * time.Minute
	otpMaxAttempts = 5
	challengeTTL   = 2 * time.Minute
	nonceSize      = 32
	// maxOneTimeUpload bounds a single prekey upload.
	maxOneTimeUpload = 200
	pqPublicKeySize  = 1184 // ML-KEM-768 encapsulation key
	signatureSize    = ed25519.SignatureSize
	curveKeySize     = 32
)

// authDomain separates device-auth signatures from every other use of the device key.
var authDomain = []byte("AETHER-AUTH-V1")

// DeviceAuthMessage is what a device signs to answer a challenge: domain || nonce || user id || device id.
func DeviceAuthMessage(nonce []byte, user ulid.ID, device uint8) []byte {
	m := make([]byte, 0, len(authDomain)+len(nonce)+17)
	m = append(m, authDomain...)
	m = append(m, nonce...)
	m = append(m, user[:]...)
	return append(m, device)
}

// DeviceRegistration is the key material a (re-)registering primary or a linked companion presents.
type DeviceRegistration struct {
	IdentityKey    []byte // account identity key (primary registration only)
	AuthKey        []byte // device Ed25519 auth key
	RegistrationID uint32
	EncryptedName  []byte
}

func (r DeviceRegistration) validate(primary bool) error {
	if primary && len(r.IdentityKey) != ed25519.PublicKeySize {
		return fmt.Errorf("%w: identity key must be 32 bytes", ErrInvalid)
	}
	if len(r.AuthKey) != ed25519.PublicKeySize {
		return fmt.Errorf("%w: auth key must be 32 bytes", ErrInvalid)
	}
	if r.RegistrationID == 0 || r.RegistrationID > 1<<31-1 {
		return fmt.Errorf("%w: registration id", ErrInvalid)
	}
	if len(r.EncryptedName) > 512 {
		return fmt.Errorf("%w: device name too long", ErrInvalid)
	}
	return nil
}

// Config wires the service.
type Config struct {
	Accounts store.AccountStore
	Keys     store.KeyStore
	Tokens   *Tokens
	Phones   PhoneHasher
	// DevOTP, when set, is the fixed accepted code and no SMS is sent (development verifier only).
	DevOTP string
	// Sender delivers real codes; nil with an empty DevOTP disables phone registration.
	Sender OTPSender
	RP     RelyingParty
	Now    func() time.Time
}

// Service implements registration, authentication, the device registry and prekey distribution.
type Service struct {
	cfg     Config
	otpRate *limiter
}

func NewService(cfg Config) *Service {
	if cfg.Now == nil {
		cfg.Now = time.Now
	}
	return &Service{cfg: cfg, otpRate: newLimiter(30 * time.Second)}
}

func nonce() ([]byte, error) {
	b := make([]byte, nonceSize)
	_, err := rand.Read(b)
	return b, err
}

// StartPhone begins phone verification and delivers a code (or arms the development verifier).
func (s *Service) StartPhone(ctx context.Context, rawPhone string) (ulid.ID, time.Duration, error) {
	phone, err := NormalizePhone(rawPhone)
	if err != nil {
		return ulid.ID{}, 0, err
	}
	if s.cfg.DevOTP == "" && s.cfg.Sender == nil {
		return ulid.ID{}, 0, ErrOTPUnavailable
	}
	hash := s.cfg.Phones.Hash(phone)
	now := s.cfg.Now()
	if !s.otpRate.allow(string(hash), now) {
		return ulid.ID{}, 0, ErrRateLimited
	}
	id := ulid.New()
	code := s.cfg.DevOTP
	if code == "" {
		if code, err = randomCode(); err != nil {
			return ulid.ID{}, 0, err
		}
	}
	if err := s.cfg.Accounts.CreateVerification(ctx, store.VerificationSession{
		ID: id, PhoneHash: hash, CodeHash: codeHash(id[:], code), ExpiresAt: now.Add(otpTTL),
	}); err != nil {
		return ulid.ID{}, 0, err
	}
	if s.cfg.DevOTP == "" {
		if err := s.cfg.Sender.Send(ctx, phone, code, otpTTL); err != nil {
			_ = s.cfg.Accounts.DeleteVerification(ctx, id)
			return ulid.ID{}, 0, fmt.Errorf("deliver code: %w", err)
		}
	}
	return id, otpTTL, nil
}

// VerifyPhone checks the code and registers (or re-registers) the account's primary device.
func (s *Service) VerifyPhone(ctx context.Context, sessionID ulid.ID, code string, reg DeviceRegistration) (store.User, error) {
	if err := reg.validate(true); err != nil {
		return store.User{}, err
	}
	v, err := s.cfg.Accounts.GetVerification(ctx, sessionID)
	if errors.Is(err, store.ErrNotFound) || (err == nil && !s.cfg.Now().Before(v.ExpiresAt)) {
		return store.User{}, ErrBadCode
	}
	if err != nil {
		return store.User{}, err
	}
	attempts, err := s.cfg.Accounts.BumpVerificationAttempts(ctx, sessionID)
	if err != nil {
		return store.User{}, err
	}
	if attempts > otpMaxAttempts {
		_ = s.cfg.Accounts.DeleteVerification(ctx, sessionID)
		return store.User{}, ErrTooManyAttempts
	}
	if !codesEqual(codeHash(sessionID[:], code), v.CodeHash) {
		return store.User{}, ErrBadCode
	}
	if err := s.cfg.Accounts.DeleteVerification(ctx, sessionID); err != nil {
		return store.User{}, err
	}
	return s.cfg.Accounts.Register(ctx, store.Registration{
		User:        store.User{ID: ulid.New(), PhoneHash: v.PhoneHash},
		IdentityKey: reg.IdentityKey,
		Primary:     store.Device{AuthKey: reg.AuthKey, RegistrationID: reg.RegistrationID, EncryptedName: reg.EncryptedName},
	})
}

// PasskeyChallenge is returned to start a WebAuthn ceremony.
type PasskeyChallenge struct {
	Challenge []byte
	RPID      string
	UserID    ulid.ID // registration only: the WebAuthn user handle / future account id
}

// StartPasskeyRegistration issues a creation challenge bound to a freshly allocated account id.
func (s *Service) StartPasskeyRegistration(ctx context.Context) (PasskeyChallenge, error) {
	n, err := nonce()
	if err != nil {
		return PasskeyChallenge{}, err
	}
	id := ulid.New()
	err = s.cfg.Accounts.PutChallenge(ctx, store.Challenge{Nonce: n, Purpose: store.PurposePasskey, UserID: id, ExpiresAt: s.cfg.Now().Add(challengeTTL)})
	return PasskeyChallenge{Challenge: n, RPID: s.cfg.RP.ID, UserID: id}, err
}

// FinishPasskeyRegistration verifies the attestation and creates a passkey-backed account.
func (s *Service) FinishPasskeyRegistration(ctx context.Context, challenge, clientDataJSON, attestationObject, credentialID []byte, reg DeviceRegistration) (store.User, error) {
	if err := reg.validate(true); err != nil {
		return store.User{}, err
	}
	c, err := s.cfg.Accounts.TakeChallenge(ctx, challenge, s.cfg.Now())
	if err != nil || c.Purpose != store.PurposePasskey || c.UserID.IsZero() {
		return store.User{}, ErrUnauthorized
	}
	cred, err := s.cfg.RP.VerifyRegistration(challenge, clientDataJSON, attestationObject, credentialID)
	if err != nil {
		return store.User{}, fmt.Errorf("%w: %v", ErrUnauthorized, err)
	}
	if _, err := s.cfg.Accounts.UserByPasskey(ctx, cred.ID); err == nil {
		return store.User{}, store.ErrConflict
	}
	return s.cfg.Accounts.Register(ctx, store.Registration{
		User:        store.User{ID: c.UserID, PasskeyCredentialID: cred.ID, PasskeyPublicKey: cred.PublicKey, PasskeySignCount: cred.SignCount},
		IdentityKey: reg.IdentityKey,
		Primary:     store.Device{AuthKey: reg.AuthKey, RegistrationID: reg.RegistrationID, EncryptedName: reg.EncryptedName},
	})
}

// StartPasskeyLogin issues an assertion challenge (account recovery onto a new primary device).
func (s *Service) StartPasskeyLogin(ctx context.Context) (PasskeyChallenge, error) {
	n, err := nonce()
	if err != nil {
		return PasskeyChallenge{}, err
	}
	err = s.cfg.Accounts.PutChallenge(ctx, store.Challenge{Nonce: n, Purpose: store.PurposePasskey, ExpiresAt: s.cfg.Now().Add(challengeTTL)})
	return PasskeyChallenge{Challenge: n, RPID: s.cfg.RP.ID}, err
}

// FinishPasskeyLogin verifies the assertion and re-registers the account's primary device.
func (s *Service) FinishPasskeyLogin(ctx context.Context, challenge, credentialID, clientDataJSON, authenticatorData, signature []byte, reg DeviceRegistration) (store.User, error) {
	if err := reg.validate(true); err != nil {
		return store.User{}, err
	}
	c, err := s.cfg.Accounts.TakeChallenge(ctx, challenge, s.cfg.Now())
	if err != nil || c.Purpose != store.PurposePasskey || !c.UserID.IsZero() {
		return store.User{}, ErrUnauthorized
	}
	u, err := s.cfg.Accounts.UserByPasskey(ctx, credentialID)
	if err != nil {
		return store.User{}, ErrUnauthorized
	}
	count, err := s.cfg.RP.VerifyAssertion(challenge, clientDataJSON, authenticatorData, signature, u.PasskeyPublicKey, u.PasskeySignCount)
	if err != nil {
		return store.User{}, fmt.Errorf("%w: %v", ErrUnauthorized, err)
	}
	if err := s.cfg.Accounts.UpdatePasskeySignCount(ctx, u.ID, count); err != nil {
		return store.User{}, err
	}
	return s.cfg.Accounts.Register(ctx, store.Registration{
		User:        store.User{ID: u.ID, PasskeyCredentialID: u.PasskeyCredentialID, PasskeyPublicKey: u.PasskeyPublicKey, PasskeySignCount: count},
		IdentityKey: reg.IdentityKey,
		Primary:     store.Device{AuthKey: reg.AuthKey, RegistrationID: reg.RegistrationID, EncryptedName: reg.EncryptedName},
	})
}

// DeviceChallenge issues a single-use nonce for an existing device.
func (s *Service) DeviceChallenge(ctx context.Context, user ulid.ID, device uint8) ([]byte, time.Duration, error) {
	if _, err := s.cfg.Accounts.GetDevice(ctx, user, device); err != nil {
		if errors.Is(err, store.ErrNotFound) {
			return nil, 0, ErrUnauthorized
		}
		return nil, 0, err
	}
	n, err := nonce()
	if err != nil {
		return nil, 0, err
	}
	err = s.cfg.Accounts.PutChallenge(ctx, store.Challenge{Nonce: n, Purpose: store.PurposeDevice, UserID: user, DeviceID: device, ExpiresAt: s.cfg.Now().Add(challengeTTL)})
	return n, challengeTTL, err
}

// IssueToken verifies the device's Ed25519 signature over DeviceAuthMessage and returns an access token.
func (s *Service) IssueToken(ctx context.Context, user ulid.ID, device uint8, n, signature []byte) (string, time.Duration, error) {
	c, err := s.cfg.Accounts.TakeChallenge(ctx, n, s.cfg.Now())
	if err != nil || c.Purpose != store.PurposeDevice || c.UserID != user || c.DeviceID != device {
		return "", 0, ErrUnauthorized
	}
	d, err := s.cfg.Accounts.GetDevice(ctx, user, device)
	if err != nil {
		return "", 0, ErrUnauthorized
	}
	if len(signature) != signatureSize || !ed25519.Verify(d.AuthKey, DeviceAuthMessage(n, user, device), signature) {
		return "", 0, ErrBadSignature
	}
	_ = s.cfg.Accounts.TouchDevice(ctx, user, device, s.cfg.Now())
	return s.cfg.Tokens.Issue(Principal{UserID: user, DeviceID: device}, KeyFingerprint(d.AuthKey))
}

// Authenticate validates a bearer token and that its device is still registered (revoked companions and
// re-registered accounts lose access immediately).
func (s *Service) Authenticate(ctx context.Context, token string) (Principal, error) {
	p, fp, err := s.cfg.Tokens.Verify(token)
	if err != nil {
		return Principal{}, ErrUnauthorized
	}
	d, err := s.cfg.Accounts.GetDevice(ctx, p.UserID, p.DeviceID)
	if err != nil || !codesEqual([]byte(KeyFingerprint(d.AuthKey)), []byte(fp)) {
		return Principal{}, ErrUnauthorized
	}
	return p, nil
}

func (s *Service) ListDevices(ctx context.Context, p Principal) ([]store.Device, error) {
	return s.cfg.Accounts.ListDevices(ctx, p.UserID)
}

// LinkDevice adds a companion; only the primary device may link (after QR pairing on the client).
func (s *Service) LinkDevice(ctx context.Context, p Principal, reg DeviceRegistration) (store.Device, error) {
	if p.DeviceID != store.PrimaryDevice {
		return store.Device{}, ErrForbidden
	}
	if err := reg.validate(false); err != nil {
		return store.Device{}, err
	}
	return s.cfg.Accounts.AddDevice(ctx, store.Device{UserID: p.UserID, AuthKey: reg.AuthKey, RegistrationID: reg.RegistrationID, EncryptedName: reg.EncryptedName})
}

// RemoveDevice unlinks a companion: the primary may remove any companion, a companion only itself.
func (s *Service) RemoveDevice(ctx context.Context, p Principal, device uint8) error {
	if device == store.PrimaryDevice {
		return ErrForbidden
	}
	if p.DeviceID != store.PrimaryDevice && p.DeviceID != device {
		return ErrForbidden
	}
	return s.cfg.Accounts.RemoveDevice(ctx, p.UserID, device)
}

// UploadKeys verifies and stores a PreKeyUpload for the calling device.
// Canonical public-key type prefixes covered by client prekey signatures.
const (
	keyTypeX25519   byte = 0x05
	keyTypeMLKEM768 byte = 0x0A
)

func (s *Service) UploadKeys(ctx context.Context, p Principal, up *wire.PreKeyUpload) error {
	identity, err := s.cfg.Accounts.IdentityKey(ctx, p.UserID)
	if err != nil {
		return err
	}
	if len(up.GetIdentityKey()) != 0 && !codesEqual(up.GetIdentityKey(), identity) {
		return ErrIdentityMatch
	}
	// Clients sign either the raw public key or its canonical type-prefixed encoding (0x05 X25519, 0x0A ML-KEM-768,
	// as produced by the Android crypto core); both bind the key to the identity.
	verify := func(pub, sig []byte) bool {
		if len(sig) != signatureSize {
			return false
		}
		if ed25519.Verify(identity, pub, sig) {
			return true
		}
		prefix := keyTypeX25519
		if len(pub) == pqPublicKeySize {
			prefix = keyTypeMLKEM768
		}
		return ed25519.Verify(identity, append([]byte{prefix}, pub...), sig)
	}
	var out store.PreKeyUpload
	if sp := up.GetSignedPrekey(); sp != nil {
		if len(sp.GetPublicKey()) != curveKeySize || !verify(sp.GetPublicKey(), sp.GetSignature()) {
			return fmt.Errorf("%w: signed prekey", ErrBadSignature)
		}
		out.SignedPreKey = &store.SignedPreKey{KeyID: sp.GetKeyId(), PublicKey: sp.GetPublicKey(), Signature: sp.GetSignature()}
	}
	if len(up.GetOneTimePrekeys()) > maxOneTimeUpload || len(up.GetPqPrekeys()) > maxOneTimeUpload {
		return fmt.Errorf("%w: at most %d keys per upload", ErrInvalid, maxOneTimeUpload)
	}
	for _, k := range up.GetOneTimePrekeys() {
		if len(k.GetPublicKey()) != curveKeySize {
			return fmt.Errorf("%w: one-time prekey size", ErrInvalid)
		}
		out.OneTimePreKey = append(out.OneTimePreKey, store.OneTimePreKey{KeyID: k.GetKeyId(), PublicKey: k.GetPublicKey()})
	}
	checkPQ := func(k *wire.PqPreKey) (store.PQPreKey, error) {
		if len(k.GetPublicKey()) != pqPublicKeySize {
			return store.PQPreKey{}, fmt.Errorf("%w: ML-KEM-768 key must be %d bytes", ErrInvalid, pqPublicKeySize)
		}
		if !verify(k.GetPublicKey(), k.GetSignature()) {
			return store.PQPreKey{}, fmt.Errorf("%w: pq prekey", ErrBadSignature)
		}
		return store.PQPreKey{KeyID: k.GetKeyId(), PublicKey: k.GetPublicKey(), Signature: k.GetSignature()}, nil
	}
	for _, k := range up.GetPqPrekeys() {
		pq, err := checkPQ(k)
		if err != nil {
			return err
		}
		out.PQPreKeys = append(out.PQPreKeys, pq)
	}
	if lr := up.GetLastResortPqPrekey(); lr != nil {
		pq, err := checkPQ(lr)
		if err != nil {
			return err
		}
		out.LastResortPQ = &pq
	}
	return s.cfg.Keys.PutPreKeys(ctx, p.UserID, p.DeviceID, out)
}

func bundleToWire(b store.Bundle) *wire.PreKeyBundle {
	w := &wire.PreKeyBundle{
		UserId:         b.UserID.Bytes(),
		DeviceId:       uint32(b.DeviceID),
		RegistrationId: b.RegistrationID,
		IdentityKey:    b.IdentityKey,
		SignedPrekey:   &wire.SignedPreKey{KeyId: b.SignedPreKey.KeyID, PublicKey: b.SignedPreKey.PublicKey, Signature: b.SignedPreKey.Signature},
	}
	if k := b.OneTimePreKey; k != nil {
		w.OneTimePrekey = &wire.OneTimePreKey{KeyId: k.KeyID, PublicKey: k.PublicKey}
	}
	if k := b.PQPreKey; k != nil {
		w.PqPrekey = &wire.PqPreKey{KeyId: k.KeyID, PublicKey: k.PublicKey, Signature: k.Signature, LastResort: k.LastResort}
	}
	return w
}

// FetchBundle consumes and returns one device's bundle.
func (s *Service) FetchBundle(ctx context.Context, user ulid.ID, device uint8) (*wire.PreKeyBundle, error) {
	b, err := s.cfg.Keys.TakeBundle(ctx, user, device)
	if err != nil {
		return nil, err
	}
	return bundleToWire(b), nil
}

// FetchAllBundles returns a bundle for every device of user that has uploaded keys.
func (s *Service) FetchAllBundles(ctx context.Context, user ulid.ID) (*wire.PreKeyBundles, error) {
	devs, err := s.cfg.Accounts.ListDevices(ctx, user)
	if err != nil {
		return nil, err
	}
	out := &wire.PreKeyBundles{}
	for _, d := range devs {
		b, err := s.cfg.Keys.TakeBundle(ctx, user, d.DeviceID)
		if errors.Is(err, store.ErrNotFound) {
			continue
		}
		if err != nil {
			return nil, err
		}
		out.Bundles = append(out.Bundles, bundleToWire(b))
	}
	if len(out.Bundles) == 0 {
		return nil, store.ErrNotFound
	}
	return out, nil
}

func (s *Service) KeyCounts(ctx context.Context, p Principal) (store.PreKeyCounts, error) {
	return s.cfg.Keys.PreKeyCounts(ctx, p.UserID, p.DeviceID)
}
