package calls_test

import (
	"context"
	"crypto/ed25519"
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"sync"
	"testing"
	"time"

	"google.golang.org/protobuf/proto"

	"github.com/aether/backend/internal/auth"
	"github.com/aether/backend/internal/calls"
	"github.com/aether/backend/internal/codec"
	"github.com/aether/backend/internal/relay"
	"github.com/aether/backend/internal/ulid"
	"github.com/aether/backend/internal/wire"
)

type pipe struct {
	in, out chan []byte
	done    chan struct{}
	once    sync.Once
}

func (p *pipe) ReadFrame(ctx context.Context) ([]byte, error) {
	select {
	case b := <-p.in:
		return b, nil
	case <-p.done:
		return nil, errors.New("closed")
	case <-ctx.Done():
		return nil, ctx.Err()
	}
}

func (p *pipe) WriteFrame(_ context.Context, b []byte) error {
	select {
	case p.out <- b:
		return nil
	case <-p.done:
		return errors.New("closed")
	}
}

func (p *pipe) Close(string) error { p.once.Do(func() { close(p.done) }); return nil }

type device struct {
	t     *testing.T
	c     *codec.Codec
	p     *pipe
	seq   uint32
	ended chan struct{}
}

func connect(t *testing.T, r *relay.Relay, c *codec.Codec, pr auth.Principal) *device {
	ctx, cancel := context.WithCancel(context.Background())
	d := &device{t: t, c: c, p: &pipe{in: make(chan []byte, 16), out: make(chan []byte, 64), done: make(chan struct{})}, ended: make(chan struct{})}
	go func() { _ = r.Serve(ctx, pr, d.p); close(d.ended) }()
	t.Cleanup(func() { cancel(); <-d.ended })
	d.send(&wire.ClientFrame{Body: &wire.ClientFrame_Ping{Ping: &wire.Ping{}}})
	d.until(func(f *wire.ServerFrame) bool { return f.GetPong() != nil })
	return d
}

func (d *device) send(f *wire.ClientFrame) {
	d.seq++
	f.Seq = d.seq
	b, _ := proto.Marshal(f)
	d.p.in <- d.c.Encode(b)
}

func (d *device) until(match func(*wire.ServerFrame) bool) *wire.ServerFrame {
	d.t.Helper()
	for {
		select {
		case raw := <-d.p.out:
			payload, err := d.c.Decode(raw)
			if err != nil {
				d.t.Fatal(err)
			}
			var f wire.ServerFrame
			if err := proto.Unmarshal(payload, &f); err != nil {
				d.t.Fatal(err)
			}
			if match(&f) {
				return &f
			}
		case <-time.After(3 * time.Second):
			d.t.Fatal("timed out")
		}
	}
}

func isCall(pred func(*wire.CallSignal) bool) func(*wire.ServerFrame) bool {
	return func(f *wire.ServerFrame) bool { return f.GetCall() != nil && pred(f.GetCall()) }
}

// A full 1:1 call setup through the relay: offer rings both callee devices, the answer reaches the caller
// and silences the other callee device, ICE and an ICE restart flow both ways.
func TestCallThroughRelay(t *testing.T) {
	e := newSignalEnv(t)
	c, err := codec.New()
	if err != nil {
		t.Fatal(err)
	}
	r := relay.New(relay.Config{Accounts: e.mem, Mailbox: e.mem, Bus: relay.NewMemoryBus(), Codec: c})
	t.Cleanup(r.Close)
	sig := &calls.Signaler{Accounts: e.mem, Router: r, TURN: e.sig.TURN}
	r.SetCallHandler(sig.Handle)

	a1 := connect(t, r, c, auth.Principal{UserID: e.alice, DeviceID: 1})
	b1 := connect(t, r, c, auth.Principal{UserID: e.bob, DeviceID: 1})
	b2 := connect(t, r, c, auth.Principal{UserID: e.bob, DeviceID: 2})
	id := []byte("call-42")

	a1.send(&wire.ClientFrame{Body: &wire.ClientFrame_Call{Call: &wire.CallSignal{CallId: id,
		Payload: &wire.CallSignal_TurnRequest{TurnRequest: &wire.CallSignal_TurnCredentialsRequest{}}}}})
	a1.until(isCall(func(s *wire.CallSignal) bool { return s.GetTurnCredentials().GetPassword() != "" }))

	a1.send(&wire.ClientFrame{Body: &wire.ClientFrame_Call{Call: &wire.CallSignal{CallId: id, ToUser: e.bob.Bytes(),
		Payload: &wire.CallSignal_Offer{Offer: &wire.CallSignal_SdpOffer{Sdp: "offer-sdp"}}}}})
	for _, d := range []*device{b1, b2} {
		off := d.until(isCall(func(s *wire.CallSignal) bool { return s.GetOffer() != nil })).GetCall()
		if off.GetOffer().GetSdp() != "offer-sdp" || off.FromDevice != 1 || ulid.ID(off.FromUser) != e.alice {
			t.Fatalf("offer %v", off)
		}
	}
	b2.send(&wire.ClientFrame{Body: &wire.ClientFrame_Call{Call: &wire.CallSignal{CallId: id, ToUser: e.alice.Bytes(), ToDevice: 1,
		Payload: &wire.CallSignal_Answer{Answer: &wire.CallSignal_SdpAnswer{Sdp: "answer-sdp"}}}}})
	ans := a1.until(isCall(func(s *wire.CallSignal) bool { return s.GetAnswer() != nil })).GetCall()
	if ans.GetAnswer().GetSdp() != "answer-sdp" || ans.FromDevice != 2 {
		t.Fatalf("answer %v", ans)
	}
	b1.until(isCall(func(s *wire.CallSignal) bool {
		return s.GetHangup().GetReason() == wire.CallSignal_HangupDetail_ANSWERED_ELSEWHERE
	}))
	a1.send(&wire.ClientFrame{Body: &wire.ClientFrame_Call{Call: &wire.CallSignal{CallId: id, ToUser: e.bob.Bytes(), ToDevice: 2,
		Payload: &wire.CallSignal_IceRestart{IceRestart: &wire.CallSignal_IceRestartOffer{Sdp: "restart-sdp"}}}}})
	b2.until(isCall(func(s *wire.CallSignal) bool { return s.GetIceRestart().GetSdp() == "restart-sdp" }))
	b2.send(&wire.ClientFrame{Body: &wire.ClientFrame_Call{Call: &wire.CallSignal{CallId: id, ToUser: e.alice.Bytes(), ToDevice: 1,
		Payload: &wire.CallSignal_Ice{Ice: &wire.CallSignal_IceCandidates{Candidates: []*wire.CallSignal_IceCandidate{{Candidate: "candidate:2", SdpMid: "0"}}}}}}})
	a1.until(isCall(func(s *wire.CallSignal) bool { return len(s.GetIce().GetCandidates()) == 1 }))

	// Errors come back as ServerError with the frame's seq.
	a1.send(&wire.ClientFrame{Body: &wire.ClientFrame_Call{Call: &wire.CallSignal{CallId: id, ToUser: ulid.New().Bytes(),
		Payload: &wire.CallSignal_Offer{Offer: &wire.CallSignal_SdpOffer{Sdp: "x"}}}}})
	if f := a1.until(func(f *wire.ServerFrame) bool { return f.GetError() != nil }); f.GetError().RefSeq != a1.seq {
		t.Fatalf("error %v", f)
	}
}

