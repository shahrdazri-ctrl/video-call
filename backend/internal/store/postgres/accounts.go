package postgres

import (
	"context"
	"errors"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgconn"
	"github.com/jackc/pgx/v5/pgxpool"

	"github.com/aether/backend/internal/store"
	"github.com/aether/backend/internal/ulid"
)

// Store implements the store interfaces on PostgreSQL.
type Store struct {
	pool *pgxpool.Pool
}

var (
	_ store.AccountStore = (*Store)(nil)
	_ store.KeyStore     = (*Store)(nil)
)

// New wraps a migrated pool.
func New(pool *pgxpool.Pool) *Store { return &Store{pool: pool} }

func idOf(b []byte) ulid.ID {
	var id ulid.ID
	copy(id[:], b)
	return id
}

func mapErr(err error) error {
	if errors.Is(err, pgx.ErrNoRows) {
		return store.ErrNotFound
	}
	var pg *pgconn.PgError
	if errors.As(err, &pg) {
		switch pg.Code {
		case "23505": // unique_violation
			return store.ErrConflict
		case "23503", "23514": // foreign_key_violation, check_violation
			return errors.Join(store.ErrInvalidInput, err)
		}
	}
	return err
}

func (s *Store) CreateVerification(ctx context.Context, v store.VerificationSession) error {
	_, err := s.pool.Exec(ctx, `INSERT INTO verification_sessions
		(id, phone_hash, code_hash, attempts, expires_at, discovery_bucket, discovery_tag)
		VALUES ($1, $2, $3, $4, $5, $6, $7)`, v.ID[:], v.PhoneHash, v.CodeHash, v.Attempts, v.ExpiresAt, v.DiscoveryBucket, v.DiscoveryTag)
	return mapErr(err)
}

func (s *Store) GetVerification(ctx context.Context, id ulid.ID) (store.VerificationSession, error) {
	v := store.VerificationSession{ID: id}
	err := s.pool.QueryRow(ctx, `SELECT phone_hash, code_hash, attempts, expires_at, discovery_bucket, discovery_tag
		FROM verification_sessions WHERE id = $1`,
		id[:]).Scan(&v.PhoneHash, &v.CodeHash, &v.Attempts, &v.ExpiresAt, &v.DiscoveryBucket, &v.DiscoveryTag)
	return v, mapErr(err)
}

func (s *Store) BumpVerificationAttempts(ctx context.Context, id ulid.ID) (int, error) {
	var n int
	err := s.pool.QueryRow(ctx, `UPDATE verification_sessions SET attempts = attempts + 1 WHERE id = $1 RETURNING attempts`, id[:]).Scan(&n)
	return n, mapErr(err)
}

func (s *Store) DeleteVerification(ctx context.Context, id ulid.ID) error {
	_, err := s.pool.Exec(ctx, `DELETE FROM verification_sessions WHERE id = $1`, id[:])
	return err
}

func (s *Store) PutChallenge(ctx context.Context, c store.Challenge) error {
	var user []byte
	var dev *int16
	if !c.UserID.IsZero() {
		user = c.UserID[:]
	}
	if c.DeviceID != 0 {
		d := int16(c.DeviceID)
		dev = &d
	}
	_, err := s.pool.Exec(ctx, `INSERT INTO auth_challenges (nonce, purpose, user_id, device_id, expires_at) VALUES ($1, $2, $3, $4, $5)`,
		c.Nonce, string(c.Purpose), user, dev, c.ExpiresAt)
	return mapErr(err)
}

func (s *Store) TakeChallenge(ctx context.Context, nonce []byte, now time.Time) (store.Challenge, error) {
	c := store.Challenge{Nonce: nonce}
	var purpose string
	var user []byte
	var dev *int16
	err := s.pool.QueryRow(ctx, `DELETE FROM auth_challenges WHERE nonce = $1 RETURNING purpose, user_id, device_id, expires_at`, nonce).
		Scan(&purpose, &user, &dev, &c.ExpiresAt)
	if err != nil {
		return store.Challenge{}, mapErr(err)
	}
	if !now.Before(c.ExpiresAt) {
		return store.Challenge{}, store.ErrNotFound
	}
	c.Purpose = store.ChallengePurpose(purpose)
	c.UserID = idOf(user)
	if dev != nil {
		c.DeviceID = uint8(*dev)
	}
	return c, nil
}

const userCols = `id, phone_hash, passkey_credential_id, passkey_public_key, passkey_sign_count, registration_lock, created_at`

