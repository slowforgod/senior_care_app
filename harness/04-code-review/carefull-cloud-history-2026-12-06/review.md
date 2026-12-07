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

---

# Code Review — attempt 2 (round-2 fixes)

```text
Task / Base / Reviewed candidate: carefull-cloud-history-2026-12-06 / round-1 review 176592f /
  cloud-history e0245ef (delta `git diff 176592f..e0245ef`, 36 files); full-branch base stays b7fb223.
Worktree: /Users/user/Desktop/harness/carefull-auth, branch cloud-history, tree clean at start (git status --short empty).
Reviewer: Claude Opus 5.5, fresh context, read-only; did not write this code. Brief from coordinator
  session_01WYcL1HNyu8Xty2RA9GLzhf. Same provider/model family as the implementer (limit recorded per AGENTS.md).
Inputs: CLAUDE.md, harness/04-code-review/SKILL.md, scope.md, design.md, round-1 review (above), round2.md, HANDOFF.md,
  the whole delta. Not done: deploy, push, remote wrangler/D1, Secrets.xcconfig (not opened).
```

## Scope

- Delta matches round2.md's table; no out-of-scope change found. `ask.ts` / upstream path untouched by the delta.
- `0002_cloud_history.sql` edited in place: acceptable because nothing is deployed (HANDOFF); the local dev D1 must be
  recreated before Basic QA (round2.md "Data migration").

## Round-1 findings — re-verification

| Finding | Result | Evidence |
|---|---|---|
| **F1 (P1)** unkeyed fingerprint | **FIXED** | `relay/src/crypto.ts:58-65` HKDF-SHA-256 (empty salt, info `carefull:v1:fingerprint`) → non-extractable HMAC key, sign only; `sync.ts:279-281` MACs `user_id ‖ "\n" ‖ canonicalBody`. The label differs from the AES use (AES key = raw secret, HMAC key = HKDF output; relay test asserts ≠ HMAC under the raw key). Remaining `sha256Hex` uses are session token, limiter keys, login IP, rules bundle and `accountRef` (`auth.ts:208`, hash of the random user id that is itself plaintext in `users`): none hashes health content. `occurred_at` gone from both care tables; `received_at` = UTC day (`sync.ts:285`). **Dump attack retried** (reviewer script `<scratchpad>/fp2/demo.ts`, real route + random secret): the attacker's view of all six tables holds only ids, revision, `kind`, day, `key_version`, fingerprint. Over 1 440 `scheduled_at` minutes × 4 `system_status` × 3 `user_result` (true `occurred_at` handed to the attacker for free), testing SHA-256(body), SHA-256(user‖body) and HMAC under 5 dump-derivable keys (empty, zeros, user id, account_ref, the label): **69 120 tries, 0 hits**; control with the secret-derived key: 1 hit (the true value is in the searched space). |
| **F2 (P2)** second account | **FIXED, with a new P2 (F9)** | Login gets `account_ref`; `PhasedDeviceData.claim` binds an unbound store or answers `OtherAccount`; the session waits in memory (`AuthViewModel.kt:252-268`), so no main screen, no stored token, no sync (`token()` null) and no `/v1/ask` under the wrong account. Erase only on the button (`eraseOtherAccountData`, :287); the old account's queue is dropped by the eraser's last step `forgetCloud`. Log out (`leaveOtherAccountData`, :317) ends the waiting session and touches nothing on the phone. Same-account re-login: owner == ref → `Ours`, no rebind, restore not re-armed. Stored session of another account: cleared on `/v1/me` (:140). But see F9: the erase is not atomic with dropping the old account's queue. |
| **F3 (P2)** restore skipped | **FIXED** | `CloudSync.kt:150-156`: deletes → (restore pending: read records + conversations, `restoreSnapshot ?: mergeSnapshot`, conditions, turns) → `restoreDone` → conditions → outbox. Hold-back holds: no care event or condition leaves while `restore/pending`; the flag is set with the owner in one transaction (`SqlCloudCodec.bindOwner`) and cleared only after the merge. Failure/offline: an exception before `restoreDone` keeps it pending (backoff); `blocked()` after the read stops without marking done. Idempotence traced by hand: a second `mergeSnapshot` sees every server record in `records` or `fences` → `incoming` empty, `ownSchedule` false, state equal → same object; replaced-schedule tombstones have deterministic ids (`derivedUuid("merge:<record>", …)`), so a crash after commit and before `restoreDone` resends nothing new. Restored turns skip known ids. No double schedule: device's own schedule wins and each server schedule record + future unanswered occurrence is tombstoned; the UI always saves a whole schedule with a period (`MedicationFlowViewModel.kt:350`), so the "partial schedule" risk in round2.md is not reachable today. No loss of answered/past doses (restored; a collision with an answered device dose keeps both, server one unlinked). Old schedule records on the server are deleted by the merge tombstones (their server history too, `sync.ts` tombstone batch) — this follows the approved "one schedule per account" rule, recorded as residual risk. |
| **F4 (P2)** key version | **FIXED** | `wrangler.toml` comment now forbids changing secret/version; list (`history.ts:74-81`), snapshot (`sync.ts`) and conditions (`data.ts`) skip and count. Logs carry only `counts.unreadable` (a number); no row id, turn id or user id in any new log line (`data.ts:55-64`). |
| F5 400/413 blocks sync | FIXED | `AuthFailure.REJECTED`; deletes/conditions parked and cleared, batch → one-by-one, only the refused event acked; `parked=` count only. |
| F6 dropped-invalid | OPEN (P3, not in brief) | unchanged |
| F7 plaintext time | FIXED | see F1 row |
| F8 items | FIXED except consent-version check on data routes (open P3) | `retry-after: 60`; streamed body cap; delete-all cutoff with clock-offset correction (`data.ts deleteCutoff`, `before ≤ sent_at` so cutoff ≤ server now); tombstone batch guarded, `out[1]` checked; FK test; restore atomicity via pending flag |

