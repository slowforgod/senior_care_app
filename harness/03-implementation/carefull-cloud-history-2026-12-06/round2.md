# carefull-cloud-history-2026-12-06 — Implementation round 2 (fixes after Code Review round 1)

```text
Task / Stage / Attempt: carefull-cloud-history-2026-12-06 / Implementation / attempt 3 (fix round after Code Review
  round 1 NEEDS_CHANGES, review commit 176592f: harness/04-code-review/carefull-cloud-history-2026-12-06/review.md)
Role: Claude (Opus 5.5, Remote Control session; brief from coordinator session_01WYcL1HNyu8Xty2RA9GLzhf). Opus 5.5
  because F1 changes how receipt fingerprints are protected (CLAUDE.md). No self-review: the next Code Review is a new
  session.
Branch / worktree: cloud-history in /Users/user/Desktop/harness/carefull-auth. Start HEAD 176592f (clean tree).
  Review base stays b7fb223 (voice-qa-m0); the round-2 delta is 176592f..<this commit>.
Not done (by the brief): push, deploy, remote D1 / wrangler, Secrets.xcconfig.
F2 decision: 현 had not answered the card; 현's standing message (2026-12-06 18:27Z, "내 결정을 필요로하는 모든 작업은
  너의 추천안대로 결정하고 작업해") → the reviewer's recommended behaviour was implemented, as the brief says.
```

## Data migration

Nothing is deployed: the remote D1 has no `0002_cloud_history` tables, no receipt or record was ever written outside
tests and the local dev D1. So `0002_cloud_history.sql` is changed in place (no `0003`), and no data migration exists or
is needed. A local dev D1 that already applied the old 0002 (`relay/.wrangler/state`) must be recreated before Basic QA
(`rm -rf relay/.wrangler/state/v3/d1` then `npx wrangler d1 migrations apply carefull --local`). Device stores from
round-1 dev builds (schema v5, never released) keep working: an old bare `*` delete item still means "every turn".

## Findings and what changed

