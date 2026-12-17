-- Aether core schema (Phase 008).
--
-- Privacy invariant: the server never stores message plaintext. Message, story and group payloads exist only
-- as opaque client-encrypted `bytea` envelopes; phone numbers only as keyed hashes; device names and group
-- metadata only as client ciphertext. tests/no_plaintext_test.go enforces the column naming rules.
--
-- Identifiers are raw 16-byte ULIDs (bytea, length-checked); device ids are small integers per user
-- (1 = primary, 2..6 = companions).

CREATE TABLE users (
    id                      bytea PRIMARY KEY CHECK (octet_length(id) = 16),
    -- HMAC-SHA256(server pepper, E.164 number); NULL for passkey-only accounts.
    phone_hash              bytea UNIQUE CHECK (phone_hash IS NULL OR octet_length(phone_hash) = 32),
    -- WebAuthn passkey (SubjectPublicKeyInfo DER) for passkey registration / recovery.
    passkey_credential_id   bytea UNIQUE,
    passkey_public_key      bytea,
    passkey_sign_count      bigint NOT NULL DEFAULT 0,
    -- Profile (name, avatar pointer, about) encrypted client-side with the profile key.
    encrypted_profile       bytea,
    created_at              timestamptz NOT NULL DEFAULT now(),
    CHECK (phone_hash IS NOT NULL OR passkey_credential_id IS NOT NULL)
);

CREATE TABLE devices (
    user_id          bytea NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    device_id        smallint NOT NULL CHECK (device_id BETWEEN 1 AND 6),
    -- Ed25519 public key the device signs authentication challenges with.
    auth_key         bytea NOT NULL CHECK (octet_length(auth_key) = 32),
    registration_id  integer NOT NULL CHECK (registration_id > 0),
    encrypted_name   bytea,
    created_at       timestamptz NOT NULL DEFAULT now(),
    last_seen_at     timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, device_id)
);

-- Account identity key (Ed25519; X25519 form derived by clients), shared by all of a user's devices.
CREATE TABLE identity_keys (
    user_id     bytea PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    public_key  bytea NOT NULL CHECK (octet_length(public_key) = 32),
    updated_at  timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE signed_prekeys (
    user_id     bytea NOT NULL,
    device_id   smallint NOT NULL,
    key_id      integer NOT NULL,
    public_key  bytea NOT NULL CHECK (octet_length(public_key) = 32),
    signature   bytea NOT NULL CHECK (octet_length(signature) = 64),
    created_at  timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, device_id, key_id),
    FOREIGN KEY (user_id, device_id) REFERENCES devices (user_id, device_id) ON DELETE CASCADE
);
CREATE INDEX signed_prekeys_latest ON signed_prekeys (user_id, device_id, created_at DESC);

CREATE TABLE one_time_prekeys (
    user_id     bytea NOT NULL,
    device_id   smallint NOT NULL,
    key_id      integer NOT NULL,
    public_key  bytea NOT NULL CHECK (octet_length(public_key) = 32),
    PRIMARY KEY (user_id, device_id, key_id),
    FOREIGN KEY (user_id, device_id) REFERENCES devices (user_id, device_id) ON DELETE CASCADE
);

-- ML-KEM-768 (Kyber) prekeys for PQXDH: 1184-byte encapsulation keys signed by the identity key.
CREATE TABLE pq_prekeys (
    user_id      bytea NOT NULL,
    device_id    smallint NOT NULL,
    key_id       integer NOT NULL,
    public_key   bytea NOT NULL CHECK (octet_length(public_key) = 1184),
    signature    bytea NOT NULL CHECK (octet_length(signature) = 64),
    last_resort  boolean NOT NULL DEFAULT false,
    created_at   timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, device_id, key_id),
    FOREIGN KEY (user_id, device_id) REFERENCES devices (user_id, device_id) ON DELETE CASCADE
);
CREATE UNIQUE INDEX pq_prekeys_one_last_resort ON pq_prekeys (user_id, device_id) WHERE last_resort;

