-- Phase 083: optional public @usernames so people can connect without sharing phone numbers. Stored normalized
-- (lower-case); the format is enforced here as well as in the gateway.
CREATE TABLE usernames (
    user_id    bytea PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    username   text NOT NULL UNIQUE CHECK (username ~ '^[a-z][a-z0-9_]{2,31}$'),
    claimed_at timestamptz NOT NULL DEFAULT now()
);
