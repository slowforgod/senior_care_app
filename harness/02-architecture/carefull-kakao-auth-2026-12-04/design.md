# carefull-kakao-auth-2026-12-04 — Architecture (design)

```text
Task / Stage / Attempt: carefull-kakao-auth-2026-12-04 / Architecture / 1
Role: Claude (coding thread); records the relay design as implemented (ebd0159, bf554f4) and the planned app design.
Stage agents: N/A — 현 decided Claude codes and an independent review/QA runs at the end (2026-12-04 06:59).
Inputs: harness/01-planning/carefull-kakao-auth-2026-12-04/scope.md
```

## Relay (implemented)

Files: `relay/migrations/0001_users.sql`, `relay/src/auth.ts`, `relay/src/worker.ts` (`authenticate`,
`authConfigured`), `relay/src/speech.ts`, tests `relay/test/auth.test.ts` with `relay/test/fake-d1.ts` (node:sqlite).

Data (D1 binding `DB`, times in epoch ms):
- `users(id UUID PK, kakao_id UNIQUE, nickname, created_at, consent_version, consented_at)`
- `consents(user_id, item, version, agreed_at, PK(user_id,item,version))` — history per version
- `sessions(token_sha256 PK, user_id, created_at, expires_at)` + index on user_id

Flows:
- Login (actual order, updated after review 2026-12-04): IP rate limit (`AUTH_RATE_LIMITER`, sha256 of
  CF-Connecting-IP; malformed requests count too) → content-type → declared `Content-Length` > 4 KB → 400 before the
  body is read → strict body (also re-checks 4 KB) → consent check (all three items, 403) → consent version must be in
  the server's accepted list (`ACCEPTED_CONSENT_VERSIONS` var, default `["2026-12-04-draft"]` in `src/auth.ts`; else 403)
  → Kakao `access_token_info` (app_id) → `user/me` (same id; nickname from properties or kakao_account.profile) →
  ONE D1 batch (one transaction): user upsert (`ON CONFLICT(kakao_id)`, new id = UUID generated first), consents
  `INSERT OR IGNORE … SELECT id FROM users WHERE kakao_id = ?`, delete this user's expired sessions, insert new session
  (`… SELECT id FROM users WHERE kakao_id = ?`; sha256 of a random 32-byte base64url token). A failure anywhere in the
  batch stores nothing. Kakao 400/401 → 401; other Kakao errors, timeouts (10 s) → 502; D1 failure on any auth route → 503.
- `authenticate(request, env, now)`: a 43-char base64url bearer is looked up in `sessions` (expires_at > now) →
  `{userId, rateKey: sha256(userId)}`; else, only with `ALLOW_INSTALL_TOKEN="1"`, the legacy constant-time install-token
  check → `{userId: null, rateKey: tokenHash}`; else null. D1 errors throw; callers answer 503.
- `/v1/me` GET/DELETE and logout require a real session (install token never opens them).
- Withdrawal: one D1 batch deleting `USER_DATA_TABLES` rows then the user row; then Kakao unlink
  (`POST /v1/user/unlink`, `KakaoAK`, form `target_id_type=user_id&target_id=…`). Result `kakao_unlinked` = Kakao 2xx.
- Logging: unchanged `LogEntry` shape; the auth routes log status/latency/outcome and the Kakao HTTP status only.

Config: `PROPOSED-wrangler.diff` (D1 binding with placeholder id, `KAKAO_APP_ID`, `ALLOW_INSTALL_TOKEN="1"`,
`AUTH_RATE_LIMITER` 1004 10/60 s, `KAKAO_ADMIN_KEY` secret). Not applied.

Known merge point: the cloud-stt branch also refactors `authenticate()` in `relay/src/worker.ts`; cloud-stt merges first,
then kakao-auth rebases onto it.

## App (planned in this task)

Package `carefull.auth` (commonMain):
- `ConsentItem` (wire id, title, explanation) and `CONSENT_VERSION`.
- `AuthApi` on the existing Ktor relay client (`relayHttpClient()`): login, me, logout, withdraw; errors as
  `AuthException(reason)`.
- `SessionStore` interface + `StoredSession(token, expiresAtMs, nickname)`; `InMemorySessionStore` for tests.
- `KakaoLoginProvider` interface (`login(): KakaoLoginResult`).
- `AuthViewModel` (StateFlow): NeedsConsent → NeedsLogin → SignedIn; logout, withdraw, restore.
- Compose: `ConsentScreen`, `LoginScreen`, `AccountScreen`.
- `RelayConfig` gains a session-token provider; the chat and speech clients send the session token when present.
  A 401 from `/v1/chat` or `/v1/speech` for a request sent with the session token calls `onSessionRejected(token)`;
  iOS clears the Keychain session if it is still that token (`SessionStore.clearIfToken`). iOS `relayConfig` needs only
  the relay URL (install token optional).

Documented follow-ups (not in this fix round): expired sessions of other users are deleted only at that user's next
login or withdrawal (optional cron cleanup); when `AuthGate` is wired, create `AuthViewModel` with a Main-dispatcher
scope (`IosKakaoLoginProvider` checks the main thread).

iosMain: `KeychainSessionStore` (generic password, WhenUnlockedThisDeviceOnly, not synchronizable, JSON value),
`IosKakaoLoginProvider` bridging to Swift through a settable starter closure (null until the Kakao SDK is added →
`NotAvailable`).

Build changes (Kakao SDK SPM, URL scheme, LSApplicationQueriesSchemes, `KAKAO_NATIVE_APP_KEY` xcconfig, SDK init,
`handleOpenUrl`): proposed in `iosApp/PROPOSED-kakao-sdk.diff` against `scripts/gen-ios-project.rb`; not applied.

## App wiring decisions (2026-12-05, Implementation round 5)

- Login gate: `App.kt` puts `AuthGate` in front of the whole app whenever the platform wires login (iOS with a relay
  URL); decision and consequences in scope.md "Scope changes". `AuthViewModel.restore()` switches to `SignedIn` from
  the Keychain before `/v1/me` is called, so an offline start opens the main screens; `/v1/me` 401 or a chat/speech
  401 (`SessionRejections`) returns to consent.
- Withdrawal: `AuthViewModel` gets a `DeviceData` port (`available()`, `eraseAll()`). Order: `available()` check →
  `DELETE /v1/me` → `eraseAll()` → clear Keychain session → consent screen. Server failure/401 → no erase. Erase
  failure after the server deleted the account → session cleared anyway, message says device records are left.
  `App.kt` implements the port with `DeviceDataEraser` (medication delete-all with generation retry, notifier
  `replaceAll(empty)`, Q&A `deleteAllTurns` + `clearProfile` + `setConditions(empty)`; every step runs, failures
  reported at the end), then cancels the running phase's coroutine scope and composes fresh view models over the
  store, so no previous user's records stay in memory.
- Debug seams (iOS, Swift `#if DEBUG` only): the session Keychain item is namespaced by `-CAREFULL_NAMESPACE`;
  `-CAREFULL_TEST_SESSION 1` starts on a seeded in-memory session with an account backend that always fails as
  offline, and Q&A sends the install token instead of the fake session. Release passes null/false.

## Test strategy

Relay: node:test with fake Kakao + node:sqlite D1 (AC-R01…R08). App: commonTest with Ktor MockEngine for `AuthApi`
and the bearer header, fakes for `SessionStore`/`KakaoLoginProvider` for the view model (AC-A01…A07; Keychain and
the Kakao SDK need the Simulator/device in QA).
