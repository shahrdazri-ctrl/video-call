package calls

import (
	"errors"
	"log/slog"
	"net/http"

	"github.com/aether/backend/internal/auth"
	"github.com/aether/backend/internal/httpx"
)

// Service exposes the call endpoints.
type Service struct {
	TURN   *TURN
	Broker *Broker
	Logger *slog.Logger
}

type turnJSON struct {
	Username string   `json:"username"`
	Password string   `json:"password"`
	TTL      uint32   `json:"ttl_s"`
	URIs     []string `json:"uris"`
}

// Routes registers (all behind authn):
//
//	GET    /v1/calls/turn                         ephemeral TURN credentials
//	POST   /v1/calls/rooms                        create a group-call room and get a LiveKit token
//	POST   /v1/calls/rooms/{room}/token           join an existing room (≤64 participants)
//	DELETE /v1/calls/rooms/{room}/participant     release the caller's slot
func (s *Service) Routes(mux *http.ServeMux, authn func(http.Handler) http.Handler) {
	mux.Handle("GET /v1/calls/turn", authn(http.HandlerFunc(s.turn)))
	mux.Handle("POST /v1/calls/rooms", authn(http.HandlerFunc(s.createRoom)))
	mux.Handle("POST /v1/calls/rooms/{room}/token", authn(http.HandlerFunc(s.joinRoom)))
	mux.Handle("DELETE /v1/calls/rooms/{room}/participant", authn(http.HandlerFunc(s.leaveRoom)))
}

func (s *Service) turn(w http.ResponseWriter, r *http.Request) {
	p, _ := auth.PrincipalFrom(r.Context())
	if !s.TURN.Enabled() {
		httpx.WriteError(w, http.StatusServiceUnavailable, "turn_unavailable", ErrTURNUnavailable.Error())
		return
	}
	c := s.TURN.Credentials(p.UserID)
	w.Header().Set("Cache-Control", "no-store")
	httpx.WriteJSON(w, http.StatusOK, turnJSON{Username: c.Username, Password: c.Password, TTL: c.TtlS, URIs: c.Uris})
}

func (s *Service) writeRoomError(w http.ResponseWriter, err error) {
	switch {
	case errors.Is(err, ErrLiveKitDisabled):
		httpx.WriteError(w, http.StatusServiceUnavailable, "livekit_unavailable", err.Error())
	case errors.Is(err, ErrRoomNotFound):
		httpx.WriteError(w, http.StatusNotFound, "not_found", "no such room")
	case errors.Is(err, ErrRoomFull):
		httpx.WriteError(w, http.StatusConflict, "room_full", "room has reached 64 participants")
	default:
		logger := s.Logger
		if logger == nil {
			logger = slog.Default()
		}
		logger.Warn("room broker failed", "err", err)
		httpx.WriteError(w, http.StatusInternalServerError, "internal", "internal error")
	}
}

func (s *Service) createRoom(w http.ResponseWriter, r *http.Request) {
	p, _ := auth.PrincipalFrom(r.Context())
	g, err := s.Broker.CreateRoom(r.Context(), p)
	if err != nil {
		s.writeRoomError(w, err)
		return
	}
	w.Header().Set("Cache-Control", "no-store")
	httpx.WriteJSON(w, http.StatusCreated, g)
}

func (s *Service) joinRoom(w http.ResponseWriter, r *http.Request) {
	p, _ := auth.PrincipalFrom(r.Context())
	g, err := s.Broker.Join(r.Context(), p, r.PathValue("room"))
	if err != nil {
		s.writeRoomError(w, err)
		return
	}
	w.Header().Set("Cache-Control", "no-store")
	httpx.WriteJSON(w, http.StatusOK, g)
}

func (s *Service) leaveRoom(w http.ResponseWriter, r *http.Request) {
	p, _ := auth.PrincipalFrom(r.Context())
	if !s.Broker.Enabled() {
		s.writeRoomError(w, ErrLiveKitDisabled)
		return
	}
	if err := s.Broker.Leave(r.Context(), p, r.PathValue("room")); err != nil {
		s.writeRoomError(w, err)
		return
	}
	w.WriteHeader(http.StatusNoContent)
}
