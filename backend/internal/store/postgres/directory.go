package postgres

import (
	"context"
	"errors"

	"github.com/jackc/pgx/v5"

	"github.com/aether/backend/internal/store"
	"github.com/aether/backend/internal/ulid"
)

var _ store.DirectoryStore = (*Store)(nil)

func (s *Store) SetUsername(ctx context.Context, id ulid.ID, username string) error {
	return pgx.BeginFunc(ctx, s.pool, func(tx pgx.Tx) error {
		var exists bool
		if err := tx.QueryRow(ctx, `SELECT EXISTS (SELECT 1 FROM users WHERE id = $1)`, id[:]).Scan(&exists); err != nil {
			return mapErr(err)
		}
		if !exists {
			return store.ErrNotFound
		}
		if username == "" {
			_, err := tx.Exec(ctx, `DELETE FROM usernames WHERE user_id = $1`, id[:])
			return mapErr(err)
		}
		_, err := tx.Exec(ctx, `
			INSERT INTO usernames (user_id, username) VALUES ($1, $2)
			ON CONFLICT (user_id) DO UPDATE SET username = EXCLUDED.username, claimed_at = now()`, id[:], username)
		return mapErr(err)
	})
}

func (s *Store) Username(ctx context.Context, id ulid.ID) (string, error) {
	var name string
	err := s.pool.QueryRow(ctx, `
		SELECT COALESCE(n.username, '') FROM users u LEFT JOIN usernames n ON n.user_id = u.id WHERE u.id = $1`, id[:]).Scan(&name)
	return name, mapErr(err)
}

func (s *Store) UserByUsername(ctx context.Context, username string) (ulid.ID, error) {
	var raw []byte
	err := s.pool.QueryRow(ctx, `SELECT user_id FROM usernames WHERE username = $1`, username).Scan(&raw)
	if errors.Is(err, pgx.ErrNoRows) {
		return ulid.ID{}, store.ErrNotFound
	}
	if err != nil {
		return ulid.ID{}, mapErr(err)
	}
	return idOf(raw), nil
}

func (s *Store) SetDiscovery(ctx context.Context, id ulid.ID, bucket int, tag []byte) error {
	return pgx.BeginFunc(ctx, s.pool, func(tx pgx.Tx) error {
		var exists bool
		if err := tx.QueryRow(ctx, `SELECT EXISTS (SELECT 1 FROM users WHERE id = $1)`, id[:]).Scan(&exists); err != nil {
			return mapErr(err)
		}
		if !exists {
			return store.ErrNotFound
		}
		if _, err := tx.Exec(ctx, `DELETE FROM discovery_entries WHERE tag = $1 AND user_id <> $2`, tag, id[:]); err != nil {
			return mapErr(err)
		}
		_, err := tx.Exec(ctx, `
			INSERT INTO discovery_entries (user_id, bucket, tag) VALUES ($1, $2, $3)
			ON CONFLICT (user_id) DO UPDATE SET bucket = EXCLUDED.bucket, tag = EXCLUDED.tag`, id[:], bucket, tag)
		return mapErr(err)
	})
}

func (s *Store) DiscoveryEntries(ctx context.Context, buckets []int) ([]store.DiscoveryEntry, error) {
	if len(buckets) == 0 {
		return nil, nil
	}
	b32 := make([]int32, len(buckets))
	for i, b := range buckets {
		b32[i] = int32(b)
	}
	rows, err := s.pool.Query(ctx, `SELECT user_id, bucket, tag FROM discovery_entries WHERE bucket = ANY($1) ORDER BY user_id`, b32)
	if err != nil {
		return nil, mapErr(err)
	}
	defer rows.Close()
	var out []store.DiscoveryEntry
	for rows.Next() {
		var raw []byte
		var e store.DiscoveryEntry
		if err := rows.Scan(&raw, &e.Bucket, &e.Tag); err != nil {
			return nil, mapErr(err)
		}
		e.UserID = idOf(raw)
		out = append(out, e)
	}
	return out, mapErr(rows.Err())
}
