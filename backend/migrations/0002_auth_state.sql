-- Short-lived authentication state shared by every gateway replica (Phase 008/009).

-- Phone verification sessions: only a hash of the OTP is stored.
CREATE TABLE verification_sessions (
    id           bytea PRIMARY KEY CHECK (octet_length(id) = 16),
    phone_hash   bytea NOT NULL CHECK (octet_length(phone_hash) = 32),
    code_hash    bytea NOT NULL CHECK (octet_length(code_hash) = 32),
    attempts     smallint NOT NULL DEFAULT 0,
    verified     boolean NOT NULL DEFAULT false,
    created_at   timestamptz NOT NULL DEFAULT now(),
    expires_at   timestamptz NOT NULL
);
CREATE INDEX verification_sessions_expiry ON verification_sessions (expires_at);

-- Single-use challenges: Ed25519 device-auth nonces and WebAuthn registration challenges.
CREATE TABLE auth_challenges (
    nonce       bytea PRIMARY KEY CHECK (octet_length(nonce) = 32),
    -- 'device' (user_id/device_id set) or 'passkey'.
    purpose     text NOT NULL CHECK (purpose IN ('device', 'passkey')),
    user_id     bytea,
    device_id   smallint,
    expires_at  timestamptz NOT NULL
);
CREATE INDEX auth_challenges_expiry ON auth_challenges (expires_at);
