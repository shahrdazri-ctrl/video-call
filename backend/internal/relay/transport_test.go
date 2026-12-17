package relay_test

import (
	"bufio"
	"bytes"
	"context"
	"crypto/ed25519"
	"crypto/tls"
	"crypto/x509"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/coder/websocket"
	"github.com/quic-go/quic-go/http3"
	"google.golang.org/protobuf/proto"

	"github.com/aether/backend/internal/auth"
	"github.com/aether/backend/internal/relay"
	"github.com/aether/backend/internal/server"
	"github.com/aether/backend/internal/store"
	"github.com/aether/backend/internal/ulid"
	"github.com/aether/backend/internal/wire"
)

// frameIO is a client view of one relay transport.
type frameIO interface {
	write(ctx context.Context, frame []byte) error
	read(ctx context.Context) ([]byte, error)
}

type wsIO struct{ c *websocket.Conn }

func (w wsIO) write(ctx context.Context, f []byte) error {
	return w.c.Write(ctx, websocket.MessageBinary, f)
}
func (w wsIO) read(ctx context.Context) ([]byte, error) {
	_, b, err := w.c.Read(ctx)
	return b, err
}

type streamIO struct {
	w io.Writer
	r *bufio.Reader
}

func (s streamIO) write(_ context.Context, f []byte) error {
	_, err := s.w.Write(relay.AppendFrame(nil, f))
	return err
}
func (s streamIO) read(context.Context) ([]byte, error) { return relay.ReadLengthPrefixed(s.r) }

type gateway struct {
	*env
	tokens  *auth.Tokens
	handler http.Handler
	keys    map[ulid.ID][]byte
}

func newGateway(t *testing.T) *gateway {
	e := newEnv(t, nil)
	_, sk, _ := ed25519.GenerateKey(nil)
	tokens := auth.NewTokens(sk, "aether-test", time.Hour, nil)
	svc := auth.NewService(auth.Config{Accounts: e.mem, Keys: e.mem, Tokens: tokens})
	mux := http.NewServeMux()
	e.relay.Routes(mux, svc.Middleware)
	return &gateway{env: e, tokens: tokens, handler: mux, keys: map[ulid.ID][]byte{}}
}

func (g *gateway) token(t *testing.T, user ulid.ID, device uint8) string {
	t.Helper()
	d, err := g.mem.GetDevice(context.Background(), user, device)
	if err != nil {
		t.Fatal(err)
	}
	tok, _, err := g.tokens.Issue(auth.Principal{UserID: user, DeviceID: device}, auth.KeyFingerprint(d.AuthKey))
	if err != nil {
		t.Fatal(err)
	}
	return tok
}

func (g *gateway) sendFrame(t *testing.T, ctx context.Context, io frameIO, f *wire.ClientFrame) {
	t.Helper()
	b, err := proto.Marshal(f)
	if err != nil {
		t.Fatal(err)
	}
	if err := io.write(ctx, g.codec.Encode(b)); err != nil {
		t.Fatal(err)
	}
}

func (g *gateway) readUntil(t *testing.T, ctx context.Context, io frameIO, match func(*wire.ServerFrame) bool) *wire.ServerFrame {
	t.Helper()
	for {
		raw, err := io.read(ctx)
		if err != nil {
			t.Fatal(err)
		}
		payload, err := g.codec.Decode(raw)
		if err != nil {
			t.Fatal(err)
		}
		var f wire.ServerFrame
		if err := proto.Unmarshal(payload, &f); err != nil {
			t.Fatal(err)
		}
		if match(&f) {
			return &f
		}
	}
}

// handshake waits for the pong proving the session is subscribed.
func (g *gateway) handshake(t *testing.T, ctx context.Context, io frameIO) {
	g.sendFrame(t, ctx, io, &wire.ClientFrame{Seq: 1, Body: &wire.ClientFrame_Ping{Ping: &wire.Ping{ClientTs: 42}}})
	g.readUntil(t, ctx, io, func(f *wire.ServerFrame) bool { return f.GetPong().GetClientTs() == 42 })
}

func dialWS(t *testing.T, ctx context.Context, srv *httptest.Server, token string) wsIO {
	t.Helper()
	url := "wss" + strings.TrimPrefix(srv.URL, "https") + "/v1/relay/ws"
	c, resp, err := websocket.Dial(ctx, url, &websocket.DialOptions{
		HTTPClient:   srv.Client(),
		HTTPHeader:   http.Header{"Authorization": {"Bearer " + token}},
		Subprotocols: []string{relay.Subprotocol},
	})
	if err != nil {
		t.Fatal(err)
	}
	if resp.Header.Get("Sec-WebSocket-Protocol") != relay.Subprotocol {
		t.Fatal("subprotocol not negotiated")
	}
	t.Cleanup(func() { _ = c.CloseNow() })
	return wsIO{c}
}

