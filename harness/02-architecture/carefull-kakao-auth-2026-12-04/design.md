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
- Login: strict body → consent check (403) → IP rate limit (`AUTH_RATE_LIMITER`, sha256 of CF-Connecting-IP) →
  Kakao `access_token_info` (app_id) → `user/me` (same id; nickname from properties or kakao_account.profile) →
  upsert user (`ON CONFLICT(kakao_id) … RETURNING id`) → batch: consents `INSERT OR IGNORE`, delete this user's expired
  sessions, insert new session (sha256 of a random 32-byte base64url token). Kakao 400/401 → 401; other Kakao errors,
  timeouts (10 s) → 502.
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

iosMain: `KeychainSessionStore` (generic password, WhenUnlockedThisDeviceOnly, not synchronizable, JSON value),
`IosKakaoLoginProvider` bridging to Swift through a settable starter closure (null until the Kakao SDK is added →
`NotAvailable`).

Build changes (Kakao SDK SPM, URL scheme, LSApplicationQueriesSchemes, `KAKAO_NATIVE_APP_KEY` xcconfig, SDK init,
`handleOpenUrl`): proposed in `iosApp/PROPOSED-kakao-sdk.diff` against `scripts/gen-ios-project.rb`; not applied.

## Test strategy

Relay: node:test with fake Kakao + node:sqlite D1 (AC-R01…R08). App: commonTest with Ktor MockEngine for `AuthApi`
and the bearer header, fakes for `SessionStore`/`KakaoLoginProvider` for the view model (AC-A01…A07; Keychain and
the Kakao SDK need the Simulator/device in QA).