## New findings

### P2 F9 — Erasing another account's records is not atomic with dropping that account's queue: a kill mid-erase lets the old account's next login delete its own server records

`composeApp/.../app/DeviceDataEraser.kt:41-49` (steps commit one by one: `medication` → … → `qa_history` → … → `cloud`
last), `data/engine/CareEngine.kt:143-162` (`deleteAll` puts a tombstone for every record in the outbox),
`data/sql/SqlCareStore.kt:119-123` (`forgetCloud` = two separate writes), `auth/AuthViewModel.kt:287-299`.

- Repro: phone bound to A; B logs in → `OtherAccountData` → "기록 지우고 계속하기". The `medication` step commits A's
  tombstones (owner still A); `qa_history` commits `turn_delete *:<now>`. The app is killed (user swipes it away, iOS
  memory kill, battery) before `forgetCloud` — or `forgetCloud`'s write fails while the earlier ones succeeded. The B
  session was only in memory, so after restart nobody is signed in. If **A** signs in next: `claim` → owner == A →
  `Ours`; restore is not pending; `CloudSync` sends A's tombstones and the delete-all → A's schedule, dose history and
  last-7-day conversations are deleted on the server.
- Impact: another person's server data (medication history, the research copy) is deleted by an action B took, which
  the screen describes as erasing only the phone ("이 휴대폰의 기록을 모두 지워야 해요", "서버의 질문 기록은 7일이 지나면
  저절로 지워져요"). Low likelihood (a kill inside a seconds-long window), high impact, irreversible → P2. The withdrawal
  path has the same step order but is safe because A's server account is already gone and the pending-withdrawal flag
  blocks sending.
- Fix (minimal): before the first erase step of the account-switch path, persist an "erasing" marker in `cloud_state`
  in one transaction with clearing `owner`, the turn-delete queue and the outbox; `CloudSync` treats the marker as
  blocked and `claim` answers `OtherAccount` while it is set (so whoever logs in next must finish the erase, as the
  withdrawal `pending` flag does); `forgetCloud` at the end clears it. Alternatively make the eraser's medication wipe
  and `cloud_state` wipe one SQLite transaction with no tombstones queued. Add a test: erase interrupted after the
  `medication` step → A signs in → nothing is sent.

### P2 F10 — Withdrawal confirmation says the server holds only the account and consents

`composeApp/.../auth/AuthScreens.kt:206-210` (`WITHDRAW_CONFIRM_TEXT`: "• 서버: 계정·동의 기록").

- Since cloud history the server also holds encrypted Q&A turns (7 days), medication schedules and dose results with
  their history, sync receipts/tombstones and registered conditions, all deleted by `DELETE /v1/me`
  (`USER_DATA_TABLES`), plus up to 30 days in D1 backups (the consent text says so, the confirm does not).
- Impact: the last screen before an irreversible action misstates what the service kept about the participant; the
  deletion itself is complete, so no data is left behind — the defect is the disclosure. Must be corrected before any
  participant sees this build (IRB/consent consistency) → P2. round2.md lists it as a known gap; it was not in any
  finding before, so it is recorded here.
- Fix: list the server items ("계정·동의 기록, 질문과 답변 기록, 복약 일정·복용 기록, 내 질환") and the backup sentence
  matching the consent ("백업에서는 30일 안에 완전히 지워져요"); update the `AuthViewModelTest` assertion at :306 and
  the withdraw UI test that reads the text.

### P3 F11 — Smaller items

- `PhasedDeviceData.kt:34`: `claim` answers `Ours` when the store did not open, so a login on a phone whose store failed
  to open (transient keychain/SQLCipher error) stores the session without a binding. On a later offline start the main
  screens open on whatever store opens (possibly A's) until `/v1/me` answers; `CloudSync`'s mismatch guard still stops
  uploads to the wrong account, but B's answers can land in A's outbox and later be sent as A's if the user then picks
  "로그아웃" and A signs in. Rare; consider failing the login (`LoginFailed`) when the store is not open, as is done when
  it cannot be read.
- `CloudSync.kt:150-152`: a turn delete refused with 400/413 while the restore is pending is parked (cleared) before the
  restore reads conversations, so the deleted turn comes back on the device. Only with a malformed id; skip restoring
  ids that were parked in the same run.
- `crypto.ts:57-58`: the 32 secret bytes are both the raw AES-GCM key and the HKDF IKM. No known attack, but deriving
  the AES key with its own HKDF label too would give strict key separation; cheap now because nothing is deployed
  (round2.md lists it).
- `conversation_turns.outcome` (incl. `emergency`) and the exact `created_at` stay plaintext (design.md:36, :77 approved them
  for limits/purge). They tell a D1 reader when a participant asked an emergency-category question. Design-approved,
  recorded as residual metadata alongside `kind` + receipt day.
- After a forbidden key change, restore skips unreadable rows and then marks the restore done; those records stay
  current on the server forever (possible duplicate schedule there). Only after an operator error the config now forbids.
- F6 and the consent-version check on data routes remain open (P3, unchanged).

## Brief checklist (attempt 2)

| # | Item | Result |
|---|---|---|
| 1 | Encryption | OK. Envelope unchanged; F1 fixed and dump attack fails; plaintext left: ids, revision, `kind`, receipt day, `key_version`, turn `created_at`/`outcome` (F11). HKDF IKM = AES key (F11). |
| 2 | Authz/IDOR | OK. Data routes unchanged except `DELETE /v1/conversations` query (scoped by `user_id`, 400 on any other query); login adds `account_ref` only for the caller. |
| 3 | Logging | OK. New lines: `counts.unreadable`, `CLOUD_SYNC parked=<n>`, `restored records=<n> turns=<n>`; no ids/content. |
| 4 | Retention/deletion | OK. Purge unchanged; withdrawal still covers all six tables (+FK test); delete-all cutoff. **F10** wording. |
| 5 | Sync idempotency/revisions/tombstones | OK. Tombstone batch guarded; merge tombstones deterministic; receipts of restored events kept (echo = duplicate). **F9** erase ordering. |
| 6 | Restore atomicity / same-account marker | OK. `restore/pending` set with the owner in one transaction, cleared only after merge; same-account re-login does not re-arm it; merge idempotent. |
| 7 | v4→v5 migration | OK. No schema change in round 2 (`cloud_state` gains row kinds only); a round-1 dev store with an owner and no `restore` row stays done; bare `*` still means every turn. |
| 8 | Consent | Unchanged (`2026-12-06-draft`). **F10** is the inconsistent withdrawal text. |
| 9 | Nothing new upstream | OK. `ask.ts`/upstream body untouched; new data only goes app → relay (`before`, `sent_at`, `account_ref` relay → app). |

## Acceptance (rows that change from round 1)

| AC | Status | Evidence / gap |
|---|---|---|
| H02 no plaintext | DONE | F1 HMAC + dump attack 0/69 120; F7 columns removed |
| H04 manual delete | DONE (unit) | delete-all cutoff relay + app; another account's queued deletes dropped only on erase confirm (F9: not crash-safe) |
| S05 restore | DONE (unit) | merge tests memory + SQLite, CloudSync F3 test; no device run; alarm re-plan after merge not device-tested |
| L01 limits | DONE | `retry-after` test |
| W01 withdrawal | DONE (code) / text PARTIAL | F10 |

## Checks run by the reviewer (supporting evidence only)

| Check | Command | Result |
|---|---|---|
| Relay tests | `cd relay && npm test` | 144 tests, 142 pass, 0 fail, 2 skipped |
| Relay types | `npx tsc --noEmit` | exit 0 |
| App tests | `./gradlew :composeApp:iosX64Test` | BUILD SUCCESSFUL, 482 tests, 0 failed, 0 skipped (iOS x64 simulator) |
| F1 dump attack | `node --experimental-strip-types <scratchpad>/fp2/demo.ts` (reviewer scratch, not committed) | 69 120 tries, 0 hits without the secret; control 1 hit with it |

Coverage gaps: no `wrangler dev --local` run; no device/simulator run of `OtherAccountScreen` (no UI test), merge, or an
interrupted erase; F9 untested by construction.

## QA handoff

Round-1 handoff plus: second account → screen → log out keeps A's records and A's next login syncs normally; erase →
B's records restored; kill the app during erase, then sign in as A (expect nothing of A's deleted on the server once F9
is fixed); first sync failing → set schedule → merge (one schedule on the server, old answers back, old schedule
tombstoned); delete-all offline + new question online → new question stays; withdrawal confirm text (F10).

Status: **NEEDS_CHANGES** — F1 (P1) is fixed and the round-1 P2s are fixed; two new P2s remain: F9 (interrupted
account-switch erase can delete the previous account's server data) and F10 (withdrawal confirm misstates server
storage). Both are small; fix before participant distribution, then re-review the delta.

# Code Review — attempt 3 (round-3 fixes)

```text
Task / Base / Reviewed candidate: carefull-cloud-history-2026-12-06 / attempt-2 review b2d937c /
  cloud-history a5848a9 (code 13826aa; delta `git diff b2d937c..a5848a9`, 23 files); full-branch base stays b7fb223.
Worktree: /Users/user/Desktop/harness/carefull-auth, branch cloud-history, tree clean at start (git status --short empty).
Reviewer: Claude Opus 5.5, fresh context, read-only; did not write this code. Brief from coordinator
  session_01WYcL1HNyu8Xty2RA9GLzhf. Same provider/model family as the implementer (limit recorded per AGENTS.md).
Inputs: CLAUDE.md, harness/04-code-review/SKILL.md, attempt-2 section above, round3.md, HANDOFF.md, the whole delta.
Not done: deploy, push, remote wrangler/D1, Secrets.xcconfig (not opened).
```

## Scope

Delta matches round3.md's table; nothing out of scope. `ask.ts` / upstream path untouched. No schema change
(`cloud_state` gains the `erase` row kind only).

## Attempt-2 findings — re-verification

| Finding | Result | Evidence |
|---|---|---|
| **F9 (P2)** erase not atomic with dropping the old account's queue | **FIXED** | **Durable first:** `DeviceDataEraser.kt:36-44` calls `beginErase()` before any step; a failure throws `cloud_mark` with nothing erased. `SqlCareStore.dropOutboxWith` → `transact(always = true)`: the outbox acknowledge (care plan) and `SqlCloudCodec.beginErase` (DELETE all `cloud_state`, INSERT `erase/pending`) run in the **same BEGIN..COMMIT on the same `SqlSession`** (`commit()` applies plan then `extra`), also with an empty outbox. **Blocks every send:** `CloudSync` is the only caller of the upload/delete/conditions backend methods (grep over commonMain); `CloudSync.kt:149` stops before `bound()`, so no request at all, not even `/v1/me`. **No bind:** `PhasedDeviceData.kt:40` finishes the erase before `bind`; `App.kt:178` refuses to bind a marked store. **Resumable / finished by any account:** start → `AuthViewModel.kt:123` (after the withdrawal check, before any session is loaded); login of A, B or anyone → `claim` (`PhasedDeviceData.kt:40`); a repeated `beginErase` re-drops whatever the earlier run's steps queued; `eraseDone` (`DeviceDataEraser.kt:65`) only when no step failed. **Kill windows traced:** after `beginErase` / after medication (tombstones + `turn_delete *` queued) / after `qa_history` / after `forgetCloud` / after `eraseDone` but before B's bind / after B's bind but before `store.save`: in every case the marker is set (nothing sent, next start or claim erases again) or the store is empty/unbound or bound to B with nothing of A queued. No path sends A's tombstones or delete-all. The real-SQLite kill test (`SqlQaHistorySuite`, close + reopen) exercises the worst window and asserts zero requests, then `me, records, conversations` only. **Same-account re-login:** A after an interrupted erase → claim erases, binds A, `restore/pending` → A's server copy comes back; A's server data untouched. **Log out:** `leaveOtherAccountData` touches nothing; with a marker left by a failed erase, the next start/login finishes it (the user had chosen to erase; documented). **Live-token race:** a marker can only appear with no stored session (account switch: B's session is in memory, A's was ended) or under the withdrawal flag, so no in-flight `runOnce` holds a token while the steps queue work. |
| **F10 (P2)** withdrawal confirmation | **FIXED** | `AuthScreens.kt:210-214`. Server line vs `USER_DATA_TABLES` (`auth.ts:36-46`) + `users`: 계정·동의 = users/consents/sessions; 질문과 답변 기록(7일) = conversation_turns (daily cron `0 18 * * *`, so ≤ 8 days physically, listing filtered at 7); 복약 일정·기록 = care_records/history (+ receipts, tombstones: sync metadata); 등록한 질병 = user_conditions. Nothing else on the server holds per-user rows (rate-limiter keys are ephemeral, logs carry no ids). Backup sentence matches consent item 2 (`Consent.kt:20`). Result messages no longer list the wrong items. |
| F11 store not open at login | FIXED | `PhasedDeviceData.kt:39` throws → `login()` ends the server session and shows `LoginFailed`. Fail-closed. |
| F11 HKDF key separation | FIXED | `crypto.ts:61-64`: one HKDF IKM, AES key info `carefull:v1:encryption`, HMAC key info `carefull:v1:fingerprint`, both non-extractable; any import/derive error → `null` → data routes 503, `/v1/ask` stores nothing (`historyWrite = "no_key"`). Version story coherent: nothing of cloud-history deployed (HANDOFF; remote D1 never had 0002 applied by this branch), `key_version` stays 1, a stale local dev row is skipped as unreadable (F4 path) — the dev D1 must be recreated before QA, as round3.md says. Relay test decrypts with an independent `node:crypto` HKDF and fails with the raw secret and with the fingerprint key. |
| F11 consent version on data routes | FIXED | `data.ts:104,179-182`: every non-DELETE data route → 409 unless `users.consent_version` ∈ `acceptedConsentVersions(env)` (same function as login). **DELETE exemption is safe:** it only removes the caller's own rows (`user_id` from the session), returns 204 with no content, and blocking it would keep data the user asked to remove. Sync tombstones (POST) are blocked, but they stay queued and withdrawal deletes everything anyway. App maps 409 → `CONSENT_OUTDATED`, not `REJECTED` (`AuthApi.kt:164,169`), so nothing is dropped — retried with backoff. |
| F11 refused delete resurrected | FIXED | `CloudSync.kt:155-163,219-225`: refused items stay queued while the restore is pending, the restore skips those ids and every turn ≤ a refused delete-all cutoff (bare `*` = all), and they are cleared only after `restoreDone`. A failed/blocked restore keeps them for the next run. |
| F6, unreadable rows after a forbidden key change, plaintext `outcome`/`created_at` | OPEN (P3, unchanged, design-approved metadata) | — |

## New findings

### P3 F12 — `/v1/ask` does not check the consent version; the app never re-asks consent on a 409 while running

`relay/src/ask.ts:463-476` (`storeShownTurn` stores the encrypted question/answer with only a session check; the
question also goes upstream to OpenAI), `composeApp/.../sync/CloudSync.kt` (409 → backoff only).

- Repro: deployed relay, a participant signed in under version X; the operator narrows `ACCEPTED_CONSENT_VERSIONS` to Y
  (consent text changed). Until the app is restarted (iOS keeps a suspended app for days), every question is still
  sent overseas and stored for 7 days under the withdrawn consent; the data routes answer 409 and CloudSync retries
  silently.
- Impact: the point of narrowing the accepted list is to stop processing under the old text; `/v1/ask` is the route that
  does the most processing (health question → OpenAI → stored turn). Today it is **not reachable**: one version
  (`2026-12-06-draft`), list never narrowed, nothing deployed. Hence P3, with a **gate: fix before the accepted list is
  ever narrowed on a deployed relay** (or before participant distribution if a consent revision is planned during the
  study).
- Fix: run `consentAccepted` in the ask path for session callers (409 before any upstream call, no turn stored); in
  the app treat `CONSENT_OUTDATED` from `/v1/ask` and the data routes like `restore()`'s consent check (end the session,
  show `ConsentUpdated`). Test: outdated user → `/v1/ask` 409, no upstream fetch, no row.

