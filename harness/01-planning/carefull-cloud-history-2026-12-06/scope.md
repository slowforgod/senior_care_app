# carefull-cloud-history-2026-12-06 — Planning (scope)

```text
Task / Stage / Attempt: carefull-cloud-history-2026-12-06 / Planning / 1
Role: Claude (Remote Control session on 현's Mac, started by the project coordinator session
  session_01WYcL1HNyu8Xty2RA9GLzhf). Deviation from AGENTS.md (carefull_planning, gpt-6.1-sol/high): not used — Claude
  plans and implements per 현's 2026-12-04 06:59 decision; independent review/QA at the end of implementation.
Request: thread-briefs.md §C, last line (pasted by the coordinator 2026-12-06): "로그인이 된 뒤 같은 스레드에서: 대화 기록
  서버 저장(7일 자동 삭제), 복약 결과 동기화."
Mode: HOLD_SCOPE (what the MVP and the consent text already promise), with the open questions below.
Branch / worktree: cloud-history in /Users/user/Desktop/harness/carefull-auth, base voice-qa-m0 c638cd4.
  Not in the base: kakao-auth-followup (03bf111, b349ec3: durable withdrawal, device erase order) — merge it into
  voice-qa-m0 first or rebase onto it before Implementation (it touches the same withdrawal path).
Inputs read: product/MVP-요구사항.md §6.1-6.3, §6.8, §6.9.1, §7, §7.1, §8, §9, §11; docs/voice-qa-pipeline-spec.md
  (pointers only); relay/src/{auth,ask,worker}.ts, relay/migrations/0001_users.sql, relay/wrangler.toml;
  contracts/mvp-v1/sync-event.schema.json; app SqlStateCodec/SqlQaCodec/CareEngine (outbox, applyRemote).
  Coordinator-pasted project decisions (2026-12-04) and the consent item 2 text.
  Not available on this Mac: docs/cloud-transition-2026-12-04/* (not read; the pasted decisions stand in for it).
```

## Goal / User

An older adult signs in with Kakao, takes medication with the app's local alarms, and asks health questions. Today
everything stays on the phone: a lost phone or reinstall loses the medication results, and the researchers cannot see
adherence. After this task:

- Each answered question and its answer is kept on our server for 7 days (then deleted automatically), and the user can
  delete one or all of them; withdrawal deletes all of it at once.
- Every 복용함/건너뜀/기억 안 남 result (and the schedule that produced it) reaches the server once, even when it was
  recorded offline or from the notification, without duplicates; the server keeps it for the study period.
- Nothing about this is visible to anyone else, nothing is logged, nothing leaves for OpenAI/ElevenLabs beyond today.

## In scope

Relay (Cloudflare Worker + D1) — code, local tests, migrations as files only:
- D1 tables for conversation turns, synced care records (schedule settings + dose results), their receipts and
  tombstones, and registered conditions; all keyed by `user_id`, all listed in `USER_DATA_TABLES`.
- Application-level encryption of health content at rest (AES-256-GCM, key from a Worker secret).
- `/v1/ask` stores the turn it answered (encrypted) under the app's turn id; conversation list/delete routes.
- `POST /v1/sync/events` (batch of `sync-event v1.0`) with the app's apply rules; `GET /v1/sync/records` for restore.
- `PUT/GET /v1/me/conditions`.
- 7-day deletion: a daily scheduled handler plus a read-side cutoff; withdrawal deletes every new table.
- Per-user rate limits and body limits on the new routes; log lines without bodies or identifiers.

App (Compose Multiplatform, iOS first):
- Send the turn id with `/v1/ask`; delete-one/delete-all also call the server (queued offline).
- Sync sender: drains the existing outbox to `/v1/sync/events`, removes acknowledged events, retries with backoff;
  runs at start, foreground, after a local write and after a notification action.
- Restore after login on an empty device (records, conditions; conversations per open question Q2).
- Registered conditions pushed on change.

## Out of scope

- Deploying, `wrangler d1 migrations apply --remote`, creating secrets, adding the cron trigger to the live Worker
  (proposal only until 현 says so).
- UI wording and layout (redesign in progress on senior-ui; stored values `taken/skipped/unsure` unchanged).
- Participant code and its mapping table (MVP §6.1), research export tooling (MVP §11-17), `qa_profile` on the server
  (MVP §11-19, open — see Q4), app lock (§11-16), Android sync wiring beyond compiling shared code.
- Multi-device live sync (see Q3); push notifications from the server.

## Acceptance criteria

Conversations
- **AC-H01 stored on answer** — Signed in, a question answered by `/v1/ask` (sourced/general lines, or a gate stop with a
  fixed notice) → one `conversation_turns` row for that user and turn id, question and answer lines encrypted;
  `created_at` set by the server. A failed request (5xx, upstream error, cancelled stream) stores nothing. A repeated
  turn id for the same user replaces nothing (first write wins) and the answer is still returned.
- **AC-H02 no plaintext** — The D1 row holds no question or answer text in plaintext (checked by reading the row in a
  test); decrypting with the wrong user id or table fails.
- **AC-H03 7-day delete** — A turn older than 7 days (server clock) is deleted by the daily job; until the job runs it is
  never returned by any route.