func openStream(t *testing.T, ctx context.Context, client *http.Client, url, token string) streamIO {
	t.Helper()
	pr, pw := io.Pipe()
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, url+"/v1/relay/stream", pr)
	if err != nil {
		t.Fatal(err)
	}
	req.Header.Set("Authorization", "Bearer "+token)
	req.Header.Set("Content-Type", relay.StreamContentType)
	type result struct {
		resp *http.Response
		err  error
	}
	done := make(chan result, 1)
	go func() {
		resp, err := client.Do(req)
		done <- result{resp, err}
	}()
	// The ping must go out before some transports return response headers.
	s := streamIO{w: pw}
	var res result
	select {
	case res = <-done:
	case <-time.After(10 * time.Second):
		t.Fatal("stream not established")
	}
	if res.err != nil {
		t.Fatal(res.err)
	}
	if res.resp.StatusCode != http.StatusOK || res.resp.Header.Get("Content-Type") != relay.StreamContentType {
		t.Fatalf("status %d", res.resp.StatusCode)
	}
	t.Cleanup(func() {
		_ = pw.Close()
		_ = res.resp.Body.Close()
	})
	s.r = bufio.NewReader(res.resp.Body)
	return s
}

func exchange(t *testing.T, g *gateway, ctx context.Context, alice, bob ulid.ID, aIO, bIO frameIO) {
	t.Helper()
	g.handshake(t, ctx, aIO)
	g.handshake(t, ctx, bIO)
	m := message(bob, 0, 0)
	g.sendFrame(t, ctx, aIO, &wire.ClientFrame{Seq: 2, Body: &wire.ClientFrame_Send{Send: m}})
	r := g.readUntil(t, ctx, aIO, func(f *wire.ServerFrame) bool { return f.GetReceipt() != nil })
	if r.AckSeq[0] != 2 || r.GetReceipt().DeliveredDevices != 1 {
		t.Fatalf("receipt %v", r)
	}
	d := g.readUntil(t, ctx, bIO, func(f *wire.ServerFrame) bool { return f.GetDeliver() != nil }).GetDeliver()
	if !bytes.Equal(d.Id, m.Id) || !bytes.Equal(d.SenderUser, alice.Bytes()) {
		t.Fatalf("deliver %v", d)
	}
	reply := message(alice, 0, 0)
	g.sendFrame(t, ctx, bIO, &wire.ClientFrame{Seq: 2, Body: &wire.ClientFrame_Send{Send: reply}})
	back := g.readUntil(t, ctx, aIO, func(f *wire.ServerFrame) bool { return f.GetDeliver() != nil }).GetDeliver()
	if !bytes.Equal(back.Id, reply.Id) || !bytes.Equal(back.SenderUser, bob.Bytes()) {
		t.Fatalf("reply %v", back)
	}
	// Acks over the transport clear the mailbox.
	g.sendFrame(t, ctx, aIO, &wire.ClientFrame{Seq: 3, Body: &wire.ClientFrame_Ack{Ack: &wire.AckBatch{Kind: wire.AckBatch_SERVER_DELIVERY, MessageIds: reply.Id}}})
	g.readUntil(t, ctx, aIO, func(f *wire.ServerFrame) bool { return len(f.AckSeq) == 1 && f.AckSeq[0] == 3 })
	if p, _ := g.mem.Pending(ctx, alice, 1, 0, time.Now(), 10); len(p) != 0 {
		t.Fatal("acked envelope still queued")
	}
}

func TestWebSocketAndHTTP2Stream(t *testing.T) {
	g := newGateway(t)
	srv := httptest.NewUnstartedServer(g.handler)
	srv.EnableHTTP2 = true
	srv.StartTLS()
	t.Cleanup(srv.Close) // cleanups run LIFO: client streams close before the server waits for them
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	t.Cleanup(cancel)

	alice, bob := g.user(1), g.user(1)
	// Unauthenticated upgrades are refused before the WebSocket handshake.
	if _, resp, err := websocket.Dial(ctx, "wss"+strings.TrimPrefix(srv.URL, "https")+"/v1/relay/ws", &websocket.DialOptions{HTTPClient: srv.Client()}); err == nil || resp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("unauthenticated dial: %v", err)
	}
	aIO := dialWS(t, ctx, srv, g.token(t, alice, 1))
	bIO := openStream(t, ctx, srv.Client(), srv.URL, g.token(t, bob, 1))
	exchange(t, g, ctx, alice, bob, aIO, bIO)
}

