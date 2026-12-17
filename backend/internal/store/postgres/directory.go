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