| Finding | Fix | Files |
|---|---|---|
| **F1 (P1)** unkeyed receipt fingerprint | The fingerprint is now `HMAC-SHA-256(k_fp, user_id ‖ "\n" ‖ canonicalBody)`, 64 hex chars. `k_fp` = HKDF-SHA-256 over the `HEALTH_DATA_KEY` bytes, empty salt, info `carefull:v1:fingerprint` (WebCrypto `deriveKey`, non-extractable, sign only). Only compared for equality, so the apply rules are unchanged. No other plain hash of health content exists on the server: the remaining `sha256Hex` uses are the session token, the user id for limiter keys, the IP for the login limiter and the rules bundle. | `relay/src/crypto.ts` (`FINGERPRINT_INFO`, `HealthKey.fingerprintKey`, `mac`), `relay/src/sync.ts` (`fingerprint(key, userId, e)`), migration comment |
| **F7 (P3, done because simple)** plaintext answer time | `occurred_at` column removed from `care_records` and `care_record_history` (the event time stays inside `enc`, restore still returns it); `received_at` is now the server **day** (UTC midnight ms), not the instant. Plaintext left: ids, revision, `kind`, the day of receipt. | `0002_cloud_history.sql`, `sync.ts` (`receivedDay`) |
| **F3 (P2)** restore skipped after an early write | Restore no longer depends on an empty outbox. Binding the store (at login, or at the first sync for a session from an older build) sets `cloud_state` `restore/pending` in the same transaction. While it is pending **no care event or condition is sent**. The sync then sends the queued Q&A deletes, reads records + conversations, and either restores (empty store, unchanged `restoreSnapshot`) or **merges** (`CareEngine.mergeSnapshot`), then marks the restore done. A failure or crash part-way keeps it pending; merging again is a no-op (records it already has are kept). Merge rules (design's identities): one schedule per account — if the device made its own schedule (period/meal/alarm not from the server), it wins and the server's schedule records plus its future unanswered occurrences get tombstones in the outbox (deterministic event ids `derivedUuid("merge:<record>", …)`); otherwise the server's schedule is restored. The server's answered/past dose results are restored and linked to the device's alarm when an occurrence falls at exactly their time; a device occurrence for the same alarm/day that was not answered (and never sent) gives way to the server's answer, an answered one stays and the server's is kept unlinked. Device events for records the server never knew and the device no longer has leave the outbox. Receipts of restored events are kept (echo = duplicate). Restored turns skip ids the device already has. | `data/engine/CareEngine.kt` (`mergeSnapshot`, shared `occurrenceLinker`/`restoredKey`), `data/CareRepository.kt`, `data/memory/InMemoryCareStore.kt`, `data/sql/SqlCareStore.kt`, `data/sql/SqlCloudCodec.kt`, `sync/CloudLocalState.kt` (`restorePending`, `restoreDone`), `sync/CloudSync.kt` |
| **F2 (P2)** second account on the same phone | Login now gets `account_ref` in the `/v1/auth/kakao` response. Before the session is stored, `DeviceData.claim(ref)` binds an unbound store to the account (restore pending) or reports `OtherAccount`. Then the new phase `AuthPhase.OtherAccountData` shows one screen ("이 휴대폰에는 다른 계정의 기록이 있어요", wording below) with **기록 지우고 계속하기** (erase every device record with the existing eraser — its last step `forgetCloud` drops the previous account's unsent events, queued Q&A deletes and binding — then bind the empty store, store the session, sign in; the sync restores this account's records) or **로그아웃** (nothing on the phone changes; the waiting session is ended on the server). The session waits in memory only, so a restart never opens the main screens on another account's records. A session already stored (from an earlier build) is checked when `GET /v1/me` answers at start (`me.account_ref`); a mismatch clears it and shows the same screen. If the store cannot be read for the check, login fails (`LoginFailed`) and the server session is ended. `CloudSync` keeps `skip=account_mismatch` as a second guard. | `relay/src/auth.ts` (login response), `auth/AuthApi.kt` (`LoginResponse.accountRef`, `Me.accountRef`), `auth/DeviceData.kt` (`claim`, `DeviceClaim`), `app/PhasedDeviceData.kt` (`bind`), `app/App.kt` (binding lambda), `auth/AuthViewModel.kt` (`OtherAccountData`, `eraseOtherAccountData`, `leaveOtherAccountData`, `OtherAccountEraseFailed`), `auth/AuthScreens.kt` (`OtherAccountScreen`, `OTHER_ACCOUNT_TEXT`) |
| **F4 (P2)** key version | `wrangler.toml`: "Do NOT change the secret or this version … Rotation needs a re-encryption migration first." (multi-version read stays unimplemented; recorded in `crypto.ts`). List and restore skip a row that does not decrypt and count it (`counts.unreadable`), never 503 for the whole response; conditions that do not decrypt read as `[]` (counted). | `relay/wrangler.toml`, `crypto.ts`, `history.ts` (`listTurns` → `{turns, unreadable}`), `sync.ts` (`snapshot`), `data.ts` |
| F8 `Retry-After` | Data-route 429 carries `retry-after: 60` (limiter window). | `data.ts` |
| F8 body without content-length | `readJsonBody` streams and stops at the cap (413) instead of reading the whole body; non-UTF-8 → 400. | `data.ts` |
| F8 queued delete-all overreach | The device queues `*:<device ms>`; the app sends `DELETE /v1/conversations?before=<ms>&sent_at=<device now>` and the relay deletes `created_at <= before + (server now − sent_at)` (clock offset corrected). No query = every turn (older apps). A single delete made after a pending delete-all is now queued too (the delete-all no longer covers it). `deleteAllTurns(now)` gained the time (`QaHistoryStore`, callers use `AppClock`); the care "delete all" queues the command's `occurredAt`. | `history.ts`, `data.ts` (`deleteCutoff`), `SqlCloudCodec.kt`, `SqlCareStore.kt` (`transact(extra=…)` replaces the `kind == "delete_all"` branch), `qa/history/*`, `QaHistoryViewModel.kt`, `DeviceDataEraser.kt`, `SyncingQaHistoryStore.kt`, `AuthApi.kt` |
| F5 / F8 a persistent 400/413 blocks sync | New `AuthFailure.REJECTED` for 400/413 (login maps it to `ServerError` as before). A refused turn delete or conditions push is cleared and counted; a refused event batch is retried one event at a time and only the refused event is set aside; the run goes on, so dose results are sent. Log: `CLOUD_SYNC parked=<n>`. | `AuthApi.kt`, `CloudSync.kt` |
| F8 tombstone not guarded | Every statement of a tombstone batch on an existing record is guarded by "still at revision n"; a lost race changes nothing and answers 503 (app resends). | `sync.ts` |
| F8 D1 foreign keys untested | The withdrawal test asserts `PRAGMA foreign_keys = 1` on the fake D1 and that a turn write after `DELETE /v1/me` fails with `FOREIGN KEY` and leaves no row (D1 enforces foreign keys by default). | `relay/test/cloud-history.test.ts` |
| F8 restore not atomic | Covered by F3: restore stays pending until merged; the merge is idempotent. | — |
| F6, F8 consent version on data routes | Not changed (P3, the brief did not list them). | — |

F2 screen text (the only wording change, `OTHER_ACCOUNT_TEXT`): title "이 휴대폰에는 다른 계정의 기록이 있어요"; body "다른 카카오 계정으로
쓰던 복약 일정·기록, 질문 기록, 내 질환이 이 휴대폰에 남아 있어요. 이 계정으로 계속하려면 이 휴대폰의 기록을 모두 지워야 해요. 지운 기록은 이 계정으로 옮겨지지
않고 되돌릴 수 없어요. / 이전 계정에서 아직 서버로 보내지 못한 변경(질문 기록 삭제 포함)도 함께 사라져요. 서버의 질문 기록은 7일이 지나면 저절로 지워져요."; buttons
"기록 지우고 계속하기", "로그아웃"; failure "기록을 모두 지우지 못했어요. 다시 해 주세요."

## Tests added / changed

Relay (`relay/test/cloud-history.test.ts`, `auth.test.ts`):
- F1: stored fingerprint is 64 hex, ≠ `sha256(body)`, ≠ `sha256(user‖body)`, = `HMAC(HKDF(secret, "carefull:v1:fingerprint"), user‖body)` computed independently with `node:crypto`, ≠ HMAC under the raw AES key, differs per user for the same event and per secret.
- F7: no `occurred_at` column in any care table, no time text in any plaintext column, `received_at` = UTC day, restore still returns `occurred_at`.
- F4: a damaged turn is skipped next to a good one (`counts {turns:1, unreadable:1}`); after a version bump without re-encryption every route answers 200 with nothing (`unreadable: 3`), conditions `[]`; the copied-row test now expects 200 + skip instead of 503.
- Delete-all cutoff with a 5-minute device clock offset keeps the later turn; bad queries → 400; `deleteCutoff` unit cases.
- 429 `retry-after: 60` on every data route; a chunked body with no content-length → 413 after ≤ 8 chunks read.
- Tombstone race → 503, nothing written.
- Withdrawal: `PRAGMA foreign_keys = 1`, late turn write rejected by the FK.
- Login response keys include `account_ref`, equal to `GET /v1/me`'s.

App:
- `CareStoreContract` (+3, memory **and** encrypted SQLite with reopen): merge keeps the device schedule, tombstones the server's, brings back the answered dose linked, drops the device's unanswered copy, echo = duplicate, second merge changes nothing; a dose answered on the device keeps its place and the server's is unlinked; a store without its own schedule takes the server's and drops events the server never knew, server fences kept.
- `CloudSyncTest` (+6, 2 changed): **"a schedule set up before the first sync succeeds is merged"** (first sync fails on records, user sets the same schedule and asks a question, nothing is sent while pending, then merge: one schedule, the old answer back, old schedule tombstoned, local unanswered copy never sent, turns merged, crash-repeat is a no-op); deletes queued before the restore go first; refused delete + conditions parked and the outbox still goes; refused batch → one by one, only the refused event parked; delete-all sends device time / clock-now, clamps a cutoff after now, bare `*` → no query. The failed-restore test now expects the store bound with the restore pending; the old "device with records is not restored" test is replaced by the merge test.
- `AuthViewModelTest` (+5): login binds an unbound phone; a second account sees `OtherAccountData`, nothing stored or erased until confirm, a failed erase keeps it there with the message, the retry signs in and binds; logout from that screen ends the session and changes nothing; a stored session of another account is taken off at start when `/v1/me` answers; a store read failure fails the login and ends the server session.
- `AuthApiTest`/`CloudApiTest`: `account_ref` required in the login response (missing/bad → PROTOCOL), parsed from `/v1/me`; 400 → REJECTED, 413 → REJECTED; delete-all query string.
- `SqlQaHistorySuite`: delete-all item carries its time, a later single delete is queued, a newer delete-all replaces both; bind sets restore pending (durable across reopen), `restoreDone` clears it, `forgetCloud` clears it; care delete-all queues the command time.
- `DeviceDataEraserTest`, `SqlContractStore`: interface updates only.

## Self-Check

| Check | Command | Result |
|---|---|---|
| Relay tests | `cd relay && npm test` | 144 tests, 142 pass, 0 fail, 2 skipped (was 139/137/0/2) |
| Relay types | `npx tsc --noEmit` | exit 0 |
| App focused run | `./gradlew :composeApp:iosX64Test --tests 'carefull.sync.*' --tests 'carefull.auth.*' --tests 'carefull.app.*' --tests '*CareStore*' --tests '*SqlQaHistory*' --tests '*SqlNative*'` | 183 tests, 0 failed, 0 skipped (merge tests ran in `InMemoryCareStoreContractTest` and `IosSqlCareStoreContractTest`) |
| App full | `./gradlew :composeApp:iosX64Test` | BUILD SUCCESSFUL, 482 tests, 0 failed, 0 skipped |
| Network sources | `scripts/check-network-capability.sh sources`; `scripts/test_check_network_sources.sh` | exit 0 / exit 0 |
| Whitespace | `git diff --check` | clean |
| Debug simulator build | `xcodebuild build-for-testing -scheme iosApp -configuration Debug -destination 'platform=iOS Simulator,id=D381E8EA-…' -derivedDataPath build/ios-derived` | `** TEST BUILD SUCCEEDED **` |
| Auth UI tests (iPhone 17 simulator) | `xcodebuild test-without-building -only-testing` `testConsentThenNextShowsKakaoLoginScreen`, `testWithdrawConfirmationListsWhatIsDeletedAndOfflineDeletesNothing`, `testQaAnswerIsReadAloudByCloudVoice` | 3/3 passed |
| Release simulator build | `xcodebuild build -configuration Release -destination 'generic/platform=iOS Simulator' -derivedDataPath <scratch>` | `** BUILD SUCCEEDED **` |
| Android compile | `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:compileDebugKotlinAndroid` | exit 0 |

## Acceptance delta (round 1 table, rows that change)

| AC | Status | Evidence |
|---|---|---|
| H02 no plaintext | DONE | F1 HMAC test, F7 column test; the content of a dose result can no longer be checked against a fingerprint without the secret |
| H04 manual delete | DONE | delete-all cutoff (relay + app), F2: another account's queued deletes are dropped only with the user's erase, after the screen says so |
| S05 restore | DONE (unit) | merge tests on memory + SQLite, CloudSync F3 test; no device run |
| L01 limits | DONE | `Retry-After` test |

## Remaining risks / for review

- Merge is decided by "the device has a schedule of its own" — a user who on the new phone set up only part of a
  schedule (e.g. only a period) still replaces the whole server schedule. Matches "one schedule per account"; the old
  dose history is kept either way.
- The device's dropped unanswered occurrence and the server's restored answered one: matched only when the device's
  alarm puts an occurrence at exactly the server dose's time (same rule as restore).
- `received_at` day granularity still shows which day a record changed; ordering inside a day is visible through rowid
  only.
- `WITHDRAW_CONFIRM_TEXT` (탈퇴 confirm) still says the server holds only the account and consents; since cloud
  history the server also holds records. Not changed here (brief: only the F2 dialog); it needs a wording fix before
  participants see the build.
- The local dev D1 must be recreated (see Data migration).
- HKDF uses the same 32 secret bytes that are also the raw AES key (the AES key is not itself HKDF-derived); the HMAC
  key is independent under HKDF, but if a later round wants strict key separation, derive the AES key too (nothing is
  deployed, so it would still need no data migration now).

## Basic QA targets (in addition to round 1's)

Local `wrangler dev` (fresh local D1, test key): second Kakao account on the same simulator → the screen, logout keeps
records, erase → this account's records restored; first sync failing (relay stopped) → set schedule → relay up →
merge (one schedule on the server, old answers back); delete-all offline, ask a new question online, then sync → the
new question stays on the server; a 400 from conditions (temporarily) does not block dose results.

No device run of the new F2 screen or the merge (unit-tested only); no UI test covers `OtherAccountScreen`.

Status: **READY_FOR_REVIEW**