- **AC-H04 manual delete** — `DELETE /v1/conversations/{turn_id}` and `DELETE /v1/conversations` delete only the caller's
  rows (another user's id → 404, nothing deleted). The app's delete-one/delete-all removes the local copy at once and
  the server copy when online (queued and retried while offline).
- **AC-H05 list** — `GET /v1/conversations` returns the caller's turns of the last 7 days, newest first, decrypted.
  (Whether the app uses it: Q2.)

Care records (schedule + dose results)
- **AC-S01 push** — Results recorded offline (screen or notification action) are sent after the network returns, once:
  each event is applied exactly once on the server; a resend of the same `event_id` with the same body is
  `duplicate` (2xx), with a different body `conflict`.
- **AC-S02 revision rule** — The server accepts only `revision == current + 1` for a record (or 1 for a new record),
  keeps earlier revisions as history, and rejects stale/gap revisions with a per-event status; a tombstoned record never
  comes back (`delete_tombstone` fence), matching the app's `applyRemote` outcomes.
- **AC-S03 ack** — The app removes an event from its outbox only after the server answered `applied` or `duplicate` for
  it; `rejected_*`/`conflict` events are removed and counted in a status log line (no content); network/5xx keep them.
- **AC-S04 contract** — The server validates every event against `sync-event v1.0` (same fixtures as the app: valid
  accepted, all invalid fixtures rejected `invalid`), max 50 events / 64 KiB per request.
- **AC-S05 restore** — After login on a device with an empty store, the app pulls the user's current records and
  conditions and shows the schedule and past results; local alarms are re-planned from them.
- **AC-S06 delete all** — The medication screen's delete-all reaches the server as tombstones; the server drops the
  records' content and keeps only the fences.

Conditions
- **AC-C01** — Changing 내 질환 stores the set on the server (encrypted); restore (AC-S05) brings it back; the set is never
  put into an LLM request (unchanged rule).

Withdrawal, privacy, limits
- **AC-W01 withdrawal** — `DELETE /v1/me` deletes every row of every new table for the user in the same batch as today's
  tables (test lists each table and checks it is empty for that user and untouched for another).
- **AC-P01 no bodies in logs** — For every new route, the log line has route, status, latency, counts and error codes
  only; tests assert no question/answer/condition/result text or user/turn/record id appears.
- **AC-P02 access** — Every new route requires a live session (install token refused); rows are always selected with
  `user_id = session.user_id`.
- **AC-L01 limits** — Per-user rate limit on the new routes (429 with Retry-After), body size and count caps → 413/400.
- **AC-O01 offline** — With no network, recording results, deleting conversations and changing conditions work locally
  and are sent later; nothing blocks the UI.

## Constraints / Dependencies

- MVP §7.1: health data encrypted at rest and limited to the user; conversation 7 days + manual delete; medication
  records "연구 기간(14일) + 분석 기간"; withdrawal deletes everything at once; no bodies in logs; no user id upstream.
- MVP §8: `event_id`, `record_id`, monotonically increasing `revision`; duplicate event applied once.
- Consent item 2 (text as given): conditions, medication alarms and dose records, questions and answers are stored on
  our server; questions/answers deleted after 7 days. Storing anything beyond these needs a consent change.
- Cloudflare D1 is overseas (consent item 3 already covers it).
- Depends on kakao-auth (sessions, `USER_DATA_TABLES`, `deleteUserData`) and on kakao-auth-followup for the app's
  withdrawal path.

## Decisions (already made; reused)

- Server storage of conversations (7 days) and medication results (study period) — 현 2026-12-04.
- Alarms remain local repeating notifications; only results sync — 현 2026-12-04.
- Cloudflare Workers + D1 — 현 2026-12-04 (MVP §11-21).

## Open questions (only 현 can decide) — recommendation first

1. **Encryption key custody (Q1).** Recommend: one 32-byte key as a Worker secret (`HEALTH_DATA_KEY`), held by 현 offline
   (password manager) with a `key_version` column for rotation; no per-user keys. Research exports decrypt with the same
   key on 현's machine only. Alternative (per-user keys wrapped by the master) adds little because rows are deleted, not
   crypto-shredded.
2. **Does the app show history from the server (Q2)?** Recommend: the local 7-day cache stays the screen's source; the
   server copy is used only to restore the last 7 days after a reinstall/new phone (AC-H05 + one pull at login). No live
   merge. Alternative: no restore at all (simpler; the server copy then exists only for deletion/retention compliance).
3. **More than one device per account (Q3).** Recommend: one active device. Restore at login takes the server state;
   a second device's stale writes are rejected by the revision rule and dropped (no merge UI). Multi-device merge is a
   later task.
4. **Conditions and `qa_profile` on the server (Q4, MVP §11-19).** Recommend: conditions yes (the consent text already
   says so; needed for restore); `qa_profile` no (it is derived, local only, rebuilt from use).
5. **Medication record retention (Q5).** "연구 기간(14일) + 분석 기간" has no end date. Recommend: keep until withdrawal for
   now, add a `retain_until` decision when the IRB sets the analysis period, and say "탈퇴하면 모두 지워요" (already in the
   consent). A fixed date needs the IRB answer (MVP §11-1).
6. **Backups/time travel (Q6).** D1 keeps point-in-time history (Time Travel; to verify the current window — Cloudflare
   documents up to 30 days on paid plans). Deleted rows stay restorable there, encrypted. Recommend: state in the
   consent/privacy text that deleted data is removed from backups within 30 days, and keep the key out of D1 so a
   restored copy is still ciphertext.
7. **Daily job vs delete-on-write (Q7).** Recommend: Cron Trigger once a day (MVP: "서버가 하루 1회") plus a read cutoff
   (never return >7-day rows). Needs a `[triggers] crons` line in wrangler.toml — a deploy-time change 현 approves.

Next: Architecture (design.md) — READY with the recommendations above as working assumptions; Implementation waits for
현's answers to Q1, Q2, Q5, Q6 (they change the code or the consent text).