### P3 F13 — A signing in after an interrupted erase gets an emptied phone without a word

`PhasedDeviceData.kt:40` / `AuthViewModel.kt:123`: when A (the erased account) is the next to sign in or simply reopens
the app, the erase B chose is finished silently; A's records then come back from the server by the restore, but A's
changes not yet synced before B's login are gone (dropped by B's choice, same as without a kill). No data reaches the
wrong account and nothing is deleted on the server, so this is UX only. Optional: show a one-line notice when an
unfinished erase was completed at start/login.

## Brief checklist (attempt 3)

| # | Item | Result |
|---|---|---|
| 1 | F9 marker durable first, blocks every send/bind, resumable | OK (table above; kill test + hand trace of 6 kill windows) |
| 2 | Finished by next start or ANY account's login before sending | OK (`restore()` before session load; `claim` before bind; CloudSync stops before `/v1/me`) |
| 3 | Old account's queued deletes never reach the server after a kill | OK — no path found |
| 4 | Same-account re-login / log-out | OK / OK (marker from a failed erase is finished by the next start/login) |
| 5 | F10 text vs server storage/deletion | OK |
| 6 | Store-not-open login fail-closed | OK |
| 7 | HKDF AES key, own label, no-key refusal, migration story | OK (nothing deployed; recreate local dev D1) |
| 8 | Data-route consent check; DELETE exemption | OK; exemption safe |
| 9 | Refused delete not resurrected | OK |
| 10 | `/v1/ask` consent version | **F12 (P3, gated)** |
| 11 | Privacy boundary regressions | None: no new log fields (`CLOUD_SYNC skip=erase_unfinished`, a constant), no new plaintext column, no new upstream data, `USER_DATA_TABLES` unchanged and complete |

