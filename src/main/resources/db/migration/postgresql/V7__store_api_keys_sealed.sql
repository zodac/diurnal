-- ─────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────
-- Adding api_keys.key_encrypted - the key itself, sealed, so its owner can read it back
-- ─────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────
-- V6 stored only the key's SHA-256 hash, so a key could be shown once, when it was made, and never again. That is the wrong trade for a personal key
-- its owner pastes into a script: mislaying it meant making a new one and updating everything that used the old one. Settings now shows it on demand.
--
-- THE HASH STAYS, and is still what a request is resolved through: a sealed value carries a fresh IV every time, so it cannot be looked up.
--
-- SEALED, NEVER IN THE CLEAR. The key is encrypted under its owner's data key (user_notes_keys), which is itself wrapped under NOTE_ENCRYPTION_KEY -
-- configuration, not a column. So V6's property still holds: a dump of this database yields no usable credential. What is given up is that somebody
-- holding BOTH the database and that configuration can now read a key, exactly as they can already read a note. Rotating NOTE_ENCRYPTION_KEY
-- re-wraps the data key and leaves this value untouched.
--
-- THE DELETE. A hash cannot be turned back into a key, so a V6 row has nothing to put in the new column. V6 and V7 ship in the same release, so on
-- a real deployment the table is empty here; the statement only matters to a development database that ran V6 on its own.
--
-- WHAT GOES WRONG IF THIS IS WRONG: a key that does not open is reported as absent rather than failing the Settings page, and still authenticates.
-- ApiKeySealTest covers the binding to the owner; ApiKeyIT covers reading the key back.
DELETE FROM api_keys;

ALTER TABLE api_keys
    ADD COLUMN key_encrypted BYTEA NOT NULL;
