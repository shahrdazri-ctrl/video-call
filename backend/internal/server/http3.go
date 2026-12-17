package server

import (
	"crypto/tls"
	"net/http"
	"time"

	"github.com/quic-go/quic-go"
	"github.com/quic-go/quic-go/http3"
)

// NewHTTP3 returns an HTTP/3 (QUIC) server for handler sharing tlsCfg with the TCP listener.
func NewHTTP3(addr string, handler http.Handler, tlsCfg *tls.Config) *http3.Server {
	return &http3.Server{
		Addr:      addr,
		Handler:   handler,
		TLSConfig: http3.ConfigureTLSConfig(tlsCfg.Clone()),
		QUICConfig: &quic.Config{
			MaxIdleTimeout:  60 * time.Second,
			KeepAlivePeriod: 20 * time.Second,
			// Relay sessions hold one long-lived bidirectional stream each.
			MaxIncomingStreams: 256,
			Allow0RTT:          false,
		},
		IdleTimeout: 120 * time.Second,
	}
}

// AltSvc advertises the HTTP/3 endpoint on every TCP (HTTP/1.1, HTTP/2) response so clients upgrade to QUIC.
func AltSvc(h3 *http3.Server, next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.ProtoMajor < 3 {
			// Fails only before the QUIC listener is up; the response is still valid without the hint.
			_ = h3.SetQUICHeaders(w.Header())
		}
		next.ServeHTTP(w, r)
	})
}
