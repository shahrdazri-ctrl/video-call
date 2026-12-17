// Package migrations embeds the ordered PostgreSQL schema migrations (NNNN_name.sql).
package migrations

import "embed"

// FS holds every *.sql migration in this directory.
//
//go:embed *.sql
var FS embed.FS
