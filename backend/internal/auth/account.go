package auth

import (
	"context"
	"crypto/sha256"
	"crypto/subtle"
	"errors"
	"fmt"
	"net/http"
	"time"

	"github.com/aether/backend/internal/httpx"
	"github.com/aether/backend/internal/store"
)

// ErrRegistrationLocked is returned when a phone re-registration targets an account protected by Two-Step
// Verification and the request does not carry the matching registration-lock token.
var ErrRegistrationLocked = errors.New("auth: account is protected by a registration lock")

// registrationLockTokenSize is the size of the client's Two-Step Verification token (derived from the PIN).
const registrationLockTokenSize = 32

func lockHash(token []byte) []byte {
	h := sha256.Sum256(token)
	return h[:]
}

// SetRegistrationLock stores the SHA-256 of token as the account's registration lock, or clears it when token is
// nil. Only the primary device may change it.
func (s *Service) SetRegistrationLock(ctx context.Context, p Principal, token []byte) error {
	if p.DeviceID != store.PrimaryDevice {
		return ErrForbidden
	}
	if token == nil {
		return s.cfg.Accounts.SetRegistrationLock(ctx, p.UserID, nil)
	}
	if len(token) != registrationLockTokenSize {
		return ErrInvalid
	}
	return s.cfg.Accounts.SetRegistrationLock(ctx, p.UserID, lockHash(token))
}

// checkRegistrationLock enforces the lock of an existing account with phoneHash. A brand-new number passes.
func (s *Service) checkRegistrationLock(ctx context.Context, phoneHash, token []byte) error {
	u, err := s.cfg.Accounts.UserByPhoneHash(ctx, phoneHash)
	if errors.Is(err, store.ErrNotFound) {
		return nil
	}
	if err != nil {
		return err
	}
	if len(u.RegistrationLock) == 0 {
		return nil
	}
	if len(token) != registrationLockTokenSize || subtle.ConstantTimeCompare(lockHash(token), u.RegistrationLock) != 1 {
		return ErrRegistrationLocked
	}
	return nil
}

// StartPasskeyAdd issues a creation challenge for adding a passkey to the authenticated account.
func (s *Service) StartPasskeyAdd(ctx context.Context, p Principal) (PasskeyChallenge, error) {
	if p.DeviceID != store.PrimaryDevice {
		return PasskeyChallenge{}, ErrForbidden
	}
	n, err := nonce()
	if err != nil {
		return PasskeyChallenge{}, err
	}
	err = s.cfg.Accounts.PutChallenge(ctx, store.Challenge{Nonce: n, Purpose: store.PurposePasskeyAdd, UserID: p.UserID, ExpiresAt: s.cfg.Now().Add(challengeTTL)})
	return PasskeyChallenge{Challenge: n, RPID: s.cfg.RP.ID, UserID: p.UserID}, err
}

// FinishPasskeyAdd verifies the attestation and stores the credential as an additional account passkey.
func (s *Service) FinishPasskeyAdd(ctx context.Context, p Principal, challenge, clientDataJSON, attestationObject, credentialID []byte) (store.AccountPasskey, error) {
	c, err := s.cfg.Accounts.TakeChallenge(ctx, challenge, s.cfg.Now())
	if err != nil || c.Purpose != store.PurposePasskeyAdd || c.UserID != p.UserID {
		return store.AccountPasskey{}, ErrUnauthorized
	}
	cred, err := s.cfg.RP.VerifyRegistration(challenge, clientDataJSON, attestationObject, credentialID)
	if err != nil {
		return store.AccountPasskey{}, fmt.Errorf("%w: %v", ErrUnauthorized, err)
	}
	pk := store.AccountPasskey{UserID: p.UserID, CredentialID: cred.ID, PublicKey: cred.PublicKey, SignCount: cred.SignCount, CreatedAt: s.cfg.Now()}
	if err := s.cfg.Accounts.AddPasskey(ctx, pk); err != nil {
		return store.AccountPasskey{}, err
	}
	return pk, nil
}

// ListPasskeys returns the passkeys added to the caller's account.
func (s *Service) ListPasskeys(ctx context.Context, p Principal) ([]store.AccountPasskey, error) {
	return s.cfg.Accounts.ListPasskeys(ctx, p.UserID)
}

// RemovePasskey revokes an added passkey. Only the primary device may revoke.
func (s *Service) RemovePasskey(ctx context.Context, p Principal, credentialID []byte) error {
	if p.DeviceID != store.PrimaryDevice {
		return ErrForbidden
	}
	return s.cfg.Accounts.RemovePasskey(ctx, p.UserID, credentialID)
}

type passkeyResponse struct {
	CredentialID httpx.Bytes `json:"credential_id"`
	CreatedAt    time.Time   `json:"created_at"`
	LastUsedAt   *time.Time  `json:"last_used_at,omitempty"`
}

