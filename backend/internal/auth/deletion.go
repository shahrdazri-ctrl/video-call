package auth

import (
	"context"
	"crypto/ed25519"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/hex"
	"errors"
	"log/slog"
	"time"

	"github.com/aether/backend/internal/store"
	"github.com/aether/backend/internal/ulid"
)

// Account deletion (gap G18): Google Play requires both an in-app and a web path.
//
// Proof of freshness. A bearer token alone never deletes an account, because a token can leak (logs, a proxy, a
// stolen backup) and lives for the whole access TTL. Instead:
//
//   - In the app, the primary device fetches a single-use challenge (POST /v1/account/delete/challenge, two-minute
//     lifetime, bound to the account and device) and signs AccountDeletionMessage with its device auth key, which
//     never leaves the device. When the account has a registration lock (Two-Step Verification), the request must
//     also carry the lock token derived from the PIN, so a thief holding an unlocked phone still needs the PIN.
//   - On the web, the user re-verifies the phone number with a one-time code bound to the deletion purpose (a
//     registration code cannot confirm a deletion and the other way round), plus the lock token when one is set.
//
// Deleting removes the account's object-store data first (backup namespace, uploaded media), then the users row in
// one transaction (every per-user table cascades, see migrations 0001-0009), then ends live relay sessions. An
// audit row (random account id, channel, time) is kept so retries are idempotent; nothing personal survives.

// deletionDomain separates deletion signatures from every other use of the device auth key.
var deletionDomain = []byte("AETHER-DELETE-V1")

// AccountDeletionMessage is what the primary device signs to delete its account:
// domain || nonce || user id || device id.
func AccountDeletionMessage(nonce []byte, user ulid.ID, device uint8) []byte {
	m := make([]byte, 0, len(deletionDomain)+len(nonce)+17)
	m = append(m, deletionDomain...)
	m = append(m, nonce...)
	m = append(m, user[:]...)
	return append(m, device)
}

// AccountPurger removes what an account owns outside the account store (object storage). It runs before the
// account rows are deleted, so a failure leaves the account in place for a retry, and again on a retried request.
type AccountPurger interface {
	PurgeAccount(ctx context.Context, user ulid.ID) (int, error)
}

// SessionRevoker ends the live realtime sessions of a deleted account's devices on every gateway replica.
type SessionRevoker interface {
	RevokeSessions(ctx context.Context, user ulid.ID, devices []uint8) error
}

type deletionHooks struct {
	revoker SessionRevoker
	purgers []AccountPurger
}

// SetDeletionHooks installs the object-store purgers and the relay session revoker. Call it before serving.
func (s *Service) SetDeletionHooks(revoker SessionRevoker, purgers ...AccountPurger) {
	s.deletion = deletionHooks{revoker: revoker, purgers: purgers}
}

// StartAccountDeletion issues the single-use challenge the primary device signs to delete the account.
func (s *Service) StartAccountDeletion(ctx context.Context, p Principal) ([]byte, time.Duration, error) {
	if p.DeviceID != store.PrimaryDevice {
		return nil, 0, ErrForbidden
	}
	n, err := nonce()
	if err != nil {
		return nil, 0, err
	}
	err = s.cfg.Accounts.PutChallenge(ctx, store.Challenge{
		Nonce: n, Purpose: store.PurposeAccountDelete, UserID: p.UserID, DeviceID: p.DeviceID, ExpiresAt: s.cfg.Now().Add(challengeTTL),
	})
	return n, challengeTTL, err
}

// DeleteAccount deletes the caller's account after checking the signed challenge and, when the account has a
// registration lock, lockToken.
func (s *Service) DeleteAccount(ctx context.Context, p Principal, challenge, signature, lockToken []byte) error {
	if p.DeviceID != store.PrimaryDevice {
		return ErrForbidden
	}
	c, err := s.cfg.Accounts.TakeChallenge(ctx, challenge, s.cfg.Now())
	if err != nil || c.Purpose != store.PurposeAccountDelete || c.UserID != p.UserID || c.DeviceID != p.DeviceID {
		return ErrUnauthorized
	}
	d, err := s.cfg.Accounts.GetDevice(ctx, p.UserID, p.DeviceID)
	if err != nil {
		return ErrUnauthorized
	}
	if len(signature) != signatureSize || !ed25519.Verify(d.AuthKey, AccountDeletionMessage(challenge, p.UserID, p.DeviceID), signature) {
		return ErrBadSignature
	}
	u, err := s.cfg.Accounts.GetUser(ctx, p.UserID)
	if err != nil {
		return err
	}
	if err := s.checkDeletionLock(u, lockToken); err != nil {
		return err
	}
	return s.deleteAccount(ctx, u.ID, store.DeletedInApp)
}

