package auth

import (
	"context"
	"crypto/ed25519"
	"crypto/rand"
	"errors"
	"fmt"
	"log/slog"
	"strings"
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
	maxPushAddress   = 2048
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
	IdentityKey []byte // account identity key (primary registration only)
	// IdentityAgreementKey / IdentityAgreementSignature: the X25519 identity half and Ed25519(identity, 0x05 || key)
	// (primary registration only, optional: it can also be published with a prekey upload).
	IdentityAgreementKey       []byte
	IdentityAgreementSignature []byte
	AuthKey                    []byte // device Ed25519 auth key
	RegistrationID             uint32
	EncryptedName              []byte
}

// agreement returns the validated identity agreement key of a primary registration (nil when absent).
func (r DeviceRegistration) agreement() (*store.IdentityAgreement, error) {
	if len(r.IdentityAgreementKey) == 0 && len(r.IdentityAgreementSignature) == 0 {
		return nil, nil
	}
	return verifyAgreement(r.IdentityKey, r.IdentityAgreementKey, r.IdentityAgreementSignature)
}

// verifyAgreement checks that identity (Ed25519) signed 0x05 || key, binding the X25519 identity half to it.
func verifyAgreement(identity, key, signature []byte) (*store.IdentityAgreement, error) {
	if len(key) != curveKeySize {
		return nil, fmt.Errorf("%w: identity agreement key must be %d bytes", ErrInvalid, curveKeySize)
	}
	if len(signature) != signatureSize || len(identity) != ed25519.PublicKeySize ||
		!ed25519.Verify(identity, append([]byte{keyTypeX25519}, key...), signature) {
		return nil, fmt.Errorf("%w: identity agreement key", ErrBadSignature)
	}
	return &store.IdentityAgreement{Key: append([]byte(nil), key...), Signature: append([]byte(nil), signature...)}, nil
}

