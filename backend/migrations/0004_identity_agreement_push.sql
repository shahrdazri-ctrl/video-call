-- Phase 019: the client identity is Ed25519 (signing) + X25519 (agreement). The X25519 half is published next to
-- the Ed25519 key, bound to it by an Ed25519 signature over 0x05 || key, so fetched prekey bundles can start PQXDH.
ALTER TABLE identity_keys
    ADD COLUMN agreement_key       bytea CHECK (agreement_key IS NULL OR octet_length(agreement_key) = 32),
    ADD COLUMN agreement_signature bytea CHECK (agreement_signature IS NULL OR octet_length(agreement_signature) = 64),
    ADD CONSTRAINT identity_keys_agreement_pair CHECK ((agreement_key IS NULL) = (agreement_signature IS NULL));

-- Push wake-up address per device (FCM registration token or UnifiedPush endpoint URL). Never message content.
ALTER TABLE devices
    ADD COLUMN push_kind    text CHECK (push_kind IS NULL OR push_kind IN ('fcm', 'unifiedpush')),
    ADD COLUMN push_address text CHECK (push_address IS NULL OR octet_length(push_address) <= 2048),
    ADD CONSTRAINT devices_push_pair CHECK ((push_kind IS NULL) = (push_address IS NULL));

-- Two-Step Verification registration lock: SHA-256 of the client's PIN-derived token. Phone re-registration of a
-- locked account must present the token; re-registration keeps the lock.
ALTER TABLE users
    ADD COLUMN registration_lock bytea CHECK (registration_lock IS NULL OR octet_length(registration_lock) = 32);

-- Passkeys added to an existing account (the registration passkey stays on users). Any of them can recover the
-- account onto a new primary device. Labels are client-side metadata and never reach the server.
CREATE TABLE account_passkeys (
    credential_id bytea PRIMARY KEY CHECK (octet_length(credential_id) BETWEEN 1 AND 1023),
    user_id       bytea NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    public_key    bytea NOT NULL,
    sign_count    bigint NOT NULL DEFAULT 0,
    created_at    timestamptz NOT NULL DEFAULT now(),
    last_used_at  timestamptz
);
CREATE INDEX account_passkeys_user ON account_passkeys (user_id, created_at);
