# carefull-cloud-history-2026-12-06 — Code Review (round 1)

```text
Task / Base / Reviewed candidate: carefull-cloud-history-2026-12-06 / b7fb223 (voice-qa-m0) /
  cloud-history 6802f7d (4896227 docs, 3f06bdb relay, 581e659 relay consent bump, 6802f7d app + round1)
Worktree: /Users/user/Desktop/harness/carefull-auth, clean tree for the reviewed paths (git status --short empty at start).
Reviewer: Claude Opus 5.5, fresh context, read-only; did not write this code. Brief from coordinator
  session_01WYcL1HNyu8Xty2RA9GLzhf. Same provider/model family as the implementer (limit recorded per AGENTS.md).
Inputs: CLAUDE.md, harness/04-code-review/SKILL.md + checklist.md, scope.md, design.md, round1.md, HANDOFF.md,
  `git diff b7fb223..HEAD` (54 files). Not done: deploy, push, remote wrangler/D1, Secrets.xcconfig (not opened).
```

## Scope

- In scope and present: relay crypto, migration 0002, data routes, `/v1/ask` turn write, sync apply/validate, daily purge,
  withdrawal tables, consent bump; app turn id, outbox ack, restore, `cloud_state` (schema v5), sender, wiring,
  re-consent, eraser step.
- Out-of-scope changes: none found. `wrangler.toml` adds `[triggers] crons` and `DATA_RATE_LIMITER` as file changes only
  (take effect on the deploy that waits for 현; HANDOFF lists the order).
- Missing vs design: `HEALTH_DATA_KEYS` multi-version read (design §3) not implemented (see F4); design's network-online
  trigger replaced by start/foreground/change triggers (recorded deviation, accepted).

## Findings

### P1 F1 — Unkeyed SHA-256 fingerprint stored in plaintext lets anyone with D1 access recover encrypted dose results and schedules

`relay/src/sync.ts:274-276` (`fingerprint = sha256Hex(canonicalBody(e))`), stored in `care_event_receipts.fingerprint`
(`relay/migrations/0002_cloud_history.sql:48`, written at `sync.ts:338-340`, `:369`), next to plaintext `record_id`,
`revision`, and — in `care_records`/`care_record_history` — plaintext `kind` and `occurred_at` (`0002…sql:22-24, 36-37`).

- Repro (reviewer script, scratchpad `fp/demo.ts`, uses the shipped `fingerprint()`): a `medication_result` with
  `occurred_at` known from the row, guessing `scheduled_at` over the 1 440 minutes of that day (zone = the offset of
  `occurred_at`) × 4 `system_status` × 3 `user_result` → **recovered "08:30 responded skipped" after 3 062 hashes, 225 ms**.
  Meal times (3 slots × 1 440 × a few zones) and fixed/relative alarms fall the same way; `medication_period` dates in
  a few thousand guesses.
- Impact: the at-rest encryption the design relies on against "D1 console/API or a Time Travel restore without the key"
  (design §3, consent Q6 wording) does not protect the most sensitive synced fields: whether the participant took the
  dose. Receipts also survive a tombstone (`sync.ts:341-348` keeps the receipt), so a deleted record's content stays
  guessable wherever its `occurred_at` can be estimated. Checklist §5 "암호화 우회" → P1.
- Fix (minimal): make the fingerprint a keyed MAC — `HMAC-SHA256(k_fp, user_id ‖ canonicalBody)` with `k_fp` derived
  from `HEALTH_DATA_KEY` (HKDF, info `"carefull:v1:fingerprint"`) or a second secret; the value is only compared for
  equality, so nothing else changes. The app's `SyncEventCanonical` stays as is (the app never sees the server
  fingerprint). Add a test that the stored fingerprint differs from `sha256(canonicalBody)` and differs per user. If
  `occurred_at` must stay plaintext for ordering, record that it reveals answer times (see F7).

### P2 F2 — Records written while a second Kakao account is signed in are later uploaded under the first account; that account's queued deletes are never sent

`composeApp/src/commonMain/kotlin/carefull/sync/CloudSync.kt:162-173` (`bound()`), `auth/AuthViewModel.kt:241-260`
(logout keeps the device store, unchanged), `data/sql/SqlCareStore.kt` (one store, one outbox).