func scanUser(row pgx.Row) (store.User, error) {
	var u store.User
	var id []byte
	var count int64
	if err := row.Scan(&id, &u.PhoneHash, &u.PasskeyCredentialID, &u.PasskeyPublicKey, &count, &u.RegistrationLock, &u.CreatedAt); err != nil {
		return u, mapErr(err)
	}
	u.ID = idOf(id)
	u.PasskeySignCount = uint32(count)
	return u, nil
}

func (s *Store) Register(ctx context.Context, r store.Registration) (store.User, error) {
	if r.User.PhoneHash == nil && r.User.PasskeyCredentialID == nil {
		return store.User{}, store.ErrInvalidInput
	}
	var out store.User
	err := pgx.BeginFunc(ctx, s.pool, func(tx pgx.Tx) error {
		existing, err := scanUser(tx.QueryRow(ctx, `SELECT `+userCols+` FROM users
			WHERE ($1::bytea IS NOT NULL AND phone_hash = $1) OR ($2::bytea IS NOT NULL AND passkey_credential_id = $2)
			FOR UPDATE`, r.User.PhoneHash, r.User.PasskeyCredentialID))
		u := r.User
		u.RegistrationLock = nil
		switch {
		case err == nil:
			u.ID, u.CreatedAt, u.RegistrationLock = existing.ID, existing.CreatedAt, existing.RegistrationLock
			if u.PhoneHash == nil {
				u.PhoneHash = existing.PhoneHash
			}
			if u.PasskeyCredentialID == nil {
				u.PasskeyCredentialID, u.PasskeyPublicKey, u.PasskeySignCount = existing.PasskeyCredentialID, existing.PasskeyPublicKey, existing.PasskeySignCount
			}
			// Re-registration: every device (and, by cascade, its prekeys and mailbox) is removed.
			if _, err := tx.Exec(ctx, `DELETE FROM devices WHERE user_id = $1`, u.ID[:]); err != nil {
				return err
			}
			if _, err := tx.Exec(ctx, `UPDATE users SET phone_hash = $2, passkey_credential_id = $3, passkey_public_key = $4,
				passkey_sign_count = $5 WHERE id = $1`, u.ID[:], u.PhoneHash, u.PasskeyCredentialID, u.PasskeyPublicKey, int64(u.PasskeySignCount)); err != nil {
				return mapErr(err)
			}
		case errors.Is(err, store.ErrNotFound):
			if err := tx.QueryRow(ctx, `INSERT INTO users (id, phone_hash, passkey_credential_id, passkey_public_key, passkey_sign_count)
				VALUES ($1, $2, $3, $4, $5) RETURNING created_at`, u.ID[:], u.PhoneHash, u.PasskeyCredentialID, u.PasskeyPublicKey,
				int64(u.PasskeySignCount)).Scan(&u.CreatedAt); err != nil {
				return mapErr(err)
			}
		default:
			return err
		}
		var agreementKey, agreementSig []byte
		if a := r.IdentityAgreement; a != nil {
			agreementKey, agreementSig = a.Key, a.Signature
		}
		if _, err := tx.Exec(ctx, `INSERT INTO identity_keys (user_id, public_key, agreement_key, agreement_signature) VALUES ($1, $2, $3, $4)
			ON CONFLICT (user_id) DO UPDATE SET public_key = EXCLUDED.public_key, agreement_key = EXCLUDED.agreement_key,
			agreement_signature = EXCLUDED.agreement_signature, updated_at = now()`, u.ID[:], r.IdentityKey, agreementKey, agreementSig); err != nil {
			return mapErr(err)
		}
		d := r.Primary
		if _, err := tx.Exec(ctx, `INSERT INTO devices (user_id, device_id, auth_key, registration_id, encrypted_name)
			VALUES ($1, $2, $3, $4, $5)`, u.ID[:], int16(store.PrimaryDevice), d.AuthKey, int64(d.RegistrationID), d.EncryptedName); err != nil {
			return mapErr(err)
		}
		out = u
		return nil
	})
	return out, err
}

func (s *Store) UserByPhoneHash(ctx context.Context, h []byte) (store.User, error) {
	return scanUser(s.pool.QueryRow(ctx, `SELECT `+userCols+` FROM users WHERE phone_hash = $1`, h))
}

func (s *Store) UserByPasskey(ctx context.Context, cred []byte) (store.User, error) {
	return scanUser(s.pool.QueryRow(ctx, `SELECT `+userCols+` FROM users WHERE passkey_credential_id = $1`, cred))
}

