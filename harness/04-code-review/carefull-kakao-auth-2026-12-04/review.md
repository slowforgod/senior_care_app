# carefull-kakao-auth-2026-12-04 — Code Review

```text
Task / Stage / Attempt: carefull-kakao-auth-2026-12-04 / Code Review / 1
Role: independent reviewer (Claude, separate session; did not write the code). AGENTS.md gpt-6.1-terra/high not used:
  현 decided 2026-12-04 06:59 that Claude implements and an agent that did not write the code reviews (scope.md header).
  Same provider/model family as the implementer — limitation recorded per AGENTS.md "구현·검토의 분리".
Base / Reviewed candidate: 9b6d443 .. 92236e5 (branch kakao-auth, worktree /Users/user/Desktop/harness/carefull-auth),
  working tree clean at review time (git status empty), so results bind to commit 92236e5.
Inputs: scope.md (AC-R01–08, AC-A01–07), design.md, product/MVP-요구사항.md §6.1/§7.1, relay README.
Files reviewed: relay/src/{auth,worker,speech}.ts, relay/migrations/0001_users.sql, relay/test/{auth.test,fake-d1}.ts,
  relay/PROPOSED-wrangler.diff, relay/.dev.vars.example, relay/README.md; composeApp carefull/auth/* (commonMain,
  iosMain, commonTest), qa/llm/RelayClient.kt, RelaySpeechClient.kt, qa/integration/IosQaPlatform.kt,
  platform/IosSecureKeyProvider.kt (reused Keychain helpers); iosApp/PROPOSED-kakao-sdk.diff.
```

## Scope

- No out-of-scope changes found. wrangler.toml, Xcode project, Info.plist and xcconfig are untouched; their changes are
  only proposals (`relay/PROPOSED-wrangler.diff`, `iosApp/PROPOSED-kakao-sdk.diff`).
- Design deviation (harmless): login runs the IP rate limit **before** content-type/body parsing
  (`auth.ts:92-99`), while design.md lists "strict body → consent check → IP rate limit". Still before any Kakao call,
  so AC-R07 holds; limiting malformed requests too is better. design.md should be updated to match.
- The auth screens (`AuthGate`, `ConsentScreen`, `LoginScreen`, `AccountScreen`) are not wired into the app yet. That
  matches scope ("gating the whole app" is out of scope, open question 1), but it means AC-A01/02/05/06 are verified only
  by view-model unit tests, not on a screen.

## Security checklist (requested items)

| Item | Result | Evidence |
|---|---|---|
| Kakao token verification | OK | `access_token_info` then `user/me` with the same bearer; `String(info.app_id) !== appId.trim()` → 401; `me.id` must be number/string and equal `info.id` (`auth.ts:189-207`). Kakao 400/401 → 401, other/timeout (10 s) → 502 (`auth.ts:220-227`). |
| Session token | OK | 32 bytes `crypto.getRandomValues`, base64url 43 chars (`auth.ts:62-68`); only `sha256Hex(token)` stored (`auth.ts:127`); expiry checked in SQL `expires_at > ?` (`auth.ts:181`); 90-day fixed TTL. Hash lookup on a 256-bit token has no useful timing side channel. |
| authenticate() + fallbacks | OK | session first, install token only with `ALLOW_INSTALL_TOKEN === "1"` and existing constant-time compare (`worker.ts:244-251`); D1 errors throw → 503 in chat (`worker.ts:95-101`) and speech (`speech.ts:88-94`). Install token never opens `/v1/me`/logout (`findSession` only). |
| Rate limiting | OK | chat/speech key `sha256(userId)`; login per `sha256("ip:"+CF-Connecting-IP)` before any Kakao call; missing limiter → 503. |
| Withdrawal | OK | one D1 batch over `USER_DATA_TABLES` then `users` (`auth.ts:163-168`); test proves another user's rows survive; unlink `KakaoAK`, form body, no retry; no key → `kakao_unlinked:false`. |
| SQL injection | OK | all values bound; the only interpolation is `USER_DATA_TABLES` table/column names, a hard-coded constant (`auth.ts:165`). |
| Logging | OK | auth routes log only `LogEntry` (status, latency, outcome, Kakao HTTP status); catch blocks log nothing from the error (`auth.ts:156-158`); only `console` call is `index.ts`. `userId` never reaches upstream bodies (only `rateKey` used). Client: no logging in `carefull.auth`; `StoredSession`/`KakaoLoginResult.Success` mask the token in `toString`. |
| Keychain attributes | OK | `kSecAttrAccessibleWhenUnlockedThisDeviceOnly`, `synchronizable=false` on add; on read, any other attributes or undecodable value → item deleted, no session (`KeychainSessionStore.kt:24-44`). Reuses the Keychain helpers already used for the DB key. |
| Consent enforcement | OK | strict body, unknown item → 400, any of three missing → 403 before Kakao (`auth.ts:46-60, 99`); each item stored with version (`consents` PK user,item,version) and `users.consent_version`. Client sends all three only after `allAgreed`. |
| D1 failure | Partly | chat/speech → 503 (AC-R04). Auth routes → 500 `upstream_error` (F4). Login is not atomic (F1). |

## Acceptance

| AC | Result | Implementation / evidence |
|---|---|---|
| AC-R01 login | DONE | `auth.ts:89-129`; test "login: verifies the Kakao token…" (QA R-1). |
| AC-R02 bad Kakao token | DONE | `auth.ts:101-103,198-201,220-227`; tests "wrong app_id, mismatched user, rejected…" and 502 case (`auth.test.ts:128`). |
| AC-R03 consents | DONE | `auth.ts:38-60,99,118-123,140-147`; tests "any missing required consent → 403…", "body is strict…", "GET /v1/me returns … consents". |
| AC-R04 session | DONE (chat/speech) | `worker.ts:244-251`, `auth.ts:171-185`; test `auth.test.ts:223-226` (D1 outage → 503). See F4 for auth routes. |
| AC-R05 logout | DONE | `auth.ts:135-138`; test "logout deletes only the current session". |
| AC-R06 withdrawal | DONE | `auth.ts:150-168,234-258`; two DELETE /v1/me tests. |
| AC-R07 rate limits | DONE | `auth.ts:92-94`, `worker.ts:107`, `speech.ts:99`; tests "rate-limited per client IP…", "/v1/chat … rate-limits per user". |
| AC-R08 no logging | DONE | see checklist; test "logs never carry…". |
| AC-A01 consent screen | DONE (unit) / UNVERIFIED (screen) | `Consent.kt`, `AuthScreens.kt:52-88` ("다음" `enabled = s.allAgreed`), `AuthViewModel.continueToLogin`; not rendered on device. |
| AC-A02 login | DONE (unit) / UNVERIFIED (native) | `AuthViewModel.login`, `AuthApi.login`; SDK bridge is only a proposal (not compiled). `IosKakaoLoginProvider` returns `NotAvailable` without starter. |
| AC-A03 session storage | DONE (code) / UNVERIFIED (Keychain on device) | `KeychainSessionStore`, `AuthViewModel.restore`; unit tests use `InMemorySessionStore`. |
| AC-A04 bearer header | DONE | `RelayConfig.authorization()`, `RelayClient.kt:90`, `RelaySpeechClient.kt:29`; `RelayAuthorizationTest`. F2 limits the "session without install token" case. |
| AC-A05 logout | DONE (unit) | `AuthViewModel.logout` clears even on failure. |
| AC-A06 withdrawal | DONE (unit) | `askWithdraw`/`confirmWithdraw`; 401 → clear, network → keep + `WithdrawFailed`. |
| AC-A07 401 handling | DONE (unit) | `AuthViewModel.restore` lines 72-76. |

## Findings

No P0/P1.