func TestHTTP3Stream(t *testing.T) {
	g := newGateway(t)
	cert, err := server.SelfSigned([]string{"127.0.0.1"})
	if err != nil {
		t.Fatal(err)
	}
	tlsCfg := &tls.Config{MinVersion: tls.VersionTLS13, Certificates: []tls.Certificate{cert}}
	h3 := server.NewHTTP3("127.0.0.1:0", g.handler, tlsCfg)
	pc, err := net.ListenPacket("udp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	go func() { _ = h3.Serve(pc) }()
	t.Cleanup(func() { _ = h3.Close() })

	pool := x509.NewCertPool()
	pool.AddCert(cert.Leaf)
	tr := &http3.Transport{TLSClientConfig: &tls.Config{RootCAs: pool, MinVersion: tls.VersionTLS13}}
	t.Cleanup(func() { _ = tr.Close() })
	client := &http.Client{Transport: tr}
	base := "https://" + pc.LocalAddr().String()

	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	t.Cleanup(cancel)
	alice, bob := g.user(1), g.user(1)

	req, _ := http.NewRequestWithContext(ctx, http.MethodPost, base+"/v1/relay/stream", nil)
	resp, err := client.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	resp.Body.Close()
	if resp.StatusCode != http.StatusUnauthorized || resp.ProtoMajor != 3 {
		t.Fatalf("unauthenticated h3: %d proto %d", resp.StatusCode, resp.ProtoMajor)
	}
	aIO := openStream(t, ctx, client, base, g.token(t, alice, 1))
	bIO := openStream(t, ctx, client, base, g.token(t, bob, 1))
	exchange(t, g, ctx, alice, bob, aIO, bIO)

	// Alt-Svc advertises the QUIC endpoint on TCP responses.
	alt := server.AltSvc(h3, http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {}))
	rec := httptest.NewRecorder()
	alt.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/", nil))
	if !strings.Contains(rec.Header().Get("Alt-Svc"), "h3=") {
		t.Fatalf("Alt-Svc %q", rec.Header().Get("Alt-Svc"))
	}
}

func TestStaleTokenAfterDeviceRemoval(t *testing.T) {
	g := newGateway(t)
	srv := httptest.NewTLSServer(g.handler)
	defer srv.Close()
	alice := g.user(2)
	tok := g.token(t, alice, 2)
	if err := g.mem.RemoveDevice(context.Background(), alice, 2); err != nil && err != store.ErrNotFound {
		t.Fatal(err)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	_, resp, err := websocket.Dial(ctx, "wss"+strings.TrimPrefix(srv.URL, "https")+"/v1/relay/ws", &websocket.DialOptions{
		HTTPClient: srv.Client(), HTTPHeader: http.Header{"Authorization": {"Bearer " + tok}}})
	if err == nil || resp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("removed device connected: %v", err)
	}
}

// TestStreamFramingIsFourByteBigEndian pins the spec's wire format (phase 064): the Android client's
// LengthPrefixedReader decodes exactly these bytes.
func TestStreamFramingIsFourByteBigEndian(t *testing.T) {
	frame := bytes.Repeat([]byte{0xAB}, 300)
	got := relay.AppendFrame(nil, frame)
	if want := []byte{0x00, 0x00, 0x01, 0x2C}; !bytes.Equal(got[:4], want) {
		t.Fatalf("prefix % x, want % x", got[:4], want)
	}
	back, err := relay.ReadLengthPrefixed(bufio.NewReader(bytes.NewReader(got)))
	if err != nil || !bytes.Equal(back, frame) {
		t.Fatalf("round trip: %v", err)
	}
	if _, err := relay.ReadLengthPrefixed(bufio.NewReader(bytes.NewReader([]byte{0, 0, 0, 0}))); err == nil {
		t.Fatal("zero-length frame accepted")
	}
	huge := []byte{0x7F, 0xFF, 0xFF, 0xFF}
	if _, err := relay.ReadLengthPrefixed(bufio.NewReader(bytes.NewReader(huge))); err == nil {
		t.Fatal("oversized frame accepted")
	}
}