func (s *Store) UpdatePasskeySignCount(ctx context.Context, id ulid.ID, count uint32) error {
	tag, err := s.pool.Exec(ctx, `UPDATE users SET passkey_sign_count = $2 WHERE id = $1`, id[:], int64(count))
	if err == nil && tag.RowsAffected() == 0 {
		return store.ErrNotFound
	}
	return err
}

func (s *Store) GetUser(ctx context.Context, id ulid.ID) (store.User, error) {
	return scanUser(s.pool.QueryRow(ctx, `SELECT `+userCols+` FROM users WHERE id = $1`, id[:]))
}

func (s *Store) SetRegistrationLock(ctx context.Context, id ulid.ID, lockHash []byte) error {
	tag, err := s.pool.Exec(ctx, `UPDATE users SET registration_lock = $2 WHERE id = $1`, id[:], lockHash)
	if err == nil && tag.RowsAffected() == 0 {
		return store.ErrNotFound
	}
	return mapErr(err)
}

const passkeyCols = `user_id, credential_id, public_key, sign_count, created_at, last_used_at`

func scanPasskey(row pgx.Row) (store.AccountPasskey, error) {
	var p store.AccountPasskey
	var user []byte
	var count int64
	if err := row.Scan(&user, &p.CredentialID, &p.PublicKey, &count, &p.CreatedAt, &p.LastUsedAt); err != nil {
		return p, mapErr(err)
	}
	p.UserID, p.SignCount = idOf(user), uint32(count)
	return p, nil
}

func (s *Store) AddPasskey(ctx context.Context, p store.AccountPasskey) error {
	if len(p.CredentialID) == 0 || len(p.PublicKey) == 0 {
		return store.ErrInvalidInput
	}
	return pgx.BeginFunc(ctx, s.pool, func(tx pgx.Tx) error {
		var exists bool
		if err := tx.QueryRow(ctx, `SELECT EXISTS (SELECT 1 FROM users WHERE id = $1 FOR UPDATE)`, p.UserID[:]).Scan(&exists); err != nil {
			return mapErr(err)
		}
		if !exists {
			return store.ErrNotFound
		}
		var taken bool
		if err := tx.QueryRow(ctx, `SELECT EXISTS (SELECT 1 FROM users WHERE passkey_credential_id = $1)`, p.CredentialID).Scan(&taken); err != nil {
			return mapErr(err)
		}
		if taken {
			return store.ErrConflict
		}
		created := p.CreatedAt
		if created.IsZero() {
			created = time.Now()
		}
		_, err := tx.Exec(ctx, `INSERT INTO account_passkeys (credential_id, user_id, public_key, sign_count, created_at)
			VALUES ($1, $2, $3, $4, $5)`, p.CredentialID, p.UserID[:], p.PublicKey, int64(p.SignCount), created)
		return mapErr(err)
	})
}

func (s *Store) ListPasskeys(ctx context.Context, id ulid.ID) ([]store.AccountPasskey, error) {
	rows, err := s.pool.Query(ctx, `SELECT `+passkeyCols+` FROM account_passkeys WHERE user_id = $1
		ORDER BY created_at, credential_id`, id[:])
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []store.AccountPasskey
	for rows.Next() {
		p, err := scanPasskey(rows)
		if err != nil {
			return nil, err
		}
		out = append(out, p)
	}
	return out, rows.Err()
}

func (s *Store) PasskeyByCredential(ctx context.Context, cred []byte) (store.AccountPasskey, error) {
	return scanPasskey(s.pool.QueryRow(ctx, `SELECT `+passkeyCols+` FROM account_passkeys WHERE credential_id = $1`, cred))
}

func (s *Store) TouchPasskey(ctx context.Context, id ulid.ID, cred []byte, count uint32, at time.Time) error {
	tag, err := s.pool.Exec(ctx, `UPDATE account_passkeys SET sign_count = $3, last_used_at = $4
		WHERE user_id = $1 AND credential_id = $2`, id[:], cred, int64(count), at)
	if err == nil && tag.RowsAffected() == 0 {
		return store.ErrNotFound
	}
	return mapErr(err)
}

func (s *Store) RemovePasskey(ctx context.Context, id ulid.ID, cred []byte) error {
	tag, err := s.pool.Exec(ctx, `DELETE FROM account_passkeys WHERE user_id = $1 AND credential_id = $2`, id[:], cred)
	if err == nil && tag.RowsAffected() == 0 {
		return store.ErrNotFound
	}
	return mapErr(err)
}

