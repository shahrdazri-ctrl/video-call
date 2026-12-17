package relay

import (
	"context"
	"errors"
	"time"

	"github.com/redis/go-redis/v9"

	"github.com/aether/backend/internal/ulid"
)

// RedisBus fans out through one Redis Stream per device (XADD / blocking XREAD), so any replica can reach a
// device connected to any other replica. Streams are capped and expire when idle; durability comes from the
// PostgreSQL mailbox, not from Redis.
type RedisBus struct {
	rdb    *redis.Client
	maxLen int64
	ttl    time.Duration
	block  time.Duration
}

func NewRedisBus(rdb *redis.Client) *RedisBus {
	return &RedisBus{rdb: rdb, maxLen: 1000, ttl: 24 * time.Hour, block: 5 * time.Second}
}

func (b *RedisBus) Publish(ctx context.Context, user ulid.ID, device uint8, d Delivery) error {
	key := streamKey(user, device)
	pipe := b.rdb.Pipeline()
	pipe.XAdd(ctx, &redis.XAddArgs{Stream: key, MaxLen: b.maxLen, Approx: true, Values: map[string]any{"id": d.MessageID[:], "f": d.Frame}})
	pipe.Expire(ctx, key, b.ttl)
	_, err := pipe.Exec(ctx)
	return err
}

func (b *RedisBus) Subscribe(ctx context.Context, user ulid.ID, device uint8) (<-chan Delivery, error) {
	key := streamKey(user, device)
	// Start after the newest existing entry so nothing published after Subscribe returns is missed.
	last := "0-0"
	msgs, err := b.rdb.XRevRangeN(ctx, key, "+", "-", 1).Result()
	if err != nil && !errors.Is(err, redis.Nil) {
		return nil, err
	}
	if len(msgs) == 1 {
		last = msgs[0].ID
	}
	out := make(chan Delivery, 256)
	go func() {
		defer close(out)
		for ctx.Err() == nil {
			res, err := b.rdb.XRead(ctx, &redis.XReadArgs{Streams: []string{key, last}, Count: 100, Block: b.block}).Result()
			if errors.Is(err, redis.Nil) {
				continue
			}
			if err != nil {
				if ctx.Err() != nil {
					return
				}
				select { // transient Redis error: back off briefly
				case <-time.After(500 * time.Millisecond):
				case <-ctx.Done():
					return
				}
				continue
			}
			for _, s := range res {
				for _, m := range s.Messages {
					last = m.ID
					var d Delivery
					if v, ok := m.Values["id"].(string); ok && len(v) == 16 {
						copy(d.MessageID[:], v)
					}
					if v, ok := m.Values["f"].(string); ok {
						d.Frame = []byte(v)
					}
					select {
					case out <- d:
					case <-ctx.Done():
						return
					}
				}
			}
		}
	}()
	return out, nil
}
