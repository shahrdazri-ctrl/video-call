package postgres

import (
	"context"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/aether/backend/internal/store"
	"github.com/aether/backend/internal/ulid"
)

var _ store.MailboxStore = (*Store)(nil)

func (s *Store) Enqueue(ctx context.Context, envs []store.Envelope) error {
	if len(envs) == 0 {
		return nil
	}
	batch := &pgx.Batch{}
	for _, e := range envs {
		var deliverAt *time.Time
		if !e.DeliverAt.IsZero() {
			d := e.DeliverAt
			deliverAt = &d
		}
		ts := e.ServerTS
		if ts.IsZero() {
			ts = time.Now()
		}
		// Devices removed meanwhile are skipped instead of failing the whole fan-out.
		var expiresAt *time.Time
		if !e.ExpiresAt.IsZero() {
			x := e.ExpiresAt
			expiresAt = &x
		}
		// A NULL expiry keeps the column default (30 days); stories pass their own 24-hour deadline.
		batch.Queue(`INSERT INTO mailbox_queues (user_id, device_id, message_id, envelope, server_ts, deliver_at, expires_at)
			SELECT $1, $2, $3, $4, $5, $6, COALESCE($7, now() + interval '30 days')
			WHERE EXISTS (SELECT 1 FROM devices WHERE user_id = $1 AND device_id = $2)
			ON CONFLICT (user_id, device_id, message_id) DO NOTHING`,
			e.UserID[:], int16(e.DeviceID), e.MessageID[:], e.Payload, ts, deliverAt, expiresAt)
	}
	return s.pool.SendBatch(ctx, batch).Close()
}

func (s *Store) Pending(ctx context.Context, id ulid.ID, dev uint8, afterSeq int64, now time.Time, limit int) ([]store.Envelope, error) {
	rows, err := s.pool.Query(ctx, `SELECT message_id, envelope, server_ts, deliver_at, seq FROM mailbox_queues
		WHERE user_id = $1 AND device_id = $2 AND seq > $3 AND (deliver_at IS NULL OR deliver_at <= $4) AND expires_at > $4
		ORDER BY seq LIMIT $5`, id[:], int16(dev), afterSeq, now, limit)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []store.Envelope
	for rows.Next() {
		e := store.Envelope{UserID: id, DeviceID: dev}
		var msg []byte
		var deliverAt *time.Time
		if err := rows.Scan(&msg, &e.Payload, &e.ServerTS, &deliverAt, &e.Seq); err != nil {
			return nil, err
		}
		e.MessageID = idOf(msg)
		if deliverAt != nil {
			e.DeliverAt = *deliverAt
		}
		out = append(out, e)
	}
	return out, rows.Err()
}

func (s *Store) Ack(ctx context.Context, id ulid.ID, dev uint8, ids []ulid.ID) (int, error) {
	if len(ids) == 0 {
		return 0, nil
	}
	raw := make([][]byte, len(ids))
	for i := range ids {
		raw[i] = ids[i][:]
	}
	tag, err := s.pool.Exec(ctx, `DELETE FROM mailbox_queues WHERE user_id = $1 AND device_id = $2 AND message_id = ANY($3)`, id[:], int16(dev), raw)
	return int(tag.RowsAffected()), err
}
