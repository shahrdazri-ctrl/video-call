// Package wake sends a content-free hint to a registered Android push transport.
// The authenticated relay and encrypted mailbox remain the source of truth.
package wake

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"io"
	"log/slog"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"

	"golang.org/x/oauth2"
	"golang.org/x/oauth2/google"

	"github.com/aether/backend/internal/store"
	"github.com/aether/backend/internal/ulid"
)

const (
	requestTimeout = 5 * time.Second
	workerCount    = 4
	maxWaiting     = 256
)

type target struct {
	user   ulid.ID
	device uint8
}

type Sender struct {
	ctx      context.Context
	cancel   context.CancelFunc
	accounts store.AccountStore
	fcm      *http.Client
	project  string
	hosts    map[string]bool
	unified  *http.Client
	jobs     chan target
	mu       sync.Mutex
	attached map[target]int
	pending  map[target]bool
	workers  sync.WaitGroup
}

func client(rt http.RoundTripper) *http.Client {
	return &http.Client{
		Timeout:       requestTimeout,
		Transport:     rt,
		CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
	}
}

// New keeps both transports opt-in. Application Default Credentials are consulted
// only when a project is configured and attached only to the fixed Google API.
func New(accounts store.AccountStore, project string, hosts []string) (*Sender, error) {
	ctx, cancel := context.WithCancel(context.Background())
	s := &Sender{
		ctx: ctx, cancel: cancel, accounts: accounts, project: project, hosts: make(map[string]bool),
		jobs: make(chan target, maxWaiting), attached: make(map[target]int), pending: make(map[target]bool),
		unified: client(http.DefaultTransport),
	}
	for _, host := range hosts {
		if strings.ContainsAny(host, "/:@* ") || !strings.Contains(host, ".") {
			cancel()
			return nil, errors.New("UnifiedPush requires exact distributor host names")
		}
		s.hosts[strings.ToLower(host)] = true
	}
	if project != "" {
		authCtx := context.WithValue(ctx, oauth2.HTTPClient, client(http.DefaultTransport))
		creds, err := google.FindDefaultCredentials(authCtx, "https://www.googleapis.com/auth/firebase.messaging")
		if err != nil {
			cancel()
			return nil, errors.New("FCM application credentials unavailable")
		}
		s.fcm = client(&oauth2.Transport{Source: creds.TokenSource})
	}
	for range workerCount {
		s.workers.Add(1)
		go s.worker()
	}
	return s, nil
}

func (s *Sender) Close() { s.cancel(); s.workers.Wait() }

// Attach counts overlapping sessions during a network handover. Another replica
// may still send a redundant hint, which the client ignores while connected.
func (s *Sender) Attach(user ulid.ID, device uint8) func() {
	t := target{user, device}
	s.mu.Lock()
	s.attached[t]++
	s.mu.Unlock()
	return func() {
		s.mu.Lock()
		defer s.mu.Unlock()
		s.attached[t]--
		if s.attached[t] == 0 {
			delete(s.attached, t)
		}
	}
}

// Notify never waits for provider I/O or retains message bodies. When overloaded,
// the next mailbox sync still delivers the messages.
func (s *Sender) Notify(user ulid.ID, device uint8) {
	t := target{user, device}
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.ctx.Err() != nil || s.pending[t] || s.attached[t] > 0 {
		return
	}
	select {
	case s.jobs <- t:
		s.pending[t] = true
	default:
	}
}

func (s *Sender) worker() {
	defer s.workers.Done()
	for {
		select {
		case <-s.ctx.Done():
			return
		case t := <-s.jobs:
			s.mu.Lock()
			online := s.attached[t] > 0
			s.mu.Unlock()
			if !online {
				ctx, cancel := context.WithTimeout(s.ctx, requestTimeout)
				d, err := s.accounts.GetDevice(ctx, t.user, t.device)
				if err == nil && d.Push != nil {
					if err := s.send(ctx, *d.Push); err != nil && s.ctx.Err() == nil {
						// Never log a provider URL, registration token or response body.
						slog.Warn("push wake-up failed")
					}
				}
				cancel()
			}
			s.mu.Lock()
			delete(s.pending, t)
			s.mu.Unlock()
		}
	}
}

func (s *Sender) send(ctx context.Context, endpoint store.PushEndpoint) error {
	var destination string
	var body []byte
	var transport *http.Client
	switch endpoint.Kind {
	case store.PushFCM:
		if s.fcm == nil {
			return nil
		}
		transport = s.fcm
		destination = "https://fcm.googleapis.com/v1/projects/" + url.PathEscape(s.project) + "/messages:send"
		body, _ = json.Marshal(map[string]any{"message": map[string]any{
			"token":   endpoint.Address,
			"data":    map[string]string{"wake": "1"},
			"android": map[string]string{"priority": "HIGH", "ttl": "30s", "collapse_key": "mailbox"},
		}})
	case store.PushUnifiedPush:
		u, err := url.Parse(endpoint.Address)
		if err != nil || u.User != nil || u.Scheme != "https" || u.Port() != "" || !s.hosts[strings.ToLower(u.Hostname())] {
			return nil
		}
		transport = s.unified
		destination = u.String()
		body = []byte(`{"wake":"1"}`)
	default:
		return nil
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, destination, bytes.NewReader(body))
	if err != nil {
		return err
	}
	req.Header.Set("Content-Type", "application/json")
	resp, err := transport.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	_, _ = io.Copy(io.Discard, io.LimitReader(resp.Body, 4096))
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return errors.New("push rejected")
	}
	return nil
}
