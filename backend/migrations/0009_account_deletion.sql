-- G18: account deletion. Deleting a `users` row cascades to every per-user table (devices with their prekeys,
-- mailboxes and push endpoints, identity keys, passkeys, username, discovery entry, history chunks, media rows,
-- channels, stories and memberships). The one reference without a cascade was groups.created_by; a group
-- outlives its creator, so the reference is cleared instead of blocking the delete.
ALTER TABLE groups ALTER COLUMN created_by DROP NOT NULL;
ALTER TABLE groups DROP CONSTRAINT groups_created_by_fkey;
ALTER TABLE groups ADD CONSTRAINT groups_created_by_fkey
    FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE SET NULL;

-- In-app deletion proves freshness with a single-use challenge signed by the primary device's auth key.
ALTER TABLE auth_challenges DROP CONSTRAINT auth_challenges_purpose_check;
ALTER TABLE auth_challenges ADD CONSTRAINT auth_challenges_purpose_check
    CHECK (purpose IN ('device', 'passkey', 'passkey-add', 'link', 'account-delete'));

-- Deletion audit and idempotency record: the random account id, how it was deleted (1 in the app, 2 on the web)
-- and when. No phone hash, key or other personal data survives the deletion.
CREATE TABLE account_deletions (
    user_id    bytea PRIMARY KEY CHECK (octet_length(user_id) = 16),
    channel    smallint NOT NULL CHECK (channel IN (1, 2)),
    deleted_at timestamptz NOT NULL
);