## Acceptance (rows that change from attempt 2)

| AC | Status | Evidence / gap |
|---|---|---|
| H02 no plaintext | DONE | dump attack retried after the HKDF change: 0 hits (below) |
| H04 manual delete | DONE (unit + real SQLite) | F9 kill test; F11 refused-delete tests. No device run of a kill. |
| W01 withdrawal | DONE | F10 text, unit + UI test (implementer's run; not re-run here) |

## Checks run by the reviewer (supporting evidence only)

| Check | Command | Result |
|---|---|---|
| Relay tests | `cd relay && npm test` | 145 tests, 143 pass, 0 fail, 2 skipped |
| Relay types | `npx tsc --noEmit` | exit 0 |
| App tests | `./gradlew :composeApp:iosX64Test --rerun` (first plain run was UP-TO-DATE, so forced) | BUILD SUCCESSFUL, 498 tests, 0 failed, 0 skipped (JUnit XML count) |
| Dump attack | `node <scratchpad>/fp3/demo.ts` (reviewer scratch, not committed): real `/v1/sync/events` + `/v1/me/conditions` under a random secret, attacker reads all nine tables | Fingerprints: 6 dose-result receipts × 1 440 minutes × all status/result combos, as SHA-256(body), SHA-256(user‖body) and HMAC under 13 dump-derivable keys (empty, zeros, user id, kakao id, nickname, label, sha256(user id), each also through HKDF with the fingerprint label) with the true `occurred_at` handed over: **1 451 520 tries, 0 hits**; control with HKDF(secret): 6/6. AES: 12 dump-derivable keys (raw/sha256 and HKDF with the encryption label) on every `enc`: **72 tries, 0 decrypt**; control 6/6. Plaintext columns unchanged from attempt 2. |

Coverage gaps: no simulator/device run (UI tests and the kill on a device not re-run by the reviewer); no
`wrangler dev --local`; `/v1/ask` consent path untested (F12).

## QA handoff

Attempt-2 handoff plus round3.md's targets: kill during "기록 지우고 계속하기" → relaunch (erase finishes, no request
to the local relay) and → sign in as the first account (nothing of it deleted on the local D1, records restored);
withdrawal confirm text on a device; `ACCEPTED_CONSENT_VERSIONS` narrowed on the local relay → data routes 409, deletes
204, consent asked at the next start (and note F12: `/v1/ask` still answers and stores). Recreate the local dev D1
first (AES key derivation changed).