```text
P2 relay/src/auth.ts:106-128 — login is two D1 steps, not one transaction.
  Condition: the users upsert succeeds, then the batch (consents + session insert) fails (D1 error/limit).
  Defect: the request answers 500, but a users row with kakao_id + nickname (and consent_version) now exists with no
  per-item consents rows and no session. A first-time user who gives up keeps a server account they cannot see or
  withdraw from without logging in again.
  Impact: per-item consent record (research ethics evidence) can be missing for a stored account; data kept after a
  failed sign-up. Rare (needs a D1 failure between two statements).
  Evidence (reproduced): reviewer probe outside the repo (FakeD1 with only batch() throwing, otherwise the real
  handle()) → `status 500 users 1 consents 0 sessions 0`. Probe source is in QA report case R-P1.
  Fix: put the upsert in the same db.batch — e.g. generate the UUID first, batch
  [INSERT … ON CONFLICT DO UPDATE, consents INSERT … SELECT id FROM users WHERE kakao_id = ?, session INSERT … SELECT id …],
  then read the id; or on batch failure delete a row created by this request.

P2 composeApp/src/iosMain/kotlin/carefull/qa/integration/IosQaPlatform.kt:114 — relay config still requires the
  install token.
  Condition: a build without CAREFULL_RELAY_TOKEN (the planned state once login ships and ALLOW_INSTALL_TOKEN = "0").
  Defect: relayConfig returns null whenever `token` is blank, so a signed-in user's session token is never used and
  chat/speech are disabled. Contradicts RelayConfig's own contract (installToken optional, "with neither, no request").
  Impact: none today (token is in the build), but the switch-over in open question 1 cannot happen without a code change.
  Fix: require only the URL; pass `token.orEmpty()`.

P3 relay/src/worker.ts:235-237 (+ PROPOSED-wrangler.diff) — deploy ordering.
  Deploying this worker with the current wrangler.toml (no DB binding, no ALLOW_INSTALL_TOKEN) makes authConfigured
  false → every /v1/chat and /v1/speech answers 503 for the shipped app (fail-closed, but an outage). README lists the
  setup steps but not that the wrangler change must land in the same deploy. Fix: say so in README "Deploy".

P3 relay/src/auth.ts:156-158 — D1 failure on /v1/auth/*, /v1/me answers 500 while chat/speech answer 503. Client maps
  both to SERVER (session kept), so behavior is right; only the status differs from AC-R04's wording. Optional: 503.

P3 composeApp/src/commonMain/kotlin/carefull/qa/llm/RelayClient.kt:90 — a 401 from /v1/chat or /v1/speech with a
  session token (session expired or deleted on the server) does not clear the local session; the app keeps sending the
  dead token until the next restore() hits /v1/me. Not required by scope (AC-A07 covers /v1/me only). Suggest a shared
  "session rejected" callback.

P3 relay/src/auth.ts:124 — expired sessions are deleted only for the same user at their next login; other expired
  hashes stay until withdrawal. No exposure (hashes, expired), only table growth. Optional cron cleanup.

P3 relay/src/auth.ts:97 / :39 — the whole body is read before the 4 KB cap is checked. After the IP limiter, so the
  impact is small; optional Content-Length pre-check.

P3 relay/src/auth.ts:52 — the server accepts any well-formed consent version; it does not know the current version.
  Fine while CONSENT_VERSION is a draft; when the approved wording ships, consider a server-side accepted-versions list
  so an outdated client cannot record consent to an old text.

P3 iosApp/PROPOSED-kakao-sdk.diff (Info.plist hunk) — with KAKAO_NATIVE_APP_KEY empty, CFBundleURLSchemes registers the
  bare scheme "kakao". Harmless for login (bridge not installed) but claims a generic scheme. Optional: add the URL type
  only when the key is set, or accept it until the key exists.

P3 composeApp/src/iosMain/kotlin/carefull/auth/IosKakaoLoginProvider.kt:21 — `check(NSThread.isMainThread)` throws
  if the view model scope is not Main; the view model turns that into LoginFailed (no crash). When AuthGate is wired,
  create AuthViewModel with a Main-dispatcher scope.
```

## Checks / coverage gaps

- Run: relay `npm test` 38/38 pass, `tsc --noEmit` exit 0; `./gradlew :composeApp:iosX64Test --tests 'carefull.auth.*'`
  → BUILD SUCCESSFUL, 11/11 (AuthApiTest 3, AuthViewModelTest 6, RelayAuthorizationTest 2).
- Not run: the Swift bridge was never compiled (proposal); KeychainSessionStore on Simulator/device; real Kakao login;
  D1 on Cloudflare (tests use node:sqlite fake). The Kakao `access_token_info`/`user/me`/unlink response shapes are
  checked against fakes only.

## QA handoff

Changed flows: relay login/me/logout/withdraw, authenticate() for chat/speech, app bearer selection, auth view model.
Adjacent: legacy install-token chat/speech (must keep working with ALLOW_INSTALL_TOKEN=1), speech route.
Residual risk: F1, F2; native Kakao + Keychain unverified until the SDK diff is applied.

Status: NEEDS_CHANGES — no P0/P1; two confirmed P2 defects (login atomicity auth.ts:106-128, install-token
requirement IosQaPlatform.kt:114) go back to Implementation. Everything else, including all requested security items,
is acceptable. After the two fixes, a delta review of those lines is enough. No review result is deployment approval.

---

## Delta review — attempt 2 (fix commit 4602d5e)

```text
Task / Stage / Attempt: carefull-kakao-auth-2026-12-04 / Code Review / 2 (delta)
Role: independent delta reviewer (Claude, new session started by the coordinator; did not write 92236e5 or 4602d5e and
  did not take part in attempt 1). Same provider/model family as the implementer — limitation recorded.
Base / Candidate: 53d5401 .. 4602d5e (branch kakao-auth, worktree /Users/user/Desktop/harness/carefull-auth),
  git status clean at review time, so results bind to commit 4602d5e.
Read: attempt-1 review + QA, scope.md, design.md, full diff of the 13 changed files, and the unchanged code they touch
  (auth.ts findSession/verifyKakao/unlinkKakao, migrations/0001_users.sql, AuthApi status mapping, AuthViewModel,
  KeychainSessionStore, IosQaPlatform.create, LlmAnswerer error handling, MainViewController).
Probes (scratchpad only, not committed): /private/tmp/claude-501/s/701952557072/scratchpad/probe/delta.test.ts,
  run with `node --test` from relay/ against the real handle() and FakeD1 → 5/5 pass (see QA attempt 2, cases D-*).
```

### Prior findings

