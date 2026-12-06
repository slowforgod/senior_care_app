# carefull-cloud-history-2026-12-06 — Architecture (design)

```text
Task / Stage / Attempt: carefull-cloud-history-2026-12-06 / Architecture / 1
Scope reference: harness/01-planning/carefull-cloud-history-2026-12-06/scope.md (AC-H01…H05, S01…S06, C01, W01, P01,
  P02, L01, O01; open questions Q1…Q7)
Role: Claude (Remote Control session, coordinator session_01WYcL1HNyu8Xty2RA9GLzhf). AGENTS.md carefull_architecture
  (gpt-6.1-sol/high) not used — deviation per 현 2026-12-04 06:59. No code, no wrangler/D1 remote in this stage.
Base: cloud-history @ voice-qa-m0 c638cd4 (rebase onto kakao-auth-followup before Implementation).
```

## 1. What lives where

| Data | Server (D1, encrypted content) | App (SQLCipher store) | Retention |
|---|---|---|---|
| Question + answer lines of a turn answered by `/v1/ask` | `conversation_turns` (written by `/v1/ask`) | `qa_turn`/`qa_segment` cache (unchanged) | 7 days (daily job + read cutoff) + manual delete; withdrawal |
| Turns that never reached the server (offline notice, device-side emergency stop, cancelled) | — | local cache only | 7 days local |
| Meal times, alarm settings, medication period (sync-event types) | `care_records` + `care_record_history` | `record_current`/`record_history` | until withdrawal (Q5) |
| Dose results (`medication_result`: scheduled/responded/no_response/notification_failed + user_result) | `care_records` + history | same | study period + analysis (Q5); until withdrawal for now |
| Event receipts / tombstones | `care_event_receipts`, `care_tombstones` (ids, revision, fingerprint only) | `event_receipt`, `tombstone` | until withdrawal |
| Registered conditions | `user_conditions` (encrypted set) | `qa_condition` | until withdrawal |
| `qa_profile` (topic/chunk counts) | — (Q4) | local | local |
| Raw audio, LLM prompts | never | never stored | — |

Nothing new goes upstream: `/v1/ask` still sends only the de-identified prompt; conditions still narrow retrieval only.

## 2. D1 schema (migration `0002_cloud_history.sql`, file only)

All times epoch ms (server clock). `enc` columns are AES-GCM envelopes (§3). Every table is added to `USER_DATA_TABLES`.

```sql
CREATE TABLE conversation_turns (
  user_id     TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  turn_id     TEXT NOT NULL,              -- the app's QaTurn id (UUID), sent with /v1/ask
  created_at  INTEGER NOT NULL,           -- server time of the answer; drives the 7-day delete
  outcome     TEXT NOT NULL,              -- answered | refused | emergency | out_of_scope | blocked (category code, no text)
  key_version INTEGER NOT NULL,
  enc         BLOB NOT NULL,              -- {question, input:"voice"|"text", lines:[{kind,text,ids}], notice_code}
  PRIMARY KEY (user_id, turn_id)
);
CREATE INDEX conversation_turns_created ON conversation_turns(created_at);

CREATE TABLE care_records (                -- current revision of each sync record
  user_id     TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  record_id   TEXT NOT NULL,
  revision    INTEGER NOT NULL,
  kind        TEXT NOT NULL,              -- meal_time | alarm_setting | medication_period | medication_result
  occurred_at TEXT NOT NULL,              -- from the event (device clock, with zone)
  received_at INTEGER NOT NULL,
  key_version INTEGER NOT NULL,
  enc         BLOB NOT NULL,              -- the event payload JSON
  PRIMARY KEY (user_id, record_id)
);
CREATE TABLE care_record_history (         -- earlier revisions (MVP §8 "이전 revision은 이력으로 보존")
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  record_id TEXT NOT NULL, revision INTEGER NOT NULL, occurred_at TEXT NOT NULL, received_at INTEGER NOT NULL,
  key_version INTEGER NOT NULL, enc BLOB NOT NULL,
  PRIMARY KEY (user_id, record_id, revision)
);
CREATE TABLE care_event_receipts (
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  event_id TEXT NOT NULL, fingerprint TEXT NOT NULL,   -- sha256 of the canonical event (as the app's SyncEventCanonical)
  record_id TEXT NOT NULL, revision INTEGER NOT NULL, status TEXT NOT NULL,
  PRIMARY KEY (user_id, event_id)
);
CREATE TABLE care_tombstones (
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  record_id TEXT NOT NULL, last_revision INTEGER NOT NULL,
  PRIMARY KEY (user_id, record_id)
);
CREATE TABLE user_conditions (
  user_id TEXT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
  updated_at INTEGER NOT NULL, key_version INTEGER NOT NULL, enc BLOB NOT NULL   -- {"codes":[…]}
);
```

