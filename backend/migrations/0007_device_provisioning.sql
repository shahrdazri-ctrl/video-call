-- Phase 164: companion device linking. The primary parks one sealed provisioning envelope (X25519 + AES-GCM to the
-- companion's QR key; the gateway cannot open it) for at most a few minutes; the companion takes it exactly once.
CREATE TABLE provisioning_envelopes (
    id         bytea PRIMARY KEY CHECK (length(id) = 16),
    envelope   bytea NOT NULL CHECK (length(envelope) <= 16384),
    expires_at timestamptz NOT NULL
);
CREATE INDEX provisioning_envelopes_expiry ON provisioning_envelopes (expires_at);

-- One-time link codes reuse the single-use challenge table.
ALTER TABLE auth_challenges DROP CONSTRAINT auth_challenges_purpose_check;
ALTER TABLE auth_challenges ADD CONSTRAINT auth_challenges_purpose_check
    CHECK (purpose IN ('device', 'passkey', 'passkey-add', 'link'));
