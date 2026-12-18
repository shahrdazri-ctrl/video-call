// Package chaos is the userspace half of the phase-187 2G chaos suite: a TCP proxy that puts a 2G radio link between
// a client and the gateway. It is deterministic (seeded) and needs no privileges, so the same profile runs in
// `go test`, against the docker stack (cmd/chaos) and next to `tc netem` (scripts/run_chaos_suite.sh).
//
// The link model, per direction and shared by every connection (one radio):
//   - serialisation at Profile.RateBitsPerSec (32 kbps);
//   - Profile.OneWayDelay propagation (400 ms each way = 800 ms RTT);
//   - Profile.Loss per Profile.Segment-byte segment. TCP never loses bytes, so a lost segment costs what it costs a
//     real TCP sender: a retransmission timeout (doubling for each consecutive loss of the same segment), and
//     head-of-line blocking for everything behind it;
//   - a Profile.BlackoutFor outage every Profile.BlackoutEvery, during which nothing is delivered.
package chaos

import (
	"context"
	"errors"
	"io"
	"math/rand"
	"net"
	"sync"
	"time"
)

// Profile describes the emulated link.
type Profile struct {
	RateBitsPerSec    int
	OneWayDelay       time.Duration
	Loss              float64
	RetransmitTimeout time.Duration
	MaxRetransmits    int
	BlackoutEvery     time.Duration
	BlackoutFor       time.Duration
	Segment           int
	Seed              int64
}

// TwoG is the spec's phase-187 link: 32 kbps, 800 ms RTT, 25 % loss and a 15 s blackout every minute.
var TwoG = Profile{
	RateBitsPerSec:    32_000,
	OneWayDelay:       400 * time.Millisecond,
	Loss:              0.25,
	RetransmitTimeout: time.Second,
	MaxRetransmits:    6,
	BlackoutEvery:     60 * time.Second,
	BlackoutFor:       15 * time.Second,
	Segment:           1400,
	Seed:              187,
}

// Validate rejects profiles that cannot be emulated.
func (p Profile) Validate() error {
	switch {
	case p.RateBitsPerSec <= 0:
		return errors.New("chaos: rate must be positive")
	case p.Loss < 0 || p.Loss >= 1:
		return errors.New("chaos: loss must be in [0, 1)")
	case p.Segment <= 0:
		return errors.New("chaos: segment size must be positive")
	case p.BlackoutFor > 0 && p.BlackoutEvery <= p.BlackoutFor:
		return errors.New("chaos: blackouts must be shorter than their period")
	}
	return nil
}

// Stats counts what the link did; read it with Proxy.Stats.
type Stats struct {
	Connections   int
	BytesUp       int64
	BytesDown     int64
	LostSegments  int
	BlackoutWaits int
}

// Proxy forwards TCP connections from Addr() to the upstream address through the emulated link.
type Proxy struct {
	profile  Profile
	upstream string
	listener net.Listener
	start    time.Time
	up, down *link
	mu       sync.Mutex
	stats    Stats
	rng      *rand.Rand
	wg       sync.WaitGroup
	closed   chan struct{}
	conns    map[net.Conn]struct{}
}

// Listen starts a proxy on 127.0.0.1 (random port) in front of upstream ("host:port").
func Listen(profile Profile, upstream string) (*Proxy, error) {
	if err := profile.Validate(); err != nil {
		return nil, err
	}
	l, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		return nil, err
	}
	p := &Proxy{
		profile:  profile,
		upstream: upstream,
		listener: l,
		start:    time.Now(),
		rng:      rand.New(rand.NewSource(profile.Seed)), //nolint:gosec // deterministic emulation, not crypto
		closed:   make(chan struct{}),
		conns:    map[net.Conn]struct{}{},
	}
	p.up, p.down = &link{proxy: p}, &link{proxy: p}
	p.wg.Add(1)
	go p.accept()
	return p, nil
}

// Addr is the proxy's listening address.
func (p *Proxy) Addr() string { return p.listener.Addr().String() }

// Stats returns a snapshot of the counters.
func (p *Proxy) Stats() Stats {
	p.mu.Lock()
	defer p.mu.Unlock()
	return p.stats
}

// Close stops accepting, closes every proxied connection and waits for the pumps.
func (p *Proxy) Close() error {
	select {
	case <-p.closed:
		return nil
	default:
	}
	close(p.closed)
	err := p.listener.Close()
	p.mu.Lock()
	for c := range p.conns {
		_ = c.Close()
	}
	p.mu.Unlock()
	p.wg.Wait()
	return err
}

