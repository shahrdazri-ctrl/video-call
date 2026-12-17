package auth

import (
	"context"
	"errors"
	"fmt"
	"time"

	"github.com/aether/backend/internal/store"
)

// Phase 164 — companion linking. The primary scans the companion's QR code, mints a one-time link code, seals a
// provisioning envelope (account identity + link code) to the companion's ephemeral key and parks it here; the
// companion takes the envelope once, opens it locally and registers itself with the code. The gateway only ever
// sees ciphertext and a random code.
const (
	linkTTL             = 10 * time.Minute
	provisioningIDBytes = 16
	maxEnvelopeBytes    = 16 * 1024
)

// MintLinkCode issues a single-use code that lets exactly one companion join the caller's account.
func (s *Service) MintLinkCode(ctx context.Context, p Principal) ([]byte, time.Duration, error) {
	if p.DeviceID != store.PrimaryDevice {
		return nil, 0, ErrForbidden
	}
	n, err := nonce()
	if err != nil {
		return nil, 0, err
	}
	err = s.cfg.Accounts.PutChallenge(ctx, store.Challenge{Nonce: n, Purpose: store.PurposeLink, UserID: p.UserID, ExpiresAt: s.cfg.Now().Add(linkTTL)})
	return n, linkTTL, err
}

// PutProvisioning parks the primary's sealed envelope for the companion that showed provisioning id [id].
func (s *Service) PutProvisioning(ctx context.Context, p Principal, id, envelope []byte) error {
	if p.DeviceID != store.PrimaryDevice {
		return ErrForbidden
	}
	if len(id) != provisioningIDBytes || len(envelope) == 0 || len(envelope) > maxEnvelopeBytes {
		return fmt.Errorf("%w: provisioning envelope", ErrInvalid)
	}
	return s.cfg.Accounts.PutProvisioning(ctx, id, envelope, s.cfg.Now().Add(linkTTL))
}

// TakeProvisioning hands the envelope to the companion (anonymous: the 128-bit id is the capability).
func (s *Service) TakeProvisioning(ctx context.Context, id []byte) ([]byte, error) {
	if len(id) != provisioningIDBytes {
		return nil, ErrInvalid
	}
	return s.cfg.Accounts.TakeProvisioning(ctx, id, s.cfg.Now())
}

// LinkWithCode registers a companion device on the account that minted [code] (single use).
func (s *Service) LinkWithCode(ctx context.Context, code []byte, reg DeviceRegistration) (store.Device, error) {
	if err := reg.validate(false); err != nil {
		return store.Device{}, err
	}
	c, err := s.cfg.Accounts.TakeChallenge(ctx, code, s.cfg.Now())
	if errors.Is(err, store.ErrNotFound) || (err == nil && c.Purpose != store.PurposeLink) {
		return store.Device{}, ErrUnauthorized
	}
	if err != nil {
		return store.Device{}, err
	}
	if len(reg.IdentityKey) != 0 {
		identity, err := s.cfg.Accounts.IdentityKey(ctx, c.UserID)
		if err != nil {
			return store.Device{}, err
		}
		if !codesEqual(identity, reg.IdentityKey) {
			return store.Device{}, ErrIdentityMatch
		}
	}
	return s.cfg.Accounts.AddDevice(ctx, store.Device{UserID: c.UserID, AuthKey: reg.AuthKey, RegistrationID: reg.RegistrationID, EncryptedName: reg.EncryptedName})
}