func (r DeviceRegistration) validate(primary bool) error {
	if primary && len(r.IdentityKey) != ed25519.PublicKeySize {
		return fmt.Errorf("%w: identity key must be 32 bytes", ErrInvalid)
	}
	if primary {
		if _, err := r.agreement(); err != nil {
			return err
		}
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
	// Discovery, when set, indexes each verified number for privacy-preserving contact discovery (Phase 084).
	Discovery DiscoveryIndex
}

// DiscoveryIndex computes a number's contact-discovery entry while the number is in memory (StartPhone) and
// publishes it for the account once the OTP is verified. Implemented by the directory package.
type DiscoveryIndex interface {
	Entry(e164 string) (bucket int, tag []byte, err error)
	Publish(ctx context.Context, userID ulid.ID, bucket int, tag []byte) error
}

// Service implements registration, authentication, the device registry and prekey distribution.
type Service struct {
	cfg     Config
	otpRate *limiter
	// deleteLockRate allows one registration-lock attempt per account per interval on deletion requests.
	deleteLockRate *limiter
	deletion       deletionHooks
}

func NewService(cfg Config) *Service {
	if cfg.Now == nil {
		cfg.Now = time.Now
	}
	return &Service{cfg: cfg, otpRate: newLimiter(30 * time.Second), deleteLockRate: newLimiter(30 * time.Second)}
}

func nonce() ([]byte, error) {
	b := make([]byte, nonceSize)
	_, err := rand.Read(b)
	return b, err
}

// StartPhone begins phone verification and delivers a code (or arms the development verifier).
func (s *Service) StartPhone(ctx context.Context, rawPhone string) (ulid.ID, time.Duration, error) {
	return s.startVerification(ctx, rawPhone, purposeRegister)
}

// verificationPurpose separates registration codes from account-deletion codes: the code hash is bound to the
// purpose, so a session started for one can never complete the other.
type verificationPurpose bool

const (
	purposeRegister verificationPurpose = false
	purposeDelete   verificationPurpose = true
)

// deleteCodeDomain prefixes the session id in the code hash of account-deletion sessions.
var deleteCodeDomain = []byte("AETHER-DELETE-OTP-V1")

func (p verificationPurpose) codeContext(id ulid.ID) []byte {
	if p == purposeDelete {
		return append(append([]byte(nil), deleteCodeDomain...), id[:]...)
	}
	return id[:]
}

func (s *Service) startVerification(ctx context.Context, rawPhone string, purpose verificationPurpose) (ulid.ID, time.Duration, error) {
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
	session := store.VerificationSession{ID: id, PhoneHash: hash, CodeHash: codeHash(purpose.codeContext(id), code), ExpiresAt: now.Add(otpTTL)}
	if s.cfg.Discovery != nil && purpose == purposeRegister {
		if session.DiscoveryBucket, session.DiscoveryTag, err = s.cfg.Discovery.Entry(phone); err != nil {
			return ulid.ID{}, 0, err
		}
	}
	if err := s.cfg.Accounts.CreateVerification(ctx, session); err != nil {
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

// checkCode consumes one attempt of a verification session and, when the code matches, the session itself.
func (s *Service) checkCode(ctx context.Context, sessionID ulid.ID, code string, purpose verificationPurpose) (store.VerificationSession, error) {
	v, err := s.cfg.Accounts.GetVerification(ctx, sessionID)
	if errors.Is(err, store.ErrNotFound) || (err == nil && !s.cfg.Now().Before(v.ExpiresAt)) {
		return store.VerificationSession{}, ErrBadCode
	}
	if err != nil {
		return store.VerificationSession{}, err
	}
	attempts, err := s.cfg.Accounts.BumpVerificationAttempts(ctx, sessionID)
	if err != nil {
		return store.VerificationSession{}, err
	}
	if attempts > otpMaxAttempts {
		_ = s.cfg.Accounts.DeleteVerification(ctx, sessionID)
		return store.VerificationSession{}, ErrTooManyAttempts
	}
	if !codesEqual(codeHash(purpose.codeContext(sessionID), code), v.CodeHash) {
		return store.VerificationSession{}, ErrBadCode
	}
	if err := s.cfg.Accounts.DeleteVerification(ctx, sessionID); err != nil {
		return store.VerificationSession{}, err
	}
	return v, nil
}

// VerifyPhone checks the code and registers (or re-registers) the account's primary device.
// A re-registration of an account with a registration lock must present the matching lockToken; the code is
// consumed first so a wrong PIN cannot be retried without a fresh OTP.
func (s *Service) VerifyPhone(ctx context.Context, sessionID ulid.ID, code string, reg DeviceRegistration, lockToken []byte) (store.User, error) {
	if err := reg.validate(true); err != nil {
		return store.User{}, err
	}
	v, err := s.checkCode(ctx, sessionID, code, purposeRegister)
	if err != nil {
		return store.User{}, err
	}
	if err := s.checkRegistrationLock(ctx, v.PhoneHash, lockToken); err != nil {
		return store.User{}, err
	}
	user, err := s.cfg.Accounts.Register(ctx, store.Registration{
		User:              store.User{ID: ulid.New(), PhoneHash: v.PhoneHash},
		IdentityKey:       reg.IdentityKey,
		IdentityAgreement: agreementOf(reg),
		Primary:           store.Device{AuthKey: reg.AuthKey, RegistrationID: reg.RegistrationID, EncryptedName: reg.EncryptedName},
	})
	if err != nil {
		return store.User{}, err
	}
	if s.cfg.Discovery != nil && v.DiscoveryTag != nil {
		// Discoverability is not worth failing a completed registration over; the next registration republishes it.
		if err := s.cfg.Discovery.Publish(ctx, user.ID, v.DiscoveryBucket, v.DiscoveryTag); err != nil {
			slog.WarnContext(ctx, "discovery entry not published", "err", err)
		}
	}
	return user, nil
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
		User:              store.User{ID: c.UserID, PasskeyCredentialID: cred.ID, PasskeyPublicKey: cred.PublicKey, PasskeySignCount: cred.SignCount},
		IdentityKey:       reg.IdentityKey,
		IdentityAgreement: agreementOf(reg),
		Primary:           store.Device{AuthKey: reg.AuthKey, RegistrationID: reg.RegistrationID, EncryptedName: reg.EncryptedName},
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
		return s.finishAddedPasskeyLogin(ctx, challenge, credentialID, clientDataJSON, authenticatorData, signature, reg)
	}
	count, err := s.cfg.RP.VerifyAssertion(challenge, clientDataJSON, authenticatorData, signature, u.PasskeyPublicKey, u.PasskeySignCount)
	if err != nil {
		return store.User{}, fmt.Errorf("%w: %v", ErrUnauthorized, err)
	}
	if err := s.cfg.Accounts.UpdatePasskeySignCount(ctx, u.ID, count); err != nil {
		return store.User{}, err
	}
	return s.cfg.Accounts.Register(ctx, store.Registration{
		User:              store.User{ID: u.ID, PasskeyCredentialID: u.PasskeyCredentialID, PasskeyPublicKey: u.PasskeyPublicKey, PasskeySignCount: count},
		IdentityKey:       reg.IdentityKey,
		IdentityAgreement: agreementOf(reg),
		Primary:           store.Device{AuthKey: reg.AuthKey, RegistrationID: reg.RegistrationID, EncryptedName: reg.EncryptedName},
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

// agreementOf returns the identity agreement key of an already validated registration.
func agreementOf(reg DeviceRegistration) *store.IdentityAgreement {
	a, err := reg.agreement()
	if err != nil {
		return nil
	}
	return a
}

func (s *Service) UploadKeys(ctx context.Context, p Principal, up *wire.PreKeyUpload) error {
	identity, err := s.cfg.Accounts.IdentityKey(ctx, p.UserID)
	if err != nil {
		return err
	}
	if len(up.GetIdentityKey()) != 0 && !codesEqual(up.GetIdentityKey(), identity) {
		return ErrIdentityMatch
	}
	var agreement *store.IdentityAgreement
	if len(up.GetIdentityAgreementKey()) != 0 || len(up.GetIdentityAgreementSignature()) != 0 {
		// The signature proves possession of the account identity key (shared by linked devices), so any device
		// of the account may (re-)publish it.
		if agreement, err = verifyAgreement(identity, up.GetIdentityAgreementKey(), up.GetIdentityAgreementSignature()); err != nil {
			return err
		}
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
	if agreement != nil {
		if err := s.cfg.Accounts.SetIdentityAgreement(ctx, p.UserID, *agreement); err != nil {
			return err
		}
	}
	return s.cfg.Keys.PutPreKeys(ctx, p.UserID, p.DeviceID, out)
}

// SetPushEndpoint stores (nil: clears) the calling device's push wake-up address.
func (s *Service) SetPushEndpoint(ctx context.Context, p Principal, e *store.PushEndpoint) error {
	if e != nil {
		if e.Kind != store.PushFCM && e.Kind != store.PushUnifiedPush {
			return fmt.Errorf("%w: unknown push kind", ErrInvalid)
		}
		if e.Address == "" || len(e.Address) > maxPushAddress {
			return fmt.Errorf("%w: push address", ErrInvalid)
		}
		if e.Kind == store.PushUnifiedPush && !strings.HasPrefix(e.Address, "https://") {
			return fmt.Errorf("%w: UnifiedPush endpoints must be https URLs", ErrInvalid)
		}
	}
	return s.cfg.Accounts.SetPushEndpoint(ctx, p.UserID, p.DeviceID, e)
}

func bundleToWire(b store.Bundle) *wire.PreKeyBundle {
	w := &wire.PreKeyBundle{
		UserId:         b.UserID.Bytes(),
		DeviceId:       uint32(b.DeviceID),
		RegistrationId: b.RegistrationID,
		IdentityKey:    b.IdentityKey,
		SignedPrekey:   &wire.SignedPreKey{KeyId: b.SignedPreKey.KeyID, PublicKey: b.SignedPreKey.PublicKey, Signature: b.SignedPreKey.Signature},
	}
	if a := b.IdentityAgreement; a != nil {
		w.IdentityAgreementKey, w.IdentityAgreementSignature = a.Key, a.Signature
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