Status: **PASS** — F9 and F10 (P2) are fixed and verified, the F11 items are fixed, no regression of the privacy
boundary was found. Remaining: P3 F12 (gated: fix before narrowing the accepted consent list on a deployed relay),
P3 F13 (UX), and the carried P3s (F6, unreadable rows after a forbidden key change, design-approved metadata). PASS is
not a runtime or deployment approval; Basic QA follows.

# Code Review — attempt 4 (round-4 delta: F12, F13)

```text
Task / Base / Reviewed candidate: carefull-cloud-history-2026-12-06 / a5848a9 / cloud-history 3c9e1b9
  (delta `git diff a5848a9..3c9e1b9`: 13 code/test files + record commits 4dbdf12 review, f1b41d3 QA, round4.md).
Worktree: /Users/user/Desktop/harness/carefull-auth, branch cloud-history, tree clean at start.
Reviewer: Claude Opus 5.5, fresh context, read-only; did not write this code. Brief from coordinator
  session_01WYcL1HNyu8Xty2RA9GLzhf. Same provider/model family as the implementer (limit recorded per AGENTS.md).
Inputs: CLAUDE.md, harness/04-code-review/SKILL.md, attempts 1–3 above, qa.md, round4.md, the code delta.
Not done: deploy, push, remote wrangler/D1, Secrets.xcconfig (not opened).
```