- Repro: account A signs in (store bound to A) → logs out → account B signs in on the same phone. Sync is skipped
  (`skip=account_mismatch`), but B's dose answers and schedule edits go into the same outbox, and B's Q&A deletes into
  the same `cloud_state`. B's `/v1/ask` turns are stored on the server under **B** (the ask path is not gated by the
  binding). Later A signs in again → owner matches → B's records are sent and stored as A's; B's turn deletes are sent
  with A's token → 404 → cleared as "done".
- Impact: B's health records attributed to A's account (visible to A after a restore on a new phone, and wrong in the
  research data); B's manual delete of a turn is never applied to B's server copy (it stays up to 7 days, against
  AC-H04). B also never syncs at all, silently. The binding blocks the reverse direction only (A's old records to B).
- Fix (needs a small product call, recommend the first): when the store is bound to another account, do not open the
  signed-in screens on that store — show "이 휴대폰에는 다른 계정의 기록이 있어요" with erase-and-continue (the eraser
  already exists) or logout; or, minimally, stop writing to the outbox / `cloud_state` while `owner != account_ref`.
  Add a test: A bound, B writes, A signs in → nothing of B's is sent.

### P2 F3 — Restore is skipped for good if anything is written before the first successful sync (risk 1 in round1)

`CloudSync.kt:175-181` (`if (events.pending(1).isNotEmpty()) return`), `CareEngine.kt:385-388` (`restoreSnapshot`
refuses a non-empty store), then `bindOwner` (`CloudSync.kt:171`) makes it permanent.

- Repro: new phone, login succeeds, the first sync fails (data route 503 / network drop / 429) or is still in flight; the
  user sets meal times or answers the first alarm (the onboarding asks for the schedule right away) → outbox non-empty →
  next run binds without restore. The previous phone's schedule, dose history, conditions and last-7-day turns never
  come back to this device, and the server now holds both schedules as current records with no tombstone for the old
  ones.
- Impact: AC-S05 fails in a likely path for older users (login then immediate setup, flaky network), and the research
  copy gets duplicate concurrent schedules. Not a leak; data is not lost on the server but is invisible to the user.
  Round1 rated it "visible only as duplicate schedules in the server copy" — it is more than that: restore is lost.
- Fix: record "restore pending" at login (in `cloud_state`, set when the store is unbound) and keep restoring records
  whose `record_id`/logical key do not collide, or hold the schedule editor on a "기록을 가져오는 중" state until the
  first restore attempt has finished once (success or empty). At minimum log `skip=restore_nonempty` so QA can see it.

### P2 F4 — Changing `HEALTH_DATA_KEY_VERSION` as the config comment says makes every stored row unreadable

`relay/src/crypto.ts:88-89` (`open` accepts only the current version), `relay/wrangler.toml:39` ("Change together with
the secret"), `history.ts:65-68` and `sync.ts:402-404` (one bad row throws for the whole list → 503).

- Repro: rotate the secret and bump the version per the comment → `GET /v1/sync/records` and `GET /v1/conversations`
  answer 503 for every user who has any old row; new devices can never restore (the sender retries every 30 min).
- Impact: operational data loss until the old key is put back; design §3 promised reading all versions in
  `HEALTH_DATA_KEYS`.
- Fix: change the comment to "never change until a re-encrypt path exists" (smallest), or implement the versioned key
  map; and skip (count) an undecryptable row in list/snapshot instead of failing the whole response.

### P3 F5 — A deterministic 4xx on conditions or a turn delete stalls the outbox too (risk 2 in round1)

`CloudSync.kt:136-138` order deletes → conditions → outbox; `AuthApi.kt` `relayJsonCall` maps 400/413 to `SERVER` →
`Retry`. A persistent 400 on `PUT /v1/me/conditions` (e.g. a future picker with > 10 codes or a code with a digit — the
relay regex is `^[a-z_]{1,40}$`) would keep dose results from ever being sent, retried every 30 min. Not reachable with
today's single-option picker (`V1_OPTIONS`), so P3. Fix: map 400/413 to a final failure per step (log `drop=…`, clear the
marker) and run the outbox independently of the earlier steps.

### P3 F6 — Dropped-invalid record stops syncing (risk 3 in round1)

`CloudSync.kt:225-228` drops `invalid`/`conflict`/`rejected_*`; a later revision of the same record is then
`rejected_gap` forever. Server and app validators are the same contract (fixtures pass on both), so an `invalid` from a
current app is not expected. P3; keep the planned full-record resync.

### P3 F7 — Plaintext metadata reveals answer timing

`care_records.kind` + `occurred_at` (device time with offset) show when each dose was answered and the user's offset,
per record and revision (`care_record_history`). Design-approved (§2), not content; note it in the privacy text or move
`occurred_at` into `enc` (ordering does not need it on the server: `revision` orders a record). Also fixes the easiest
input to F1's brute force.

### P3 F8 — Smaller items

- `relay/src/history.ts:81-84` + `CloudSync.kt:205`: a queued delete-all sent after the user asked new questions online
  also deletes those newer server turns (local copies stay). Narrow (needs the delete to have failed and an ask to
  succeed before the next sync). Fix: send the device's delete time and delete `created_at <= t`.
- `CloudSync.kt:175-200`: restore is not atomic across records → conditions → turns → bind; a store failure or crash
  after `restoreSnapshot` leaves conditions/turns unrestored for good (the next run sees a non-empty store).
- `relay/src/data.ts:87` 429 has no `Retry-After` (AC-L01 text asks for it; the app uses its own backoff).
- `relay/src/data.ts:181-188`: without a `content-length` the whole body is read before the size check (bounded by the
  platform cap and the per-user limiter).
- Server data routes do not check the consent version; a session created under `2026-12-04-draft` can sync until the
  app's next start triggers re-consent. The old item 2 text already covered this storage, so no gap in what was agreed.
- Withdrawal vs an in-flight `/v1/ask` turn write relies on D1 enforcing `REFERENCES users(id)`; the fake D1
  (`node:sqlite`) does not enforce foreign keys, so this is untested (UNVERIFIED, D1 enforces FKs by default).
- `sync.ts:341-348`: a tombstone batch is not guarded by the current revision, so a concurrent upsert and tombstone of
  the same revision can both report `applied` (one device per account makes this theoretical).

## Brief checklist (coordinator items)

| # | Item | Result |
|---|---|---|
| 1 | AES-256-GCM, random 12-byte IV per seal, AAD `carefull:v1:<purpose>:<user>:<row[:rev]>`, key from `HEALTH_DATA_KEY`, fail closed (503 / `no_key`) when missing or malformed, `key_version` stored | OK for the envelope; **FINDING F1** (unkeyed fingerprint), **F4** (version handling), F7 (plaintext metadata) |
| 2 | Session-only auth (`findSession`, install token 401), every query `user_id = ?`, ids from paths/bodies never cross users (PK includes `user_id`), limiter namespace 1005 keyed by sha256(user id), 64 KiB / 50 events / 1 KiB / 10 codes | OK (tests: data routes 401/503/429/405, other user's id → 404) |
| 3 | Logs: route, status, latency, counts, fixed codes; catch blocks drop the error; app logs codes and counts | OK (relay log-capture test; CloudSyncTest checks no ids) |
| 4 | Cron `0 18 * * *` purge (`<= now-7d`, pages of 1 000) + read filter `> now-7d`; withdrawal deletes all 6 new tables in the existing single batch; single/all conversation delete | OK; F8 delete-all overreach (P3) |
| 5 | Idempotent `event_id` (receipt + fingerprint), revision rules in `applyRemote` order, fence blocks upserts and restore keeps fences, outbox acks only after a per-event status, 401 clears session, withdrawal flag blocks, backoff | OK except **F2** (account binding leak), **F3** (restore skipped), F5, F6 |
| 6 | v4→v5 migration: exact-v4 check, one transaction, adds empty table only; delete queue in the same transaction as the local delete | OK (SqlQaHistorySuite v4→v5 test) |
| 7 | Consent: version `2026-12-06-draft` both sides, backup sentence, stored session with older consent → logout + `ConsentUpdated` | OK; deploy order (relay first) is in HANDOFF; F8 note |
| 8 | Upstream: `/v1/ask` upstream body unchanged; `turn_id` not forwarded; conditions still retrieval-only; TTS untouched | OK |
| 9 | Round1 risks: first-sync-before-restore → **P2 (F3)**; 400/413 retry loop → **P3 (F5)**, worse than stated because it also blocks the outbox; dropped-invalid → **P3 (F6)** | rated |

## Acceptance

| AC | Status | Evidence / gap |
|---|---|---|
| H01 stored on answer | DONE | `ask.ts` stores before `done`; ask.test.ts "ask history" ×2 (stored once, gate stop, failure/cancel/no key store nothing) |
| H02 no plaintext | PARTIAL | text is encrypted and AAD-bound (crypto test); but F1: dose/schedule content recoverable from the fingerprint (applies to care records, not turns) |
| H03 7-day delete | DONE | purge test (pages, boundary), list cutoff; cron is config-only until deploy |
| H04 manual delete | PARTIAL | routes and offline queue DONE (relay + SqlQaHistorySuite + CloudSyncTest); F2: deletes made under a mismatched account are lost |
| H05 list | DONE | conversations test; used for restore only (Q2) |
| S01 push once | DONE (unit) | CloudSyncTest offline dose sent once; relay duplicate/conflict |
| S02 revision rule | DONE | relay apply test + shared fixture vector (ContractFixtureTest) |
| S03 ack | DONE | CloudSyncTest statuses, wrong-length list → retry |
| S04 contract | DONE | relay fixture tests, limits test |
| S05 restore | PARTIAL | unit restore on memory + SQLite; F3 (skipped after an early write); alarm re-plan after restore not tested |
| S06 delete all → tombstones | DONE (unit) | existing tombstone outbox + relay tombstone apply; no end-to-end |
| C01 conditions | DONE | marker tests, PUT/GET test, restore; F5 is latent |
| W01 withdrawal | DONE | relay schema-wide table test; eraser `forgetCloud` step; sender blocked by flag |
| P01 no bodies in logs | DONE | relay log-capture, app log assertions |
| P02 access | DONE | install token 401, user-scoped queries, other-user 404 |
| L01 limits | DONE (minus `Retry-After`, F8) | 429/413/400 tests |
| O01 offline | DONE (unit) | NETWORK failure tests; no device run |

## Checks run by the reviewer (supporting evidence only)

| Check | Command | Result |
|---|---|---|
| Relay tests | `cd relay && npm test` | 139 tests, 137 pass, 0 fail, 2 skipped |
| Relay types | `npx tsc --noEmit` | exit 0 |
| App tests | `./gradlew :composeApp:iosX64Test` | 467 tests, 0 failed, 0 skipped (BUILD SUCCESSFUL, iOS x64 simulator) |
| F1 demo | `node --experimental-strip-types <scratchpad>/fp/demo.ts` (reviewer scratch, not committed) (imports `relay/src/sync.ts`) | recovered after 3 062 hashes, 225 ms |

Checklist: §1 OK, §2 OK (F3, F8 noted), §3 OK (no test for F2 / F3 paths; alarm re-plan after restore untested), §4 FINDING
(F2, F3), §5 FINDING (F1, F4, F7), §6 OK (no new upstream data), §7 N/A (no alarm scheduling change beyond re-plan
signal), §8 N/A (consent text and one message only; layout is senior-ui's), §9 OK (wrangler changes are file-only).

Coverage gaps: no run against `wrangler dev --local` (needs a test key, Basic QA); D1 FK enforcement on withdrawal race
untested; no device/simulator flow for restore, notification-answer sync, or second account.

## QA handoff (after the fixes)

Changed flows: login → sync (bind, restore), dose answer (screen + notification) → server once, Q&A delete one/all
offline → online, 내 질환 change, withdrawal (nothing sent while pending, all rows gone), consent re-ask for an
old-version account. Adjacent: logout/login of the same account, second account on the same phone (F2), write before
first sync on a new phone (F3), cron purge with a fake clock on local D1, a row whose key version differs (F4).
Deploy order (HANDOFF): migration → secret → relay → app; the relay accepts only `2026-12-06-draft`.

Status: NEEDS_CHANGES — F1 (P1) before Basic QA; F2, F3 (P2) before participant distribution (F2 needs 현's choice of
behaviour for a second account); F4 is a comment/config fix.
