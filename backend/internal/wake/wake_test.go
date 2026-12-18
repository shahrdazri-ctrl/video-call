package wake

import (
	"context"
	"encoding/json"
	"io"
	"net/http"
	"strings"
	"testing"
	"time"

	"github.com/aether/backend/internal/store"
	"github.com/aether/backend/internal/ulid"
)

type transport func(*http.Request) (*http.Response, error)

func (t transport) RoundTrip(r *http.Request) (*http.Response, error) { return t(r) }
func accepted() *http.Response                                        { return &http.Response{StatusCode: 200, Body: http.NoBody} }

func TestContentFreePush(t *testing.T) {
	var requests int
	rt := transport(func(r *http.Request) (*http.Response, error) {
		requests++
		data, err := io.ReadAll(r.Body)
		if err != nil {
			t.Fatal(err)
		}
		if r.Method != "POST" {
			t.Fatal("expected post")
		}
		if r.URL.Host == "push.example.org" {
			if string(data) != `{"wake":"1"}` {
				t.Fatal("expected a wake hint only")
			}
		} else {
			if r.URL.String() != "https://fcm.googleapis.com/v1/projects/test-project/messages:send" {
				t.Fatal("wrong destination")
			}
			var b struct {
				Message struct {
					Data         map[string]string
					Token        string
					Android      map[string]string
					Notification any
				}
			}
			if err := json.Unmarshal(data, &b); err != nil {
				t.Fatal(err)
			}
			m := b.Message
			if len(m.Data) != 1 || m.Data["wake"] != "1" || m.Token != "fixture" || m.Notification != nil || m.Android["ttl"] != "30s" {
				t.Fatal("unexpected message")
			}
		}
		return accepted(), nil
	})
	s := Sender{project: "test-project", fcm: client(rt), unified: client(rt), hosts: map[string]bool{"push.example.org": true}}
	for _, e := range []store.PushEndpoint{
		{Kind: store.PushFCM, Address: "fixture"},
		{Kind: store.PushUnifiedPush, Address: "https://push.example.org/t"},
		{Kind: store.PushUnifiedPush, Address: "https://unregistered.example.org/t"},
		{Kind: store.PushUnifiedPush, Address: "http://push.example.org/t"},
	} {
		if err := s.send(context.Background(), e); err != nil {
			t.Fatal(err)
		}
	}
	if requests != 2 {
		t.Fatalf("got %d requests", requests)
	}
}

type accounts struct {
	store.AccountStore
	queried chan struct{}
}

func (a accounts) GetDevice(ctx context.Context, user ulid.ID, device uint8) (store.Device, error) {
	select {
	case a.queried <- struct{}{}:
	case <-ctx.Done():
	}
	return store.Device{}, nil
}

func TestWakeQueuedOnlyAfterLastSessionLeaves(t *testing.T) {
	a := accounts{queried: make(chan struct{}, 3)}
	s, err := New(a, "", []string{"push.example.org"})
	if err != nil {
		t.Fatal(err)
	}
	id := ulid.New()
	first, second := s.Attach(id, 1), s.Attach(id, 1)
	first()
	s.Notify(id, 1)
	s.mu.Lock()
	pending := len(s.pending)
	s.mu.Unlock()
	if pending != 0 {
		t.Fatal("attached session queued")
	}
	second()
	s.Notify(id, 1)
	select {
	case <-a.queried:
	case <-time.After(time.Second):
		t.Fatal("no wake-up queued")
	}
	s.Close()
	if len(a.queried) != 0 {
		t.Fatal("unexpected duplicate")
	}
}

func TestProviderRefusalDoesNotEchoAddress(t *testing.T) {
	s := Sender{fcm: client(transport(func(*http.Request) (*http.Response, error) {
		return &http.Response{StatusCode: 400, Body: io.NopCloser(strings.NewReader("fixture"))}, nil
	}))}
	err := s.send(context.Background(), store.PushEndpoint{Kind: store.PushFCM, Address: "fixture"})
	if err == nil || strings.Contains(err.Error(), "fixture") {
		t.Fatal("expected sanitized refusal")
	}
}
