# carefull-cloud-history-2026-12-06 — Implementation round 1 (app side)

```text
Task / Stage / Attempt: carefull-cloud-history-2026-12-06 / Implementation / attempt 2 (attempt 1 stopped 12:10Z on 현's
  "현재 작업들을 일단 중지"; its relay commits and uncommitted app work were picked up as is)
Role: Claude (Opus 5.5, Remote Control session; brief from coordinator session_01WYcL1HNyu8Xty2RA9GLzhf).
  CLAUDE.md: first server-history / medication-sync implementation → Opus 5.5. No self-review: Code Review and Basic
  QA are a separate fresh Opus 5.5 session.
Approved plan: harness/01-planning/carefull-cloud-history-2026-12-06/scope.md (AC-H01…H05, S01…S06, C01, W01, P01,
  P02, L01, O01); harness/02-architecture/carefull-cloud-history-2026-12-06/design.md.
Decisions (현, card 2026-12-06 20:56, "all recommended"): one key 현 keeps (HEALTH_DATA_KEY); the device shows its own
  history and restores the last 7 days only on a new device; one device per account; medication records kept until
  withdrawal; consent item 2 gains "삭제한 기록은 백업에서 30일 안에 완전히 지워져요."; consent version 2026-12-06-draft
  on both sides, earlier consenters are asked to agree again (not locked out).
Branch / worktree: cloud-history in /Users/user/Desktop/harness/carefull-auth, rebased onto voice-qa-m0 b7fb223
  (relay commits now 4896227 docs, 3f06bdb relay, 581e659 relay consent bump). Review base: b7fb223.
Not done here (by the brief): push, deploy, remote D1 / wrangler, Secrets.xcconfig, UI wording except the consent text.
```

## What this round adds (app, design §4–§7)

| Area | Files | Behaviour |
|---|---|---|
| turn id | `qa/ui/QaViewModel.kt`, `QaPorts.kt`, `qa/integration/QaAdapters.kt`, `qa/pipeline/QaPipeline.kt`, `RelayQaPipeline.kt`, `qa/llm/RelayClient.kt` | One id per question; the same id goes to `/v1/ask` as `turn_id` (only when set) and is the local `qa_turn` id, so a later delete names the server row. |
| Outbox ack / restore | `data/CareRepository.kt` (`SyncEventStore.acknowledge`, `restoreSnapshot`), `data/engine/CareEngine.kt`, `data/memory/InMemoryCareStore.kt`, `data/sql/SqlCareStore.kt` | `acknowledge` removes sent events, receipts stay. `restoreSnapshot` takes the server's current records at their revision plus tombstone fences, only on a never-written store; rebuilds logical keys, links a dose to its alarm when a restored alarm puts an occurrence at exactly its time; nothing goes to the outbox. |
| Local cloud state, schema v5 | `data/sql/SqlCloudCodec.kt` (new), `SqlStateCodec.kt` (`SQL_SCHEMA_VERSION = 5`, `migrateV4ToV5`), `SqlStoreBootstrap.kt`, `SqlCareStore.kt` (implements `CloudLocalState`) | `cloud_state(kind, item)`: `turn_delete` (turn id or `*`), `conditions` (change counter = dirty marker), `owner` (`account_ref`). Written in the same transaction as the local delete / condition change / delete-all. `forgetCloud()` acknowledges the whole outbox and empties `cloud_state`. Holds ids and counters only. |
| Sender | `sync/CloudSync.kt`, `sync/CloudLocalState.kt`, `sync/SyncingQaHistoryStore.kt` (new) | Single flight; a request during a run → one more run. Order: bind/restore → turn deletes → conditions → outbox (oldest first, 50 per request). `applied`/`duplicate` acked; `conflict`/`rejected_*`/`invalid` dropped and counted; network/5xx/429/protocol → backoff 1 s, 5 s, 30 s, 5 min, then 30 min (+≤25 % jitter); a request during the wait retries at once. 401 → session cleared, stop. No run while the withdrawal flag is set or without a session. Log: fixed codes and counts only. |
| New device | `CloudSync.restoreIfEmpty`, `turnFromServer` | Unbound store + empty outbox: read records, conditions and (if the device has no turns) the last 7 days of turns **before** writing anything; then restore, bind the store to `account_ref`. A store bound to another account sends nothing (`skip=account_mismatch`). Restored turns are `input TEXT`, `rules_version`/`bundle_sha256 = "restored"`. |
| Relay client | `auth/AuthApi.kt` (`relayJsonCall`, `CloudApi`, `AuthFailure.NOT_FOUND`) | Same approved client and host; 204 empty body accepted; single-turn delete treats 404 as done; restore body cap 4 MiB, list 1 MiB. Kept in `AuthApi.kt` (the network check's allow-list). |
| Wiring | `app/App.kt` (`CloudWiring`), `app/DeviceDataEraser.kt`, iosMain `MainViewController.kt` | Sync at start, on each care-snapshot change (screen and notification answers go through the repository), on foreground, on `SignedIn`, and after a Q&A delete / condition change. After a restore alarms are re-planned (`MedicationSignals.appBecameActive`) and the conditions screen reloads. Not wired in a fake-session build. The eraser forgets the cloud state last. |
| Consent | `auth/Consent.kt`, `auth/AuthViewModel.kt` | Item 2 text + `CONSENT_VERSION = "2026-12-06-draft"`. On restore, a session whose account has not agreed to every item at the current version is logged out (best effort on the server), cleared, and the app opens on consent with `ConsentUpdated` ("동의 내용이 바뀌었어요. 다시 읽어 보시고 동의한 뒤 로그인해 주세요."). Relay keeps one row per (user, item, version), so the new login adds the new version. |
| Relay config | `relay/wrangler.toml` | Removed a stray top-level `HEALTH_DATA_KEY_VERSION` the stopped attempt left between the secret comments (the `[vars]` entry stays). |

Changed in attempt 2 over the stopped attempt's code: restore reads everything before writing (a failed conversations
read used to leave records restored and turns never restored); the backoff wait ends on a new request.

