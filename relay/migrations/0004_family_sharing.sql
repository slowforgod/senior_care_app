-- Family sharing (harness/02-architecture/family-sharing-2026-12-11/design.md §4.1, 2026-12-11).
-- A member (the app's user) may share a short daily report and emergency alerts with up to two family accounts.
-- Times are epoch ms (server clock). `enc` is an AES-256-GCM envelope (src/crypto.ts, HEALTH_DATA_KEY).
-- Every table that references users(id) is listed in USER_DATA_TABLES (src/auth.ts) with each such column, so
-- withdrawal deletes it (test/cloud-history.test.ts compares the list with PRAGMA foreign_key_list).

-- member | family: set at sign-up and never changed (one Kakao account is one role, design §4.2).
ALTER TABLE users ADD COLUMN role TEXT NOT NULL DEFAULT 'member';

-- Sharing is on while a row exists. Turning it off deletes the row (consent withdrawn, scope 5.4).
CREATE TABLE family_shares (
  user_id         TEXT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
  started_at      INTEGER NOT NULL,             -- data before this time is never shown to a family
  consent_version TEXT NOT NULL,
  checkin_enabled INTEGER NOT NULL DEFAULT 1,   -- reported by the app: off -> "check-in is off" instead of "no answer"
  last_daily_push TEXT                          -- local_date of the last daily push (cron runs at most once a day)
);

-- At most one live code per member (a new one replaces the old). Only the keyed MAC of the code is stored.
CREATE TABLE family_invites (
  code_mac   TEXT PRIMARY KEY,                  -- mac(key, "invite:" + code)
  user_id    TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  created_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL                   -- +24h
);
CREATE INDEX family_invites_user ON family_invites(user_id);

CREATE TABLE family_links (
  link_id    TEXT PRIMARY KEY,                  -- random UUID: the only handle a family app has on the member
  user_id    TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,   -- the member who shares
  family_id  TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,   -- the family account that receives
  linked_at  INTEGER NOT NULL,
  UNIQUE (user_id, family_id)
);
CREATE INDEX family_links_user ON family_links(user_id);
CREATE INDEX family_links_family ON family_links(family_id);

-- One topic line per answered question, written only while sharing is on and a family is linked. Kept 90 days.
CREATE TABLE family_question_topics (
  user_id     TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  turn_id     TEXT NOT NULL,
  local_date  TEXT NOT NULL,                    -- Asia/Seoul date computed by the server
  created_at  INTEGER NOT NULL,
  key_version INTEGER NOT NULL,
  enc         BLOB NOT NULL,                    -- {"topic":"고혈압 · 약물 치료"}, AAD purpose family_question_topics, row turn_id
  PRIMARY KEY (user_id, turn_id)
);
CREATE INDEX family_question_topics_created ON family_question_topics(created_at);

-- Emergency alerts: kind and time only, no content. Written only while sharing is on and a family is linked. 90 days.
CREATE TABLE family_alerts (
  user_id     TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  alert_id    TEXT NOT NULL,                    -- the app's turn id (UUID); first write wins
  kind        TEXT NOT NULL,                    -- body | mind
  source      TEXT NOT NULL,                    -- checkin_morning | checkin_night | ask
  detected_at INTEGER NOT NULL,                 -- detection time moved to the server clock
  received_at INTEGER NOT NULL,
  push        TEXT NOT NULL,                    -- sending | sent | late_sent | rate_limited | too_late | no_token | failed
  attempts    INTEGER NOT NULL DEFAULT 0,
  notified    INTEGER NOT NULL DEFAULT 0,       -- families the first send reached (returned again for a duplicate)
  local_date  TEXT NOT NULL,
  PRIMARY KEY (user_id, alert_id)
);
CREATE INDEX family_alerts_kind ON family_alerts(user_id, kind, detected_at);
CREATE INDEX family_alerts_detected ON family_alerts(detected_at);

-- Family devices only. An APNs device token is not health data and is stored in plaintext.
CREATE TABLE push_tokens (
  user_id    TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  token      TEXT NOT NULL,
  apns_env   TEXT NOT NULL,                     -- sandbox | production
  updated_at INTEGER NOT NULL,
  PRIMARY KEY (user_id, token)
);

-- Code guessing limit per family account and UTC day.
CREATE TABLE family_code_attempts (
  family_id  TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  day        TEXT NOT NULL,
  failures   INTEGER NOT NULL,
  PRIMARY KEY (family_id, day)
);

-- Global daily failure cap (stops guessing with many Kakao accounts). Not user data.
CREATE TABLE family_code_global (
  day      TEXT PRIMARY KEY,
  failures INTEGER NOT NULL
);