## Scope

Code delta matches round4.md: relay `ask.ts`/`auth.ts`/`data.ts` (+1 test), app `RelayClient`, `SessionStore`
(`SessionRejections.consentOutdated`), `AuthViewModel`, `CloudSync`, `App.kt`/`MainViewController.kt`/`IosQaPlatform.kt`
wiring, two test files. No schema, crypto, delete-order or sync-contract change. Nothing out of scope.

## F12 — re-verification: FIXED

| Check | Result | Evidence |
|---|---|---|
| Placement in `/v1/ask` | OK | `ask.ts:385-401`: after `authenticate` (401 path unchanged), **before** the rate limiter, content-type/length check, `request.text()`, retrieval/embedding and the upstream call. Body never read on 409. |
| Nothing stored / sent | OK | Returns before `storeShownTurn` and before any `deps.fetch`; test `ask consent …` asserts 0 upstream calls, 0 embeddings, 0 `conversation_turns`, for an old version and for `NULL`. |
| No leak in the 409 | OK | Body is exactly `{"error":{"code":"consent_version_outdated"}}`, `no-store`; log entry carries status/outcome only (`finish` adds `qa`/`history_write` only once set, both still unset here). |
| D1 failure | OK | `consentAccepted` throws → 503 `upstream_error`, fail-closed. `env.DB!` is safe: `auth.userId !== null` only comes from `findSession`, which needs D1. |
| Legacy install token | Unchanged by design | `userId === null` → no consent check (no account to check). See note on `ALLOW_INSTALL_TOKEN` below. |
| Consistency with data routes | OK | Same function (`consentAccepted` moved to `auth.ts`, behaviour identical, `data.ts:104` still uses it), same 409 body/code. Order differs (data routes check after their limiter; ask before). Ask's order is the stricter one; the cost is one D1 point read per request for an outdated caller, not rate-limited. Acceptable. |
| App: `/v1/ask` 409 → signal | OK | `RelayClient.kt:194-197`: only body code `consent_version_outdated` maps to `CONSENT_OUTDATED`; only a session bearer is reported (`RelayConfig.consentOutdated`); install-token 409 and body-less 409 report nothing (test). |
| App: data-route 409 → signal | OK | `CloudSync.kt:180-184`: `Stop` + `onConsentOutdated(bearer)`; outbox, turn deletes, restore marker untouched (nothing acknowledged on an `AuthException`), so **no data loss** — resent after re-consent/re-login. |
| View model | OK | `AuthViewModel.kt:115-122`: only when `SignedIn`, not `busy`, and the stored token equals the signalled one (stale signals ignored, re-checked after the logout call); best-effort server logout; `store.clear()`; `NeedsConsent` + `ConsentUpdated`, `agreed` reset so the new text is ticked again. **Device records untouched** (no `deviceData` call). |
| No loop | OK | After the clear, `CloudSync` has no token (`cloud.token` = Keychain live token) and the Q&A screens leave composition (`AuthGate` shows `ConsentScreen`). Re-consent → login: accepted version → new session, sync resumes; app's `CONSENT_VERSION` not accepted → login 409 → `UpdateRequired` (existing). No repeat cycle. The flow is a `DROP_OLDEST` buffer of 1, so a burst collapses; a dropped signal (e.g. arriving while `busy`) is re-raised by the next 409. |
| Pending-withdrawal / erasing markers | OK with one race (F14) | Erase marker only exists with no stored session → token check fails → ignored. Withdrawal resume runs in `restore()` before `SignedIn`. During `confirmWithdraw` `busy` is true → ignored at entry. Race only when the signal enters first (F14). |
| In-flight turns | OK | A question in flight with the same token after the server logout gets 401 → `rejected` latches `sessionWasRejected`, so the Q&A client does **not** fall back to the install token; `clearIfToken` is false (already cleared), no second message. |