func (p *Proxy) accept() {
	defer p.wg.Done()
	for {
		client, err := p.listener.Accept()
		if err != nil {
			return
		}
		server, err := net.Dial("tcp", p.upstream)
		if err != nil {
			_ = client.Close()
			continue
		}
		p.mu.Lock()
		p.stats.Connections++
		p.conns[client], p.conns[server] = struct{}{}, struct{}{}
		p.mu.Unlock()
		p.wg.Add(2)
		go p.pump(client, server, p.up, true)
		go p.pump(server, client, p.down, false)
	}
}

// pump reads segments from src, schedules each on the link and writes it to dst at its delivery time, in order.
func (p *Proxy) pump(src, dst net.Conn, l *link, upstream bool) {
	defer p.wg.Done()
	type segment struct {
		data []byte
		at   time.Time
	}
	queue := make(chan segment, 1024)
	done := make(chan struct{})
	go func() {
		defer close(done)
		for s := range queue {
			if wait := time.Until(s.at); wait > 0 {
				select {
				case <-time.After(wait):
				case <-p.closed:
					return
				}
			}
			if _, err := dst.Write(s.data); err != nil {
				return
			}
		}
	}()
	buf := make([]byte, p.profile.Segment)
	var last time.Time
	for {
		n, err := src.Read(buf)
		if n > 0 {
			at := l.schedule(n)
			if at.Before(last) {
				at = last // TCP delivers in order: a retransmitted segment blocks the ones behind it
			}
			last = at
			p.count(upstream, n)
			select {
			case queue <- segment{append([]byte(nil), buf[:n]...), at}:
			case <-p.closed:
				err = io.EOF
			}
		}
		if err != nil {
			break
		}
	}
	close(queue)
	<-done
	// Half-close so the far side sees EOF only after every scheduled byte was delivered.
	if tcp, ok := dst.(*net.TCPConn); ok {
		_ = tcp.CloseWrite()
	} else {
		_ = dst.Close()
	}
}

func (p *Proxy) count(upstream bool, n int) {
	p.mu.Lock()
	defer p.mu.Unlock()
	if upstream {
		p.stats.BytesUp += int64(n)
	} else {
		p.stats.BytesDown += int64(n)
	}
}

// link is one direction of the radio: a serialisation clock shared by all connections.
type link struct {
	proxy *Proxy
	mu    sync.Mutex
	free  time.Time
}

// schedule returns when a segment of n bytes handed to the link now reaches the far end.
func (l *link) schedule(n int) time.Time {
	p := l.proxy
	l.mu.Lock()
	defer l.mu.Unlock()
	now := time.Now()
	depart := now
	if l.free.After(depart) {
		depart = l.free
	}
	transmit := time.Duration(int64(n) * 8 * int64(time.Second) / int64(p.profile.RateBitsPerSec))
	depart = depart.Add(transmit)
	lost := 0
	p.mu.Lock()
	rto := p.profile.RetransmitTimeout
	for lost < p.profile.MaxRetransmits && p.rng.Float64() < p.profile.Loss {
		depart = depart.Add(rto + transmit)
		rto *= 2
		lost++
	}
	p.stats.LostSegments += lost
	p.mu.Unlock()
	if end, in := p.blackout(depart); in {
		depart = end
		p.mu.Lock()
		p.stats.BlackoutWaits++
		p.mu.Unlock()
	}
	l.free = depart
	return depart.Add(p.profile.OneWayDelay)
}

// blackout reports whether t falls in an outage and when that outage ends. Outages occupy the last BlackoutFor of
// every BlackoutEvery period since the proxy started.
func (p *Proxy) blackout(t time.Time) (time.Time, bool) {
	if p.profile.BlackoutFor <= 0 {
		return t, false
	}
	since := t.Sub(p.start)
	period := since / p.profile.BlackoutEvery
	offset := since % p.profile.BlackoutEvery
	if offset < p.profile.BlackoutEvery-p.profile.BlackoutFor {
		return t, false
	}
	return p.start.Add((period + 1) * p.profile.BlackoutEvery), true
}

// InBlackout reports whether the link is down right now (for logging and tests).
func (p *Proxy) InBlackout() bool {
	_, in := p.blackout(time.Now())
	return in
}

// Wait blocks until ctx ends or the proxy closes.
func (p *Proxy) Wait(ctx context.Context) {
	select {
	case <-ctx.Done():
	case <-p.closed:
	}
}