| Finding | Result | Evidence |
|---|---|---|
| P2-1 login not atomic (`auth.ts:106-128`) | FIXED | `auth.ts:123-144`: user upsert, consents, expired-session delete and session insert are one `db.batch` (D1 batch = one transaction). Later statements resolve the user with `SELECT id FROM users WHERE kakao_id = ?`, so a new or existing id never leaves SQL. Existing user: `ON CONFLICT(kakao_id) DO UPDATE` keeps the old id; the fresh UUID is dropped. Consents PK `(user_id,item,version)` + `INSERT OR IGNORE` → no duplicates on re-login with the same version (probe D-1: 1 user, same id, nickname updated, 3 consents, 2 sessions). New accepted version → 3 more rows + `users.consent_version` updated (D-2). Failure at statement 0–5 stores nothing (repo test + D-3 for index 2); a failing re-login keeps the old rows. `kakao_id` is TEXT and bound as `String(me.id)` in every statement, so the lookups match. |
| P2-2 iOS relayConfig requires install token (`IosQaPlatform.kt:114`) | FIXED | `IosQaPlatform.kt:111-117` needs only the URL, passes `token.orEmpty()`; `IosRelayConfigTest` covers session-only, blank token, neither, install only, missing/blank/non-HTTPS URL. Behavior change checked: a build with URL but no install token and no session now gets a non-null config, so `RelayClient` throws `LlmException(UNAUTHORIZED)` before any request; `LlmAnswerer.kt:77-80` maps every `LlmException` to `UNAVAILABLE`, the same outcome the null config gave; speech falls back to the device voice per sentence (`CloudTextToSpeech`). Only the `QA_PIPELINE … relay=` log line differs. Today's builds carry the install token, so no change in practice. |
| P3 deploy ordering (README) | FIXED | `relay/README.md:49-52`: deploy the worker and the wrangler change together, with the order. |
| P3 D1 failure on auth routes → 500 | FIXED | `auth.ts:173-176` → 503; test "auth routes answer 503 (not 500)…" covers GET/DELETE /v1/me and logout; login batch failure → 503. `AuthApi` maps 503 → `SERVER` (session kept). unlinkKakao/kakaoGet catch their own errors, so a 503 after withdrawal's delete cannot come from Kakao. |
| P3 401 on chat/speech does not clear the session | FIXED | `RelayConfig.bearer()/rejected()` (`RelayClient.kt:55-69`), 401 handling at `RelayClient.kt:147-149` and `RelaySpeechClient.kt:41-43`; only a session bearer is reported, install-token 401 and non-401 errors clear nothing; iOS clears via `KeychainSessionStore().clearIfToken`. Tests: `a401ForTheSessionTokenClearsThatLocalSessionOnChatAndSpeech`, `clearIfTokenKeepsANewerSession`. See new D-P3-1/2. |
| P3 4 KB read before check | FIXED | `auth.ts:108-110`: declared `Content-Length` > 4096 or non-numeric → 400 before `request.text()`; missing header (chunked) → 0, then `parseLoginRequest` re-checks the real size (probe D-4: 5 KB body without a declared length → 400). |
| P3 server accepts any consent version | FIXED | `auth.ts:19-29, 114`: `ACCEPTED_CONSENT_VERSIONS` (default `["2026-12-04-draft"]`, equal to the app's `CONSENT_VERSION` in `Consent.kt:32`), env override; a blank override (" , ") falls back to the default (D-5). Rejected before Kakao. See D-P3-3. |
| P3 bare "kakao" URL scheme | FIXED (proposal) | `PROPOSED-kakao-sdk.diff`: `KAKAO_URL_SCHEME` default `carefull-kakao-unset`. `git apply --check iosApp/PROPOSED-kakao-sdk.diff` on 4602d5e → ok. Swift fixes (no `return KotlinUnit()` in the Void closure, `@MainActor handleOpenUrl`) read correct; the reported xcodebuild run was not repeated here (diff not applied, per scope). See D-P3-4. |
| P3 design.md order | FIXED | design.md "Login (actual order…)" matches `auth.ts:100-145`. |
| P3 expired-session cleanup, Main-dispatcher scope | DEFERRED (documented) | design.md "Documented follow-ups". Acceptable. |

### New findings (introduced or exposed by the fix)

No P0/P1/P2.

```text
P3 D-P3-1 composeApp/src/commonMain/kotlin/carefull/auth/SessionStore.kt:36-38 — clearIfToken is load-then-clear,
  not atomic. If a new login saves a session between load() (old token) and clear() on another thread (401 callback
  runs on the Ktor/Default thread, login saves on the view-model scope), the new session is deleted. Window is
  microseconds and needs a re-login racing a 401 for the dead token. Fix (optional): a lock in KeychainSessionStore,
  or delete with a kSecValueData match.

P3 D-P3-2 RelayClient.kt:67-69 / IosQaPlatform.kt:115 — clearing the Keychain on a chat/speech 401 does not tell
  AuthViewModel, so a wired AccountScreen would still show "signed in" until the next restore(); with the install token
  still in the build, later requests silently fall back to it. Not visible today (AuthGate not wired). When wiring,
  route onSessionRejected through the view model (or let it observe the store).

P3 D-P3-3 relay/src/auth.ts:114 + AuthViewModel.kt:198 — an app with an outdated consent version gets the same
  403 consent_required as a missing item, and the app says "세 가지 필수 항목에 모두 동의해야 시작할 수 있어요" — the
  user re-agrees and loops. Suggest a distinct code (e.g. consent_outdated → "앱을 업데이트해 주세요") before the
  draft version is ever removed from the accepted list.

P3 D-P3-4 iosApp/PROPOSED-kakao-sdk.diff (Secrets.xcconfig.example) — KAKAO_NATIVE_APP_KEY and KAKAO_URL_SCHEME are
  set separately; a key without the matching scheme builds fine and Kakao login cannot return to the app. Optional:
  KakaoLoginBridge.install() installs the starter only if Info.plist's scheme == "kakao" + key.
```

### Integration note (not a defect of this candidate)

kakao-auth is based on 9b6d443, which does not contain `cloud-rag` 5e5b847 (app uses `POST /v1/ask` via
`RelayQaPipeline`, relay `/v1/ask`). When merged into voice-qa-m0, `/v1/ask` on the relay must use `authenticate()`
and the app's `/v1/ask` client must use `RelayConfig.bearer()` + `rejected()`, or the session token / 401 handling
will not cover the main Q&A path. Re-review that merge.

### Verdict

Status: PASS — both P2 findings and all addressed P3s are fixed and covered by tests; no new P0–P2. Four new P3s and
the merge note are follow-ups. No review result is deployment approval.

---

## Delta review — attempt 3 (round 3 c2c2242 + rebase onto voice-qa-m0, candidate 70f5af7)

```text
Task / Stage / Attempt: carefull-kakao-auth-2026-12-04 / Code Review / 3 (delta + rebase integration)
Role: independent reviewer (Claude, Remote Control session started by the coordinator session_01WYcL1HNyu8Xty2RA9GLzhf;
  did not write 92236e5, 4602d5e, c2c2242 or 70f5af7 and did not take part in attempts 1–2). Same provider/model
  family as the implementer — limitation recorded. AGENTS.md gpt-6.1-terra/high not used (현 2026-12-04 06:59).
Base / Candidate: 629d753 (voice-qa-m0) .. 70f5af7 (branch kakao-auth, worktree /Users/user/Desktop/harness/carefull-auth);
  round-3 delta eea243b..c2c2242; pre-rebase backup kakao-auth-pre-rebase = 7c252b2. git status clean before review.
Read: scope.md, design.md, round3.md, attempts 1–2; full diff 629d753..70f5af7 (relay/src, relay/test, composeApp qa/llm,
  carefull/auth, IosQaPlatform, iosApp, scripts/gen-ios-project.rb, wrangler.toml).
```

### Round-3 changes

| Item | Result | Evidence |
|---|---|---|
| Kakao SDK in gen-ios-project.rb + Package.resolved | OK | SPM `exactVersion` 2.30.0 (Common/Auth/User); Package.resolved pins kakao-ios-sdk 2.30.0 @7a3aecd and Alamofire 5.12.2 @bda9ed5. Regenerating with `ruby scripts/gen-ios-project.rb <git archive 70f5af7>` gives a pbxproj and scheme identical to the committed ones modulo object UUIDs; the committed pbxproj vs 629d753 differs only by the Kakao package/products and KakaoLoginBridge.swift (normalized diff). |
| KakaoLoginBridge scheme check (D-P3-4) | OK | `install()` needs a non-empty, substituted key and `CFBundleURLTypes` containing `"kakao"+key`; otherwise no starter → `NotAvailable`. `handleOpenUrl` is `@MainActor` and only forwards Kakao URLs. Built Info.plist (empty key): scheme `carefull-kakao-unset`, key empty. |
| clearIfToken lock (D-P3-1) | OK | `KeychainSessionStore`: load/save/clear/clearIfToken under one companion `NSRecursiveLock`; compare+delete atomic against a concurrent save. |
| No install-token fallback after rejection + SessionRejections (D-P3-2) | OK | `RelayClient.kt:73-89`: after `rejected()` for a session bearer, `bearer()` returns null until a session token appears. One `RelayConfig` instance is shared by chat/ask/speech/STT in `IosQaPlatform.create`, so the flag covers all four. `AuthViewModel` collects `rejections`, switches SignedIn → NeedsConsent/SessionExpired only if the store is empty. Residual (documented): flag is in memory, so after an app restart the install token is used again while `ALLOW_INSTALL_TOKEN="1"`. |
| 409 consent_version_outdated (D-P3-3) | OK | `auth.ts`: missing item → 403 first, then unaccepted version → 409; `AuthApi` maps 409 before 403 → `CONSENT_OUTDATED` → "앱을 업데이트해 주세요". LogEntry outcome extended. |
| wrangler.toml D1 / 1004 | OK | D1 binding `DB` (carefull, 1819f2db-…, migrations_dir), `KAKAO_APP_ID=""` (login 503 until set), `ALLOW_INSTALL_TOKEN="1"`, `AUTH_RATE_LIMITER` 1004 10/60 s; namespaces 1001–1004 unique. `wrangler deploy --dry-run` lists all bindings. Not deployed. |

### Rebase integration (629d753..70f5af7)

| Check | Result | Evidence |
|---|---|---|
| All four routes use `authenticate(request, env, now)` | OK | `worker.ts:120` (/v1/chat), `speech.ts:90`, `ask.ts:352`, `transcribe.ts:108`: each fails closed with 503 when `!authConfigured(env)`, wraps authenticate in try/catch → 503 (D1 failure), null → 401, then the route's limiter with `auth.rateKey` (sha256(userId) or install-token hash). |
| Nothing identifying upstream / in logs | OK | `auth.userId` is never read outside `worker.ts`; upstream Authorization headers carry only the provider key (`ask.ts:403`, `transcribe.ts:142`, `speech.ts:29/35`, `worker.ts:162`); only `console` call is `index.ts` (LogEntry). New ask/transcribe tests assert token and user id are absent from upstream bodies/forms. |
| Rebase kept both sides | OK | Per-file comparison of `9b6d443..7c252b2` vs `629d753..0498762`: identical except worker.ts/speech.ts (expected conflict with cloud-stt's `authenticate`/`Principal` refactor, resolved to the kakao `AuthResult` version) and the regenerated pbxproj/scheme (UUIDs). ask.ts/transcribe.ts got the same pattern in 70f5af7. Every relay test name of 629d753 still exists and passes on 70f5af7 (the base's 3 failures/8 skips came from running it in an isolated export without sibling folders, not from the code). Test edits to relay/speech/transcribe/ask harnesses only add `ALLOW_INSTALL_TOKEN: "1"`; no assertion weakened. |
| App: RelaySpeechToText and /v1/ask | OK | `RelaySpeechToText.kt:37,51`: `bearer()` or `NOT_CONFIGURED` before encoding the WAV; 401 → `rejected()`. `/v1/ask` goes through `RelayClient.post()` (`RelayClient.kt:139,182`). Test `askAndTranscribeSendTheSessionAndA401ClearsIt`. |
| pbxproj regenerated, mic text | OK | see above; built Info.plist `NSMicrophoneUsageDescription` = 629d753's text ("…녹음은 글자로 바꾸기 위해 서버로 보내며, 저장하지 않습니다."); no rag/Core ML/whisper resources in the bundle (matches 629d753). |

### Findings

No P0/P1/P2.

```text
P3 R3-1 scripts/check-network-capability.sh:43 — `sources` gate now also fails on composeApp/src/commonMain/kotlin/
  carefull/auth/AuthApi.kt (Ktor outside the allow-listed carefull/qa/llm). The gate already failed on 629d753
  (IosNetworkMonitor.kt:14 mentions NWPathMonitor in a comment), so this is not a new red, but the allow-list still
  reflects the pre-12-04 rule. MVP §11-15 (2026-12-04) approves the Kakao login/API hosts; the script (carefull/auth
  path, Kakao SDK/Alamofire in ios-linkage, Kakao hosts) has not been updated. Known follow-up (round3.md); must be done
  before this gate is used as release evidence.
P3 R3-2 composeApp/src/iosMain/kotlin/carefull/auth/IosKakaoLoginProvider.kt:8 — KDoc still points to the deleted
  iosApp/PROPOSED-kakao-sdk.diff and says "until the SDK is in the build"; the SDK is now in the build
  (KakaoLoginBridge.swift). Doc only.
P3 R3-3 (open since round 3) — third-party notices for Kakao iOS SDK (Apache-2.0) and Alamofire (MIT) are not in
  docs/third-party-notices.md. Needed before any distribution build.
```

Carried over, unchanged: AuthGate/screens not wired (out of scope), in-memory no-fallback flag (above), expired-session
cleanup cron, Main-dispatcher scope when wiring.

### Verdict

Status: PASS — round-3 fixes are correct and the rebase integrates cleanly: all four app routes authenticate through
the one `authenticate()` with 401/503/per-user limits and send nothing identifying upstream; nothing from voice-qa-m0
was lost. Three P3 follow-ups. No review result is deployment approval.

## Delta review — attempt 4 (login wiring, candidate 7969709 on kakao-auth-wire)

```text
Task / Stage / Attempt: carefull-kakao-auth-2026-12-04 / Code Review / 4 (delta: app wiring)
Role: independent reviewer (Claude, Remote Control session started by the coordinator session_01WYcL1HNyu8Xty2RA9GLzhf;
  did not write 9f7096e or 7969709). Same provider/model family as the implementer — limitation recorded.
  AGENTS.md gpt-6.1-terra/high not used (현 2026-12-04 06:59: Claude implements, an agent that did not write it reviews).
Base / Candidate: ae7e5dc (voice-qa-m0, kakao-auth merged) .. 7969709 (branch kakao-auth-wire, worktree
  /Users/user/Desktop/harness/carefull-auth). git status clean before and after the runs. No source/config changed.
Read: full diff (10 files), scope.md, review attempt 3, AuthViewModel.kt, AuthApi.kt, AuthScreens.kt, SessionStore.kt,
  KeychainSessionStore.kt, IosQaPlatform.relayConfig, DebugLaunch.swift, CarefullFlowUITests.swift, relay/src/auth.ts,
  MVP §6.1, §6.9.1, §7.1; Kakao SDK / Alamofire SPM checkouts in build/ios-derived/SourcePackages.
```

### Checked items

| Item | Result | Evidence |
|---|---|---|
| AuthGate order: no session → consent → login → main | OK | `App.kt:114` wraps the whole main composable in `AuthGate`; `AuthGate` calls `restore()` once; phases Checking/NeedsConsent/NeedsLogin/SignedIn. Simulator: consent → three ticks → 다음 → login screen; 동의 화면으로 keeps the ticks (qa.md N-4). |
| Restore / session rejection → back to login | OK | `restore()` keeps an unexpired session (offline or 5xx: stays signed in), clears it on 401 or expiry. `SessionRejections.shared.events` passed (`MainViewController.kt:52`), so a relay 401 elsewhere drops `RunningScreen` and shows consent with "다시 로그인해 주세요". |
| No crash when relay / D1 unavailable | OK | `AuthApi.call` maps every non-cancellation exception to `AuthException(NETWORK)`; non-2xx → typed failure (D1 down = relay 503 → `SERVER` message). Every `AuthViewModel` path catches `AuthException` (login also `Exception`), so nothing escapes the SupervisorJob scope. |
| Build with no relay opens main screens | OK | `authViewModel = relay?.let { … }` (`MainViewController.kt:43`); `relayConfig` is null for a blank/invalid URL → `auth == null` → `main()` directly; `RunningScreen` keeps the old single-screen path when `qa == null && auth == null` (`App.kt:147`). Android passes nothing. |
| AuthViewModel on Main scope | OK | `CoroutineScope(SupervisorJob() + Dispatchers.Main)` remembered once, cancelled in `DisposableEffect` on dispose; VM remembered against that scope. `authViewModel` is a fixed parameter, so the conditional `remember` inside `?.let` is stable. |
| 내 계정: logout / 탈퇴 with confirm | OK (UI) / see W-1 | Tab only when `auth != null`; logout clears the local session even if the call fails; 탈퇴 needs the confirm panel, success/401 clear, network failure keeps the session with a message. Local device data: see W-1. |
| Relay config sharing | OK | One `remember { relayConfig(...) }` for Q&A and login, so the in-memory "rejected → no install-token fallback" flag (attempt 3, D-P3-2) is the same instance everywhere. |
| KAKAO_APP_ID | OK | `wrangler.toml:33` "1680531" = the app id 현 sent 2026-12-05 11:50Z; relay compares `String(info.app_id) !== appId.trim()` (`auth.ts:223`). Built Debug Info.plist: `KakaoNativeAppKey` equals the native key in 현's message; `CFBundleURLSchemes[0]` = `kakao` + key (values not copied here). Not deployed. |
| Third-party notices | Partly (W-5) | LICENSE copies are byte-identical to the SPM checkouts at 7a3aecd / bda9ed5. kakao-ios-sdk has no `NOTICE` file, so Apache-2.0 §4(d) adds nothing beyond §4(a) (license copy). Gaps in W-5. |
| check-network-capability.sh `sources` | OK, not loosened elsewhere / W-3 | Probes on a scratch copy of ae7e5dc sources with the new script: `nw_connection` in IosNetworkMonitor → FAIL; `nw_path_monitor_create` in another file → FAIL; `NSURLSession` in carefull/auth → FAIL; non-import Ktor use in carefull/auth → FAIL; Ktor import in iosMain/carefull/auth → FAIL. Old script on ae7e5dc: FAIL (AuthApi/AuthApiTest imports); new script on the candidate: PASS. Gap in W-3. |

### Findings

No P0/P1.

```text
P2 W-1 composeApp/src/commonMain/kotlin/carefull/auth/AuthScreens.kt:149, AuthViewModel.kt:180-200 — the withdrawal
  confirmation says "탈퇴하면 서버에 있는 질병 정보, 복약 기록, 질문과 답변 기록이 모두 지워지고…", but the server holds
  none of these (USER_DATA_TABLES = sessions, consents; relay/src/auth.ts:36; server storage is out of scope), and the
  records that do exist — on the device (medication schedule/doses, conditions, Q&A history) and the scheduled dose
  notifications — are kept: confirmWithdraw() only clears the Keychain session. Now reachable from the 내 계정 tab.
  Impact: an older user is told their health records are erased while they stay on the phone; the next Kakao account
  signed in on the same device sees them; dose alarms keep firing. MVP §6.9.1 ("기기와 서버 양쪽에서 … 함께 삭제") and
  §7.1 ("탈퇴 시 위 데이터는 … 즉시 삭제") ask for device deletion too; scope AC-A06 did not. Minimum fix: correct the
  text. Full fix (needs 현's decision, scope change): after a confirmed withdrawal run the existing local delete-all
  (the flow behind testDeleteCancelKeepsDataConfirmEmptiesAcrossRestart) plus Q&A history/conditions and pending
  notification removal before returning to consent. Same question, smaller, for logout on a shared device.
P3 W-2 App.kt:114 — the whole app (medication screens and AlarmUpkeep included) is now behind login. scope.md lists
  "gating the whole app" as out of scope (open question 1); MVP §6.2 ("필수 미동의 시 앱을 쓸 수 없다") supports the
  gate, but no decision record exists in the task docs. Consequences to accept or handle: first launch needs network;
  an expired (90-day) session while offline locks the medication screens (notifications still fire); while signed out
  AlarmUpkeep does not run. Record 현's decision (open question 1) in scope/implementation notes.
P3 W-3 scripts/check-network-capability.sh:46-53 — the IosNetworkMonitor exemption is a deny-list (monitor_other):
  inside IosNetworkMonitor.kt `nw_browser_*`, `nw_ws_*`, `nw_resolver_*` etc. still pass (probe: nw_browser_create →
  PASS), which contradicts the comment "Any other nw_* call anywhere … fails". auth_allowed admits Ktor imports in any
  carefull/auth/*.kt, while the comment says "AuthApi + its test". Suggested: for IosNetworkMonitor lines, delete
  `nw_path_[a-z_]*` and `NWPathMonitor` tokens and re-test the rest against $pat; limit auth_allowed to
  AuthApi(Test)?.kt. No other check was loosened (probes above).
P3 W-4 (pre-existing, not touched by this diff) scripts/check-network-capability.sh ios-symbols FAILs: iosApp.debug.dylib
  imports `_nw_path_*` (IosNetworkMonitor, since 2026-11-30) and Swift `NWPathMonitor` (Alamofire
  NetworkReachabilityManager/OfflineRetrier); the Kakao SDK and Alamofire are linked into the app image (also
  NSURLSessionWebSocketTask), so this image-level gate cannot separate SDK networking from app code. Attempt-3 R3-1
  asked for ios-linkage/ios-symbols updates for MVP §11-15; only `sources` was done. Update before release evidence.
P3 W-5 docs/third-party-notices.md:34-47 — incomplete for distribution: (a) the Kakao SDK sources embed MIT code
  "Copyright (c) 2019 levantAJ" (KakaoSDKCommon/common/extension/{Encoding,Decoding}Container+AnyCollection.swift),
  whose notice must accompany binary copies; (b) upstream notice.html (Alamofire MIT, "Apple MIT License" text) is
  deliberately not copied. Add the levantAJ MIT text and keep notice.html (or its content) with the other texts.
P3 W-6 iosApp/iosAppUITests/CarefullFlowUITests.swift — with Secrets.xcconfig present (relay host set), every test now
  opens on the consent screen and waits 120 s for "복약 시간 관리"; the session Keychain item is not namespaced
  (KeychainSessionStore.kt:66-67), so a real session left on the Simulator would instead let them pass while calling
  the real /v1/me. Recommendation: medication-only tests launch with `-CAREFULL_RELAY_URL ""` (DebugLaunch returns "",
  relayConfig → null → no gate; no code change); Q&A tests need a DEBUG-only seam (namespaced session store + fake
  Kakao starter, or a test session argument); add one UI test for consent → 다음 → login screen (the case QA ran by
  hand). There is no automated test of the App.kt wiring itself.
```

### Verdict

Status: NEEDS_CHANGES — the wiring itself is correct (gate order, Main scope, restore, rejection, no-relay build,
shared config, KAKAO_APP_ID) and nothing crashes without relay/D1, but W-1 (P2) is a confirmed user-facing defect now
that 탈퇴 is reachable: at least the confirmation text must be corrected (Implementation); whether 탈퇴 also deletes
the device data is a scope decision for 현. W-2…W-6 are P3. No review result is deployment approval.

## Delta review — attempt 5 (Implementation round 5, candidate 183d960 on kakao-auth-wire)

```text
Task / Stage / Attempt: carefull-kakao-auth-2026-12-04 / Code Review / 5 (delta: fixes for W-1…W-6)
Role: independent reviewer (Claude, Remote Control session started by the coordinator session_01WYcL1HNyu8Xty2RA9GLzhf;
  did not write 183d960 or 4d701e9). Same provider/model family as the implementer — limitation recorded.
  AGENTS.md gpt-6.1-terra/high not used (현 2026-12-04 06:59: Claude implements, an agent that did not write it reviews).
Base / Candidate: faeb4bd .. 4d701e9 (code commit 183d960; 4d701e9 = round5.md only), worktree
  /Users/user/Desktop/harness/carefull-auth. git status clean before and after. No source/config changed, nothing
  pushed or deployed, no remote wrangler/D1 command, Secrets.xcconfig not read.
Read: full diff (21 files), round5.md, scope.md (AC-A06 amended, AC-A08, AC-A09, Scope changes), design.md (App wiring
  decisions), review attempt 4; CareEngine.deleteAll, SqlStateCodec/SqlQaCodec tables, QaHistoryStore, QaViewModel,
  IosMedicationNotifier, IosQaPlatform.relayConfig, DebugLaunch.swift; Kakao SDK 2.30.0 / Alamofire SPM checkouts.
```

### Prior findings

| Finding | Result | Evidence |
|---|---|---|
| W-1 (P2) withdrawal text / device data | FIXED (P3 follow-ups R5-1…R5-3) | Text now says server: 계정·동의 기록 / this device: 질병 정보, 복약 일정·기록, 질문과 답변 기록, 복약 알림 (`AuthScreens.kt:170`); matches `USER_DATA_TABLES` on the relay. `confirmWithdraw` (`AuthViewModel.kt:193-237`): `available()` false → nothing called; `DELETE /v1/me` → `eraseAll()` → `store.clear()` → consent; network failure or 401 → `eraseAll` never called (asserted in `AuthViewModelTest`); erase failure after server success → session cleared + `WithdrawnDeviceDataLeft`. Completeness against the schema: medication delete-all (`CareEngine.deleteAll:143`) empties records, history, command receipts and payload outbox rows (keeps only tombstone ids/revisions and event-receipt fingerprints — no content, existing delete-all design); `deleteAllTurns` (qa_turn, qa_segment), `clearProfile` (qa_topic, qa_chunk), `setConditions(empty)` (qa_condition) cover every qa_* table; no other app files/UserDefaults hold records (grep of iosMain/iosApp); pending `carefull.`-prefixed notifications removed by `replaceAll(empty)`. Every step runs and failures are reported by step name only (`DeviceDataEraser.kt:27-44`). Phase rebuilt with fresh view models (`App.kt:108-117`). |
| W-2 (P3) whole-app gate undocumented | FIXED | Decision and consequences recorded (scope.md "Scope changes", AC-A09; design.md). Offline start: `restore()` is SignedIn before `/v1/me`; new test with a `/v1/me` that never answers. |
| W-3 (P3) deny-list in check-network-capability.sh | FIXED | Allow-list of tokens removed then re-checked against `$pat` (`check-network-capability.sh:56-62`); `auth_allowed` = AuthApi.kt / AuthApiTest.kt imports only. `scripts/test_check_network_sources.sh` 12/12; 7 extra probes of mine all as expected (nw_endpoint, nw_parameters next to an allowed nw_path_monitor token, Swift NWConnection, Ktor import in iosMain/auth/AuthApi.kt, trailing NSURLSession after an allowed import, AuthApiX.kt, Swift URLSession). Real run on the candidate: PASS, 68 hits. |
| W-4 (P3) ios-symbols | OPEN (not touched, as stated in round5.md) | — |
| W-5 (P3) notices | FIXED | `notice.html` byte copy: SHA-256 340b9794…f18d83 equals the SPM checkout (tag 2.30.0). levantAJ MIT text equals the `DecodingContainer+AnyCollection.swift` header (comment markers removed). Only other copyright holders in Sources are Kakao Corp. / "apiteam" (Kakao's own, Apache-2.0). |
| W-6 (P3) UI tests stop at the gate | FIXED | `makeApp(login:)` `.off`/`.fakeSession`/`.gate`; namespaced Keychain service `carefull.auth.session.<ns>` for debug only (`KeychainSessionStore.kt:73-74`; null/blank → unchanged production service). Fake session: in-memory store, `UnreachableAuthBackend` (all calls throw NETWORK), Q&A `sessionToken` returns null so only the install token is sent (`MainViewController.kt:55-60`) — the fake token cannot reach the relay. Swift `DebugLaunch.fakeSession` is `false` under `#else`. Release binary: the launch-argument keys are absent (qa.md attempt 5). |

### Findings

No P0/P1/P2.

```text
P3 R5-1 composeApp/src/commonMain/kotlin/carefull/app/App.kt:108-117 — eraseAll() erases while the running phase's
  scope is still live and cancels it only in `finally`. QaViewModel saves a finished answer with
  `scope.launch { history.saveTurn(...) }` (QaViewModel.kt:234-236) and ConditionsViewModel writes conditions the same
  way, both on that phase scope: an answer or a conditions save that completes after deleteAllTurns/setConditions(empty)
  and before the cancel is written back and survives the withdrawal (it shows up for the next login on the device).
  Window is short (between the Q&A steps and the cancel) but real while an answer is pending. Fix: cancel p.scope first,
  then erase, then rebuild the phase.
P3 R5-2 composeApp/src/iosMain/.../IosMedicationNotifier.kt:91-97 — replaceAll removes only pending requests; dose
  notifications already delivered stay in Notification Center after withdrawal (generic text "복약 알림 / 약 드실 시간이에요",
  no health detail) and their action can still be tapped. Suggest removeDeliveredNotificationsWithIdentifiers for the
  Carefull prefix in the erase path. AC-A08 names "pending" notifications, so not an AC failure.
P3 R5-3 composeApp/src/commonMain/kotlin/carefull/auth/AuthViewModel.kt:208-226 — server→device order is right, but not
  durable: if the app is killed (or authScope cancelled) after DELETE /v1/me succeeds and before eraseAll finishes, the
  session stays in the Keychain; next start restores offline, then /v1/me 401 → consent with "다시 로그인해 주세요", and
  the device records are kept silently with no retry (round5.md only covers the thrown-error case). Suggest a
  "withdrawal pending" marker written before DELETE and honoured at start (erase before anything else), or record the
  risk in scope.md.
P3 R5-4 (nit) composeApp/src/iosMain/kotlin/carefull/MainViewController.kt:51,85-95 — the fake-session code, the token
  string "debug-ui-test-session" and UnreachableAuthBackend are compiled into the Release framework (found as UTF-16 in
  the Release binary). Unreachable: Release Swift passes `false` and the `CAREFULL_TEST_SESSION` key is absent; even if
  reached, the token is never sent (sessionToken → null). Same pattern as namespace/faults; acceptable, optional to move
  behind a debug-only source set.
```

Coverage gaps (not defects): no automated test of the `App.kt` DeviceData adapter (phase rebuild, `available()` with an
Unavailable store); DeviceDataEraserTest runs on the in-memory stores only (the SQL delete paths are covered by existing
store tests); withdrawal success on screen needs a deployed relay with D1.

### Acceptance (delta)

| AC | Status | Evidence |
|---|---|---|
| AC-A06 withdrawal (amended) | DONE (unit, Simulator failure path) / success path UNVERIFIED on screen | AuthViewModelTest; UI test `testWithdrawConfirmation…OfflineDeletesNothing` |
| AC-A08 device erase on withdrawal | DONE (unit + code), with P3 R5-1…R5-3 | DeviceDataEraserTest 2, AuthViewModelTest +5; schema coverage above |
| AC-A09 gate, offline start, later 401 | DONE (unit, Simulator consent→login) | `aStoredSessionOpensTheAppWithoutNetworkAndALater401SignsOut`; UI test `testConsentThenNextShowsKakaoLoginScreen` |
| AC-A01…A05, A07 | unchanged, tests still pass | qa.md attempt 5 |
| AC-R01…R08 | unchanged (no relay diff), tests pass | relay npm test |

### Verdict

Status: PASS (with P3 follow-ups) — W-1, W-2, W-3, W-5, W-6 are fixed and verified; W-4 stays open (pre-existing,
before release evidence). New findings R5-1…R5-4 are P3 and do not block this stage; R5-1 is a small ordering change
worth doing before the withdrawal flow is used by participants. Same-model-family review limitation recorded. No review
result is deployment or participant-release approval.

## Delta review — attempt 6 (Implementation round 6, candidate 03bf111 on kakao-auth-followup)

```text
Task / Stage / Attempt: carefull-kakao-auth-2026-12-04 / Code Review / 6 (delta: fixes for R5-1…R5-4)
Role: independent reviewer (Claude subagent started by the coordinator session_01WYcL1HNyu8Xty2RA9GLzhf; did not write
  03bf111). Same provider/model family as the implementer — limitation recorded below.
  AGENTS.md gpt-6.1-terra/high not used (현 2026-12-04 06:59: Claude implements, an agent that did not write it reviews).
Base / Candidate: 42ebb9c .. 03bf111 (code + round6.md in one commit), worktree /Users/user/Desktop/harness/carefull-auth,
  branch kakao-auth-followup. git status clean before; no source/test/config changed by the reviewer, nothing pushed
  or deployed, no remote wrangler/D1 command, Secrets.xcconfig not read.
Read: full diff (14 files), round6.md (notes only, not evidence), review attempt 5; App.kt, AppContainer, QaFeature,
  QaViewModel.saveTurn, ConditionsViewModel, QaHistoryViewModel, MedicationFlowViewModel launches, AuthScreens.AuthGate,
  AuthApi.call/withdraw, IosMedicationNotifier + MedicationNotificationBridge, IosQaPlatform, relay auth.ts session TTL,
  DebugLaunch.swift.
```

### Prior findings

| Finding | Result | Evidence |
|---|---|---|
| R5-1 (P3) erase while the phase scope is live | FIXED | `PhasedDeviceData.eraseAll` (`PhasedDeviceData.kt:28-36`): `opened.await()` → `stopScreens()` (phase = `Opening`, returns the old phase scope, `App.kt:117-121`) → `cancelAndJoin()` of that scope's SupervisorJob → `erase` → `rebuild` in `finally` (also after a failed erase). Every screen writer runs on the phase scope: `QaViewModel` ask/answer and `saveTurn` (`QaViewModel.kt:101,160,234`), `ConditionsViewModel.load/toggle` (`:50,65`), `QaHistoryViewModel` retention/deletes, `MedicationFlowViewModel` (`:119,263,281`), and now `AlarmUpkeep` (`App.kt:165-172`, `DisposableEffect` + `phaseScope.launch`, previously the composition's `LaunchedEffect`). No `rememberCoroutineScope`/`LaunchedEffect` writer elsewhere in commonMain. A store write inside `withContext(Dispatchers.IO)` finishes before the join returns, so it lands before the erase; writes not yet started are cancelled. No self-join: `eraseAll` runs on `authScope` (separate `SupervisorJob`, not a child of the phase scope); `join` suspends on Main, no blocking. `opened.complete` runs right after `phase = running(…)` in the same Main coroutine without a suspension point, so a waiter always sees the Running phase; `available()` = completed and non-null (Unavailable → false, `eraseAll` throws before touching the screens). Residual (not part of R5-1, which named screen writers): `MedicationNotificationBridge.handleResponse` (`IosMedicationNotifier.kt:184`) records a 복용함/건너뜀 action on its own process scope; an action tapped during the erase could land after it (window: seconds, and R5-2 now removes delivered notifications). |
| R5-2 (P3) delivered notifications stay | FIXED | New step `delivered_notifications` (`DeviceDataEraser.kt:40`) after `notifications`; iOS `removeDelivered` (`IosMedicationNotifier.kt:92-99`) filters `getDeliveredNotifications` identifiers by `NotificationPlanner.PREFIX` (`"carefull."`) and removes only those; failure reported by step name, the other steps still run (`aFailedDeliveredNotificationRemovalIsReportedAndTheRestStillRuns`). Real Notification Center behaviour not exercised (no automated test, built only). |
| R5-3 (P3) withdrawal not durable | FIXED, with P3 R6-1 | Flag placement (`AuthViewModel.kt:263-305`): `mark()` after the token check and right before `DELETE /v1/me`; success → erase → `store.clear()` → `clear()` only if erased; `AuthException` (NETWORK/SERVER/PROTOCOL/401) → `clear()`; cancellation → flag kept (retried at start). `AuthApi.call` maps every non-cancellation failure to `AuthException`, so no other throw leaves `busy` stuck with the flag set. `restore()` checks the flag before anything else (`:95-99`); `resumeWithdrawal` (`:133-156`) retries DELETE when a session is stored, then erase, `store.clear()`, `clear()` only if erased; messages per case. `login()` (`:194-202`): flag set → erase first; failure → stays on login with `WithdrawalResumeDeviceDataLeft`, no Kakao call, so no new session can be stored next to the flag (the flag is only ever marked in `confirmWithdraw`, which needs SignedIn). Erasing at login can only remove data left by the withdrawing user (single-user device store), which is the intent. `sessionRejected` cannot interfere: it only acts in SignedIn, and resume runs from Checking. Restore waits for the store (`opened`) while the gate shows "확인하는 중이에요…". `UserDefaultsPendingWithdrawal`: boolean only, `synchronize()` after each write, `carefull.auth.withdrawal_pending[.<namespace>]`; fake session uses the in-memory flag. See R6-1 for an over-claiming message. |
| R5-4 (P3 nit) fake session in Release | FIXED | `fake = fakeSession && Platform.isDebugBinary` (`MainViewController.kt:57`); token `NSUUID().UUIDString()` at run time; backend an anonymous `object : AuthBackend` throwing NETWORK; Q&A `sessionToken` → null when fake, so neither the fake token nor any session reaches the relay. Release scan (qa.md attempt 6): `debug-ui-test-session`, `UnreachableAuthBackend`, `unreachableAuthBackend`, `CAREFULL_TEST_SESSION` absent. Debug UI tests with the fake session pass, so `isDebugBinary` is true in the Debug framework. |

### Findings

No P0/P1/P2.

```text
P3 R6-1 composeApp/src/commonMain/kotlin/carefull/auth/AuthViewModel.kt:134-141 — resumeWithdrawal takes "no stored
  session" and "DELETE retry answered 401" as proof that the server deleted the account, and then shows
  WithdrawalResumed ("서버의 계정·동의 기록과 이 기기의 기록을 모두 지웠어요"). Both can be false:
  (a) first resume with a session: DELETE retry fails (NETWORK/SERVER) and the erase fails → store.clear() at :146
      removes the session but the flag stays; the next start has no session → serverConfirmed = true → if the erase
      now works the user is told the server records were deleted, although no DELETE ever succeeded;
  (b) the stored session expired on the relay (SESSION_TTL_MS 90 days) before the retry → 401 means "unknown session",
      not "account deleted";
  (c) (noted in round6.md) a 401 elsewhere clears the session while DELETE is in flight, then the app is killed.
  Device data is still erased correctly in every case; only the server claim is wrong, and the user is not told to
  log in and withdraw again. Fix: keep the session (or a second persisted state "server deleted") until the DELETE is
  confirmed — e.g. store.clear() in resumeWithdrawal only when serverConfirmed, or persist mark(serverDeleted=true)
  after a 2xx DELETE and treat flag-without-that-state as unconfirmed; treat 401 on the retry as unconfirmed unless
  the session is unexpired. Add a test for the (a) sequence (two starts).
P3 R6-2 composeApp/src/commonMain/kotlin/carefull/app/App.kt:97,124 — the erase does not reset the in-memory
  RegisteredConditions owned by the reused platformOnce QaPlatform; the rebuilt phase relies on
  ConditionsViewModel.load() (QaFeature.kt:53) to overwrite registered.codes from the now empty store. If that load
  fails (store error), the previous user's condition codes stay in memory and are sent as userConditions with the next
  user's questions. Narrow (needs a failing load after a withdrawal) and only a condition code ("hypertension");
  existed in round 5 too. Fix: clear registered.codes in the erase/rebuild path (or before load).
```

Test quality: the new tests fail on the old behaviour — `PhasedDeviceDataTest` would see "late write" after "erase" and a
non-empty store if the scope were cancelled after the erase; `DeviceDataEraserTest` asserts `removeDelivered` once and
the step name; the `AuthViewModelTest` cases assert the exact `mark/withdraw/erase/clear` order, resume after a cancelled
job, 401/NETWORK/SERVER resume messages and login-erases-first. Gaps (not defects): the App.kt wiring itself (that
`stopScreens` returns the running phase's scope, that `AlarmUpkeep` is on it) has no automated test;
`UserDefaultsPendingWithdrawal` is tested in-process only (no real app kill on the Simulator); delivered-notification
removal is not run against a real Notification Center; no two-start test for R6-1 (a).

### Acceptance (delta)

| AC | Status | Evidence |
|---|---|---|
| AC-A06 withdrawal (amended) | DONE (unit, Simulator failure path) / success path UNVERIFIED on screen | AuthViewModelTest 17; UI test `testWithdrawConfirmation…OfflineDeletesNothing` |
| AC-A08 device erase on withdrawal | DONE (unit + code); R5-1…R5-3 fixed; P3 R6-1 (message), R6-2 (in-memory codes) | PhasedDeviceDataTest 4, DeviceDataEraserTest 3, AuthViewModelTest, UserDefaultsPendingWithdrawalTest 2; manual resume probe (qa.md attempt 6) |
| AC-A09 gate, offline start, later 401 | DONE (unit, Simulator consent→login) | unchanged tests pass; `testConsentThenNextShowsKakaoLoginScreen` |
| AC-A01…A05, A07 | unchanged, tests still pass | qa.md attempt 6 |
| AC-R01…R08 | unchanged (no relay diff), tests pass | relay npm test |

### Verdict

Status: PASS (with P3 follow-ups) — R5-1…R5-4 are fixed and verified; no P0–P2. R6-1 (a resumed withdrawal can claim
a server deletion that was never confirmed) and R6-2 are P3 and do not block this stage; R6-1 should be fixed before
the withdrawal flow is used by participants because it is user-facing text about deletion. W-4 (`ios-symbols`) stays
open. Limitation: reviewer and implementer are the same provider/model family (Claude), so this is not a
cross-model independent review; it was done in a fresh context by an agent that did not write the code. No review
result is deployment or participant-release approval.

## Delta review — attempt 7 (Implementation round 7, candidate b349ec3 on kakao-auth-followup)

```text
Task / Stage / Attempt: carefull-kakao-auth-2026-12-04 / Code Review / 7 (delta: fixes for R6-1, R6-2, residual note)
Role: independent reviewer (Claude subagent started by the coordinator session_01WYcL1HNyu8Xty2RA9GLzhf; did not write
  b349ec3). Same provider/model family as the implementer — limitation recorded below.
  AGENTS.md gpt-6.1-terra/high not used (현 2026-12-04 06:59: Claude implements, an agent that did not write it reviews).
Base / Candidate: c7b4251 .. b349ec3 (code + round7.md in one commit), worktree /Users/user/Desktop/harness/carefull-auth,
  branch kakao-auth-followup. git status clean before; no source/test/config changed by the reviewer, nothing pushed
  or deployed, no remote wrangler/D1 command, Secrets.xcconfig not read.
Read: full diff (13 files), round7.md (notes only, not evidence), review attempt 6; AuthViewModel (restore, resume,
  login, confirmWithdraw, texts), AuthApi.call/withdraw, App.kt (platformOnce, authScope, PhasedDeviceData wiring),
  QaFeature/QaPlatform, RegisteredConditions, CloudTextToSpeech.stop, IosAudioCapture.stop, RelayConfig,
  MedicationSignals, QaViewModel state, MainViewController (flag namespace), iOSApp.swift/ContentView.swift
  (DebugLaunch.namespace), MedicationNotificationBridge.
```

### Prior findings

| Finding | Result | Evidence |
|---|---|---|
| R6-1 (P3) resumed withdrawal over-claims the server deletion | FIXED | Three states (`PendingWithdrawal.kt:11-39`; iOS integer: absent/0 = none, 1 = started, 2 = confirmed, `UserDefaultsPendingWithdrawal.kt:19-34`, `setInteger` + `synchronize()` on every write, `removeObjectForKey` + `synchronize()` on clear). The only writer of `markServerConfirmed` is a returned (2xx, `deleted:true`) `backend.withdraw`: `confirmWithdraw` `AuthViewModel.kt:283` and the resume retry `:145`. Transitions checked: confirmWithdraw success → started → confirmed → erase → clear (erase failure keeps confirmed, session cleared → next start: confirmed, no retry, `WithdrawalResumed` — true, DELETE did succeed); NETWORK/SERVER/PROTOCOL/401 → `clear()` (nothing erased, unchanged); cancelled during DELETE → started + session kept → next start retries; cancelled after `:283` (during erase) → confirmed + session kept → next start skips the retry, erases, `WithdrawalResumed`. `resumeWithdrawal` (`:133-158`): stored confirmed → no retry; started + session → one retry, success → confirmed persisted before the erase, 401/NETWORK/SERVER → unconfirmed (all `Exception`, `AuthApi.call` wraps every non-cancellation failure); started + no session → unconfirmed; erase failure → flag kept with its state, `WithdrawalResumeDeviceDataLeft` (no server claim). The round-6 case (a) — failed retry + failed erase, then a start without a session — now ends in `WithdrawalResumedServerUnconfirmed` (test `aFailedRetryAndAFailedEraseNeverTurnIntoAServerDeletionClaimAtTheStartAfter`). `login()` with the flag set (`:196-204`) erases first and clears; it is reachable only from NeedsLogin, after the resume notice was shown. No path shows `WithdrawalResumed`/`Withdrawn*` without a successful DELETE in this or an earlier run. Round-6 boolean `true` → `integerForKey` 1 → started/unconfirmed (iOS test). Texts (`:340-344`): Resumed = server+device deleted (only when confirmed); ServerUnconfirmed = device deleted, server not confirmed, log in and withdraw again; DeviceDataLeft = no server claim. Simulator probe confirms states 1, 2 and a round-6 boolean (qa.md attempt 7). |
| R6-2 (P3) in-memory conditions survive the erase | FIXED | `QaPlatform.forgetUser()` (`QaFeature.kt:42-46`): `conditions.codes = emptySet()`, `tts.stop()`, `capture.stop()`. `PhasedDeviceData.eraseAll` (`PhasedDeviceData.kt:30-40`): `opened.await` → stopScreens → `cancelAndJoin` → `forgetMemory()` (inside `try`) → erase → `rebuild` in `finally`; so it runs after the join, before the erase, and also when the erase then fails (test order `opening, late write, forget, erase, rebuild`; failed erase `forget, rebuild`). An Unavailable store throws before any step. `App.kt:123` touches the platform only if `platformOnce.isInitialized()`; `lazy(NONE)` and all callers on Main. Thread: `eraseAll` runs on `authScope` (`Dispatchers.Main`, `App.kt:108`) and resumes on Main after `await`/`join`, so `CloudTextToSpeech.stop()` (main-only) is called on Main. A failed reload after the rebuild leaves codes empty; a failed erase rebuilds with the old store, but the user is then at NeedsConsent with the flag set and `login()` erases (forget again) before any new session. Other per-user state checked: `QaViewModel` turns/readout/pending audio, `ConditionsViewModel`, `QaHistoryViewModel` live in the phase (rebuilt); `RelayConfig.sessionWasRejected` is an auth flag, not user data; `MedicationSignals` holds only Unit signals; `IosQaPlatform.bundleSha`, rules, network monitor are not per-user; `CloudTextToSpeech` prefetches are cancelled by `stop()`. Nothing else of the previous user found in memory after the erase. |
| Residual (round 6): 복용함/건너뜀 action during the erase | ADDRESSED (documented window) | `MedicationNotificationBridge.handleResponse` checks `withdrawalBlocksActions(namespace)` before the launch (`IosMedicationNotifier.kt:185-189`, `completion()` then return) and `record` checks again after the store opened (`:211-216`, lease released in `finally`). Namespace: Swift passes `DebugLaunch.namespace` to `handleResponse` (`iOSApp.swift:38`) and to `MainViewController` (`ContentView.swift:7`), which builds `UserDefaultsPendingWithdrawal(namespace)` (`MainViewController.kt:62`); Release → nil → production key on both sides. Completion: every return path calls it (non-dose branch, blocked branch, launched branch in `finally`). The flag is set before DELETE and cleared only after the erase or on a server failure (nothing erased), so the remaining window is an action whose second check ran before `mark()` and whose write is still running when the erase starts (after the DELETE round-trip) — the KDoc's "one store write" is honest. Fake-session builds use the in-memory flag, so the bridge never sees a fake withdrawal (documented). While a failed erase keeps the flag, dose actions are ignored; the user is signed out then and `login()` erases first, so this is the intended behaviour. |

### Findings

No P0/P1/P2.

```text
P3 R7-1 composeApp/src/iosTest/kotlin/carefull/platform/MedicationNotificationBridgeWithdrawalTest.kt:19-36 — test gap,
  not a defect: only the pre-launch check (IosMedicationNotifier.kt:185) is exercised; the second check after the store
  opened (IosMedicationNotifier.kt:213, a withdrawal started while the store was opening) has no test, and the App.kt
  wiring of forgetMemory (App.kt:123) is only covered indirectly. Optional: a seam to start the flag between
  lease.get() and the check, or a hosted test.
```

Test quality: the new/changed tests fail on round-6 behaviour, not only on compilation — round 6 showed `WithdrawalResumed`
for 401 and for "flag without session" (both now asserted as `WithdrawalResumedServerUnconfirmed`), never recorded
`confirmed` (asserted in the success order and after an erase failure), always retried when a session was stored
(`anAppStoppedAfterASuccessfulDeleteDoesNotRetry…` asserts no `withdraw:` call), and its PhasedDeviceData had no
`forget` step; on round-6 code the bridge would launch a write and not complete synchronously. The two-start R6-1 (a)
test asked for in attempt 6 exists. Weak spot: `assertFalse(pending.isServerConfirmed())` after a completed resume
(`AuthViewModelTest.kt:348, the success case of the resume test`) is true for any cleared flag. Gaps (not defects): R7-1; no real app kill on the Simulator
between DELETE and erase (state 2 covered by the manual probe with a pre-written value).

### Acceptance (delta)

| AC | Status | Evidence |
|---|---|---|
| AC-A06 withdrawal (amended) | DONE (unit, Simulator failure path) / success path UNVERIFIED on screen | AuthViewModelTest 19; UI test `testWithdrawConfirmation…OfflineDeletesNothing` |
| AC-A08 device erase on withdrawal | DONE (unit + code + manual probe); R6-1, R6-2 fixed; P3 R7-1 test gap | AuthViewModelTest, PhasedDeviceDataTest 4, QaPlatformForgetUserTest 1, UserDefaultsPendingWithdrawalTest 3, MedicationNotificationBridgeWithdrawalTest 1; probes in qa.md attempt 7 |
| AC-A09 gate, offline start, later 401 | DONE (unit, Simulator consent→login) | unchanged tests pass; `testConsentThenNextShowsKakaoLoginScreen` |
| AC-A01…A05, A07 | unchanged, tests still pass | qa.md attempt 7 |
| AC-R01…R08 | unchanged (no relay diff), tests pass | relay npm test |

### Verdict

Status: PASS — R6-1 and R6-2 are fixed and the round-6 residual note is addressed with an honestly documented
window; no P0–P3 defect; one P3 test-gap note (R7-1) that does not block. W-4 (`ios-symbols`) stays open.
Limitation: reviewer and implementer are the same provider/model family (Claude), so this is not a cross-model
independent review; it was done in a fresh context by an agent that did not write the code. No review result is
deployment or participant-release approval.
