package auth

import (
	"context"
	"encoding/base64"
	"errors"
	"io"
	"net/http"
	"strconv"
	"strings"
	"time"

	"github.com/aether/backend/internal/httpx"
	"github.com/aether/backend/internal/store"
	"github.com/aether/backend/internal/ulid"
	"github.com/aether/backend/internal/wire"
)

type principalKey struct{}

// WithPrincipal stores an authenticated principal in ctx.
func WithPrincipal(ctx context.Context, p Principal) context.Context {
	return context.WithValue(ctx, principalKey{}, p)
}

// PrincipalFrom returns the authenticated principal set by Middleware.
func PrincipalFrom(ctx context.Context) (Principal, bool) {
	p, ok := ctx.Value(principalKey{}).(Principal)
	return p, ok
}

// BearerToken extracts the token from "Authorization: Bearer …" (or the access_token query parameter, which
// WebSocket clients without header control use).
func BearerToken(r *http.Request) string {
	if h := r.Header.Get("Authorization"); len(h) > 7 && strings.EqualFold(h[:7], "bearer ") {
		return strings.TrimSpace(h[7:])
	}
	return r.URL.Query().Get("access_token")
}

// Middleware rejects requests without a valid access token.
func (s *Service) Middleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		p, err := s.Authenticate(r.Context(), BearerToken(r))
		if err != nil {
			w.Header().Set("WWW-Authenticate", `Bearer realm="aether"`)
			httpx.WriteError(w, http.StatusUnauthorized, "unauthorized", "missing or invalid access token")
			return
		}
		next.ServeHTTP(w, r.WithContext(WithPrincipal(r.Context(), p)))
	})
}

// WriteServiceError maps service/store errors to HTTP responses.
func WriteServiceError(w http.ResponseWriter, err error) {
	switch {
	case errors.Is(err, ErrBadPhone), errors.Is(err, ErrInvalid), errors.Is(err, store.ErrInvalidInput):
		httpx.WriteError(w, http.StatusBadRequest, "invalid", err.Error())
	case errors.Is(err, ErrBadCode):
		httpx.WriteError(w, http.StatusUnauthorized, "bad_code", "wrong or expired code")
	case errors.Is(err, ErrUnauthorized), errors.Is(err, ErrBadSignature):
		httpx.WriteError(w, http.StatusUnauthorized, "unauthorized", "authentication failed")
	case errors.Is(err, ErrIdentityMatch):
		httpx.WriteError(w, http.StatusConflict, "identity_mismatch", err.Error())
	case errors.Is(err, ErrRegistrationLocked):
		httpx.WriteError(w, http.StatusLocked, "registration_locked", "two-step verification PIN required")
	case errors.Is(err, ErrForbidden):
		httpx.WriteError(w, http.StatusForbidden, "forbidden", "not allowed for this device")
	case errors.Is(err, ErrTooManyAttempts), errors.Is(err, ErrRateLimited):
		httpx.WriteError(w, http.StatusTooManyRequests, "rate_limited", err.Error())
	case errors.Is(err, ErrOTPUnavailable):
		httpx.WriteError(w, http.StatusServiceUnavailable, "otp_unavailable", err.Error())
	case errors.Is(err, store.ErrNotFound):
		httpx.WriteError(w, http.StatusNotFound, "not_found", "not found")
	case errors.Is(err, store.ErrConflict):
		httpx.WriteError(w, http.StatusConflict, "conflict", "already exists")
	case errors.Is(err, store.ErrDeviceLimit):
		httpx.WriteError(w, http.StatusConflict, "device_limit", "at most 5 companion devices")
	default:
		httpx.WriteError(w, http.StatusInternalServerError, "internal", "internal error")
	}
}

type registrationBody struct {
	IdentityKey                httpx.Bytes `json:"identity_key"`
	IdentityAgreementKey       httpx.Bytes `json:"identity_agreement_key,omitempty"`
	IdentityAgreementSignature httpx.Bytes `json:"identity_agreement_signature,omitempty"`
	AuthKey                    httpx.Bytes `json:"auth_key"`
	RegistrationID             uint32      `json:"registration_id"`
	EncryptedName              httpx.Bytes `json:"encrypted_name,omitempty"`
}