`kind` and `outcome` stay in plaintext (category codes, needed for limits and operational counts); `occurred_at` stays
plaintext for ordering. Dose content (`scheduled_at`, `system_status`, `user_result`) is inside `enc`. D1 foreign keys:
deletion does not rely on `ON DELETE CASCADE` (D1 enforces FKs, but `deleteUserData` deletes each table explicitly, as
today).

## 3. Encryption at rest (MVP §7.1)

- AES-256-GCM via WebCrypto in the Worker. Key: Worker secret `HEALTH_DATA_KEY` (base64, 32 bytes), plus
  `HEALTH_DATA_KEY_VERSION`. Without the secret every route that reads/writes health data fails closed (503), as
  `authConfigured` does today.
- Envelope: `version(1 byte) | iv(12 random bytes) | ciphertext+tag`. AAD = `"carefull:v1:" + table + ":" + user_id + ":" +
  row id (+ ":" + revision)`, so a blob copied to another user, row or revision does not decrypt.
- D1's own storage encryption is the platform layer; this layer keeps content unreadable to anyone with D1 console/API
  or a Time Travel restore but not the key (Q6).
- Rotation: new rows use the current version; a re-encrypt script (later) rewrites old rows. Reading accepts the
  versions present in `HEALTH_DATA_KEYS` (JSON map) — only one in v1.
- Key custody and research decryption: Q1.

## 4. Conversations

Write path (`/v1/ask`, AC-H01):
- New optional body key `turn_id` (UUID). Required when the caller has a session (install-token callers store nothing).
- The handler already builds the checked lines it streams. After `{"t":"end"}` (or a gate `stop` with a fixed notice) it
  inserts one row: `INSERT … ON CONFLICT(user_id, turn_id) DO NOTHING` (first write wins; a retried request does not
  duplicate or overwrite). Stored content = exactly what the user saw: question as sent (not the de-identified one), the
  checked lines (`sourced`/`general` text + ids), the notice code. Not stored: history sent with the request, retrieved
  chunks' text, upstream raw output, cut-off/blocked partial answers (`answer_blocked` → outcome `blocked`, no lines).
