-- Morning/evening check-in (docs/checkin-plan.md §5): one short summary per user, local day and slot, kept 90 days.
-- `enc` is an AES-256-GCM envelope (src/crypto.ts, HEALTH_DATA_KEY) with AAD purpose "checkin_summaries" and row
-- "<local_date>|<slot>"; only `state` (a category code) is plaintext. The full reply is not stored here (it is in
-- conversation_turns for 7 days). Listed in USER_DATA_TABLES (src/auth.ts) so withdrawal deletes it; the daily job
-- deletes rows older than 90 days and DELETE /v1/conversations deletes them up to the same cutoff.

CREATE TABLE checkin_summaries (
  user_id     TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  local_date  TEXT NOT NULL,        -- YYYY-MM-DD (Asia/Seoul, sent by the app, shape checked)
  slot        TEXT NOT NULL,        -- morning | night
  turn_id     TEXT NOT NULL,        -- the matching conversation_turns row (the summary outlives the 7-day turn)
  created_at  INTEGER NOT NULL,     -- server time, epoch ms (retention)
  state       TEXT NOT NULL,        -- good | so_so | bad | unknown (category code only)
  key_version INTEGER NOT NULL,
  enc         BLOB NOT NULL,        -- {"summary":"한두 문장","symptoms":["두통"]}
  PRIMARY KEY (user_id, local_date, slot)
);
CREATE INDEX checkin_summaries_created ON checkin_summaries(created_at);
