package postgres

import (
	"regexp"
	"strings"
	"testing"
	"testing/fstest"

	"github.com/aether/backend/migrations"
)

func TestEmbeddedMigrationsLoadInOrder(t *testing.T) {
	ms, err := LoadMigrations(migrations.FS)
	if err != nil {
		t.Fatal(err)
	}
	if len(ms) < 2 || ms[0].Version != 1 || ms[0].Name != "core_schema" {
		t.Fatalf("unexpected migrations %+v", ms)
	}
	required := []string{"users", "devices", "identity_keys", "signed_prekeys", "one_time_prekeys", "pq_prekeys",
		"mailbox_queues", "groups", "group_members", "channels", "stories", "media_chunks"}
	all := ""
	for _, m := range ms {
		all += m.SQL
	}
	for _, table := range required {
		if !strings.Contains(all, "CREATE TABLE "+table+" (") {
			t.Errorf("missing table %s", table)
		}
	}
}

func TestLoadRejectsGapsAndBadNames(t *testing.T) {
	gap := fstest.MapFS{"0001_a.sql": {Data: []byte("SELECT 1")}, "0003_c.sql": {Data: []byte("SELECT 1")}}
	if _, err := LoadMigrations(gap); err == nil {
		t.Fatal("gap accepted")
	}
	bad := fstest.MapFS{"0001_a.sql": {Data: []byte("SELECT 1")}, "2_b.sql": {Data: []byte("SELECT 1")}}
	if _, err := LoadMigrations(bad); err == nil {
		t.Fatal("bad name accepted")
	}
	if _, err := LoadMigrations(fstest.MapFS{}); err == nil {
		t.Fatal("empty accepted")
	}
}

// The server must never hold message plaintext: free-text columns are restricted to an allowlist of
// non-content metadata, and payload columns must be opaque bytea.
func TestSchemaHasNoPlaintextMessageColumns(t *testing.T) {
	ms, err := LoadMigrations(migrations.FS)
	if err != nil {
		t.Fatal(err)
	}
	column := regexp.MustCompile(`(?m)^\s{4}([a-z_]+)\s+(text|varchar|character varying|bytea|jsonb|json)\b`)
	// username: the public @handle a user chooses to publish (Phase 083), never message content.
	textAllowed := map[string]bool{"object_key": true, "purpose": true, "name": true, "username": true}
	forbidden := regexp.MustCompile(`^(body|plaintext|content|message|message_text|caption|phone|phone_number|title|description|text)$`)
	for _, m := range ms {
		for _, c := range column.FindAllStringSubmatch(m.SQL, -1) {
			name, typ := c[1], c[2]
			if forbidden.MatchString(name) {
				t.Errorf("%04d: column %q looks like plaintext content", m.Version, name)
			}
			if typ != "bytea" && !textAllowed[name] {
				t.Errorf("%04d: column %q has free-text type %s", m.Version, name, typ)
			}
		}
	}
	// `name` is only allowed in schema_migrations (created by the migrator, not in these files).
	for _, m := range ms {
		if regexp.MustCompile(`(?m)^\s{4}name\s`).MatchString(m.SQL) {
			t.Errorf("%04d: plaintext name column", m.Version)
		}
	}
}
