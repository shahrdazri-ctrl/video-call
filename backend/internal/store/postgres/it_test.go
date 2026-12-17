package postgres

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"os"
	"testing"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"

	"github.com/aether/backend/internal/store/storetest"
	"github.com/aether/backend/migrations"
)

// itPool connects to the compose PostgreSQL in a fresh, private schema. Skipped unless AETHER_IT=1.
func itPool(t *testing.T) *pgxpool.Pool {
	t.Helper()
	if os.Getenv("AETHER_IT") != "1" {
		t.Skip("integration test: set AETHER_IT=1 with `docker compose up -d postgres`")
	}
	url := os.Getenv("AETHER_IT_DATABASE_URL")
	if url == "" {
		url = "postgres://aether:aether-dev@localhost:5432/aether?sslmode=disable"
	}
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	admin, err := Open(ctx, url)
	if err != nil {
		t.Fatal(err)
	}
	b := make([]byte, 6)
	_, _ = rand.Read(b)
	schema := "it_" + hex.EncodeToString(b)
	if _, err := admin.Exec(ctx, "CREATE SCHEMA "+schema); err != nil {
		t.Fatal(err)
	}
	cfg, err := pgxpool.ParseConfig(url)
	if err != nil {
		t.Fatal(err)
	}
	cfg.ConnConfig.RuntimeParams["search_path"] = schema
	pool, err := pgxpool.NewWithConfig(ctx, cfg)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() {
		pool.Close()
		_, _ = admin.Exec(context.Background(), "DROP SCHEMA "+schema+" CASCADE")
		admin.Close()
	})
	ms, err := LoadMigrations(migrations.FS)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := Migrate(ctx, pool, ms); err != nil {
		t.Fatal(err)
	}
	return pool
}

func TestIntegrationMigrationsApplyOnceAndCreateSchema(t *testing.T) {
	pool := itPool(t)
	ctx := context.Background()
	ms, _ := LoadMigrations(migrations.FS)
	again, err := Migrate(ctx, pool, ms)
	if err != nil {
		t.Fatal(err)
	}
	if len(again) != 0 {
		t.Fatalf("re-run applied %v", again)
	}
	var n int
	if err := pool.QueryRow(ctx, `SELECT count(*) FROM schema_migrations`).Scan(&n); err != nil || n != len(ms) {
		t.Fatalf("schema_migrations has %d rows (%v)", n, err)
	}
	for _, table := range []string{"users", "devices", "identity_keys", "signed_prekeys", "one_time_prekeys",
		"pq_prekeys", "mailbox_queues", "groups", "group_members", "channels", "stories", "media_chunks"} {
		var exists bool
		if err := pool.QueryRow(ctx, `SELECT to_regclass($1) IS NOT NULL`, table).Scan(&exists); err != nil || !exists {
			t.Errorf("table %s missing (%v)", table, err)
		}
	}
	// Constraint smoke test: ULIDs must be 16 bytes.
	if _, err := pool.Exec(ctx, `INSERT INTO users (id, phone_hash) VALUES ($1, $2)`, []byte{1, 2, 3}, make([]byte, 32)); err == nil {
		t.Fatal("short id accepted")
	}
}

func TestIntegrationAccounts(t *testing.T) { storetest.Accounts(t, New(itPool(t))) }

func TestIntegrationPushEndpoints(t *testing.T) { storetest.PushEndpoints(t, New(itPool(t))) }

func TestIntegrationAccountSecurity(t *testing.T) { storetest.AccountSecurity(t, New(itPool(t))) }

func TestIntegrationKeys(t *testing.T) {
	s := New(itPool(t))
	storetest.Keys(t, s, s)
}

func TestIntegrationMailbox(t *testing.T) {
	s := New(itPool(t))
	storetest.Mailbox(t, s, s)
}

func TestIntegrationMedia(t *testing.T) {
	s := New(itPool(t))
	storetest.Media(t, s, s)
}

func TestIntegrationDirectory(t *testing.T) {
	s := New(itPool(t))
	storetest.Directory(t, s, s)
}
