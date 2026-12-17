package relay

import (
	"net/http"

	"github.com/coder/websocket"

	"github.com/aether/backend/internal/auth"
	"github.com/aether/backend/internal/httpx"
)

// Subprotocol is negotiated on the WebSocket fallback.
const Subprotocol = "aether.relay.v1"

// StreamContentType marks the length-prefixed duplex stream used over HTTP/3 (and HTTP/2).
const StreamContentType = "application/vnd.aether.frames"

// Routes registers the relay endpoints behind the auth middleware:
//
//	GET  /v1/relay/ws      WebSocket (TLS) fallback, one binary message per codec frame
//	POST /v1/relay/stream  full-duplex request/response stream of 4-byte big-endian length-prefixed codec frames
func (r *Relay) Routes(mux *http.ServeMux, authn func(http.Handler) http.Handler) {
	mux.Handle("GET /v1/relay/ws", authn(http.HandlerFunc(r.serveWebSocket)))
	mux.Handle("POST /v1/relay/stream", authn(http.HandlerFunc(r.serveStream)))
}

func (r *Relay) serveWebSocket(w http.ResponseWriter, req *http.Request) {
	p, ok := auth.PrincipalFrom(req.Context())
	if !ok {
		httpx.WriteError(w, http.StatusUnauthorized, "unauthorized", "missing principal")
		return
	}
	ws, err := websocket.Accept(w, req, &websocket.AcceptOptions{
		Subprotocols: []string{Subprotocol},
		// Frames are already zstd-compressed by the codec; permessage-deflate would only burn CPU.
		CompressionMode: websocket.CompressionDisabled,
	})
	if err != nil {
		return
	}
	if err := r.Serve(req.Context(), p, NewWebSocketConn(ws)); err != nil {
		r.cfg.Logger.Debug("websocket session ended", "err", err)
	}
}

func (r *Relay) serveStream(w http.ResponseWriter, req *http.Request) {
	p, ok := auth.PrincipalFrom(req.Context())
	if !ok {
		httpx.WriteError(w, http.StatusUnauthorized, "unauthorized", "missing principal")
		return
	}
	conn, err := NewStreamConn(w, req)
	if err != nil {
		httpx.WriteError(w, http.StatusHTTPVersionNotSupported, "no_duplex", err.Error())
		return
	}
	w.Header().Set("Content-Type", StreamContentType)
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(http.StatusOK)
	http.NewResponseController(w).Flush()
	if err := r.Serve(req.Context(), p, conn); err != nil {
		r.cfg.Logger.Debug("stream session ended", "err", err)
	}
}
