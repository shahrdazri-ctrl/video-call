package relay_test

import (
	"bytes"
	"context"
	"os"
	"testing"
	"time"

	"github.com/redis/go-redis/v9"

	"github.com/aether/backend/internal/relay"
	"github.com/aether/backend/internal/ulid"
)

func itRedis(t *testing.T) *redis.Client {
	t.Helper()
	if os.Getenv("AETHER_IT") != "1" {
		t.Skip("set AETHER_IT=1 with `docker compose up -d redis` to run Redis integration tests")
	}
	addr := os.Getenv("AETHER_REDIS_ADDR")
	if addr == "" {
		addr = "localhost:6379"
	}
	rdb := redis.NewClient(&redis.Options{Addr: addr})
	if err := rdb.Ping(context.Background()).Err(); err != nil {
		t.Fatalf("redis: %v", err)
	}
	t.Cleanup(func() { _ = rdb.Close() })
	return rdb
}

func TestIntegrationRedisBusDelivers(t *testing.T) {
	bus := relay.NewRedisBus(itRedis(t))
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	user := ulid.New()
	// Entries published before Subscribe are not replayed (the mailbox covers them).
	if err := bus.Publish(ctx, user, 1, relay.Delivery{Frame: []byte("old")}); err != nil {
		t.Fatal(err)
	}
	ch, err := bus.Subscribe(ctx, user, 1)
	if err != nil {
		t.Fatal(err)
	}
	other, err := bus.Subscribe(ctx, user, 2)
	if err != nil {
		t.Fatal(err)
	}
	id := ulid.New()
	for i := range 3 {
		if err := bus.Publish(ctx, user, 1, relay.Delivery{MessageID: id, Frame: []byte{byte(i), 0, 0xff}}); err != nil {
			t.Fatal(err)
		}
	}
	for i := range 3 {
		select {
		case d := <-ch:
			if d.MessageID != id || !bytes.Equal(d.Frame, []byte{byte(i), 0, 0xff}) {
				t.Fatalf("delivery %d: %x %x", i, d.MessageID, d.Frame)
			}
		case <-time.After(5 * time.Second):
			t.Fatal("no delivery")
		}
	}
	select {
	case d := <-other:
		t.Fatalf("device 2 got device 1's frame %x", d.Frame)
	case <-time.After(200 * time.Millisecond):
	}
	cancel()
	for range ch {
	}
}

// Two gateway replicas share PostgreSQL-equivalent storage and Redis: a message sent on one reaches a
// device connected to the other.
func TestIntegrationCrossReplicaFanOut(t *testing.T) {
	rdb := itRedis(t)
	a := newEnv(t, relay.NewRedisBus(rdb))
	b := newEnvSharing(t, a, relay.NewRedisBus(rdb))
	alice, bob := a.user(1), a.user(1)
	ca := a.connect(alice, 1)
	cb := b.connect(bob, 1)
	m := message(bob, 0, 0)
	if r := sendMsg(ca, m); r.DeliveredDevices != 1 {
		t.Fatalf("receipt %+v", r)
	}
	if d := cb.next().GetDeliver(); !bytes.Equal(d.GetId(), m.Id) {
		t.Fatal("cross-replica delivery failed")
	}
	cb.quiet(200 * time.Millisecond) // mailbox drain + live copy are de-duplicated
}