-- Offline mailbox: one row per (recipient device, message). `envelope` is a serialized EncryptedMessage whose
-- payload is end-to-end ciphertext. Rows are deleted when the device acknowledges them.
CREATE TABLE mailbox_queues (
    user_id     bytea NOT NULL,
    device_id   smallint NOT NULL,
    message_id  bytea NOT NULL CHECK (octet_length(message_id) = 16),
    envelope    bytea NOT NULL,
    server_ts   timestamptz NOT NULL DEFAULT now(),
    deliver_at  timestamptz,
    expires_at  timestamptz NOT NULL DEFAULT now() + interval '30 days',
    PRIMARY KEY (user_id, device_id, message_id),
    FOREIGN KEY (user_id, device_id) REFERENCES devices (user_id, device_id) ON DELETE CASCADE
);
CREATE INDEX mailbox_queues_expiry ON mailbox_queues (expires_at);

CREATE TABLE groups (
    id                  bytea PRIMARY KEY CHECK (octet_length(id) = 16),
    created_by          bytea NOT NULL REFERENCES users (id),
    -- Sender Key epoch; incremented on every membership change.
    epoch               integer NOT NULL DEFAULT 0,
    -- Title/description/avatar encrypted under the group master key.
    encrypted_metadata  bytea,
    max_members         integer NOT NULL DEFAULT 1024 CHECK (max_members BETWEEN 2 AND 1024),
    created_at          timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE group_members (
    group_id   bytea NOT NULL REFERENCES groups (id) ON DELETE CASCADE,
    user_id    bytea NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    -- 1 member, 2 admin, 3 owner (GroupEvent.Role).
    role       smallint NOT NULL DEFAULT 1 CHECK (role BETWEEN 1 AND 3),
    joined_at  timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (group_id, user_id)
);
CREATE INDEX group_members_by_user ON group_members (user_id);

-- Broadcast channels: one-to-many, posts are encrypted with a channel key distributed to subscribers.
CREATE TABLE channels (
    id                  bytea PRIMARY KEY CHECK (octet_length(id) = 16),
    owner_id            bytea NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    encrypted_metadata  bytea,
    created_at          timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE channel_subscribers (
    channel_id     bytea NOT NULL REFERENCES channels (id) ON DELETE CASCADE,
    user_id        bytea NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    subscribed_at  timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (channel_id, user_id)
);

-- Ephemeral stories: `frame` is a serialized StoryFrame whose content is client ciphertext.
CREATE TABLE stories (
    id          bytea PRIMARY KEY CHECK (octet_length(id) = 16),
    author_id   bytea NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    -- StoryFrame.Audience.
    audience    smallint NOT NULL,
    frame       bytea NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now(),
    expires_at  timestamptz NOT NULL
);
CREATE INDEX stories_by_author ON stories (author_id, created_at DESC);
CREATE INDEX stories_expiry ON stories (expires_at);

-- Media objects (resumable upload sessions) and their 64KB encrypted chunks stored in MinIO.
CREATE TABLE media_objects (
    id            bytea PRIMARY KEY CHECK (octet_length(id) = 16),
    owner_id      bytea NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    total_size    bigint NOT NULL CHECK (total_size > 0),
    chunk_size    integer NOT NULL DEFAULT 65536 CHECK (chunk_size = 65536),
    chunk_count   integer NOT NULL CHECK (chunk_count > 0),
    received      bigint NOT NULL DEFAULT 0,
    completed_at  timestamptz,
    created_at    timestamptz NOT NULL DEFAULT now(),
    expires_at    timestamptz NOT NULL DEFAULT now() + interval '30 days'
);

CREATE TABLE media_chunks (
    media_id     bytea NOT NULL REFERENCES media_objects (id) ON DELETE CASCADE,
    chunk_index  integer NOT NULL CHECK (chunk_index >= 0),
    size         integer NOT NULL CHECK (size BETWEEN 1 AND 65536),
    sha256       bytea NOT NULL CHECK (octet_length(sha256) = 32),
    object_key   text NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (media_id, chunk_index)
);