func (b registrationBody) reg() DeviceRegistration {
	return DeviceRegistration{
		IdentityKey: b.IdentityKey, IdentityAgreementKey: b.IdentityAgreementKey, IdentityAgreementSignature: b.IdentityAgreementSignature,
		AuthKey: b.AuthKey, RegistrationID: b.RegistrationID, EncryptedName: b.EncryptedName,
	}
}

type registeredResponse struct {
	UserID   string `json:"user_id"`
	DeviceID uint8  `json:"device_id"`
}

type deviceResponse struct {
	DeviceID       uint8       `json:"device_id"`
	RegistrationID uint32      `json:"registration_id"`
	EncryptedName  httpx.Bytes `json:"encrypted_name,omitempty"`
	CreatedAt      time.Time   `json:"created_at"`
	LastSeenAt     time.Time   `json:"last_seen_at"`
}

func b64url(b []byte) string { return base64.RawURLEncoding.EncodeToString(b) }

// Routes registers the auth, device and key endpoints on mux.
func (s *Service) Routes(mux *http.ServeMux) {
	authed := func(h http.HandlerFunc) http.Handler { return s.Middleware(h) }
	s.accountRoutes(mux, authed)
	s.deletionRoutes(mux, authed)

	mux.HandleFunc("POST /v1/auth/phone/start", func(w http.ResponseWriter, r *http.Request) {
		var body struct {
			Phone string `json:"phone"`
		}
		if err := httpx.DecodeJSON(w, r, &body); err != nil {
			httpx.WriteError(w, http.StatusBadRequest, "invalid", err.Error())
			return
		}
		id, ttl, err := s.StartPhone(r.Context(), body.Phone)
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusOK, map[string]any{"session_id": id.String(), "expires_in": int(ttl.Seconds())})
	})

	mux.HandleFunc("POST /v1/auth/phone/verify", func(w http.ResponseWriter, r *http.Request) {
		var body struct {
			SessionID        string      `json:"session_id"`
			Code             string      `json:"code"`
			RegistrationLock httpx.Bytes `json:"registration_lock,omitempty"`
			registrationBody
		}
		if err := httpx.DecodeJSON(w, r, &body); err != nil {
			httpx.WriteError(w, http.StatusBadRequest, "invalid", err.Error())
			return
		}
		sid, err := ulid.Parse(body.SessionID)
		if err != nil {
			WriteServiceError(w, ErrBadCode)
			return
		}
		u, err := s.VerifyPhone(r.Context(), sid, body.Code, body.reg(), body.RegistrationLock)
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusOK, registeredResponse{UserID: u.ID.String(), DeviceID: store.PrimaryDevice})
	})

	mux.HandleFunc("POST /v1/auth/passkey/register/start", func(w http.ResponseWriter, r *http.Request) {
		c, err := s.StartPasskeyRegistration(r.Context())
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusOK, map[string]any{
			"challenge": b64url(c.Challenge), "rp_id": c.RPID, "user_id": c.UserID.String(), "user_handle": b64url(c.UserID[:]),
		})
	})

	mux.HandleFunc("POST /v1/auth/passkey/register/finish", func(w http.ResponseWriter, r *http.Request) {
		var body struct {
			Challenge         httpx.Bytes `json:"challenge"`
			CredentialID      httpx.Bytes `json:"credential_id"`
			ClientDataJSON    httpx.Bytes `json:"client_data_json"`
			AttestationObject httpx.Bytes `json:"attestation_object"`
			registrationBody
		}
		if err := httpx.DecodeJSON(w, r, &body); err != nil {
			httpx.WriteError(w, http.StatusBadRequest, "invalid", err.Error())
			return
		}
		u, err := s.FinishPasskeyRegistration(r.Context(), body.Challenge, body.ClientDataJSON, body.AttestationObject, body.CredentialID, body.reg())
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusOK, registeredResponse{UserID: u.ID.String(), DeviceID: store.PrimaryDevice})
	})

	mux.HandleFunc("POST /v1/auth/passkey/login/start", func(w http.ResponseWriter, r *http.Request) {
		c, err := s.StartPasskeyLogin(r.Context())
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusOK, map[string]any{"challenge": b64url(c.Challenge), "rp_id": c.RPID})
	})

	mux.HandleFunc("POST /v1/auth/passkey/login/finish", func(w http.ResponseWriter, r *http.Request) {
		var body struct {
			Challenge         httpx.Bytes `json:"challenge"`
			CredentialID      httpx.Bytes `json:"credential_id"`
			ClientDataJSON    httpx.Bytes `json:"client_data_json"`
			AuthenticatorData httpx.Bytes `json:"authenticator_data"`
			Signature         httpx.Bytes `json:"signature"`
			registrationBody
		}
		if err := httpx.DecodeJSON(w, r, &body); err != nil {
			httpx.WriteError(w, http.StatusBadRequest, "invalid", err.Error())
			return
		}
		u, err := s.FinishPasskeyLogin(r.Context(), body.Challenge, body.CredentialID, body.ClientDataJSON, body.AuthenticatorData, body.Signature, body.reg())
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusOK, registeredResponse{UserID: u.ID.String(), DeviceID: store.PrimaryDevice})
	})

	type deviceRef struct {
		UserID   string `json:"user_id"`
		DeviceID uint8  `json:"device_id"`
	}
	mux.HandleFunc("POST /v1/auth/challenge", func(w http.ResponseWriter, r *http.Request) {
		var body deviceRef
		if err := httpx.DecodeJSON(w, r, &body); err != nil {
			httpx.WriteError(w, http.StatusBadRequest, "invalid", err.Error())
			return
		}
		uid, err := ulid.Parse(body.UserID)
		if err != nil {
			WriteServiceError(w, ErrUnauthorized)
			return
		}
		n, ttl, err := s.DeviceChallenge(r.Context(), uid, body.DeviceID)
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusOK, map[string]any{"nonce": httpx.Bytes(n), "expires_in": int(ttl.Seconds())})
	})

	mux.HandleFunc("POST /v1/auth/token", func(w http.ResponseWriter, r *http.Request) {
		var body struct {
			deviceRef
			Nonce     httpx.Bytes `json:"nonce"`
			Signature httpx.Bytes `json:"signature"`
		}
		if err := httpx.DecodeJSON(w, r, &body); err != nil {
			httpx.WriteError(w, http.StatusBadRequest, "invalid", err.Error())
			return
		}
		uid, err := ulid.Parse(body.UserID)
		if err != nil {
			WriteServiceError(w, ErrUnauthorized)
			return
		}
		tok, ttl, err := s.IssueToken(r.Context(), uid, body.DeviceID, body.Nonce, body.Signature)
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusOK, map[string]any{"access_token": tok, "token_type": "Bearer", "expires_in": int(ttl.Seconds())})
	})

	mux.Handle("GET /v1/devices", authed(func(w http.ResponseWriter, r *http.Request) {
		p, _ := PrincipalFrom(r.Context())
		devs, err := s.ListDevices(r.Context(), p)
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		out := make([]deviceResponse, 0, len(devs))
		for _, d := range devs {
			out = append(out, deviceResponse{DeviceID: d.DeviceID, RegistrationID: d.RegistrationID, EncryptedName: d.EncryptedName, CreatedAt: d.CreatedAt, LastSeenAt: d.LastSeenAt})
		}
		httpx.WriteJSON(w, http.StatusOK, map[string]any{"devices": out})
	}))

	mux.Handle("POST /v1/devices", authed(func(w http.ResponseWriter, r *http.Request) {
		p, _ := PrincipalFrom(r.Context())
		var body registrationBody
		if err := httpx.DecodeJSON(w, r, &body); err != nil {
			httpx.WriteError(w, http.StatusBadRequest, "invalid", err.Error())
			return
		}
		d, err := s.LinkDevice(r.Context(), p, body.reg())
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusCreated, registeredResponse{UserID: p.UserID.String(), DeviceID: d.DeviceID})
	}))

	mux.Handle("DELETE /v1/devices/{device}", authed(func(w http.ResponseWriter, r *http.Request) {
		p, _ := PrincipalFrom(r.Context())
		dev, err := strconv.ParseUint(r.PathValue("device"), 10, 8)
		if err != nil {
			WriteServiceError(w, ErrInvalid)
			return
		}
		if err := s.RemoveDevice(r.Context(), p, uint8(dev)); err != nil {
			WriteServiceError(w, err)
			return
		}
		w.WriteHeader(http.StatusNoContent)
	}))

	mux.Handle("POST /v1/devices/link-code", authed(func(w http.ResponseWriter, r *http.Request) {
		p, _ := PrincipalFrom(r.Context())
		code, ttl, err := s.MintLinkCode(r.Context(), p)
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusOK, map[string]any{"code": httpx.Bytes(code), "expires_in": int(ttl.Seconds())})
	}))

	mux.Handle("PUT /v1/provisioning/{id}", authed(func(w http.ResponseWriter, r *http.Request) {
		p, _ := PrincipalFrom(r.Context())
		id, err := base64.RawURLEncoding.DecodeString(r.PathValue("id"))
		if err != nil {
			WriteServiceError(w, ErrInvalid)
			return
		}
		var body struct {
			Envelope httpx.Bytes `json:"envelope"`
		}
		if err := httpx.DecodeJSON(w, r, &body); err != nil {
			httpx.WriteError(w, http.StatusBadRequest, "invalid", err.Error())
			return
		}
		if err := s.PutProvisioning(r.Context(), p, id, body.Envelope); err != nil {
			WriteServiceError(w, err)
			return
		}
		w.WriteHeader(http.StatusNoContent)
	}))

	mux.HandleFunc("GET /v1/provisioning/{id}", func(w http.ResponseWriter, r *http.Request) {
		id, err := base64.RawURLEncoding.DecodeString(r.PathValue("id"))
		if err != nil {
			WriteServiceError(w, ErrInvalid)
			return
		}
		envelope, err := s.TakeProvisioning(r.Context(), id)
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusOK, map[string]any{"envelope": httpx.Bytes(envelope)})
	})

	mux.HandleFunc("POST /v1/devices/link", func(w http.ResponseWriter, r *http.Request) {
		var body struct {
			registrationBody
			Code httpx.Bytes `json:"code"`
		}
		if err := httpx.DecodeJSON(w, r, &body); err != nil {
			httpx.WriteError(w, http.StatusBadRequest, "invalid", err.Error())
			return
		}
		d, err := s.LinkWithCode(r.Context(), body.Code, body.reg())
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusCreated, registeredResponse{UserID: d.UserID.String(), DeviceID: d.DeviceID})
	})

	historyAddress := func(r *http.Request) ([]byte, int, error) {
		transfer, err := base64.RawURLEncoding.DecodeString(r.PathValue("transfer"))
		if err != nil {
			return nil, 0, ErrInvalid
		}
		index := -1
		if v := r.PathValue("index"); v != "manifest" && v != "" {
			if index, err = strconv.Atoi(v); err != nil {
				return nil, 0, ErrInvalid
			}
		}
		return transfer, index, nil
	}

	mux.Handle("PUT /v1/history/{transfer}/{index}", authed(func(w http.ResponseWriter, r *http.Request) {
		p, _ := PrincipalFrom(r.Context())
		transfer, index, err := historyAddress(r)
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		data, err := io.ReadAll(io.LimitReader(r.Body, maxHistoryChunk+1))
		if err != nil {
			WriteServiceError(w, ErrInvalid)
			return
		}
		if err := s.PutHistoryChunk(r.Context(), p, transfer, index, data); err != nil {
			WriteServiceError(w, err)
			return
		}
		w.WriteHeader(http.StatusNoContent)
	}))

	mux.Handle("GET /v1/history/{transfer}/{index}", authed(func(w http.ResponseWriter, r *http.Request) {
		p, _ := PrincipalFrom(r.Context())
		transfer, index, err := historyAddress(r)
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		data, err := s.GetHistoryChunk(r.Context(), p, transfer, index)
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		w.Header().Set("Content-Type", "application/octet-stream")
		_, _ = w.Write(data)
	}))

	mux.Handle("DELETE /v1/history/{transfer}", authed(func(w http.ResponseWriter, r *http.Request) {
		p, _ := PrincipalFrom(r.Context())
		transfer, _, err := historyAddress(r)
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		if err := s.DeleteHistory(r.Context(), p, transfer); err != nil {
			WriteServiceError(w, err)
			return
		}
		w.WriteHeader(http.StatusNoContent)
	}))

	mux.Handle("PUT /v1/devices/self/push", authed(func(w http.ResponseWriter, r *http.Request) {
		p, _ := PrincipalFrom(r.Context())
		var body struct {
			Kind    string `json:"kind"`
			Address string `json:"address"`
		}
		if err := httpx.DecodeJSON(w, r, &body); err != nil {
			httpx.WriteError(w, http.StatusBadRequest, "invalid", err.Error())
			return
		}
		if err := s.SetPushEndpoint(r.Context(), p, &store.PushEndpoint{Kind: store.PushKind(body.Kind), Address: body.Address}); err != nil {
			WriteServiceError(w, err)
			return
		}
		w.WriteHeader(http.StatusNoContent)
	}))

	mux.Handle("DELETE /v1/devices/self/push", authed(func(w http.ResponseWriter, r *http.Request) {
		p, _ := PrincipalFrom(r.Context())
		if err := s.SetPushEndpoint(r.Context(), p, nil); err != nil {
			WriteServiceError(w, err)
			return
		}
		w.WriteHeader(http.StatusNoContent)
	}))

	mux.Handle("PUT /v1/keys", authed(func(w http.ResponseWriter, r *http.Request) {
		p, _ := PrincipalFrom(r.Context())
		var up wire.PreKeyUpload
		if err := httpx.ReadProto(w, r, 1<<20, &up); err != nil {
			httpx.WriteError(w, http.StatusBadRequest, "invalid", "malformed PreKeyUpload")
			return
		}
		if err := s.UploadKeys(r.Context(), p, &up); err != nil {
			WriteServiceError(w, err)
			return
		}
		w.WriteHeader(http.StatusNoContent)
	}))

	mux.Handle("GET /v1/keys/count", authed(func(w http.ResponseWriter, r *http.Request) {
		p, _ := PrincipalFrom(r.Context())
		c, err := s.KeyCounts(r.Context(), p)
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusOK, map[string]int{"one_time": c.OneTime, "pq": c.PQ})
	}))

	mux.Handle("GET /v1/keys/{user}/{device}", authed(func(w http.ResponseWriter, r *http.Request) {
		uid, err := ulid.Parse(r.PathValue("user"))
		if err != nil {
			WriteServiceError(w, store.ErrNotFound)
			return
		}
		if r.PathValue("device") == "*" {
			all, err := s.FetchAllBundles(r.Context(), uid)
			if err != nil {
				WriteServiceError(w, err)
				return
			}
			httpx.WriteProto(w, http.StatusOK, all)
			return
		}
		dev, err := strconv.ParseUint(r.PathValue("device"), 10, 8)
		if err != nil || dev == 0 {
			WriteServiceError(w, ErrInvalid)
			return
		}
		b, err := s.FetchBundle(r.Context(), uid, uint8(dev))
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		httpx.WriteProto(w, http.StatusOK, b)
	}))
}