// StartWebDeletion sends a deletion code to the number. The answer never says whether an account exists.
func (s *Service) StartWebDeletion(ctx context.Context, rawPhone string) (ulid.ID, time.Duration, error) {
	return s.startVerification(ctx, rawPhone, purposeDelete)
}

// ConfirmWebDeletion checks the deletion code and deletes the number's account. A number without an account
// succeeds too, so the endpoint cannot be used to learn who is registered.
func (s *Service) ConfirmWebDeletion(ctx context.Context, sessionID ulid.ID, code string, lockToken []byte) error {
	v, err := s.checkCode(ctx, sessionID, code, purposeDelete)
	if err != nil {
		return err
	}
	u, err := s.cfg.Accounts.UserByPhoneHash(ctx, v.PhoneHash)
	if errors.Is(err, store.ErrNotFound) {
		return nil
	}
	if err != nil {
		return err
	}
	if err := s.checkDeletionLock(u, lockToken); err != nil {
		return err
	}
	return s.deleteAccount(ctx, u.ID, store.DeletedOnWeb)
}

// alreadyDeleted reports whether token is a validly signed, unexpired token of an account that has since been
// deleted, i.e. a retried deletion request. The object-store purge is re-run so a retry also finishes it.
func (s *Service) alreadyDeleted(ctx context.Context, token string) bool {
	p, _, err := s.cfg.Tokens.Verify(token)
	if err != nil {
		return false
	}
	if _, err := s.cfg.Accounts.AccountDeletion(ctx, p.UserID); err != nil {
		return false
	}
	if _, err := s.purge(ctx, p.UserID); err != nil {
		slog.WarnContext(ctx, "account deletion retry: purge incomplete", "account", auditRef(p.UserID), "err", err)
	}
	return true
}

// checkDeletionLock enforces the registration lock on a deletion; each locked account gets one attempt per
// interval, so the 6-digit PIN behind the token cannot be guessed online.
func (s *Service) checkDeletionLock(u store.User, token []byte) error {
	if len(u.RegistrationLock) == 0 {
		return nil
	}
	if !s.deleteLockRate.allow("delete:"+u.ID.String(), s.cfg.Now()) {
		return ErrRateLimited
	}
	if len(token) != registrationLockTokenSize || subtle.ConstantTimeCompare(lockHash(token), u.RegistrationLock) != 1 {
		return ErrRegistrationLocked
	}
	return nil
}

func (s *Service) purge(ctx context.Context, user ulid.ID) (int, error) {
	total := 0
	for _, p := range s.deletion.purgers {
		n, err := p.PurgeAccount(ctx, user)
		total += n
		if err != nil {
			return total, err
		}
	}
	return total, nil
}

func (s *Service) deleteAccount(ctx context.Context, user ulid.ID, channel store.DeletionChannel) error {
	devices, err := s.cfg.Accounts.ListDevices(ctx, user)
	if err != nil {
		return err
	}
	objects, err := s.purge(ctx, user)
	if err != nil {
		return err
	}
	err = s.cfg.Accounts.DeleteAccount(ctx, store.AccountDeletion{UserID: user, Channel: channel, DeletedAt: s.cfg.Now()})
	if err != nil && !errors.Is(err, store.ErrNotFound) { // ErrNotFound: a concurrent request finished first
		return err
	}
	ids := make([]uint8, 0, len(devices))
	for _, d := range devices {
		ids = append(ids, d.DeviceID)
	}
	if s.deletion.revoker != nil {
		// The rows are gone, so no new session or token can be opened; only already-open streams remain.
		if err := s.deletion.revoker.RevokeSessions(ctx, user, ids); err != nil {
			slog.WarnContext(ctx, "account deleted: live sessions not revoked", "account", auditRef(user), "err", err)
		}
	}
	slog.InfoContext(ctx, "account deleted", "account", auditRef(user), "channel", channelName(channel),
		"devices", len(ids), "objects_purged", objects)
	return nil
}

// auditRef is a stable pseudonymous reference for log lines: it correlates the entries of one deletion without
// putting the account id (or anything derived from the phone number) into logs.
func auditRef(user ulid.ID) string {
	h := sha256.Sum256(append([]byte("AETHER-AUDIT-REF-V1"), user[:]...))
	return hex.EncodeToString(h[:8])
}

func channelName(c store.DeletionChannel) string {
	if c == store.DeletedOnWeb {
		return "web"
	}
	return "app"
}