func TestCallEndpoints(t *testing.T) {
	e := newSignalEnv(t)
	_, sk, _ := ed25519.GenerateKey(nil)
	tokens := auth.NewTokens(sk, "t", time.Hour, nil)
	svc := auth.NewService(auth.Config{Accounts: e.mem, Keys: e.mem, Tokens: tokens})
	now := time.Now()
	cs := &calls.Service{TURN: e.sig.TURN, Broker: newBroker(calls.NewMemoryRooms(), &now)}
	mux := http.NewServeMux()
	cs.Routes(mux, svc.Middleware)
	srv := httptest.NewServer(mux)
	defer srv.Close()

	dev, err := e.mem.GetDevice(context.Background(), e.alice, 1)
	if err != nil {
		t.Fatal(err)
	}
	tok, _, _ := tokens.Issue(auth.Principal{UserID: e.alice, DeviceID: 1}, auth.KeyFingerprint(dev.AuthKey))
	do := func(method, path string) *http.Response {
		req, _ := http.NewRequest(method, srv.URL+path, nil)
		req.Header.Set("Authorization", "Bearer "+tok)
		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { resp.Body.Close() })
		return resp
	}
	resp := do(http.MethodGet, "/v1/calls/turn")
	var turn struct {
		Username, Password string
		TTL                uint32   `json:"ttl_s"`
		URIs               []string `json:"uris"`
	}
	if err := json.NewDecoder(resp.Body).Decode(&turn); err != nil || resp.StatusCode != 200 || turn.TTL != 3600 ||
		turn.Password != calls.TURNPassword([]byte("s"), turn.Username) || resp.Header.Get("Cache-Control") != "no-store" {
		t.Fatalf("turn %d %+v %v", resp.StatusCode, turn, err)
	}
	resp = do(http.MethodPost, "/v1/calls/rooms")
	var g calls.RoomGrant
	if err := json.NewDecoder(resp.Body).Decode(&g); err != nil || resp.StatusCode != http.StatusCreated || g.Token == "" {
		t.Fatalf("create room %d %v", resp.StatusCode, err)
	}
	if r := do(http.MethodPost, "/v1/calls/rooms/"+g.Room+"/token"); r.StatusCode != 200 {
		t.Fatalf("join %d", r.StatusCode)
	}
	if r := do(http.MethodPost, "/v1/calls/rooms/"+ulid.New().String()+"/token"); r.StatusCode != 404 {
		t.Fatalf("unknown room %d", r.StatusCode)
	}
	if r := do(http.MethodDelete, "/v1/calls/rooms/"+g.Room+"/participant"); r.StatusCode != 204 {
		t.Fatalf("leave %d", r.StatusCode)
	}
	cs.TURN, cs.Broker.APIKey = nil, ""
	if r := do(http.MethodGet, "/v1/calls/turn"); r.StatusCode != 503 {
		t.Fatalf("turn disabled %d", r.StatusCode)
	}
	if r := do(http.MethodPost, "/v1/calls/rooms"); r.StatusCode != 503 {
		t.Fatalf("livekit disabled %d", r.StatusCode)
	}
	req, _ := http.NewRequest(http.MethodGet, srv.URL+"/v1/calls/turn", nil)
	if r, _ := http.DefaultClient.Do(req); r.StatusCode != 401 {
		t.Fatalf("unauthenticated %d", r.StatusCode)
	} else {
		r.Body.Close()
	}
}
