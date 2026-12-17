-- Phase 084: privacy-preserving contact discovery. Only a 16-bit public bucket and an OPRF tag (SHA-256 of
-- x(k·H(number)) under the gateway's secret key) are stored per account; never a number or an unkeyed hash.
CREATE TABLE discovery_entries (
    user_id bytea PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    bucket  integer NOT NULL CHECK (bucket BETWEEN 0 AND 65535),
    tag     bytea NOT NULL UNIQUE CHECK (length(tag) = 32)
);
CREATE INDEX discovery_entries_bucket ON discovery_entries (bucket);

-- The entry is computed while the gateway holds the number (StartPhone) and published once the OTP is verified.
ALTER TABLE verification_sessions
    ADD COLUMN discovery_bucket integer NOT NULL DEFAULT 0,
    ADD COLUMN discovery_tag bytea;
