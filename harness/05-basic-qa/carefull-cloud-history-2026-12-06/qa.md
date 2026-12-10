# carefull-cloud-history-2026-12-06 — Basic QA

```text
Task / Mode / Candidate / Build: carefull-cloud-history-2026-12-06 / REPORT_ONLY, Task mode (all AC-*) /
  branch cloud-history, code 13826aa, records up to 4dbdf12 (Code Review attempt 3 PASS), tree clean at start and end /
  Debug + Release iOS simulator builds, Android debug/release assemble, relay under `wrangler dev --local`
Environment: macOS (Darwin 25.6), Node 23.11, wrangler 4.168.0 (local D1, workerd), iPhone 17 simulator
  (D381E8EA-…, iOS Simulator), Gradle iosX64 test host, Android SDK ~/Library/Android/sdk
Role: Claude Sonnet 5.5, new context (did not write or review this code). Session: coordinator session_01WYcL1HNyu8Xty2RA9GLzhf
Date: 2026-12-07
Constraints kept: no source/config change, no deploy, no push, no remote wrangler/D1, Secrets.xcconfig not printed.
```

Everything below was run fresh in this session; no earlier PASS was reused.

## 1. Automated and build checks

| ID | Command | Expected | Actual | Outcome / cause |
|---|---|---|---|---|
| Q-01 | `cd relay && npm test` | all pass | 145 tests, 143 pass, 0 fail, 2 skipped | PASS / N/A |
| Q-02 | `cd relay && npx tsc --noEmit` | exit 0 | exit 0 | PASS / N/A |
| Q-03 | `./gradlew :composeApp:iosX64Test --rerun` | all pass | BUILD SUCCESSFUL (4m31s); JUnit XML count 498 tests, 0 failed, 0 skipped | PASS / N/A |
| Q-04 | `xcodebuild build-for-testing -scheme iosApp -configuration Debug -destination id=D381E8EA… -derivedDataPath build/ios-derived` | build ok | `** TEST BUILD SUCCEEDED **` | PASS / N/A |
| Q-05 | Auth UI tests (`xcodebuild test-without-building`, CarefullFlowUITests): `testConsentThenNextShowsKakaoLoginScreen`, `testWithdrawConfirmationListsWhatIsDeletedAndOfflineDeletesNothing`, `testQaAnswerIsReadAloudByCloudVoice` | 3 pass | 3/3 passed (25.4 s, 13.6 s, 39.0 s), 0 failures | PASS / N/A |
| Q-06 | `scripts/check-network-capability.sh ios-release D381E8EA…` (builds Release for simulator) | Release builds; debug-only strings 0 in Release | `BUILD SUCCEEDED`; debug app injection strings 5 (control), Release 0; rc 0 | PASS / N/A |
| Q-07 | `strings -a` over Release `iosApp` image for `CAREFULL_TEST_SESSION`, `CAREFULL_FAIL_ONCE`, `CAREFULL_REMOVE_KEY`, `CAREFULL_NAMESPACE`, `CAREFULL_RELAY_URL`, `CAREFULL_RELAY_TOKEN` | 0 hits | 0 hits each; Debug controls (`CAREFULL_TEST_SESSION`, `CAREFULL_FAIL_ONCE`) 1 hit each. Only `fakeSession` text in Release is the Objective-C selector `MainViewController…fakeSession:` (the fake session is gated by `Platform.isDebugBinary`). Info.plist holds `CarefullRelayHost`/`CarefullRelayToken` (values not shown, as designed) | PASS / N/A |
| Q-08 | `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:compileDebugKotlinAndroid`, then `:composeApp:assembleDebug :composeApp:assembleRelease` | exit 0 | exit 0 / exit 0 (BUILD SUCCESSFUL) | PASS / N/A |
| Q-09 | `scripts/check-network-capability.sh sources` | rc 0 | rc 0 (68 allowed hits, one-host rule, Android runtime classpath only Ktor-approved libs) | PASS / N/A |
| Q-10 | `… ios-linkage` | rc 0 | rc 0 (SQLCipher 4.10.0 embedded; CFNetwork/Network linked via the approved Ktor Darwin engine) | PASS / N/A |
| Q-11 | `… release-apk` | rc 0 | rc 0 (debug APK injection strings 4 control, release 0) | PASS / N/A |
| Q-12 | `… ios-symbols` | rc 0 | **rc 1**: `nw_path_monitor_create/_set_queue/_set_update_handler/_start` imported by `iosApp.debug.dylib` (`IosNetworkMonitor`) | **KNOWN W-4**, reported separately; not a regression of this candidate (online detection, 2026-11-30). Not counted against the AC |
| Q-13 | `… android-manifest` | rc 0 | **rc 1**: debug merged manifest requests `android.permission.INTERNET`. Merger report: `ADDED from [com.squareup.okhttp3:okhttp-android:5.3.2]` (Ktor OkHttp engine). `git diff b7fb223 HEAD -- composeApp/build.gradle.kts composeApp/src/androidMain` is empty, so the candidate did not add it | FAIL of this script mode / **PRE-EXISTING** (relay client dependency, outside every AC-*). Tool-policy mismatch with the relay architecture; needs 현's/Architecture's decision, not an Implementation fix of this task |

