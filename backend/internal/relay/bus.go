// Package relay is the realtime gateway (Phase 010): authenticated device sessions over HTTP/3 (QUIC) streams
// or WebSocket/TLS, codec-framed protobuf (Zstd dictionary), per-device fan-out through Redis Streams and an
// offline mailbox in PostgreSQL whose rows are deleted when devices acknowledge them.
package relay

import (
	"context"
	"fmt"
	"sync"

	"github.com/aether/backend/internal/ulid"
)

// Delivery is one server frame destined for a device, tagged with its mailbox message id (zero for ephemeral
// frames) so sessions can de-duplicate live deliveries against mailbox drains.
type Delivery struct {
	MessageID ulid.ID
	Frame     []byte // serialized wire.ServerFrame (seq is assigned per connection)
}

// Bus fans deliveries out to whichever gateway replica holds a device's live session.
type Bus interface {
	Publish(ctx context.Context, user ulid.ID, device uint8, d Delivery) error
	// Subscribe streams deliveries published after the call returns, until ctx is cancelled.
	Subscribe(ctx context.Context, user ulid.ID, device uint8) (<-chan Delivery, error)
}

func streamKey(user ulid.ID, device uint8) string {
	return fmt.Sprintf("aether:dev:%s:%d", user, device)
}

// MemoryBus is a single-process Bus.
type MemoryBus struct {
	mu   sync.Mutex
	subs map[string]map[chan Delivery]struct{}
}

func NewMemoryBus() *MemoryBus { return &MemoryBus{subs: map[string]map[chan Delivery]struct{}{}} }

func (b *MemoryBus) Publish(_ context.Context, user ulid.ID, device uint8, d Delivery) error {
	b.mu.Lock()
	defer b.mu.Unlock()
	for ch := range b.subs[streamKey(user, device)] {
		select {
		case ch <- d:
		default:
			// Slow consumer: the mailbox still holds persisted frames; ephemeral ones are dropped.
		}
	}
	return nil
}

func (b *MemoryBus) Subscribe(ctx context.Context, user ulid.ID, device uint8) (<-chan Delivery, error) {
	ch := make(chan Delivery, 256)
	key := streamKey(user, device)
	b.mu.Lock()
	if b.subs[key] == nil {
		b.subs[key] = map[chan Delivery]struct{}{}
	}
	b.subs[key][ch] = struct{}{}
	b.mu.Unlock()
	go func() {
		<-ctx.Done()
		b.mu.Lock()
		delete(b.subs[key], ch)
		if len(b.subs[key]) == 0 {
			delete(b.subs, key)
		}
		b.mu.Unlock()
		close(ch)
	}()
	return ch, nil
}
