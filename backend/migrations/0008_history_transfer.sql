-- Phase 165: device-to-device history transfer relay. Chunks are compressed and AES-GCM sealed under a key only the
-- account's own devices can derive; the gateway keeps them for at most a day, scoped to the account.
CREATE TABLE history_chunks (
    user_id     bytea NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    transfer_id bytea NOT NULL CHECK (length(transfer_id) = 16),
    idx         integer NOT NULL CHECK (idx BETWEEN -1 AND 4095),
    data        bytea NOT NULL CHECK (length(data) <= 1048576),
    expires_at  timestamptz NOT NULL,
    PRIMARY KEY (user_id, transfer_id, idx)
);
CREATE INDEX history_chunks_expiry ON history_chunks (expires_at);
