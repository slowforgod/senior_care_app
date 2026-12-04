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