- The write runs with `ctx.waitUntil` after the stream ends; a D1 failure is logged as `history_write=failed` and does not
  change the answer. (The app's local copy still exists; no resend in v1.)

Read/delete (AC-H04, H05): `GET /v1/conversations?limit=50` (last 7 days, `created_at > now - 7d`, newest first),
`DELETE /v1/conversations/{turn_id}` (204, 404 if not the caller's), `DELETE /v1/conversations` (all of the caller's).
App: a small `pending_server_delete(turn_id | "*")` table in the encrypted store; delete-one/delete-all writes it in the
same transaction as the local delete; the sender drains it (204/404 both clear it).

7-day deletion (AC-H03, Q7): `scheduled()` handler on a daily Cron Trigger (`0 18 * * *` UTC = 03:00 KST):
`DELETE FROM conversation_turns WHERE created_at < ?` in pages of 1 000 until none; logs only the count. Every read
also filters `created_at > now - 7d`, so a missed run never shows an old turn. Delete-on-write alone is rejected: a user
who stops using the app would keep turns forever.

## 5. Care record sync (AC-S01…S06)

Wire: the existing `sync-event v1.0` (contracts/mvp-v1), unchanged. Server validation = the same schema + the Kotlin
codec's extra checks (date validity, IANA zone, end ≥ start), tested against `contracts/mvp-v1/fixtures`.

`POST /v1/sync/events` body `{"events":[…]}` (1–50 events, ≤ 64 KiB). Response 200
`{"results":[{"event_id","status"}]}` with status per event, in order:

| status | rule (same order as `CareEngine.applyRemote`) | app action |
|---|---|---|
| `duplicate` | receipt exists, same fingerprint | ack (remove from outbox) |
| `conflict` | receipt exists, different fingerprint | drop, count |
| `rejected_tombstone` / `rejected_stale` / `rejected_gap` | fence or revision rule | drop, count (gap: see below) |
| `invalid` | schema/codec failure, or kind change of a record | drop, count |
| `applied` | revision == current+1 (or 1); upsert → current row moved to history; tombstone → content rows deleted, fence set | ack |

Events of one request are applied in order inside one D1 `batch` per event (receipt + record + history), so a
partially applied request is safe to resend (receipts make it idempotent). A whole-request failure (5xx, timeout,
429) changes nothing in the app's outbox; the sender retries with backoff (1 s, 5 s, 30 s, 5 min, cap 30 min, jitter).

Gaps: the app's outbox is ordered (`seq`) and the sender sends oldest first, stopping at the first event that was not
acked or dropped, so a gap only happens if an earlier event was dropped as invalid. Then the record stops syncing; the
status log counts it. (Fixing it needs a full-record resync — later task.)

Conflict rule (Q3): one device. First writer of a revision wins; the revision rule rejects the other device's stale
writes. No merge.

App changes:
- `CareRepository.acknowledge(eventIds)` removes acked/dropped events from `outbox` (receipts stay).
- `SyncSender` (commonMain, on an app-lifetime scope, single-flight): triggers — app start after the store opened, return
  to foreground, after each local mutation, after a notification action (bridge), network back online. Never runs while
  the pending-withdrawal flag is set; stops when signed out.
- Restore (AC-S05): `GET /v1/sync/records` → `{records:[event…], tombstones:[{record_id,last_revision}],
  conditions:[…]}` (current revisions only). Applied only to an empty store (generation 0, no records) through a new
  `restoreSnapshot` command that accepts each record at its server revision (normal `applyRemote` would reject a gap),
  then alarms are re-planned. A non-empty store skips restore.

Delete-all (AC-S06): the app already turns delete-all into tombstone events in the outbox; the server applies them like
any event (content deleted, fence kept).

## 6. Conditions (AC-C01)

`PUT /v1/me/conditions {"codes":[…]}` (known codes only, ≤ 10) replaces the set; the app sends it after each local
change (queued as "conditions dirty" flag, last value wins). Returned in the restore response. `/v1/ask` keeps taking
`conditions` from the request (no server read on the hot path).

## 7. Withdrawal (AC-W01)

`USER_DATA_TABLES` gains `conversation_turns`, `care_records`, `care_record_history`, `care_event_receipts`,
`care_tombstones`, `user_conditions`; `deleteUserData` deletes them in the same `db.batch` before `users`. The app side
(kakao-auth-followup) already erases the local store and holds the pending-withdrawal flag; the sync sender must not
send while the flag is set (otherwise an outbox drain could recreate rows after DELETE — the server would reject it
anyway, since the session is gone, but it must not try).

## 8. Limits, logging, access

- New per-user limiter `DATA_RATE_LIMITER` (60 requests / 60 s) for `/v1/sync/*`, `/v1/conversations*`,
  `/v1/me/conditions`; the turn write in `/v1/ask` rides on the existing limiter. Caps: sync 50 events / 64 KiB;
  conversations list ≤ 50; conditions ≤ 10 codes / 1 KiB.
- Session only: these routes reject the install token (401) — there is no user to attribute rows to.
- Log line: `{route, status, latency_ms, counts:{events, applied, duplicate, rejected, invalid}, history_write}`; never
  bodies, user ids, turn/record/event ids. A test captures the log for each route and greps for fixture texts and ids.
- `/v1/ask`'s header comment ("never stored") is updated to "stored only encrypted in conversation_turns".

## 9. Test matrix

| AC | Tests (relay: `node --test`; app: `:composeApp:iosX64Test`) |
|---|---|
| H01, H02 | relay `history.test.ts`: answered/gate-stop rows, failed request → none, duplicate turn id; row bytes contain no fixture text; AAD mismatch fails |
| H03 | scheduled handler with a fake clock: 7d+1ms row deleted, 7d−1ms kept; list never returns >7d |
| H04, H05 | relay route tests incl. other user's id → 404; app `QaHistoryViewModel` + sender tests for the pending-delete queue offline/online |
| S01–S04, S06 | relay `sync.test.ts` over every fixture + a shared "apply table" test vector used by both the Kotlin `CareEngine` test and the TS implementation (same inputs → same statuses); app `SyncSender` tests (ack, drop, retry, ordering, stop on withdrawal flag) |
| S05, C01 | app restore test on an empty in-memory store; non-empty store skips |
| W01 | relay: withdrawal leaves zero rows in each table for the user, other user untouched |
| P01, P02, L01 | relay log-capture tests; install token → 401; 429/413 cases |
| O01 | app tests with a backend that throws NETWORK |
| Simulator | after deploy approval only: one question → row in local D1 (`wrangler dev --local`), withdrawal empties it |

## 10. Implementation order

1. Merge/rebase kakao-auth-followup. 2. Relay: crypto module + migration + `USER_DATA_TABLES` + withdrawal test.
3. Relay: `/v1/ask` turn write, conversations routes, scheduled handler. 4. Relay: sync validation + apply + routes,
shared vectors. 5. App: `acknowledge`, `SyncSender`, pending deletes, `turn_id`, conditions push, restore.
6. Proposal for 현: wrangler.toml (`[triggers] crons`, `DATA_RATE_LIMITER`), secret creation, remote migration — run
only on 현's go.

## 11. Review items

- Privacy: no new upstream data; bodies never logged; AAD binding; fail-closed without key.
- Deletion: 7-day job + read cutoff; withdrawal covers every table; D1 Time Travel window (Q6).
- Sync: idempotency by `event_id`, revision fence parity with the app (shared vectors), outbox ack only on 2xx statuses.
- Platform: iOS background — sync runs only in foreground/at start/after an action (no background fetch), as MVP §6.2.

## Decisions / Remaining blockers

Working assumptions = the recommendations in scope.md Q1–Q7. Blocking for Implementation: Q1 (key custody), Q2 (restore
conversations or not), Q5 (retention wording), Q6 (backup window in the consent text). Deploy steps need 현's explicit go.

Status: NEEDS_CONTEXT (Q1, Q2, Q5, Q6) — otherwise ready for implementation.
