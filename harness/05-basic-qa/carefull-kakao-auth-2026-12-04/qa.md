# carefull-kakao-auth-2026-12-04 — Basic QA

```text
Task / Mode / Candidate / Build: carefull-kakao-auth-2026-12-04 / Basic QA attempt 1 (Test only, no repairs) /
  commit 92236e5 on kakao-auth, worktree /Users/user/Desktop/harness/carefull-auth, clean tree (git status empty).
Role: independent QA (Claude, same session as the Code Review; did not write the code). AGENTS.md asks for a separate
  QA agent after review PASS and gpt-6.1-terra/high — deviation per 현's 2026-12-04 06:59 decision (scope.md header).
Environment: macOS (Darwin 25.6.0), Node v23.11.0 (node:test, node:sqlite fake D1), tsc from relay/node_modules,
  Gradle :composeApp:iosX64Test on the iOS Simulator (x64) test runner. No real Kakao, no Cloudflare D1, no device.
```

## Commands

| Command | Result |
|---|---|
| `cd relay && npm test` | 38 tests, 38 pass, 0 fail (11 auth tests + 27 existing relay/speech/contract tests) |
| `cd relay && npx tsc --noEmit` (`npm run typecheck`) | exit 0, no output |
| `./gradlew :composeApp:iosX64Test --tests 'carefull.auth.*'` | BUILD SUCCESSFUL in 2m 7s; AuthApiTest 3/3, AuthViewModelTest 6/6, RelayAuthorizationTest 2/2 (11 tests, 0 failures, 0 errors, 0 skipped; JUnit XML in composeApp/build/test-results/iosX64Test) |
| Reviewer probe R-P1 (outside the repo, see below) | reproduces review finding F1 |

## Cases

Outcome / cause per harness/05-basic-qa/SKILL.md. "Evidence" names the test that ran.

