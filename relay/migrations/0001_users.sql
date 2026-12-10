-- Accounts for Kakao login (MVP §6.1, §7.1; 2026-12-04). Only the Kakao member number and nickname are kept.
-- No guardian/child tables (rolled back 2026-12-04). Times are epoch milliseconds.
-- Every table holding a user's data must be listed in USER_DATA_TABLES (src/auth.ts) so withdrawal deletes it.

CREATE TABLE users (
  id              TEXT PRIMARY KEY,           -- random UUID, our own user id (records are attributed to this)
  kakao_id        TEXT NOT NULL UNIQUE,       -- Kakao member number (회원번호), needed for unlink on withdrawal
  nickname        TEXT,
  created_at      INTEGER NOT NULL,
  consent_version TEXT,
  consented_at    INTEGER
);

-- One row per agreed item and consent version (history kept until withdrawal).
-- Required items: account, health_data_server_storage, external_ai_overseas_transfer.
CREATE TABLE consents (
  user_id   TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  item      TEXT NOT NULL,
  version   TEXT NOT NULL,
  agreed_at INTEGER NOT NULL,
  PRIMARY KEY (user_id, item, version)
);

-- Only the sha256 of the session token is stored; the token itself is shown to the app once.
CREATE TABLE sessions (
  token_sha256 TEXT PRIMARY KEY,
  user_id      TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  created_at   INTEGER NOT NULL,
  expires_at   INTEGER NOT NULL
);

CREATE INDEX sessions_user_id ON sessions(user_id);