func (s *Store) SetIdentityAgreement(ctx context.Context, id ulid.ID, a store.IdentityAgreement) error {
	tag, err := s.pool.Exec(ctx, `UPDATE identity_keys SET agreement_key = $2, agreement_signature = $3, updated_at = now()
		WHERE user_id = $1`, id[:], a.Key, a.Signature)
	if err == nil && tag.RowsAffected() == 0 {
		return store.ErrNotFound
	}
	return mapErr(err)
}

func (s *Store) IdentityKey(ctx context.Context, id ulid.ID) ([]byte, error) {
	var k []byte
	err := s.pool.QueryRow(ctx, `SELECT public_key FROM identity_keys WHERE user_id = $1`, id[:]).Scan(&k)
	return k, mapErr(err)
}

const deviceCols = `user_id, device_id, auth_key, registration_id, encrypted_name, created_at, last_seen_at, push_kind, push_address`

func scanDevice(row pgx.Row) (store.Device, error) {
	var d store.Device
	var user []byte
	var dev int16
	var reg int64
	var pushKind, pushAddress *string
	if err := row.Scan(&user, &dev, &d.AuthKey, &reg, &d.EncryptedName, &d.CreatedAt, &d.LastSeenAt, &pushKind, &pushAddress); err != nil {
		return d, mapErr(err)
	}
	if pushKind != nil && pushAddress != nil {
		d.Push = &store.PushEndpoint{Kind: store.PushKind(*pushKind), Address: *pushAddress}
	}
	d.UserID, d.DeviceID, d.RegistrationID = idOf(user), uint8(dev), uint32(reg)
	return d, nil
}

func (s *Store) GetDevice(ctx context.Context, id ulid.ID, dev uint8) (store.Device, error) {
	return scanDevice(s.pool.QueryRow(ctx, `SELECT `+deviceCols+` FROM devices WHERE user_id = $1 AND device_id = $2`, id[:], int16(dev)))
}

func (s *Store) ListDevices(ctx context.Context, id ulid.ID) ([]store.Device, error) {
	rows, err := s.pool.Query(ctx, `SELECT `+deviceCols+` FROM devices WHERE user_id = $1 ORDER BY device_id`, id[:])
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []store.Device
	for rows.Next() {
		d, err := scanDevice(rows)
		if err != nil {
			return nil, err
		}
		out = append(out, d)
	}
	return out, rows.Err()
}

func (s *Store) AddDevice(ctx context.Context, d store.Device) (store.Device, error) {
	var out store.Device
	err := pgx.BeginFunc(ctx, s.pool, func(tx pgx.Tx) error {
		// Lock the account row so concurrent links cannot pick the same id.
		var one int
		if err := tx.QueryRow(ctx, `SELECT 1 FROM users WHERE id = $1 FOR UPDATE`, d.UserID[:]).Scan(&one); err != nil {
			return mapErr(err)
		}
		var free *int16
		if err := tx.QueryRow(ctx, `SELECT min(g)::smallint FROM generate_series(2, $2::int) g
			WHERE NOT EXISTS (SELECT 1 FROM devices WHERE user_id = $1 AND device_id = g)`, d.UserID[:], store.MaxDevices).Scan(&free); err != nil {
			return err
		}
		if free == nil {
			return store.ErrDeviceLimit
		}
		var err error
		out, err = scanDevice(tx.QueryRow(ctx, `INSERT INTO devices (user_id, device_id, auth_key, registration_id, encrypted_name)
			VALUES ($1, $2, $3, $4, $5) RETURNING `+deviceCols, d.UserID[:], *free, d.AuthKey, int64(d.RegistrationID), d.EncryptedName))
		return err
	})
	return out, err
}

func (s *Store) RemoveDevice(ctx context.Context, id ulid.ID, dev uint8) error {
	tag, err := s.pool.Exec(ctx, `DELETE FROM devices WHERE user_id = $1 AND device_id = $2`, id[:], int16(dev))
	if err == nil && tag.RowsAffected() == 0 {
		return store.ErrNotFound
	}
	return err
}

func (s *Store) SetPushEndpoint(ctx context.Context, id ulid.ID, dev uint8, e *store.PushEndpoint) error {
	var kind, address *string
	if e != nil {
		k := string(e.Kind)
		kind, address = &k, &e.Address
	}
	tag, err := s.pool.Exec(ctx, `UPDATE devices SET push_kind = $3, push_address = $4 WHERE user_id = $1 AND device_id = $2`,
		id[:], int16(dev), kind, address)
	if err == nil && tag.RowsAffected() == 0 {
		return store.ErrNotFound
	}
	return mapErr(err)
}