| # | AC | Expected | Actual | Outcome | Cause | Evidence |
|---|---|---|---|---|---|---|
| R-1 | AC-R01 | valid token + 3 consents → 200, session, 90-day expiry, only kakao_id+nickname stored | as expected | PASS | N/A | `login: verifies the Kakao token on the server…` |
| R-2 | AC-R02 | wrong app_id / other user id / Kakao 401 → 401, nothing stored; Kakao down → 502 | as expected | PASS | N/A | `login: wrong app_id, mismatched user, rejected Kakao token…`, `auth.test.ts:128` |
| R-3 | AC-R03 | missing consent → 403 before Kakao; unknown item / extra key → 400; items stored with version; GET /v1/me lists them | as expected | PASS | N/A | `login: any missing required consent…`, `login: body is strict…`, `GET /v1/me returns nickname and consents…` |
| R-4 | AC-R04 | only sha256 stored; live session accepted on chat/speech; expired/unknown → 401; D1 down → 503; install token only with ALLOW_INSTALL_TOKEN=1 | as expected (speech D1-down path checked by code reading only: same `authenticate()` try/catch) | PASS | N/A | `authenticate: live session…`, `/v1/chat: accepts a session token…`, `auth.test.ts:223-226` |
| R-5 | AC-R05 | logout deletes only the current session | as expected | PASS | N/A | `…logout deletes only the current session` |
| R-6 | AC-R06 | all USER_DATA_TABLES rows + user deleted, other user untouched, unlink with KakaoAK; no key → data deleted, `kakao_unlinked:false`, no call | as expected | PASS | N/A | two `DELETE /v1/me…` tests |
| R-7 | AC-R07 | per-user key sha256(userId); login per hashed IP, 429 before Kakao; no limiter → 503 | as expected | PASS | N/A | `login: rate-limited per client IP…`, `/v1/chat … rate-limits per user` |
| R-8 | AC-R08 | logs carry no token, admin key, kakao_id, user id, nickname, IP | as expected | PASS | N/A | `logs never carry…`, `source: the only console call…` |
| R-P1 | AC-R01/R03 (robustness) | a failed login stores nothing | D1 batch failure after the users upsert → 500 with `users 1, consents 0, sessions 0` | FAIL | PRODUCT_DEFECT | probe below; review F1 (P2) |
| A-1 | AC-A01 | "다음" only with all three checked; each item separately toggled | as expected (view model) | PASS | N/A | `consentNeedsAllThreeItemsBeforeLogin` |
| A-2 | AC-A02 | token goes only to /v1/auth/kakao with version + items, no bearer; cancel/failure/network/403/429/not-available → message, stays on login | as expected | PASS | N/A | `loginSendsKakaoTokenAndAllConsentsWithoutBearer`, `loginErrorsMapToReasons`, `loginStoresOnlyTheRelaySessionAndSendsAllConsents`, `loginFailuresStayOnLoginScreenWithAMessage` |
| A-3 | AC-A03 | restore live session, clear expired | as expected (InMemorySessionStore) | PASS | N/A | `restoreKeepsLiveSessionClearsExpiredAndUnauthorized` |
| A-4 | AC-A04 | session token wins, read per request; install token otherwise; neither → no request | as expected | PASS | N/A | `sessionTokenWinsOverInstallTokenAndIsReadPerRequest`, `noTokenAtAllMakesNoRequest` (see review F2 for the iOS config path) |
| A-5 | AC-A05 | logout clears local session even when the call fails | as expected | PASS | N/A | `logoutClearsLocalSessionEvenWhenTheCallFails` |
| A-6 | AC-A06 | confirmation required; success or 401 → cleared, back to consent; network → kept + error | as expected | PASS | N/A | `withdrawalNeedsConfirmationAndClearsOnlyOnSuccessOr401`, `meLogoutAndWithdrawSendTheSessionToken` |
| A-7 | AC-A07 | 401 from /v1/me on restore clears session | as expected | PASS | N/A | `restoreKeepsLiveSessionClearsExpiredAndUnauthorized` |
| N-1 | AC-A03 | KeychainSessionStore on Simulator: WhenUnlockedThisDeviceOnly, not synchronizable, survives relaunch, nothing in UserDefaults | — | NOT_RUN | N/A | no iosTest for KeychainSessionStore; app screens not wired (AuthGate unused) |
| N-2 | AC-A01/A02 | consent + login screens on Simulator; Kakao SDK login (KakaoTalk / account) | — | NOT_RUN | N/A | out of scope for this candidate: SDK only proposed (`iosApp/PROPOSED-kakao-sdk.diff`, never compiled), no Kakao app keys |
| N-3 | AC-R* | relay against real Cloudflare D1 + real Kakao | — | NOT_RUN | N/A | not deployed (scope: deploy needs 현's decision); wrangler change only proposed |

Probe R-P1 (scratchpad, not committed; run with `node --test` from `relay/`):

```ts
const db = new FakeD1();
db.batch = async () => { throw new Error("d1 batch failed"); };   // only the batch fails
// env: DB, KAKAO_APP_ID "1", AUTH_RATE_LIMITER always success; fake Kakao: app_id 1, id 42
// POST /v1/auth/kakao with all three consents through the real handle()
// → output: "status 500 users 1 consents 0 sessions 0"
```

## Defects / Repairs

- R-P1 / review F1 (P2, PRODUCT_DEFECT): login not atomic. Returned to Implementation; no repair in QA.
- Review F2 (P2): iOS `relayConfig` requires the install token (not a failing test today; blocks the planned switch-off).
- No code, test or config was changed by QA.

## Original flow / Adjacent flow

- Legacy install-token chat and speech still pass with `ALLOW_INSTALL_TOKEN=1` (`/v1/chat: … install token only with
  ALLOW_INSTALL_TOKEN=1`, speech tests updated to the same path). Existing relay, speech and contract tests: all pass.

## Review after repair

Not applicable yet. After the F1/F2 fixes: delta Code Review of those lines, then re-run `npm test`, typecheck,
`iosX64Test --tests 'carefull.auth.*'`, the R-P1 case as a real test, and the adjacent install-token cases.

## Not tested / Blockers

- N-1 Keychain on Simulator, N-2 Kakao SDK + screens, N-3 real D1/Kakao (reasons above).
- Same-model-family limitation: implementer and reviewer/QA are both Claude.

Status: NEEDS_CHANGES — every automated AC case passes (relay 38/38, typecheck clean, Kotlin auth 11/11), but R-P1
fails (review F1), and the native cases N-1/N-2 are NOT_RUN until the screens are wired and the Kakao SDK diff is applied.
Participant release: NOT_IN_SCOPE

---

## Basic QA — attempt 2 (fix commit 4602d5e, delta)

```text
Task / Mode / Candidate: carefull-kakao-auth-2026-12-04 / Basic QA attempt 2 (Test only, no repairs) / commit 4602d5e
  on kakao-auth, worktree /Users/user/Desktop/harness/carefull-auth, git status clean before the runs.
Role: independent QA (Claude, same session as the attempt-2 delta Code Review; did not write the code). AGENTS.md
  wants a separate QA agent and gpt-6.1-terra/high — deviation per 현's 2026-12-04 06:59 decision (scope.md header).
Environment: macOS (Darwin 25.6.0), Node v23.11.0, relay/node_modules tsc, Gradle :composeApp:iosX64Test (x64 Simulator
  test runner). No real Kakao, no Cloudflare D1, no device. No attempt-1 PASS reused: every case below re-ran on 4602d5e.
```

### Commands

| Command | Result |
|---|---|
| `cd relay && npm test` | 42 tests, 42 pass, 0 fail (4 new auth tests) |
| `cd relay && npm run typecheck` | exit 0 |
| `./gradlew :composeApp:iosX64Test --tests 'carefull.auth.*' --tests '*IosRelayConfigTest*'` | BUILD SUCCESSFUL in 2m 10s; AuthApiTest 3/3, AuthViewModelTest 6/6, RelayAuthorizationTest 5/5, IosRelayConfigTest 1/1 (15 tests, 0 failures/errors/skipped; JUnit XML timestamps 2026-12-04T08:55:58Z) |
| `git apply --check iosApp/PROPOSED-kakao-sdk.diff` | ok (not applied) |
| Probe `node --test …/scratchpad/probe/delta.test.ts` (from relay/, real handle() + FakeD1, not committed) | 5/5 pass (D-1…D-5) |

### Cases

| # | AC | Expected | Actual | Outcome | Evidence |
|---|---|---|---|---|---|
| R-1 | AC-R01 | login → 200, session, 90-day expiry, only kakao_id + nickname | as expected | PASS | `login: verifies the Kakao token on the server…` |
| R-2 | AC-R02 | wrong app / other id / Kakao 401 → 401, nothing stored; Kakao down → 502 | as expected | PASS | `login: wrong app_id…`, Kakao-unavailable test |
| R-3 | AC-R03 | missing item → 403 before Kakao; unknown/extra → 400; per-item rows with version; non-accepted version → 403 before Kakao | as expected | PASS | `login: any missing required consent…`, `login: body is strict…`, `login: consent version must be one the server accepts…`, `GET /v1/me returns…` |
| R-4 | AC-R04 | sha256 only; live session on chat/speech; expired/unknown → 401; D1 down → 503 on chat/speech **and** auth routes | as expected | PASS | `authenticate: …`, `/v1/chat: accepts a session token…`, `auth routes answer 503 (not 500)…` |
| R-5 | AC-R05 | logout deletes only the current session | as expected | PASS | `…logout deletes only the current session` |
| R-6 | AC-R06 | withdrawal deletes all user rows, others untouched, unlink / no key | as expected | PASS | two `DELETE /v1/me…` tests |
| R-7 | AC-R07 | per-user and per-IP limits, 429 before Kakao, no limiter → 503 | as expected | PASS | `login: rate-limited per client IP…`, `/v1/chat … rate-limits per user` |
| R-8 | AC-R08 | no token, key, kakao_id, user id, nickname, IP in logs | as expected | PASS | `logs never carry…`, `source: the only console call…` |
| R-P1 | AC-R01/R03 | a failed login stores nothing (attempt-1 FAIL) | batch failure at statements 0,1,3,4,5 → 503, 0/0/0 rows; failed re-login keeps old 1/3/1 | PASS | `login is one transaction: …` |
| D-1 | AC-R01/R03 | re-login of an existing user: same id, nickname updated, consents not duplicated, sessions accumulate, own expired sessions pruned | as expected (1 user, 3 consents, 2 sessions; after 91 days → 1 session) | PASS | probe |
| D-2 | AC-R03 | new accepted version → 3 more consent rows, users.consent_version updated | as expected (6 rows) | PASS | probe |
| D-3 | AC-R01 | batch failure at statement 2 (between consents) stores nothing | 503, 0/0/0 | PASS | probe |
| D-4 | — (P3 4 KB) | declared Content-Length > 4096 → 400 without reading; non-numeric → 400; no declared length but 5 KB body → 400 | as expected | PASS | `login: a declared body over 4 KB…`, probe |
| D-5 | AC-R03 | blank `ACCEPTED_CONSENT_VERSIONS` (" , ") falls back to the default list | 200 with draft version | PASS | probe |
| A-1 | AC-A01 | "다음" only with all three items | as expected | PASS | `consentNeedsAllThreeItemsBeforeLogin` |
| A-2 | AC-A02 | token only to /v1/auth/kakao with version + items; failures stay on login with a message | as expected; client `CONSENT_VERSION` = server default `2026-12-04-draft` | PASS | AuthApiTest, AuthViewModelTest login cases |
| A-3 | AC-A03 | restore live session, clear expired (in-memory store) | as expected | PASS | `restoreKeepsLiveSessionClearsExpiredAndUnauthorized` |
| A-4 | AC-A04 | session wins, read per request; session works with no install token; iOS config needs only the URL | as expected | PASS | `sessionTokenWinsOverInstallToken…`, `noTokenAtAllMakesNoRequest`, `sessionTokenWorksWithoutAnyInstallToken`, `IosRelayConfigTest.onlyTheRelayUrlIsRequired` |
| A-5 | AC-A05 | logout clears local session even on failure | as expected | PASS | `logoutClearsLocalSessionEvenWhenTheCallFails` |
| A-6 | AC-A06 | withdrawal confirmation; success/401 clear; network keeps | as expected | PASS | `withdrawalNeedsConfirmation…`, `meLogoutAndWithdrawSendTheSessionToken` |
| A-7 | AC-A07 | 401 from /v1/me clears; 401 on chat/speech for the session clears only that token; install-token 401 / 503 clear nothing | as expected | PASS | `restoreKeeps…`, `a401ForTheSessionTokenClearsThatLocalSessionOnChatAndSpeech`, `clearIfTokenKeepsANewerSession` |
| N-1 | AC-A03 | KeychainSessionStore on Simulator/device | — | NOT_RUN | no iosTest for it; screens not wired |
| N-2 | AC-A01/A02 | consent/login screens + Kakao SDK on Simulator | — | NOT_RUN | SDK diff only proposed; no Kakao keys; implementer's xcodebuild claim not repeated |
| N-3 | AC-R* | relay on real D1 + Kakao | — | NOT_RUN | not deployed (needs 현's decision) |

### Defects / Repairs

- None found that fail a case. New P3 follow-ups are in review.md attempt 2 (D-P3-1…4) and the `/v1/ask` merge note.
- No code, test or config was changed by QA.

### Adjacent flow

- Legacy install-token chat/speech with `ALLOW_INSTALL_TOKEN=1` and all existing relay/speech/contract tests: pass
  (part of the 42). Build without install token and without session: Q&A ends `UNAVAILABLE`, same as before (code
  reading, `LlmAnswerer.kt:77-80`).

Status: PASS (automated) — every automated AC case passes on 4602d5e, attempt-1 R-P1 now passes; N-1/N-2/N-3 remain
NOT_RUN for the reasons above, so native Keychain/Kakao behavior is unverified. Participant release: NOT_IN_SCOPE.

---

## Basic QA — attempt 3 (candidate 70f5af7: round 3 + rebase onto voice-qa-m0 629d753)

```text
Task / Mode / Candidate: carefull-kakao-auth-2026-12-04 / Basic QA attempt 3 (Test only, no repairs) / commit 70f5af7
  on kakao-auth, worktree /Users/user/Desktop/harness/carefull-auth, git status clean before the runs.
Role: independent QA (Claude, same session as the attempt-3 Code Review; did not write the code). AGENTS.md wants a
  separate QA agent and gpt-6.1-terra/high — deviation per 현's 2026-12-04 06:59 decision.
Environment: macOS (Darwin 25.6.0), Node v23.11.0, wrangler 4.168.0 (dry run only), Gradle :composeApp:iosX64Test,
  Xcode iOS Simulator SDK. No real Kakao, no remote D1/wrangler command, no device. No earlier PASS reused.
```

### Commands

| Command | Result |
|---|---|
| `cd relay && npm test` | 123 tests: 121 pass, 0 fail, 2 skipped (bge-m3 gate: `eval/bge-m3/out cache missing`, same skip reason as voice-qa-m0) |
| `cd relay && npm run typecheck` | exit 0 |
| `cd relay && npx wrangler deploy --dry-run --outdir <scratch>` | exit 0; bindings DB (carefull), AI, RATE_LIMITER 10/60, AUTH_RATE_LIMITER 10/60, TTS 60/60, STT 10/60, KAKAO_APP_ID "", ALLOW_INSTALL_TOKEN "1" |
| `./gradlew :composeApp:iosX64Test --rerun` (full; a first run without `--rerun` was UP-TO-DATE with the implementer's results and is not counted) | BUILD SUCCESSFUL in 6m 15s; 411 tests, 0 failures/errors/skipped; JUnit XML timestamps 2026-12-05T06:20–06:23Z. Auth-related: AuthApiTest 3, AuthViewModelTest 7, RelayAuthorizationTest 7, IosRelayConfigTest 1, RelaySpeechToTextTest 7 |
| `xcodebuild build -project iosApp.xcodeproj -scheme iosApp -configuration Debug -destination 'generic/platform=iOS Simulator' -derivedDataPath <scratch>` (no Secrets.xcconfig → empty key) | `** BUILD SUCCEEDED **`; Info.plist: `CFBundleURLSchemes=[carefull-kakao-unset]`, `KakaoNativeAppKey=""`, `LSApplicationQueriesSchemes=[kakaokompassauth,kakaolink]`, mic text = voice-qa-m0's; no rag/Core ML/whisper resources |
| `ruby scripts/gen-ios-project.rb <git archive 70f5af7>` | pbxproj + scheme equal to the committed ones modulo UUIDs |
| `git diff --check 629d753 70f5af7` | clean |
| `scripts/check-network-capability.sh sources` | FAIL (exit 1) — also FAIL on 629d753; new hit AuthApi.kt (review R3-1, P3, allow-list not yet updated for MVP §11-15 2026-12-04) |

### Cases

| # | AC | Expected | Actual | Outcome | Evidence |
|---|---|---|---|---|---|
| R-1 | AC-R01 | login → 200, session, 90-day expiry, only kakao_id + nickname | as expected | PASS | `login: verifies the Kakao token on the server…` |
| R-2 | AC-R02 | wrong app / other id / Kakao 401 → 401, nothing stored; Kakao down → 502 | as expected | PASS | `login: wrong app_id…` |
| R-3 | AC-R03 | missing item → 403 before Kakao; unknown/extra → 400; per-item rows; unaccepted version → 409 `consent_version_outdated` (missing item still 403) | as expected | PASS | `login: any missing required consent…`, `login: body is strict…`, `login: consent version must be one the server accepts…`, `GET /v1/me…` |
| R-4 | AC-R04 | session accepted on **/v1/chat, /v1/speech, /v1/ask, /v1/transcribe**; expired/unknown → 401; D1 down → 503; install token only with ALLOW_INSTALL_TOKEN=1 | as expected on all four routes | PASS | `/v1/chat: accepts a session token…`, `/v1/speech: accepts a session token`, `ask: a Kakao session token…`, `transcribe: a Kakao session token…`, `authenticate: …`, `auth routes answer 503…` |
| R-5 | AC-R05 | logout deletes only the current session | as expected | PASS | `GET /v1/me … logout deletes only the current session` |
| R-6 | AC-R06 | withdrawal deletes all user rows, others untouched; unlink / no key | as expected | PASS | two `DELETE /v1/me…` tests |
| R-7 | AC-R07 | per-user key sha256(userId) on chat/speech/ask/transcribe; login per hashed IP before Kakao | as expected | PASS | route tests above assert the limiter key; `login: rate-limited per client IP…` |
| R-8 | AC-R08 | no token/id/nickname/IP in logs; nothing identifying upstream (incl. ask, transcribe) | as expected | PASS | `logs never carry…`, ask/transcribe tests check upstream body/form |
| R-P1 | AC-R01/R03 | failed login stores nothing | as expected | PASS | `login is one transaction…` |
| A-1 | AC-A01 | "다음" only with all three items | as expected | PASS | `consentNeedsAllThreeItemsBeforeLogin` |
| A-2 | AC-A02 | token only to /v1/auth/kakao; failures (incl. 409 → UpdateRequired) stay on login; no SDK/key → not available, no crash | as expected (unit); app builds with empty key and the bridge installs nothing (code + built Info.plist) | PASS (unit/build) | AuthApiTest, `loginFailuresStayOnLoginScreenWithAMessage`, xcodebuild |
| A-3 | AC-A03 | restore live session, clear expired; Keychain compare+delete atomic | as expected (in-memory store; lock by code reading) | PASS | `restoreKeeps…`, `clearIfTokenKeepsANewerSession` |
| A-4 | AC-A04 | session bearer on chat, speech, **ask, transcribe**; none after a session rejection; neither → no request | as expected | PASS | `askAndTranscribeSendTheSessionAndA401ClearsIt`, `afterASessionIsRejectedNothingIsSentWithTheInstallTokenUntilSignInAgain`, `noTokenAtAllMakesNoRequest`, `IosRelayConfigTest` |
| A-5 | AC-A05 | logout clears local session even on failure | as expected | PASS | `logoutClearsLocalSessionEvenWhenTheCallFails` |
| A-6 | AC-A06 | withdrawal confirmation; success/401 clear; network keeps | as expected | PASS | `withdrawalNeedsConfirmation…` |
| A-7 | AC-A07 | 401 on /v1/me or any relay route clears only that session; signed-in VM goes to SessionExpired unless a newer login exists | as expected | PASS | `restoreKeeps…`, `aSessionRejectedElsewhereSignsOutUnlessANewerLoginReplacedIt` |
| N-1 | AC-A03 | KeychainSessionStore on Simulator/device | — | NOT_RUN | no iosTest for it; screens not wired (AuthGate out of scope) |
| N-2 | AC-A01/A02 | screens + real Kakao login on Simulator/device | — | NOT_RUN | no Kakao native app key; screens not wired. Build with empty key verified only |
| N-3 | AC-R* | relay on real D1 + Kakao | — | NOT_RUN | not deployed; remote wrangler/D1 commands not run by QA (brief) |

### Adjacent flow

- voice-qa-m0 behaviour with the install token (`ALLOW_INSTALL_TOKEN=1`): every relay/speech/transcribe/ask/contract
  test of 629d753 still passes; app Q&A, STT and TTS tests all in the 411.

### Defects / Repairs

- No failing case. P3 follow-ups in review.md attempt 3 (R3-1 network gate allow-list, R3-2 stale KDoc, R3-3 notices).
- No code, test or config was changed by QA.

Status: PASS (automated) — every automated AC case passes on 70f5af7 (relay 121/0, typecheck clean, Kotlin iOS 411/0,
simulator Debug build with empty key, wrangler dry run). N-1/N-2/N-3 remain NOT_RUN. Participant release: NOT_IN_SCOPE.

## Basic QA — attempt 4 (login wiring, candidate 7969709 on kakao-auth-wire)

```text
Task / Mode / Candidate: carefull-kakao-auth-2026-12-04 / Basic QA attempt 4 (Test only, no repairs) / commit 7969709
  on kakao-auth-wire (base ae7e5dc), worktree /Users/user/Desktop/harness/carefull-auth, git status clean before/after.
Role: independent QA (Claude, same session as Code Review attempt 4; did not write the code). AGENTS.md wants a
  separate QA agent and gpt-6.1-terra/high — deviation per 현's 2026-12-04 06:59 decision.
Environment: macOS (Darwin 25.6.0), Node v23.11.0, Gradle (iosX64Test, Android assemble with ANDROID_HOME=~/Library/
  Android/sdk), Xcode, iPhone 17 Simulator (D381E8EA-…, iOS 26.5). Secrets.xcconfig present (relay host/token, Kakao
  native key; values not printed). No real Kakao login, no remote wrangler/D1 command, no deploy, no device.
  No earlier PASS reused.
```

### Commands

| Command | Result |
|---|---|
| `cd relay && npm test` | 123 tests: 121 pass, 0 fail, 2 skipped (bge-m3 cache missing, same as attempt 3) |
| `cd relay && npx tsc --noEmit` (= `npm run typecheck`) | exit 0 |
| `./gradlew :composeApp:iosX64Test --rerun` | BUILD SUCCESSFUL in 5m 56s; JUnit XML (67 files, all 2026-12-05T12:3xZ): 410 testcases, 0 failures/errors/skipped. Auth/relay: AuthApiTest 3, AuthViewModelTest 7, RelayAuthorizationTest 7, IosRelayConfigTest 1, RelaySpeechToTextTest 7, RelayClientTest 12. Note: test sources are identical to 70f5af7 (attempt 3: 411); the missing case is `IosTextToSpeechTest.noKoreanVoiceIsScreenOnlyAndEveryCallIsANoOp`, absent from the XML (suite reports 3 of 4; its system-out carries a garbled byte after an NSLog line). Not counted as PASS; unrelated to this diff (iosTest TTS, untouched). |
| `xcodebuild build -project iosApp/iosApp.xcodeproj -scheme iosApp -configuration Debug -destination 'platform=iOS Simulator,id=D381E8EA-…' -derivedDataPath build/ios-derived` | `** BUILD SUCCEEDED **`. Built Info.plist: `KakaoNativeAppKey` = the key 현 sent 2026-12-05 11:50Z, `CFBundleURLSchemes[0]` = `kakao`+key, `LSApplicationQueriesSchemes=[kakaokompassauth,kakaolink]`, `CarefullRelayHost` set |
| `./gradlew :composeApp:assembleDebug :composeApp:assembleRelease` (ANDROID_HOME set; first try without it failed: SDK location not found) | BUILD SUCCESSFUL in 2m 45s (App.kt change compiles for Android) |
| `scripts/check-network-capability.sh sources` | exit 0: "network client symbols only in carefull/qa/llm, Ktor imports in carefull/auth, path status in IosNetworkMonitor (68 allowed hits)"; hosts `<none yet>`; Android classpath only Ktor + its OkHttp engine. Same sources with the old script (ae7e5dc): FAIL. Negative probes on a scratch copy: see review attempt 4 (W-3) |
| `scripts/check-network-capability.sh ios-linkage` | exit 0: SQLCipher 4.10.0 embedded; CFNetwork and Network.framework linked directly (reported, not gated) |
| `scripts/check-network-capability.sh ios-symbols` | FAIL (exit 1), pre-existing: `iosApp.debug.dylib` imports `_nw_path_*` (IosNetworkMonitor) and Swift `NWPathMonitor` (Alamofire); `iosApp` itself clean (review W-4) |
| `scripts/check-network-capability.sh ios-release D381E8EA-…` | exit 0: debug injection strings 5, Release 0 |
| `scripts/check-network-capability.sh android-manifest` | FAIL (exit 1), pre-existing / not touched: debug merged manifest has `android.permission.INTERNET` (from the approved Ktor/OkHttp client; androidMain unchanged by this diff). Gate predates cloud Q&A |
| `scripts/check-network-capability.sh release-apk` | exit 0: debug APK injection strings 4, release 0 |
| `git diff --check ae7e5dc kakao-auth-wire` | clean |

### Cases

| # | AC | Expected | Actual | Outcome | Evidence |
|---|---|---|---|---|---|
| A-1..A-7 | AC-A01…A07 | unit cases of attempt 3 | all pass again on 7969709 | PASS | iosX64Test above (AuthViewModelTest 7, AuthApiTest 3, RelayAuthorizationTest 7) |
| R-1..R-8 | AC-R01…R08 | relay cases of attempt 3 | all pass again | PASS | relay npm test above |
| N-4 | AC-A01 | Debug build with key + relay, fresh launch with no session: consent screen first; tap all three items → 다음 enabled → login screen ("카카오로 로그인", yellow 카카오 로그인 button, 동의 화면으로) | as expected; 동의 화면으로 returns to consent with the three ticks kept; no crash | PASS | Simulator screenshots in this session (consent, all ticked + 다음, login screen). Kakao button NOT tapped (brief) |
| N-5 | AC-A02 | real Kakao login → signed in → main screens with 내 계정 | — | NOT_RUN | brief: do not complete a real Kakao login |
| N-6 | AC-A05/A06 | 내 계정 logout / 탈퇴 confirm on Simulator | — | NOT_RUN | needs a signed-in session (N-5) |
| N-1 | AC-A03 | KeychainSessionStore on Simulator | — | NOT_RUN | still no iosTest; needs N-5 for the app path |
| N-3 | AC-R* | relay on real D1 + Kakao | — | NOT_RUN | not deployed; remote commands not run (brief) |
| U-1 | — | CarefullFlowUITests | — | NOT_RUN | by code reading they now stop at the consent screen whenever the build has a relay host (review W-6, with the recommended `-CAREFULL_RELAY_URL ""` launch argument) |

### Defects / Repairs

- No automated case fails because of this diff. Review attempt 4: W-1 (P2, withdrawal text vs device data), W-2…W-6 (P3).
- Pre-existing gate failures recorded, not caused by this diff: ios-symbols (W-4), android-manifest (INTERNET).
- No code, test or config was changed by QA; build outputs only under ignored build/ directories.

Status: PASS (automated + Simulator consent→login) on 7969709 — relay 121/0, typecheck clean, Kotlin iOS 410/0 (one
TTS case missing from the report, see above), Debug Simulator build with key, Android assemble, consent → login screen
on Simulator. Real Kakao login, logout/탈퇴 on Simulator, UI tests: NOT_RUN. Overall stage result follows review
attempt 4 (NEEDS_CHANGES for W-1). Participant release: NOT_IN_SCOPE.

## Basic QA — attempt 5 (Implementation round 5, candidate 183d960 / 4d701e9 on kakao-auth-wire)

```text
Task / Mode / Candidate: carefull-kakao-auth-2026-12-04 / Basic QA attempt 5 (Test only, no repairs) / 4d701e9
  (code 183d960, base faeb4bd), worktree /Users/user/Desktop/harness/carefull-auth, git status clean before/after.
Role: independent QA (Claude, same session as Code Review attempt 5; did not write the code). AGENTS.md wants a
  separate QA agent and gpt-6.1-terra/high — deviation per 현's 2026-12-04 06:59 decision.
Environment: macOS (Darwin 25.6.0), Gradle, Xcode, iPhone 17 Simulator (D381E8EA-…, iOS 26.5). Secrets.xcconfig present
  (not read/printed). No real Kakao login, no remote wrangler/D1, no deploy. No earlier PASS reused.
```

### Commands

| Command | Result |
|---|---|
| `cd relay && npm test` | exit 0: 123 tests, 121 pass, 0 fail, 2 skipped (bge-m3 cache missing, pre-existing) |
| `./gradlew :composeApp:iosX64Test --rerun-tasks` | exit 0; JUnit XML: 418 testcases, 0 failures/errors/skipped (includes DeviceDataEraserTest, AuthViewModelTest) |
| `scripts/check-network-capability.sh sources` | exit 0: 68 allowed hits, hosts `<none yet>`, Android classpath Ktor/OkHttp only |
| `scripts/test_check_network_sources.sh` | 12/12 probes as expected; plus 7 extra reviewer probes all as expected (review attempt 5, W-3) |
| `ANDROID_HOME=… ./gradlew :composeApp:assembleDebug` | exit 0 (App.kt signature change compiles for Android) |
| `xcodebuild build-for-testing … -configuration Debug -destination 'platform=iOS Simulator,id=D381E8EA-…' -derivedDataPath build/ios-derived` | `** TEST BUILD SUCCEEDED **` |
| `xcodebuild test-without-building … -only-testing` the 3 tests below | `** TEST EXECUTE SUCCEEDED **` |
| `xcodebuild build … -configuration Release -destination 'generic/platform=iOS Simulator' -derivedDataPath <scratch>` | `** BUILD SUCCEEDED **` |
| Release `iosApp.app` scan (ASCII and UTF-16) | `CAREFULL_TEST_SESSION`, `CAREFULL_NAMESPACE`, `CAREFULL_RELAY_URL`, `CAREFULL_FAIL_ONCE`, `CAREFULL_REMOVE_KEY`: absent (Swift debug seam compiled out). Kotlin `debug-ui-test-session`, `UnreachableAuthBackend`: present but unreachable (review R5-4). Production Keychain service `carefull.auth.session` present; no namespaced variant literal. |
| `git diff --check faeb4bd 4d701e9` | clean |

### Cases

| # | AC | Expected | Actual | Outcome | Evidence |
|---|---|---|---|---|---|
| W-1 | AC-A08 | erase after server success only; failure/401/unavailable store → nothing erased | as expected | PASS (unit) | AuthViewModelTest withdrawal cases; DeviceDataEraserTest 2 |
| W-2 | AC-A09 | stored session opens without network; later 401 → consent | as expected | PASS (unit) | `aStoredSessionOpensTheAppWithoutNetworkAndALater401SignsOut` |
| U-2 | AC-A01/A09 | `.gate` launch: consent first, 다음 off until 3 ticks, → login screen, back keeps ticks | as expected | PASS (22 s) | `testConsentThenNextShowsKakaoLoginScreen`; screenshots auth-01/02 |
| U-3 | AC-A06/A08 | fake session: confirmation lists server + device items; offline confirm → "탈퇴하지 못했어요. 아무것도 지우지 않았어요…", still signed in, 탈퇴하기 offered again | as expected (screenshots checked: text fits, no overlap) | PASS (13 s) | `testWithdrawConfirmationListsWhatIsDeletedAndOfflineDeletesNothing`; auth-03/04 |
| U-4 | — | Q&A tab reachable with fake session, read-aloud | passes | PASS (38 s; answer is the fixed fallback because deployed relay /v1/ask is 404 — known) | `testQaAnswerIsReadAloudByCloudVoice` |
| U-5 | — | `testQaConditionsAndSymptomFollowUp` | — | NOT_RUN | fails on deployed /v1/ask 404 (known, unrelated) |
| U-6 | — | medication UI tests | — | NOT_RUN | stale since e473a77 (known, separate task) |
| N-6 | AC-A06/A08 | withdrawal success on screen, records gone | — | NOT_RUN | needs deployed kakao-auth relay with D1 + real login |
| S-1 | — | ios-symbols | — | NOT_RUN | W-4 open, unchanged |

### Defects / Repairs

- No automated case fails because of this diff. Review attempt 5: R5-1…R5-4 (P3), W-4 still open.
- No code, test or config changed by QA; outputs only under ignored build/ and the session scratch directory.

Status: PASS on 4d701e9 — relay 121/0, Kotlin iOS 418/0, sources check + 19 probes, Android assemble, Debug and Release
Simulator builds, Release seam keys absent, 3 UI tests (consent→login, withdrawal confirmation/offline, read-aloud) pass.
Withdrawal success on screen, real Kakao login: NOT_RUN. Participant release: NOT_IN_SCOPE.

## Basic QA — attempt 6 (Implementation round 6, candidate 03bf111 on kakao-auth-followup)

```text
Task / Mode / Candidate: carefull-kakao-auth-2026-12-04 / Basic QA attempt 6 (Test only, no repairs) / 03bf111
  (base 42ebb9c), worktree /Users/user/Desktop/harness/carefull-auth, git status clean before/after (records only).
Role: independent QA (Claude subagent, same run as Code Review attempt 6; did not write the code). AGENTS.md wants a
  separate QA agent and gpt-6.1-terra/high — deviation per 현's 2026-12-04 06:59 decision.
Environment: macOS (Darwin 25.6.0), Gradle, Xcode, iPhone 17 Simulator (D381E8EA-…, iOS 26.5). Secrets.xcconfig present
  (not read/printed). No real Kakao login, no remote wrangler/D1, no deploy. Gradle and xcodebuild run one at a time;
  `check-network-capability.sh sources` (read-only `gradlew --no-daemon dependencies`) overlapped the iosX64Test run.
  No earlier PASS reused.
```

### Commands

| Command | Result |
|---|---|
| `cd relay && npm test` | exit 0: 123 tests, 121 pass, 0 fail, 2 skipped (bge-m3 cache, pre-existing). No relay diff. |
| `./gradlew :composeApp:iosX64Test` | exit 0, BUILD SUCCESSFUL in 12m 42s; JUnit XML (`composeApp/build/test-results/iosX64Test/*.xml`): 430 testcases, 0 failures, 0 errors, 0 skipped. New/changed: PhasedDeviceDataTest 4, DeviceDataEraserTest 3, AuthViewModelTest 17, UserDefaultsPendingWithdrawalTest 2. |
| `scripts/check-network-capability.sh sources` | exit 0: 68 allowed hits, hosts `<none yet>`, Android classpath Ktor/OkHttp only |
| `scripts/test_check_network_sources.sh` | exit 0, all probes as expected |
| `xcodebuild build-for-testing … -configuration Debug -destination 'platform=iOS Simulator,id=D381E8EA-…' -derivedDataPath build/ios-derived` | `** TEST BUILD SUCCEEDED **` |
| `xcodebuild test-without-building …` same args `-only-testing` the 3 auth UI tests | `** TEST EXECUTE SUCCEEDED **`, 3/3 passed |
| `xcodebuild build … -configuration Release -destination 'generic/platform=iOS Simulator' -derivedDataPath <scratch>/release-dd` | `** BUILD SUCCEEDED **` |
| Release `iosApp.app` scan, every file, ASCII and UTF-16LE (scratch `scan.py`) | 33 files. Absent: `debug-ui-test-session`, `UnreachableAuthBackend`, `unreachableAuthBackend`, `CAREFULL_TEST_SESSION`, `CAREFULL_NAMESPACE`, `CAREFULL_RELAY_URL`, `CAREFULL_RELAY_TOKEN`, `CAREFULL_FAIL_ONCE`, `CAREFULL_REMOVE_KEY`, `FAKE_SESSION`. Present (expected): `fakeSession` (the exported `MainViewController` parameter name; Release Swift passes `false`), `InMemorySessionStore` / `InMemoryPendingWithdrawal` (public common classes, also used by tests), production keys `carefull.auth.withdrawal_pending` and `carefull.auth.session`. |
| Manual probe (Debug app from the UI-test install): flag `carefull.auth.withdrawal_pending.r6probe` written into the app container's preferences, launch `-CAREFULL_NAMESPACE r6probe -CAREFULL_RELAY_URL https://127.0.0.1:9` (unreachable, nothing leaves the Mac), no stored session | consent screen with "마치지 못한 탈퇴를 마쳤어요. 서버의 계정·동의 기록과 이 기기의 기록을 모두 지웠어요."; after terminate the container plist is `{}` and the next launch shows consent without the message (flag cleared and persisted). Note: a flag written with `simctl spawn defaults write <bundle-id>` lands in the device-level domain, which the app reads but cannot remove (probe artifact, not a product defect; cleaned up). The message shown although no DELETE was ever sent illustrates review R6-1. |
| `git diff --check 42ebb9c 03bf111` | clean |

### Cases

| # | AC | Expected | Actual | Outcome | Evidence |
|---|---|---|---|---|---|
| R5-1 | AC-A08 | old phase scope cancelled and joined before the erase; an in-flight write lands before it; rebuild after a failed erase; Unavailable store → nothing touched | as expected | PASS (unit) | PhasedDeviceDataTest 4/4 |
| R5-2 | AC-A08 | delivered `carefull.` notifications removed; failure reported as `delivered_notifications`, other steps run | as expected | PASS (unit; iOS path built only) | DeviceDataEraserTest 3/3 |
| R5-3a | AC-A06/A08 | mark → DELETE → erase → clear; NETWORK/SERVER/401 clear; erase failure keeps the flag | as expected | PASS (unit) | AuthViewModelTest |
| R5-3b | AC-A08 | killed during DELETE → next start retries DELETE once, erases, consent + WithdrawalResumed; 401 → Resumed, NETWORK/SERVER → ServerUnconfirmed; no session → erase only; failed resume erase keeps flag and login erases first | as expected | PASS (unit) | AuthViewModelTest |
| R5-3c | AC-A08 | flag durable across instances, namespaced, null/blank → production key | as expected | PASS (unit, iOS Simulator) | UserDefaultsPendingWithdrawalTest 2/2 |
| R5-3d | AC-A08 | real app start with the flag set and no session finishes the withdrawal and clears the flag | as expected (message over-claims server deletion, R6-1) | PASS (manual probe) | screenshots in session scratch |
| R5-4 | — | fake session only in a debug binary; no fake-session literal/type in Release | see Release scan | PASS | scan above |
| U-2 | AC-A01/A09 | `.gate`: consent → login screen | passed (24.0 s) | PASS | `testConsentThenNextShowsKakaoLoginScreen` |
| U-3 | AC-A06/A08 | fake session: confirmation text; offline confirm deletes nothing | passed (14.5 s) | PASS | `testWithdrawConfirmationListsWhatIsDeletedAndOfflineDeletesNothing` |
| U-4 | — | Q&A tab with fake session, read-aloud | passed (38.4 s) | PASS | `testQaAnswerIsReadAloudByCloudVoice` |
| U-5/U-6 | — | `testQaConditionsAndSymptomFollowUp`, medication UI tests | — | NOT_RUN | known unrelated (deployed /v1/ask 404; stale since e473a77) |
| N-6 | AC-A06/A08 | withdrawal success on screen against a deployed relay; real app kill mid-DELETE | — | NOT_RUN | needs deployed kakao-auth relay with D1 + real login |
| N-7 | — | delivered-notification removal on a real Notification Center | — | NOT_RUN | no delivered dose notification fixture |
| S-1 | — | ios-symbols | — | NOT_RUN | W-4 open, unchanged |

### Defects / Repairs

- No automated case fails. Review attempt 6: R6-1 (P3, resumed-withdrawal message can claim an unconfirmed server
  deletion; seen in the manual probe), R6-2 (P3, in-memory registered conditions not reset by the erase). W-4 open.
- No code, test or config changed by QA; outputs only under ignored build/ and the session scratch directory
  (/private/tmp/claude-501/s/383567630735/scratchpad/r6/). Simulator probe key removed.

Status: PASS on 03bf111 — relay 121/0 (2 skipped), Kotlin iOS 430/0, sources check + probes, Debug and Release
Simulator builds, Release has no fake-session literal/type, 3 auth UI tests pass, manual resume probe finishes the
withdrawal and clears the flag. P3 R6-1/R6-2 recorded (review). Withdrawal success against a deployed relay, real app
kill mid-DELETE, real Notification Center removal: NOT_RUN. Participant release: NOT_IN_SCOPE.

## Basic QA — attempt 7 (Implementation round 7, candidate b349ec3 on kakao-auth-followup)

```text
Task / Mode / Candidate: carefull-kakao-auth-2026-12-04 / Basic QA attempt 7 (Test only, no repairs) / b349ec3
  (base c7b4251), worktree /Users/user/Desktop/harness/carefull-auth, git status clean before/after (records only).
Role: independent QA (Claude subagent, same run as Code Review attempt 7; did not write the code). AGENTS.md wants a
  separate QA agent and gpt-6.1-terra/high — deviation per 현's 2026-12-04 06:59 decision.
Environment: macOS (Darwin 25.6.0), Gradle, Xcode, iPhone 17 Simulator (D381E8EA-…, iOS 26.5). Secrets.xcconfig present
  (not read/printed). No real Kakao login, no remote wrangler/D1, no deploy. Gradle and xcodebuild run one at a time.
  No earlier PASS reused: the first `iosX64Test` call was UP-TO-DATE (the implementer's results), so it was re-run with
  `--rerun` and only that run is counted.
```

### Commands

| Command | Result |
|---|---|
| `cd relay && npm test` | exit 0: 123 tests, 121 pass, 0 fail, 2 skipped (bge-m3 cache, pre-existing). No relay diff. |
| `./gradlew :composeApp:iosX64Test --rerun` | exit 0, BUILD SUCCESSFUL in 9m 14s; JUnit XML (`composeApp/build/test-results/iosX64Test/*.xml`, 72 files, all written by this run): 435 testcases, 0 failures, 0 errors, 0 skipped. New/changed: AuthViewModelTest 19, PhasedDeviceDataTest 4, QaPlatformForgetUserTest 1, UserDefaultsPendingWithdrawalTest 3, MedicationNotificationBridgeWithdrawalTest 1. IosAudioCaptureTest 4/4 (known flake did not occur). |
| `scripts/check-network-capability.sh sources` | exit 0: 68 allowed hits, hosts `<none yet>`, Android classpath Ktor/OkHttp only |
| `scripts/test_check_network_sources.sh` | exit 0, all probes as expected |
| `xcodebuild build-for-testing … -configuration Debug -destination 'platform=iOS Simulator,id=D381E8EA-…' -derivedDataPath build/ios-derived` | `** TEST BUILD SUCCEEDED **` |
| `xcodebuild test-without-building …` same args, `-only-testing` the 3 auth UI tests | `** TEST EXECUTE SUCCEEDED **`, 3/3 passed |
| `xcodebuild build … -configuration Release -destination 'generic/platform=iOS Simulator' -derivedDataPath <scratch>/r7-review/release-dd` | `** BUILD SUCCEEDED **` |
| Release `iosApp.app` scan, every file, ASCII and UTF-16LE (scratch `r7-review/scan.py`) | 33 files. Absent: `debug-ui-test-session`, `UnreachableAuthBackend`, `unreachableAuthBackend`, `CAREFULL_TEST_SESSION`, `CAREFULL_NAMESPACE`, `CAREFULL_RELAY_URL`, `CAREFULL_RELAY_TOKEN`, `CAREFULL_FAIL_ONCE`, `CAREFULL_REMOVE_KEY`, `FAKE_SESSION`. Present (expected, as in attempt 6): `fakeSession` (exported parameter name), `InMemoryPendingWithdrawal` (public common class), production keys `carefull.auth.withdrawal_pending`, `carefull.auth.session`. |
| Manual probes (Debug app from the UI-test install): `simctl spawn … defaults write <app container>/Library/Preferences/carefull.foundation.dev carefull.auth.withdrawal_pending.r7probe …`, launch `-CAREFULL_NAMESPACE r7probe -CAREFULL_RELAY_URL https://127.0.0.1:9` (unreachable, nothing leaves the Mac), no stored session in that namespace | see cases P-1…P-3; after each launch the container plist was `{}` (flag cleared and persisted); bundle domain has no `r7probe` key; app terminated afterwards. |
| `git diff --check c7b4251 b349ec3` | clean |

### Cases

| # | AC | Expected | Actual | Outcome | Evidence |
|---|---|---|---|---|---|
| R6-1a | AC-A06/A08 | success order mark → DELETE → confirmed → erase → clear; erase failure keeps "confirmed"; NETWORK/SERVER/401 clear without erase | as expected | PASS (unit) | AuthViewModelTest |
| R6-1b | AC-A08 | resume: started + session → one retry; only success → `WithdrawalResumed`; 401/NETWORK/SERVER → `…ServerUnconfirmed`; started + no session → unconfirmed; confirmed → no retry, Resumed; two-start failed retry + failed erase → unconfirmed | as expected | PASS (unit) | AuthViewModelTest 19/19 |
| R6-1c | AC-A08 | iOS integer storage durable across instances; round-6 boolean reads as started | as expected | PASS (unit, iOS Simulator) | UserDefaultsPendingWithdrawalTest 3/3 |
| P-1 | AC-A08 | real app start, state 1, no session → consent + "…서버 기록 삭제는 확인하지 못했어요. 다시 로그인해서 탈퇴하면 서버 기록도 지워져요."; flag cleared | as expected | PASS (manual) | `r7-review/probe1-started.png` + Simulator screenshot |
| P-2 | AC-A08 | state 2, no session → "마치지 못한 탈퇴를 마쳤어요. 서버의 계정·동의 기록과 이 기기의 기록을 모두 지웠어요."; flag cleared | as expected | PASS (manual) | Simulator screenshot |
| P-3 | AC-A08 | round-6 boolean `true` → unconfirmed notice; flag cleared | as expected | PASS (manual) | Simulator screenshot |
| R6-2 | AC-A08 | forget after the join, before the erase, also when the erase fails; codes emptied, TTS and capture stopped | as expected | PASS (unit) | PhasedDeviceDataTest 4/4, QaPlatformForgetUserTest 1/1 |
| N-1 | AC-A08 | 복용함 action with the flag set (started or confirmed) completes at once, no write started; cleared flag → not blocked | as expected | PASS (unit, iOS Simulator) | MedicationNotificationBridgeWithdrawalTest 1/1; second check after store open not tested (review R7-1) |
| R5-4 | — | no fake-session literal/type in Release | see Release scan | PASS | scan above |
| U-2 | AC-A01/A09 | `.gate`: consent → login screen | passed (23.9 s) | PASS | `testConsentThenNextShowsKakaoLoginScreen` |
| U-3 | AC-A06/A08 | fake session: confirmation text; offline confirm deletes nothing | passed (19.5 s) | PASS | `testWithdrawConfirmationListsWhatIsDeletedAndOfflineDeletesNothing` |
| U-4 | — | Q&A tab with fake session, read-aloud | passed (52.6 s) | PASS | `testQaAnswerIsReadAloudByCloudVoice` |
| U-5/U-6 | — | `testQaConditionsAndSymptomFollowUp`, medication UI tests | — | NOT_RUN | known unrelated (deployed /v1/ask 404; stale since e473a77) |
| N-6 | AC-A06/A08 | withdrawal success on screen against a deployed relay; real app kill mid-DELETE / mid-erase | — | NOT_RUN | needs deployed kakao-auth relay with D1 + real login |
| N-7 | — | real 복용함/건너뜀 tap during a withdrawal; delivered-notification removal on a real Notification Center | — | NOT_RUN | no delivered dose notification fixture |
| S-1 | — | ios-symbols | — | NOT_RUN | W-4 open, unchanged |

### Defects / Repairs

- No automated or manual case fails. Review attempt 7: no defect; P3 R7-1 is a test-gap note (bridge second check, App.kt
  forgetMemory wiring). W-4 open.
- No code, test or config changed by QA; outputs only under ignored build/ and the session scratch directory
  (/private/tmp/claude-501/s/383567630735/scratchpad/r7-review/). Simulator probe key removed (plist `{}`).

Status: PASS on b349ec3 — relay 121/0 (2 skipped), Kotlin iOS 435/0 (forced rerun), sources check + probes, Debug and
Release Simulator builds, Release has no fake-session literal/type, 3 auth UI tests pass, manual probes show the
unconfirmed notice for state 1 and a round-6 boolean and the confirmed notice only for state 2. Withdrawal success
against a deployed relay, real app kill, real notification tap during a withdrawal: NOT_RUN. Participant release:
NOT_IN_SCOPE.
