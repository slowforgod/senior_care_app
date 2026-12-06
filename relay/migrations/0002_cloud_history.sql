-- Cloud history (carefull-cloud-history-2026-12-06, design §2): conversation turns kept 7 days, synced care records
-- (meal times, alarm settings, medication period, dose results) and registered conditions. Times are epoch ms
-- (server clock) unless stated. `enc` columns are AES-256-GCM envelopes (src/crypto.ts) under the Worker secret
-- HEALTH_DATA_KEY; `key_version` names the key. Category codes (`outcome`, `kind`) and ids stay in plaintext.
-- Every table here is listed in USER_DATA_TABLES (src/auth.ts) so withdrawal deletes it.

CREATE TABLE conversation_turns (
  user_id     TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  turn_id     TEXT NOT NULL,              -- the app's turn id (UUID), sent with /v1/ask
  created_at  INTEGER NOT NULL,           -- server time of the answer; drives the 7-day delete
  outcome     TEXT NOT NULL,              -- answered | refused | emergency | out_of_scope | blocked | incomplete | empty
  key_version INTEGER NOT NULL,
  enc         BLOB NOT NULL,              -- {"question","lines":[…]} exactly as shown to the user
  PRIMARY KEY (user_id, turn_id)
);
CREATE INDEX conversation_turns_created ON conversation_turns(created_at);

-- Current revision of each sync record (sync-event v1.0).
CREATE TABLE care_records (
  user_id     TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  record_id   TEXT NOT NULL,              -- lowercase UUID
  revision    INTEGER NOT NULL,
  kind        TEXT NOT NULL,              -- meal_time | alarm_setting | medication_period | medication_result
  occurred_at TEXT NOT NULL,              -- from the event (device clock, with offset)
  received_at INTEGER NOT NULL,
  key_version INTEGER NOT NULL,
  enc         BLOB NOT NULL,              -- the whole event JSON (event_id, payload, …)
  PRIMARY KEY (user_id, record_id)
);

-- Earlier revisions (MVP §8: earlier revisions are kept as history). Rows are moved here unchanged.
CREATE TABLE care_record_history (
  user_id     TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  record_id   TEXT NOT NULL,
  revision    INTEGER NOT NULL,
  kind        TEXT NOT NULL,
  occurred_at TEXT NOT NULL,
  received_at INTEGER NOT NULL,
  key_version INTEGER NOT NULL,
  enc         BLOB NOT NULL,
  PRIMARY KEY (user_id, record_id, revision)
);

-- One row per applied event: makes a resend idempotent (same body -> duplicate, other body -> conflict).
CREATE TABLE care_event_receipts (
  user_id     TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  event_id    TEXT NOT NULL,
  fingerprint TEXT NOT NULL,              -- sha256 of the canonical body (as the app's SyncEventCanonical)
  record_id   TEXT NOT NULL,
  revision    INTEGER NOT NULL,
  PRIMARY KEY (user_id, event_id)
);

-- delete_tombstone fences: the record's content rows are deleted, only the id and last revision stay.
CREATE TABLE care_tombstones (
  user_id       TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  record_id     TEXT NOT NULL,
  last_revision INTEGER NOT NULL,
  PRIMARY KEY (user_id, record_id)
);

CREATE TABLE user_conditions (
  user_id     TEXT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
  updated_at  INTEGER NOT NULL,
  key_version INTEGER NOT NULL,
  enc         BLOB NOT NULL               -- {"codes":[…]}
);