## Tests added / changed

- `data/CareStoreContract.kt` (+4, run on memory **and** encrypted SQLite): acknowledge removes only the given ids and
  survives reopen, receipt stays; restore rebuilds meals/alarms/answered dose (linked) and the next answer continues at
  revision 3; fences restored and fenced records skipped; a non-empty store refuses restore.
- `data/sql/SqlQaHistorySuite.kt` (+4; tamper lists of the v1/v2/v3 migration tests also drop `cloud_state`): exact v4
  store → v5 keeps care/Q&A data and its outbox; delete/delete-all/condition marker/owner queueing, marker
  compare-and-clear, restore of conditions without marker, `forgetCloud` empties outbox and state across reopen;
  delete-all data queues `*` and a conditions push; restored records survive reopen.
- `sync/CloudSyncTest.kt` (new, 19): batches 50/50/20 oldest first; final statuses dropped and counted, no ids in log;
  wrong-length status list → retry, nothing acked; NETWORK/SERVER/RATE_LIMITED keep the outbox; a dose answered
  offline is sent once (rev 1 and 2) when the network returns; 401; withdrawal flag / no session → no call; account
  mismatch; delete/conditions order and failure; marker race; restore (records, conditions, turns, bind,
  `onRestored`, unreadable turn skipped); failed restore read leaves the device untouched and restarts; non-empty
  device not restored; withdrawal starting mid-bind; `turnFromServer` mapping; backoff steps/cap; virtual-time loop
  (1 s then 5 s, stops after success); a request during the wait retries at once; requests collapse into one more run.
- `auth/AuthApiTest.kt` (+5, `CloudApiTest` class in the same file because of the network allow-list): `account_ref`
  shape, event body is the contract JSON and statuses come back in order, restore parsing, conditions/conversation
  routes incl. 204 and 404-as-done, error mapping.
- `auth/AuthViewModelTest.kt` (+2): re-consent for an older or partly older consent, server logout failure, login
  after agreeing sends the current version; the consent text and version. The fake `me` now returns current consents.
- `app/DeviceDataEraserTest.kt` (+2): cloud state forgotten after the steps that queue server work; failure reported.
- `contract/ContractFixtureTest.kt` (+1): `SyncEventCanonical.body` equals the string `relay/test/cloud-history.test.ts`
  pins for fixture 13 (shared vector).
- `qa/llm/FakeAskServer.kt`: accepts the optional `turn_id` (UUID) — the relay accepts it (`ASK_KEYS`).
  `RelayQaPipelineTest`/`QaViewModelTest` turn-id tests come from attempt 1.

## Self-Check (candidate = b7fb223 + 3 relay commits + this round's diff, before commit)

| Check | Command | Result |
|---|---|---|
| App unit/contract/SQLite tests | `./gradlew :composeApp:iosX64Test` | 467 tests, 0 failed, 0 skipped (run 3). Run 4 after moving `CloudApiTest` into `AuthApiTest.kt`: 467, 1 failed = `IosAudioCaptureTest.recordingToSttCreatesNoFile`, which saw Spotlight journal files appear in the booted iPhone 17 Pro simulator's data folder (environment, no app code involved); `--tests carefull.qa.platform.IosAudioCaptureTest` rerun: 4/4 passed. **Final full run after every change (run 6): 467 tests, 0 failed, 0 skipped.** |
| Android compile | `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:compileDebugKotlinAndroid` | BUILD SUCCESSFUL |
| Relay | `cd relay && npm test` / `npx tsc --noEmit` | 139 tests, 137 pass, 0 fail, 2 skipped (unchanged) / clean |
| Network sources | `scripts/check-network-capability.sh sources`; `scripts/test_check_network_sources.sh` | exit 0 (first run failed on a separate `CloudApiTest.kt` with Ktor imports → moved into `AuthApiTest.kt`); probes all as expected |
| Debug simulator build | `xcodebuild build-for-testing -scheme iosApp -configuration Debug -destination 'platform=iOS Simulator,id=D381E8EA-…' -derivedDataPath build/ios-derived` | `** TEST BUILD SUCCEEDED **` |
| Auth UI tests (iPhone 17, iOS 26.5) | `xcodebuild test-without-building -only-testing` `testConsentThenNextShowsKakaoLoginScreen`, `testWithdrawConfirmationListsWhatIsDeletedAndOfflineDeletesNothing`, `testQaAnswerIsReadAloudByCloudVoice` | 3/3 passed |
| Release simulator build | `xcodebuild build -configuration Release -destination 'generic/platform=iOS Simulator' -derivedDataPath <scratch>` | `** BUILD SUCCEEDED **` |
| Release `iosApp.app` scan (all files, UTF-8 and UTF-16LE) | scratch python scan | absent: `debug-ui-test-session`, `UnreachableAuthBackend`, `unreachableAuthBackend`, `CAREFULL_TEST_SESSION`, `2026-12-04-draft`. present: `2026-12-06-draft`, the backup sentence, `동의 내용이 바뀌었어요`, `/v1/sync/events`, `carefull.auth.withdrawal_pending` (production key) |
| Whitespace | `git diff --check` | clean |

