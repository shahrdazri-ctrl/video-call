package directory

import (
	"errors"
	"net/http"
	"sync"
	"time"

	"github.com/aether/backend/internal/auth"
	"github.com/aether/backend/internal/httpx"
	"github.com/aether/backend/internal/store"
	"github.com/aether/backend/internal/ulid"
)

// Service implements the directory endpoints. Every route requires an access token.
type Service struct {
	Store store.DirectoryStore
	// LookupsPerMinute caps username resolutions per account (anti-enumeration); 0 means 30.
	LookupsPerMinute int
	// OPRF enables POST /v1/discovery (contact discovery); nil leaves the route unregistered.
	OPRF *OPRFKey
	// DiscoveryPerDay caps OPRF evaluations per account per day; 0 means 5000.
	DiscoveryPerDay int
	Now             func() time.Time

	mu      sync.Mutex
	windows map[ulid.ID]*window
	quota   map[ulid.ID]*window
}

type window struct {
	start time.Time
	count int
}

const defaultLookups = 30

// Routes registers the directory endpoints behind authed.
func (s *Service) Routes(mux *http.ServeMux, authed func(http.Handler) http.Handler) {
	mux.Handle("PUT /v1/account/username", authed(http.HandlerFunc(s.claim)))
	mux.Handle("DELETE /v1/account/username", authed(http.HandlerFunc(s.release)))
	mux.Handle("GET /v1/usernames/{username}", authed(http.HandlerFunc(s.lookup)))
	if s.OPRF != nil {
		mux.Handle("POST /v1/discovery", authed(http.HandlerFunc(s.discover)))
	}
}

func (s *Service) now() time.Time {
	if s.Now != nil {
		return s.Now()
	}
	return time.Now()
}

func (s *Service) claim(w http.ResponseWriter, r *http.Request) {
	p, _ := auth.PrincipalFrom(r.Context())
	var body struct {
		Username string `json:"username"`
	}
	if err := httpx.DecodeJSON(w, r, &body); err != nil {
		httpx.WriteError(w, http.StatusBadRequest, "invalid", err.Error())
		return
	}
	name, err := NormalizeUsername(body.Username)
	if err != nil {
		httpx.WriteError(w, http.StatusBadRequest, "invalid_username", "3-32 characters: a-z, 0-9 and _, starting with a letter")
		return
	}
	if err := s.Store.SetUsername(r.Context(), p.UserID, name); err != nil {
		writeStoreError(w, err)
		return
	}
	httpx.WriteJSON(w, http.StatusOK, map[string]string{"username": name})
}

func (s *Service) release(w http.ResponseWriter, r *http.Request) {
	p, _ := auth.PrincipalFrom(r.Context())
	if err := s.Store.SetUsername(r.Context(), p.UserID, ""); err != nil {
		writeStoreError(w, err)
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Service) lookup(w http.ResponseWriter, r *http.Request) {
	p, _ := auth.PrincipalFrom(r.Context())
	if !s.allow(p.UserID) {
		httpx.WriteError(w, http.StatusTooManyRequests, "rate_limited", "too many lookups")
		return
	}
	name, err := NormalizeUsername(r.PathValue("username"))
	if err != nil {
		httpx.WriteError(w, http.StatusNotFound, "not_found", "not found")
		return
	}
	id, err := s.Store.UserByUsername(r.Context(), name)
	if err != nil {
		writeStoreError(w, err)
		return
	}
	httpx.WriteJSON(w, http.StatusOK, map[string]string{"user_id": id.String(), "username": name})
}

// allow is a fixed one-minute window per account.
func (s *Service) allow(id ulid.ID) bool {
	now := s.now()
	limit := s.LookupsPerMinute
	if limit <= 0 {
		limit = defaultLookups
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.windows == nil {
		s.windows = map[ulid.ID]*window{}
	}
	win := s.windows[id]
	if win == nil || now.Sub(win.start) >= time.Minute {
		win = &window{start: now}
		s.windows[id] = win
	}
	win.count++
	return win.count <= limit
}

func writeStoreError(w http.ResponseWriter, err error) {
	switch {
	case errors.Is(err, store.ErrConflict):
		httpx.WriteError(w, http.StatusConflict, "username_taken", "username already taken")
	case errors.Is(err, store.ErrNotFound):
		httpx.WriteError(w, http.StatusNotFound, "not_found", "not found")
	default:
		httpx.WriteError(w, http.StatusInternalServerError, "internal", "internal error")
	}
}