## F13 — re-verification: PARTIAL (P3, see F15)

`EraseFinished` is set only when an erase was actually finished (`erasedAtStart` after a successful `eraseDevice`;
`finishingErase` read before `claim`, shown only on a successful login). Not set on the failure paths
(`EraseResumeDeviceDataLeft`, `LoginFailed`, claim failures) and overridden by the more important `SessionExpired`
(expired session at start) and `ConsentUpdated` (start `me()` check). Wording "이전 계정 기록을 마저 지웠어요." is short and
plain. But on the `SignedIn` paths it is not displayed where the user lands (F15).

## New findings

### P3 F14 — the consent-409 handler can overrun a withdrawal confirmed during its logout call

`AuthViewModel.kt:115-122`. `consentChanged` checks `busy` only on entry and does not set it; it then suspends on
`backend.logout`. Repro: confirm dialog open (`confirmingWithdraw`), background sync gets 409 → `consentChanged` starts
the logout; user taps "탈퇴" → `confirmWithdraw` (busy, `pending.mark`, `DELETE /v1/me` with the same token). If the
server processes the logout first, the withdraw gets 401 → `pending.clear()`, `SessionExpired`; and/or `consentChanged`
resumes and overwrites the state with `ConsentUpdated`. Impact: the server account is **not** deleted although the user
confirmed withdrawal; the user is shown "session expired"/"consent changed", not a success, and can log in and withdraw
again. No data loss, no false success claim, window = one RTT with the dialog already open. Fix: set `busy = true` at
the start of `consentChanged` (blocks `confirmWithdraw`/`logout`), or re-check `busy` after the logout and leave the
state to the running operation.

