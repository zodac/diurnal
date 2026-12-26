-- ─────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────
-- api_keys
-- ─────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────
-- One long-lived credential per account for a script to call /api/v1 with, sent as 'Authorization: Bearer <key>'.
--
-- WHY. Until now the API accepted only session tokens, and a session is the wrong credential for something unattended: it ends at its idle timeout or
-- its absolute cap whatever is using it, and minting one needs a password login - which a deployment running with PASSWORD_AUTH_ENABLED=false does
-- not offer at all. A nightly export could therefore not be scripted against an OIDC-only deployment.
--
-- WHY A TABLE AND NOT A ROW IN sessions. Everything that touches `sessions` assumes a row expires: expires_at is NOT NULL, the sweeper prunes on it,
-- and "log out from everywhere" and a password change delete rows by owner. A key does none of that, so a key stored there would need an exemption in
-- each of those statements, and the one that forgot it would silently kill (or silently keep) the wrong credential.
--
-- user_id IS THE PRIMARY KEY, which is what makes it ONE key per account: replacing a key is how it is rotated, so a second row would be a key its
-- owner could no longer see. It is also why there is no surrogate id and no separate index on the foreign key.
--
-- ONLY THE KEY'S SHA-256 HASH IS STORED, exactly as sessions.token_hash is and for the same reason: a read-only leak of this table yields no usable
-- credential. A fast hash is enough because the key is 256 random bits, not something a person chose. The UNIQUE constraint is also the index every
-- key-authenticated request is resolved through.
--
-- WHAT GOES WRONG IF THIS IS WRONG: without the ON DELETE CASCADE, deleting an account is refused by the foreign key unless every caller remembers to
-- delete the key first. ApiKeyIT covers the lookup, the replacement and the account deletion.
CREATE TABLE api_keys (
    user_id    UUID        PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    key_hash   BYTEA       NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT api_keys_key_hash_unique UNIQUE (key_hash)
);
