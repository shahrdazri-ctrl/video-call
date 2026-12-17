package postgres

import (
	"context"
	"errors"

	"github.com/jackc/pgx/v5"

	"github.com/aether/backend/internal/store"
	"github.com/aether/backend/internal/ulid"
)

func (s *Store) PutPreKeys(ctx context.Context, id ulid.ID, dev uint8, up store.PreKeyUpload) error {
	return pgx.BeginFunc(ctx, s.pool, func(tx pgx.Tx) error {
		var one int
		if err := tx.QueryRow(ctx, `SELECT 1 FROM devices WHERE user_id = $1 AND device_id = $2 FOR UPDATE`, id[:], int16(dev)).Scan(&one); err != nil {
			return mapErr(err)
		}
		if sp := up.SignedPreKey; sp != nil {
			if _, err := tx.Exec(ctx, `INSERT INTO signed_prekeys (user_id, device_id, key_id, public_key, signature)
				VALUES ($1, $2, $3, $4, $5)
				ON CONFLICT (user_id, device_id, key_id) DO UPDATE SET public_key = EXCLUDED.public_key,
					signature = EXCLUDED.signature, created_at = now()`,
				id[:], int16(dev), int64(sp.KeyID), sp.PublicKey, sp.Signature); err != nil {
				return mapErr(err)
			}
			// Keep the current key plus one predecessor for in-flight PQXDH initiations.
			if _, err := tx.Exec(ctx, `DELETE FROM signed_prekeys WHERE user_id = $1 AND device_id = $2 AND key_id NOT IN (
				SELECT key_id FROM signed_prekeys WHERE user_id = $1 AND device_id = $2 ORDER BY created_at DESC, key_id DESC LIMIT 2)`,
				id[:], int16(dev)); err != nil {
				return err
			}
		}
		batch := &pgx.Batch{}
		for _, k := range up.OneTimePreKey {
			batch.Queue(`INSERT INTO one_time_prekeys (user_id, device_id, key_id, public_key) VALUES ($1, $2, $3, $4)
				ON CONFLICT (user_id, device_id, key_id) DO UPDATE SET public_key = EXCLUDED.public_key`,
				id[:], int16(dev), int64(k.KeyID), k.PublicKey)
		}
		for _, k := range up.PQPreKeys {
			batch.Queue(`INSERT INTO pq_prekeys (user_id, device_id, key_id, public_key, signature, last_resort) VALUES ($1, $2, $3, $4, $5, false)
				ON CONFLICT (user_id, device_id, key_id) DO UPDATE SET public_key = EXCLUDED.public_key, signature = EXCLUDED.signature, last_resort = false`,
				id[:], int16(dev), int64(k.KeyID), k.PublicKey, k.Signature)
		}
		if lr := up.LastResortPQ; lr != nil {
			batch.Queue(`DELETE FROM pq_prekeys WHERE user_id = $1 AND device_id = $2 AND last_resort`, id[:], int16(dev))
			batch.Queue(`INSERT INTO pq_prekeys (user_id, device_id, key_id, public_key, signature, last_resort) VALUES ($1, $2, $3, $4, $5, true)
				ON CONFLICT (user_id, device_id, key_id) DO UPDATE SET public_key = EXCLUDED.public_key, signature = EXCLUDED.signature, last_resort = true`,
				id[:], int16(dev), int64(lr.KeyID), lr.PublicKey, lr.Signature)
		}
		if batch.Len() == 0 {
			return nil
		}
		return mapErr(tx.SendBatch(ctx, batch).Close())
	})
}

func (s *Store) TakeBundle(ctx context.Context, id ulid.ID, dev uint8) (store.Bundle, error) {
	b := store.Bundle{UserID: id, DeviceID: dev}
	err := pgx.BeginFunc(ctx, s.pool, func(tx pgx.Tx) error {
		var reg int64
		var agreementKey, agreementSig []byte
		if err := tx.QueryRow(ctx, `SELECT d.registration_id, i.public_key, i.agreement_key, i.agreement_signature FROM devices d
			JOIN identity_keys i ON i.user_id = d.user_id WHERE d.user_id = $1 AND d.device_id = $2`, id[:], int16(dev)).
			Scan(&reg, &b.IdentityKey, &agreementKey, &agreementSig); err != nil {
			return mapErr(err)
		}
		if len(agreementKey) > 0 {
			b.IdentityAgreement = &store.IdentityAgreement{Key: agreementKey, Signature: agreementSig}
		}
		b.RegistrationID = uint32(reg)
		var keyID int64
		if err := tx.QueryRow(ctx, `SELECT key_id, public_key, signature FROM signed_prekeys WHERE user_id = $1 AND device_id = $2
			ORDER BY created_at DESC, key_id DESC LIMIT 1`, id[:], int16(dev)).Scan(&keyID, &b.SignedPreKey.PublicKey, &b.SignedPreKey.Signature); err != nil {
			return mapErr(err)
		}
		b.SignedPreKey.KeyID = uint32(keyID)

		// Atomic consumption: concurrent fetchers skip rows another transaction already claimed.
		var otk store.OneTimePreKey
		err := tx.QueryRow(ctx, `DELETE FROM one_time_prekeys WHERE (user_id, device_id, key_id) = (
				SELECT user_id, device_id, key_id FROM one_time_prekeys WHERE user_id = $1 AND device_id = $2
				ORDER BY key_id LIMIT 1 FOR UPDATE SKIP LOCKED)
			RETURNING key_id, public_key`, id[:], int16(dev)).Scan(&keyID, &otk.PublicKey)
		switch {
		case err == nil:
			otk.KeyID = uint32(keyID)
			b.OneTimePreKey = &otk
		case !errors.Is(err, pgx.ErrNoRows):
			return err
		}

		var pq store.PQPreKey
		err = tx.QueryRow(ctx, `DELETE FROM pq_prekeys WHERE (user_id, device_id, key_id) = (
				SELECT user_id, device_id, key_id FROM pq_prekeys WHERE user_id = $1 AND device_id = $2 AND NOT last_resort
				ORDER BY key_id LIMIT 1 FOR UPDATE SKIP LOCKED)
			RETURNING key_id, public_key, signature`, id[:], int16(dev)).Scan(&keyID, &pq.PublicKey, &pq.Signature)
		if errors.Is(err, pgx.ErrNoRows) {
			pq.LastResort = true
			err = tx.QueryRow(ctx, `SELECT key_id, public_key, signature FROM pq_prekeys WHERE user_id = $1 AND device_id = $2 AND last_resort`,
				id[:], int16(dev)).Scan(&keyID, &pq.PublicKey, &pq.Signature)
		}
		switch {
		case err == nil:
			pq.KeyID = uint32(keyID)
			b.PQPreKey = &pq
		case !errors.Is(err, pgx.ErrNoRows):
			return err
		}
		return nil
	})
	return b, err
}

func (s *Store) PreKeyCounts(ctx context.Context, id ulid.ID, dev uint8) (store.PreKeyCounts, error) {
	var c store.PreKeyCounts
	err := s.pool.QueryRow(ctx, `SELECT
			(SELECT count(*) FROM one_time_prekeys WHERE user_id = $1 AND device_id = $2),
			(SELECT count(*) FROM pq_prekeys WHERE user_id = $1 AND device_id = $2 AND NOT last_resort)`,
		id[:], int16(dev)).Scan(&c.OneTime, &c.PQ)
	return c, err
}