func (s *Store) TouchDevice(ctx context.Context, id ulid.ID, dev uint8, at time.Time) error {
	tag, err := s.pool.Exec(ctx, `UPDATE devices SET last_seen_at = $3 WHERE user_id = $1 AND device_id = $2`, id[:], int16(dev), at)
	if err == nil && tag.RowsAffected() == 0 {
		return store.ErrNotFound
	}
	return err
}

func (s *Store) PutProvisioning(ctx context.Context, id, envelope []byte, expiresAt time.Time) error {
	_, err := s.pool.Exec(ctx, `DELETE FROM provisioning_envelopes WHERE expires_at <= now()`)
	if err != nil {
		return mapErr(err)
	}
	_, err = s.pool.Exec(ctx, `INSERT INTO provisioning_envelopes (id, envelope, expires_at) VALUES ($1, $2, $3)`, id, envelope, expiresAt)
	return mapErr(err)
}

func (s *Store) TakeProvisioning(ctx context.Context, id []byte, now time.Time) ([]byte, error) {
	var envelope []byte
	var expires time.Time
	err := s.pool.QueryRow(ctx, `DELETE FROM provisioning_envelopes WHERE id = $1 RETURNING envelope, expires_at`, id).Scan(&envelope, &expires)
	if err != nil {
		return nil, mapErr(err)
	}
	if !now.Before(expires) {
		return nil, store.ErrNotFound
	}
	return envelope, nil
}

func (s *Store) PutHistoryChunk(ctx context.Context, user ulid.ID, transfer []byte, index int, data []byte, expiresAt time.Time) error {
	if _, err := s.pool.Exec(ctx, `DELETE FROM history_chunks WHERE expires_at <= now()`); err != nil {
		return mapErr(err)
	}
	_, err := s.pool.Exec(ctx, `INSERT INTO history_chunks (user_id, transfer_id, idx, data, expires_at) VALUES ($1, $2, $3, $4, $5)
		ON CONFLICT (user_id, transfer_id, idx) DO UPDATE SET data = EXCLUDED.data, expires_at = EXCLUDED.expires_at`,
		user[:], transfer, index, data, expiresAt)
	return mapErr(err)
}

func (s *Store) GetHistoryChunk(ctx context.Context, user ulid.ID, transfer []byte, index int, now time.Time) ([]byte, error) {
	var data []byte
	err := s.pool.QueryRow(ctx, `SELECT data FROM history_chunks WHERE user_id = $1 AND transfer_id = $2 AND idx = $3 AND expires_at > $4`,
		user[:], transfer, index, now).Scan(&data)
	return data, mapErr(err)
}

func (s *Store) DeleteHistory(ctx context.Context, user ulid.ID, transfer []byte) error {
	_, err := s.pool.Exec(ctx, `DELETE FROM history_chunks WHERE user_id = $1 AND transfer_id = $2`, user[:], transfer)
	return mapErr(err)
}

// DeleteAccount deletes the users row; every per-user table cascades from it (migrations 0001-0009). Challenges
// carry no foreign key, so the account's pending ones are removed explicitly.
func (s *Store) DeleteAccount(ctx context.Context, d store.AccountDeletion) error {
	return pgx.BeginFunc(ctx, s.pool, func(tx pgx.Tx) error {
		tag, err := tx.Exec(ctx, `DELETE FROM users WHERE id = $1`, d.UserID[:])
		if err != nil {
			return err
		}
		if tag.RowsAffected() == 0 {
			return store.ErrNotFound
		}
		if _, err := tx.Exec(ctx, `DELETE FROM auth_challenges WHERE user_id = $1`, d.UserID[:]); err != nil {
			return err
		}
		_, err = tx.Exec(ctx, `INSERT INTO account_deletions (user_id, channel, deleted_at) VALUES ($1, $2, $3)
			ON CONFLICT (user_id) DO NOTHING`, d.UserID[:], int16(d.Channel), d.DeletedAt)
		return err
	})
}

func (s *Store) AccountDeletion(ctx context.Context, id ulid.ID) (store.AccountDeletion, error) {
	d := store.AccountDeletion{UserID: id}
	var channel int16
	err := s.pool.QueryRow(ctx, `SELECT channel, deleted_at FROM account_deletions WHERE user_id = $1`, id[:]).Scan(&channel, &d.DeletedAt)
	if err != nil {
		return store.AccountDeletion{}, mapErr(err)
	}
	d.Channel = store.DeletionChannel(channel)
	return d, nil
}