## 2. Local relay end-to-end (`wrangler dev --local`)

Setup: a fresh local D1 in a scratch dir (`--persist-to`, not the repo's `.wrangler`), `0001` + `0002` applied from the migration files
(the in-place edited 0002 included; "migrations applied" table showed both ✅). Throwaway `HEALTH_DATA_KEY` generated in the shell
(32 random bytes), passed to wrangler by environment only; it was never written to disk and is gone with the process. Users A, B, C and
OLD (consent version `2020-old`) and their sessions were inserted straight into the local D1 (no Kakao: the relay has no test double;
only `sha256(token)` is stored, as in production). `UPSTREAM_API_KEY` was a dummy value. `/v1/ask` was exercised with real requests;
the Workers AI binding is remote-only in `wrangler dev`, so the refusal classifier fails closed and every question ends in the gate stop
`stop/refused` with notice `check_failed` — that is a real turn through the real write path (see NOT_RUN N-1 for answered turns).
Script: `e2e.mjs` (scratch, not committed). Final run: **54 checks, 0 failed** (two earlier runs failed only on my own test mistakes: a
leftover probe row, wrong expected revision, the 60/min limiter hit by my own loop; relay unchanged; output below is the final run).
Every row counted was verified against the raw local D1 as well as the HTTP response.

| ID | AC | Case (expected → actual) | Outcome / cause |
|---|---|---|---|
| E-01 | H01 | Two `/v1/ask` turns with `turn_id` by A (and one by B) → 200, stream ends `done`; 2 rows for A, 1 for B in `conversation_turns` | PASS / N/A |
| E-02 | H01 | Same `turn_id` sent again with another question → 200 returned, row count unchanged (first write wins) | PASS / N/A |
| E-03 | H01 | `/v1/ask` with empty question (400) stores nothing; install-token caller stores nothing | PASS / N/A |
| E-04 | H02 | Raw `hex(enc)` of the 3 turn rows contains none of 5 markers (question text, "가슴이", `check_failed`, `stop`, `question`); blobs > 28 bytes | PASS / N/A |
| E-05 | H05 | `GET /v1/conversations` → A: 2 turns, newest first, question text decrypted; B: only B's turn | PASS / N/A |
| E-06 | H04 | B `DELETE /v1/conversations/{A's turn}` → 404, A's rows intact; A delete one → 204, again → 404, list 1; B's row untouched | PASS / N/A |
| E-07 | H03 | A turn aged to 8 days (UPDATE on the local D1) is not listed while still in the table; 6-day-old turn is listed | PASS / N/A |
| E-08 | H03 | Cron handler via `--test-scheduled` (`/__scheduled?cron=0+18+*+*+*`) → 200, 8-day row gone, 6-day row kept; relay log line `{"route":"cron:purge","counts":{"deleted":1}}` | PASS / N/A |
| E-09 | H04 | A asks again, `DELETE /v1/conversations` → 204, A 0 rows, B's row untouched | PASS / N/A |
| E-10 | S01 | Event applied; resend same event_id+body → `duplicate` (200); same event_id, other body → `conflict` | PASS / N/A |
| E-11 | S02 | rev current+1 applied; same rev again (new event id) → `rejected_stale`; rev current+2 → `rejected_gap` | PASS / N/A |
| E-12 | S02 | Out-of-order batch `[rev3, rev2, rev1, rev2, rev3]` on a new record → `rejected_gap, rejected_gap, applied, applied, applied` (rejected events leave no receipt, so their resend applies in order); history rows kept | PASS / N/A |
| E-13 | S02, S06 | Tombstone (rev 3) applied; then upsert rev 4 and rev 1 → `rejected_tombstone` both; `care_records` row gone, `care_tombstones.last_revision = 3` | PASS / N/A |
| E-14 | S04 | 9 valid fixtures with revision 1 → `applied`; **all 50 invalid fixtures** rejected (400 or per-event `invalid`), 50/50 | PASS / N/A |
| E-15 | L01 | 51 events → 400; body > 64 KiB → 413 (after the limiter window; first attempt was my own 429) | PASS / N/A |
| E-16 | H02 | Raw `care_records.enc` holds no payload text (`medication_result`, `meal_time`, `Asia/Seoul`, `taken`, `skipped`); `care_event_receipts` only `fingerprint` (64 hex), `record_id`, `revision` | PASS / N/A |
| E-17 | C01 | `PUT /v1/me/conditions` ["hypertension","diabetes"] → sorted set returned by GET; raw `enc` holds no condition text; 11 codes → 400, bad shape → 400, > 1 KiB → 413 | PASS / N/A |
| E-18 | S05 | Restore snapshot for A: latest revision of the record (rev 3, `user_result` skipped), the tombstone fence, the conditions, no tombstoned content | PASS / N/A |
| E-19 | S05 | **Empty store response**: user B with no data → 200 `{"records":[],"tombstones":[],"conditions":[]}` | PASS / N/A |
| E-20 | P02 | No token, install token (a valid hash of `APP_TOKEN_SHA256`) and an unknown 43-char token all → 401 on all 6 data route/method combinations (18 requests) | PASS / N/A |
| E-21 | P02 | B can use A's record id as its own (separate namespace), A's record unchanged; `PUT /v1/conversations` → 405 | PASS / N/A |
| E-22 | P02 (F11) | OLD user (consent version no longer accepted): GET conditions / POST events → 409; `DELETE /v1/conversations` → 204 | PASS / N/A |
| E-23 | W01 | A with rows in **all 6 tables** (1/1/2/6/1/1) → `DELETE /v1/me` 200 (`kakao_unlinked:false`, no admin key) → 0 rows in all 6 tables plus `users`/`sessions`/`consents`; B's rows identical before/after; A's token → 401 afterwards | PASS / N/A |
| E-24 | key missing | Relay restarted without `HEALTH_DATA_KEY` on the same D1: all 6 data routes → 503, nothing written; `/v1/ask` still answers 200 but stores nothing (`history_write":"no_key"`, row count 1 → 1) | PASS / N/A |
| E-25 | L01 | 80 rapid GETs by B → 429 with `Retry-After: 60` (the local rate-limit binding works) | PASS / N/A |
| E-26 | P01 | Relay's own log lines (183 JSON lines): only `status, latency_ms, outcome, credits, upstream_status, qa, history_write, route, counts{…}` keys; no UUID, user/turn/record/event id, session token, Kakao id, question/answer/condition/result text (markers QAMARKER, 가슴, 머리, 혈압, hypertension, diabetes, Asia/Seoul, medication, taken, skipped and every token/id searched). Counts keys are only numbers (`applied, duplicate, conflict, rejected_*, invalid, events, records, tombstones, turns, codes, deleted`) | PASS / N/A |

Dev-server note for E-26: wrangler's own access line (`[wrangler:info] DELETE /v1/conversations/<turn-uuid> 404`) contains the request path
including a turn id. That is the local dev server, not the relay's code; the deployed Worker has `invocation_logs = false`
(`wrangler.toml`). Worth keeping in mind when running QA with real ids, nothing to fix in the relay.

## 3. Acceptance criteria

| AC | Status | Evidence | Gap |
|---|---|---|---|
| H01 stored on answer | **PASS** (gate-stop turns) | E-01…E-03; relay unit tests (Q-01) cover sourced/general answers | Answered turn with sources/general lines not run on the local relay: N-1 |
| H02 no plaintext | **PASS** | E-04, E-16, E-17 (raw D1 bytes); relay tests on AAD/wrong key (Q-01) | — |
| H03 7-day delete | **PASS** | E-07, E-08 (real cron handler, aged row) | Not run on a deployed cron |
| H04 manual delete | **PASS** | server: E-06, E-09; app queue/offline/restore: `CloudSyncTest` (27) + `IosSqlQaHistoryTest` (19) in Q-03 | No device run |
| H05 list | **PASS** | E-05 | — |
| S01 push | **PASS** | E-10; app: `aRealDoseResultRecordedOfflineIsSentOnceWhenTheNetworkReturns` (Q-03) | App → local relay on a simulator not run (N-2) |
| S02 revision rule | **PASS** | E-11…E-13 | — |
| S03 ack | **PASS** (unit) | `CloudSyncTest` (`refusedEventsAreDroppedAndCountedWithoutIdsInTheLog`, `networkServerAndRateLimitFailuresKeepTheOutboxAndRetry`) in Q-03 | Not observed against the live local relay |
| S04 contract | **PASS** | E-14 (9 valid, 50/50 invalid), E-15 | — |
| S05 restore | **PASS** | E-18, E-19; app `anEmptyDeviceRestoresRecordsConditionsAndRecentTurnsThenBinds` (Q-03) | Device run not done |
| S06 delete all | **PASS** | E-13 (fence kept, content dropped); app `deleteAllDataQueuesTheServerDeleteAndAnEmptyConditionsPush` | — |
| C01 conditions | **PASS** | E-17, E-18 | The "never in an LLM request" rule: relay tests only (Q-01), not re-probed upstream |
| W01 withdrawal | **PASS** | E-23 (all 6 new tables + users/sessions/consents, other user untouched); UI text: Q-05 | — |
| P01 no bodies in logs | **PASS** | E-26 | — |
| P02 access | **PASS** | E-20, E-21, E-22 | — |
| L01 limits | **PASS** | E-15, E-25 (429 + `Retry-After`), 400/413 caps | Body-size cap on conversations/asks: relay unit tests only |
| O01 offline | **PASS** (unit) | `CloudSyncTest`/`IosSqlQaHistoryTest` with a throwing backend (Q-03) | No offline run on a device |

## 4. Not tested / NOT_RUN / blockers

| ID | Item | Why |
|---|---|---|
| N-1 | Answered turn (sourced/general lines) stored through `/v1/ask` | The Workers AI binding runs remote-only under `wrangler dev` (needs login/billing), and `UPSTREAM_BASE_URL` must be https, so no local stub is possible without changing config; covered by relay unit tests (Q-01) and the gate-stop write path above. NOT_RUN / BLOCKED_ENV |
| N-2 | App on the simulator talking to the local relay (login → sync → restore → withdrawal) | The relay has no Kakao test double, and the fake-session seam is Debug-only; not wired to the local relay in this run. The app side is covered by Q-03 (498 tests, real SQLCipher store on the iOS x64 test host) and the 3 UI tests. NOT_RUN |
| N-3 | Kill-during-erase on a device (round3.md target) and `ACCEPTED_CONSENT_VERSIONS` narrowing with the app asking consent at next start | Needs a device/simulator driven session; unit/SQLite kill test passed in Q-03. Relay side of the consent check passed (E-22). NOT_RUN |
| N-4 | Review F12 (`/v1/ask` does not check the consent version) | Known P3 with a gate (fix before narrowing the accepted list on a deployed relay); not re-tested, not a QA failure |
| N-5 | Real iPhone, real Kakao login, deployed Worker/D1/cron, Time Travel window | Out of scope (no deploy allowed); participant release not in scope |

## 5. Defects / repairs

None found in the candidate. Failed script modes Q-12 (known W-4) and Q-13 (pre-existing INTERNET permission from `okhttp-android`)
are reported above and are not caused by 13826aa. Suggested follow-up for Q-13 (not a fix here): update `android-manifest` mode or the
MVP statement, since the Android relay client needs INTERNET.

Harness notes: the throwaway key of my first local run appeared once in my own tool output (a `ps` listing); that relay process was
killed and the key never used again (later runs passed it by environment only). No file in the repo was changed; build outputs are
git-ignored; scratch files (D1 state, e2e script, logs) are in the session scratchpad, not committed.

## 6. Output

```text
Original flow / Adjacent flow: server data routes and withdrawal (original) / /v1/ask and auth routes (adjacent, E-01…E-03, E-23, E-24): PASS
Review after repair: not applicable (no repair)
Not tested / Blockers: N-1…N-5
Status: PASS  (all required automated and local-relay cases passed; ios-symbols W-4 known; android-manifest pre-existing, reported)
Participant release: NOT_IN_SCOPE
```

PASS is not a deployment or participant-release approval. Deploy steps (secret, remote migration, cron) remain 현's call.