func (s *Service) accountRoutes(mux *http.ServeMux, authed func(http.HandlerFunc) http.Handler) {
	mux.Handle("PUT /v1/account/registration-lock", authed(func(w http.ResponseWriter, r *http.Request) {
		p, _ := PrincipalFrom(r.Context())
		var body struct {
			Token httpx.Bytes `json:"token"`
		}
		if err := httpx.DecodeJSON(w, r, &body); err != nil {
			httpx.WriteError(w, http.StatusBadRequest, "invalid", err.Error())
			return
		}
		if len(body.Token) == 0 {
			WriteServiceError(w, ErrInvalid)
			return
		}
		if err := s.SetRegistrationLock(r.Context(), p, body.Token); err != nil {
			WriteServiceError(w, err)
			return
		}
		w.WriteHeader(http.StatusNoContent)
	}))

	mux.Handle("DELETE /v1/account/registration-lock", authed(func(w http.ResponseWriter, r *http.Request) {
		p, _ := PrincipalFrom(r.Context())
		if err := s.SetRegistrationLock(r.Context(), p, nil); err != nil {
			WriteServiceError(w, err)
			return
		}
		w.WriteHeader(http.StatusNoContent)
	}))

	mux.Handle("POST /v1/account/passkeys/start", authed(func(w http.ResponseWriter, r *http.Request) {
		p, _ := PrincipalFrom(r.Context())
		c, err := s.StartPasskeyAdd(r.Context(), p)
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusOK, map[string]any{
			"challenge": b64url(c.Challenge), "rp_id": c.RPID, "user_id": c.UserID.String(), "user_handle": b64url(c.UserID[:]),
		})
	}))

	mux.Handle("POST /v1/account/passkeys/finish", authed(func(w http.ResponseWriter, r *http.Request) {
		p, _ := PrincipalFrom(r.Context())
		var body struct {
			Challenge         httpx.Bytes `json:"challenge"`
			CredentialID      httpx.Bytes `json:"credential_id"`
			ClientDataJSON    httpx.Bytes `json:"client_data_json"`
			AttestationObject httpx.Bytes `json:"attestation_object"`
		}
		if err := httpx.DecodeJSON(w, r, &body); err != nil {
			httpx.WriteError(w, http.StatusBadRequest, "invalid", err.Error())
			return
		}
		pk, err := s.FinishPasskeyAdd(r.Context(), p, body.Challenge, body.ClientDataJSON, body.AttestationObject, body.CredentialID)
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusCreated, passkeyResponse{CredentialID: pk.CredentialID, CreatedAt: pk.CreatedAt})
	}))

	mux.Handle("GET /v1/account/passkeys", authed(func(w http.ResponseWriter, r *http.Request) {
		p, _ := PrincipalFrom(r.Context())
		list, err := s.ListPasskeys(r.Context(), p)
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		out := make([]passkeyResponse, 0, len(list))
		for _, pk := range list {
			out = append(out, passkeyResponse{CredentialID: pk.CredentialID, CreatedAt: pk.CreatedAt, LastUsedAt: pk.LastUsedAt})
		}
		httpx.WriteJSON(w, http.StatusOK, map[string]any{"passkeys": out})
	}))

	mux.Handle("DELETE /v1/account/passkeys/{credential}", authed(func(w http.ResponseWriter, r *http.Request) {
		p, _ := PrincipalFrom(r.Context())
		cred, err := httpx.DecodeBase64(r.PathValue("credential"))
		if err != nil || len(cred) == 0 {
			WriteServiceError(w, ErrInvalid)
			return
		}
		if err := s.RemovePasskey(r.Context(), p, cred); err != nil {
			WriteServiceError(w, err)
			return
		}
		w.WriteHeader(http.StatusNoContent)
	}))
}

// finishAddedPasskeyLogin recovers an account with one of its added passkeys (not the registration passkey).
func (s *Service) finishAddedPasskeyLogin(ctx context.Context, challenge, credentialID, clientDataJSON, authenticatorData, signature []byte, reg DeviceRegistration) (store.User, error) {
	pk, err := s.cfg.Accounts.PasskeyByCredential(ctx, credentialID)
	if err != nil {
		return store.User{}, ErrUnauthorized
	}
	count, err := s.cfg.RP.VerifyAssertion(challenge, clientDataJSON, authenticatorData, signature, pk.PublicKey, pk.SignCount)
	if err != nil {
		return store.User{}, fmt.Errorf("%w: %v", ErrUnauthorized, err)
	}
	if err := s.cfg.Accounts.TouchPasskey(ctx, pk.UserID, credentialID, count, s.cfg.Now()); err != nil {
		return store.User{}, err
	}
	u, err := s.cfg.Accounts.GetUser(ctx, pk.UserID)
	if err != nil {
		return store.User{}, err
	}
	return s.cfg.Accounts.Register(ctx, store.Registration{
		User:              u,
		IdentityKey:       reg.IdentityKey,
		IdentityAgreement: agreementOf(reg),
		Primary:           store.Device{AuthKey: reg.AuthKey, RegistrationID: reg.RegistrationID, EncryptedName: reg.EncryptedName},
	})
}
