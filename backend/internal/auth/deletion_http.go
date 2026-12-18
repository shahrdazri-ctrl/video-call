package auth

import (
	"embed"
	"net/http"

	"github.com/aether/backend/internal/httpx"
	"github.com/aether/backend/internal/ulid"
)

// web holds the static account-deletion page (Google Play's "delete on the web" requirement).
//
//go:embed web/delete.html web/delete.js web/delete.css
var web embed.FS

// deletionPageCSP allows nothing but the page's own script and stylesheet and same-origin API calls.
const deletionPageCSP = "default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; " +
	"img-src 'none'; form-action 'none'; frame-ancestors 'none'; base-uri 'none'"

func serveWebAsset(name, contentType string) http.HandlerFunc {
	return func(w http.ResponseWriter, _ *http.Request) {
		b, err := web.ReadFile("web/" + name)
		if err != nil {
			httpx.WriteError(w, http.StatusInternalServerError, "internal", "internal error")
			return
		}
		h := w.Header()
		h.Set("Content-Type", contentType)
		h.Set("Content-Security-Policy", deletionPageCSP)
		h.Set("X-Content-Type-Options", "nosniff")
		h.Set("Referrer-Policy", "no-referrer")
		h.Set("X-Frame-Options", "DENY")
		h.Set("Cache-Control", "public, max-age=300")
		_, _ = w.Write(b)
	}
}

func (s *Service) deletionRoutes(mux *http.ServeMux, authed func(http.HandlerFunc) http.Handler) {
	mux.HandleFunc("GET /account/delete", serveWebAsset("delete.html", "text/html; charset=utf-8"))
	mux.HandleFunc("GET /account/delete/delete.js", serveWebAsset("delete.js", "text/javascript; charset=utf-8"))
	mux.HandleFunc("GET /account/delete/delete.css", serveWebAsset("delete.css", "text/css; charset=utf-8"))

	mux.Handle("POST /v1/account/delete/challenge", authed(func(w http.ResponseWriter, r *http.Request) {
		p, _ := PrincipalFrom(r.Context())
		n, ttl, err := s.StartAccountDeletion(r.Context(), p)
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusOK, map[string]any{"nonce": httpx.Bytes(n), "expires_in": int(ttl.Seconds())})
	}))

	// Not wrapped in Middleware: a retry of a deletion that already succeeded carries a token whose device no
	// longer exists, and must still answer 204.
	mux.HandleFunc("DELETE /v1/account", func(w http.ResponseWriter, r *http.Request) {
		token := BearerToken(r)
		p, err := s.Authenticate(r.Context(), token)
		if err != nil {
			if s.alreadyDeleted(r.Context(), token) {
				w.WriteHeader(http.StatusNoContent)
				return
			}
			w.Header().Set("WWW-Authenticate", `Bearer realm="aether"`)
			httpx.WriteError(w, http.StatusUnauthorized, "unauthorized", "missing or invalid access token")
			return
		}
		var body struct {
			Nonce            httpx.Bytes `json:"nonce"`
			Signature        httpx.Bytes `json:"signature"`
			RegistrationLock httpx.Bytes `json:"registration_lock,omitempty"`
		}
		if err := httpx.DecodeJSON(w, r, &body); err != nil {
			httpx.WriteError(w, http.StatusBadRequest, "invalid", err.Error())
			return
		}
		if err := s.DeleteAccount(r.Context(), p, body.Nonce, body.Signature, body.RegistrationLock); err != nil {
			WriteServiceError(w, err)
			return
		}
		w.WriteHeader(http.StatusNoContent)
	})

	mux.HandleFunc("POST /v1/account/delete/web/start", func(w http.ResponseWriter, r *http.Request) {
		var body struct {
			Phone string `json:"phone"`
		}
		if err := httpx.DecodeJSON(w, r, &body); err != nil {
			httpx.WriteError(w, http.StatusBadRequest, "invalid", err.Error())
			return
		}
		id, ttl, err := s.StartWebDeletion(r.Context(), body.Phone)
		if err != nil {
			WriteServiceError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusOK, map[string]any{"session_id": id.String(), "expires_in": int(ttl.Seconds())})
	})

	mux.HandleFunc("POST /v1/account/delete/web/confirm", func(w http.ResponseWriter, r *http.Request) {
		var body struct {
			SessionID        string      `json:"session_id"`
			Code             string      `json:"code"`
			RegistrationLock httpx.Bytes `json:"registration_lock,omitempty"`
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
		if err := s.ConfirmWebDeletion(r.Context(), sid, body.Code, body.RegistrationLock); err != nil {
			WriteServiceError(w, err)
			return
		}
		w.WriteHeader(http.StatusNoContent)
	})
}