## Acceptance (app side; relay side was checked in attempt 1 and is unchanged)

| AC | Status | Evidence |
|---|---|---|
| H01 turn stored on answer | DONE (relay) / app sends `turn_id` | RelayQaPipelineTest, QaViewModelTest; relay ask.test.ts |
| H04 manual delete, queued offline | DONE | SqlQaHistorySuite cloud-state test; CloudSyncTest delete tests; CloudApi 404-as-done |
| H05 list used for restore | DONE | CloudSyncTest restore tests |
| S01 offline results sent once | DONE (unit) | `aRealDoseResultRecordedOfflineIsSentOnceWhenTheNetworkReturns`; server side duplicate rule in relay tests |
| S03 ack only on applied/duplicate, others dropped+counted | DONE | CloudSyncTest |
| S05 restore on an empty device | DONE (unit, memory + SQLite) | CareStoreContract restore tests, CloudSyncTest; alarm re-plan via `MedicationSignals` not exercised in a test |
| S06 delete-all reaches the server as tombstones | DONE (unit) | existing tombstone outbox + sender; no end-to-end run |
| C01 conditions pushed / restored | DONE | SqlQaHistorySuite marker tests, CloudSyncTest |
| W01 withdrawal | DONE | DeviceDataEraserTest cloud step, `forgetCloud` SQL test; sender blocked by flag |
| O01 offline | DONE (unit) | NETWORK failure tests; wait ends on next request |
| P01 no content in logs (app) | DONE | log lines are fixed codes + counts; test checks ids absent |
| End-to-end against `wrangler dev --local` | NOT_RUN | needs a local relay with a test key; for Basic QA |

## Deviations (carried from attempt 1, plus this round)

- `/v1/ask` writes the turn before `done`, not with `waitUntil`, so a cancelled stream stores nothing.
- `turn_id` is optional, so older apps still work; without the key `/v1/ask` answers and stores nothing (`no_key`).
- Condition codes are checked by shape (`^[a-z_]{1,40}$`), not against the topic list.
- AAD purpose `care_record` is shared by current and history rows (moving a row needs no re-encryption).
- `account_ref` guards against a second Kakao account on the same phone receiving the first account's outbox.
- Stored `sources` lines keep public metadata only (id, publisher, title, updated), for the restored source label.
- Consent bump + re-consent on restore instead of a 409 lock-out (현's decision).
- No network-online trigger (design §5 listed one): a sync runs at start, on foreground, after each local change and
  on sign-in, and a request ends the backoff wait.
- Restored turns are `input TEXT` (the server does not keep voice/text) and carry `restored` as rules/bundle version.

## Remaining risks / for review

- A device that writes a schedule before its first successful sync (fresh install, offline at login) is no longer
  empty, so restore is skipped and its new records are pushed beside the old ones on the server (one-device rule,
  no merge). Visible only as duplicate schedules in the server copy.
- A deterministic 400/413 from the relay on a batch or the conditions body retries every 30 min forever (logged
  `retry=server`); the app never builds such a body today.
- A gap (an earlier event dropped as `invalid`) stops that record syncing (design §5, later full resync).
- Re-consent clears the session but keeps the device data and the `owner` binding; the same account logs in again
  and continues; another account sees `account_mismatch`.

## Basic QA targets

Against `wrangler dev --local` with a test `HEALTH_DATA_KEY` (never the real one) and local D1 with 0001+0002: sign in →
set schedule, answer a dose (screen and notification), ask one question, delete it, change 내 질환 → rows present
(encrypted) / deleted; offline then online → sent once; reinstall (empty store) → schedule, answered dose, conditions,
last turns restored, alarms planned; second Kakao account on the same phone → nothing sent; withdrawal → nothing sent
while pending, all rows gone; an account with the old consent version → consent screen with the new sentence.
