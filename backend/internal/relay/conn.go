package relay

import (
	"bufio"
	"context"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net/http"
	"sync"

	"github.com/coder/websocket"
)

// MaxFrameSize bounds one codec frame (header + body) in either direction.
const MaxFrameSize = 256 << 10

var ErrFrameTooLarge = errors.New("relay: frame too large")

// Conn carries codec frames (Phase 006 header + payload) for one device session.
type Conn interface {
	ReadFrame(ctx context.Context) ([]byte, error)
	WriteFrame(ctx context.Context, frame []byte) error
	Close(reason string) error
}

// LengthPrefixBytes is the size of the stream framing's big-endian length prefix (spec phase 064).
const LengthPrefixBytes = 4

// AppendFrame appends `[4-byte big-endian length][frame]` (the HTTP/3 / HTTP/2 stream framing; WebSocket carries one
// frame per message and needs no prefix).
func AppendFrame(dst, frame []byte) []byte {
	dst = binary.BigEndian.AppendUint32(dst, uint32(len(frame)))
	return append(dst, frame...)
}

// ReadLengthPrefixed reads one `[4-byte big-endian length][frame]` record.
func ReadLengthPrefixed(r *bufio.Reader) ([]byte, error) {
	var prefix [LengthPrefixBytes]byte
	if _, err := io.ReadFull(r, prefix[:]); err != nil {
		return nil, err
	}
	n := binary.BigEndian.Uint32(prefix[:])
	if n == 0 || n > MaxFrameSize {
		return nil, ErrFrameTooLarge
	}
	buf := make([]byte, n)
	if _, err := io.ReadFull(r, buf); err != nil {
		return nil, err
	}
	return buf, nil
}

// streamConn is a full-duplex HTTP request/response stream (HTTP/3 over QUIC, or HTTP/2).
type streamConn struct {
	r       *bufio.Reader
	body    io.Closer
	w       io.Writer
	flusher http.Flusher
	mu      sync.Mutex
}

// NewStreamConn wraps an HTTP handler's request body and response writer.
func NewStreamConn(w http.ResponseWriter, r *http.Request) (Conn, error) {
	f, ok := w.(http.Flusher)
	if !ok {
		return nil, errors.New("relay: response writer cannot flush")
	}
	// HTTP/1.1 needs explicit full duplex; HTTP/2 and HTTP/3 are always full duplex.
	if r.ProtoMajor == 1 {
		if err := http.NewResponseController(w).EnableFullDuplex(); err != nil {
			return nil, fmt.Errorf("relay: full duplex unsupported: %w", err)
		}
	}
	return &streamConn{r: bufio.NewReaderSize(r.Body, 16<<10), body: r.Body, w: w, flusher: f}, nil
}

func (c *streamConn) ReadFrame(context.Context) ([]byte, error) { return ReadLengthPrefixed(c.r) }

func (c *streamConn) WriteFrame(_ context.Context, frame []byte) error {
	if len(frame) > MaxFrameSize {
		return ErrFrameTooLarge
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	if _, err := c.w.Write(AppendFrame(nil, frame)); err != nil {
		return err
	}
	c.flusher.Flush()
	return nil
}

func (c *streamConn) Close(string) error { return c.body.Close() }

// wsConn is a WebSocket (TLS) connection: one binary message per codec frame.
type wsConn struct{ ws *websocket.Conn }

func NewWebSocketConn(ws *websocket.Conn) Conn {
	ws.SetReadLimit(MaxFrameSize)
	return &wsConn{ws: ws}
}

func (c *wsConn) ReadFrame(ctx context.Context) ([]byte, error) {
	typ, b, err := c.ws.Read(ctx)
	if err != nil {
		return nil, err
	}
	if typ != websocket.MessageBinary {
		return nil, errors.New("relay: text frames are not supported")
	}
	return b, nil
}

func (c *wsConn) WriteFrame(ctx context.Context, frame []byte) error {
	return c.ws.Write(ctx, websocket.MessageBinary, frame)
}

func (c *wsConn) Close(reason string) error { return c.ws.Close(websocket.StatusNormalClosure, reason) }
