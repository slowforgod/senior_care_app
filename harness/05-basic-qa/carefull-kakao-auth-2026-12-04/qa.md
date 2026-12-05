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