### P3 F15 — F13 notice is invisible on the signed-in paths

`AuthViewModel.kt:150,309` set `EraseFinished` in `SignedIn`, but in that phase messages render only on the "내 계정"
screen (`AuthScreens.kt:201`); `AuthGate` shows the main screens (medication tab). So after "erase finished at start with
a stored session" and "erase finished at login" — the two cases F13 was about — the user sees nothing unless they open
내 계정 later, where the stale line then appears out of context. Only the no-session start path (consent screen) shows
it. Tests assert view-model state only. UX only, F13 was optional. Fix: show it on the main screen once (e.g. a
dismissible line above the tabs) or drop it from the signed-in paths.

### P3 F16 — `/v1/transcribe` (and `/v1/speech`) do not check the consent version (same gate as F12)

`transcribe.ts:88`, `speech.ts:73` authenticate the session but skip `consentAccepted`. With a narrowed list, a spoken
question's audio still goes to OpenAI for transcription before `/v1/ask` answers 409 (nothing stored; one utterance per
session, since the 409 then ends the session). `/v1/speech` only runs after a successful ask, so not reachable. Fix
with the same gate as F12 (before narrowing the accepted list on a deployed relay): add the check to transcribe (409,
same body) and map it in `RelaySpeechToText`.

### P3 — missing unit test for the `CloudSync` consent-409 branch

`CloudSync.kt:180-184` has no test: reverting it to the old `Retry` would pass the suite. The branch is three lines and
the downstream handler is tested (`AuthViewModelTest`), and the outbox-preservation property is covered by the existing
`AuthException` tests, so not blocking. Add one `runOnce` test: backend throws `AuthException(CONSENT_OUTDATED)` →
`Outcome.Stop`, callback called once with the bearer, outbox and restore marker unchanged.

### Notes (no finding)

- `wrangler.toml:38` still has `ALLOW_INSTALL_TOKEN = "1"`; install-token `/v1/ask` calls are not consent-checked by
  design. Already tracked as "set 0 once login ships"; relevant to the same narrowing gate.
- If the operator narrows the list to a version the installed app does not know, `ConsentUpdated` ("다시 동의") is followed
  by `UpdateRequired` at login. Two steps but correct; normal practice ships the new text first.

## Checks run by the reviewer

| Check | Command | Result |
|---|---|---|
| Relay tests | `cd relay && npm test` | exit 0; 146 tests, 144 pass, 0 fail, 2 skipped |
| Relay types | `npx tsc --noEmit` | exit 0 |
| App tests | `./gradlew :composeApp:iosX64Test --rerun` | exit 0; 502 tests, 0 failures, 0 errors, 0 skipped (JUnit XML) |

Coverage gaps: no simulator/device run (consent-screen return and F13 line not seen on screen); no
`wrangler dev --local` narrowing run; F14 race reasoned from code, not reproduced.

## QA handoff

Local relay, `ACCEPTED_CONSENT_VERSIONS` narrowed: (1) ask a typed question → consent screen with `ConsentUpdated`, no
new turn in D1, device medication records intact; (2) background sync 409 → same; (3) re-consent and login with an
accepted version → outbox sent, nothing lost; (4) voice question → note F16 (transcribe still answers). Interrupted
erase → login: check whether the user sees the F13 line (expected: not on the medication screen, F15).

Status: **PASS** — F12 is fixed and verified (relay placement, no storage/upstream/leak, app returns to consent without
touching device records, no loop). F13 is implemented but only visible on the consent-screen path (P3 F15). New P3s:
F14 (withdraw race, no data loss), F16 (transcribe consent check, gated with F12), missing CloudSync consent test.
Carried P3s unchanged. PASS is not a runtime or deployment approval.
