package server

import "time"

// ReadHeaderTimeout bounds the TLS handshake plus request headers on the TCP listener (slowloris protection). It
// must outlast the phase-187 2G profile: a request sent as a 15 s radio blackout begins, behind a few 1 s/2 s TCP
// retransmissions at 32 kbps, still has to be accepted (internal/chaos exercises exactly this).
const ReadHeaderTimeout = 30 * time.Second
