# carefull-kakao-auth-2026-12-04 — Planning (scope)

```text
Task / Stage / Attempt: carefull-kakao-auth-2026-12-04 / Planning / 1
Role / Parent agent / Assigned agent: Claude (coding thread) — written after the fact for the relay part, before the app part
Requested model + effort / Effective model + effort / Evidence: AGENTS.md gpt-6.1-sol/high not used. 현 decided 2026-12-04 06:59
  (decision card): Claude writes the code, an independent review/QA runs at the end. Stage agents: N/A (deviation recorded).
Stage guide / Approved decisions: MVP-요구사항.md §6.1, §6.9.1, §7.1 (2026-12-04 Kakao login + cloud), spec §0a,
  research/연구윤리-및-동의-절차.md §3.1, §4, §5
Branch / worktree: kakao-auth in /Users/user/Desktop/harness/carefull-auth (base 9b6d443)
```

## In scope

Relay (Cloudflare Worker, `relay/`):
- D1 accounts (`users`, `consents`, `sessions`), Kakao token verification, our own session token, per-user rate limits.
- `/v1/auth/kakao`, `/v1/me` (GET, DELETE), `/v1/auth/logout`; one `authenticate()` for `/v1/chat`, `/v1/speech`
  (and later `/v1/transcribe` from the cloud-stt branch).

App (Compose Multiplatform, iOS first):
- Consent screen (three required items), login screen with a Kakao button, session kept in the Keychain, the relay
  transport sending the session token, logout and withdrawal.

## Out of scope (this task)

- Deploying, creating the D1 database, changing `relay/wrangler.toml` (proposal only, until 현 says so).
- Kakao SDK in the Xcode project, Info.plist, xcconfig (proposal `iosApp/PROPOSED-kakao-sdk.diff` only).
- Participant code and its mapping table (MVP §6.1, later task). Encryption of server health data (comes with the
  conversation and medication tables). Server storage of conversations, medication records, conditions.
- Guardian/child features (rolled back 2026-12-04). Sign in with Apple (MVP §11-8). Android Kakao login.
- ~~Gating the whole app behind login~~ — moved into scope, see "Scope changes" below.

## Acceptance criteria

Relay
- **AC-R01 login** — Given a valid Kakao access token of our app and all three consents, `POST /v1/auth/kakao` verifies
  it with Kakao `access_token_info` (app_id == `KAKAO_APP_ID`) and `user/me` (same id), creates or updates the user and
  returns `{session_token, expires_at, user:{nickname}}` with a 90-day expiry. Only the Kakao member number and nickname
  are stored.
- **AC-R02 bad Kakao token** — Wrong app_id, a different user id, or a token Kakao rejects → 401 `unauthorized`, nothing
  stored. Kakao unavailable → 502 `upstream_error`.
- **AC-R03 consents** — Any of `account`, `health_data_server_storage`, `external_ai_overseas_transfer` missing → 403
  `consent_required` before any Kakao call. Unknown items or extra body keys → 400. Each agreed item is stored with its
  version and time; `GET /v1/me` returns them.
- **AC-R04 session** — Only sha256 of the session token is stored. `/v1/chat` and `/v1/speech` accept a live session;
  expired/unknown → 401; D1 failure → 503 (not 401). The legacy install token works only when `ALLOW_INSTALL_TOKEN=1`.
- **AC-R05 logout** — `POST /v1/auth/logout` deletes only the current session.
- **AC-R06 withdrawal** — `DELETE /v1/me` deletes the user's rows in every per-user table (`USER_DATA_TABLES`) and the
  user row, leaves other users untouched, then calls Kakao unlink with `KakaoAK <admin key>`. Without the key the data is
  still deleted and the answer is `kakao_unlinked:false`. No retry.
- **AC-R07 rate limits** — Chat/speech limits keyed by sha256(user id). Login limited per client IP (sha256 of
  `CF-Connecting-IP`, 10/min, 429 before any Kakao call).
- **AC-R08 no logging** — Log entries carry only status, latency, outcome, credits, upstream status: never the Kakao
  token, session token, admin key, Kakao member number, user id, nickname or IP. No identifiers go to OpenAI/ElevenLabs.

App
- **AC-A01 consent screen** — Shows the three required items, each with a short Korean explanation (what, where, how
  long, foreign transfer), each separately checkable. "다음" is enabled only when all three are checked.
- **AC-A02 login** — The Kakao button runs the platform Kakao login; the Kakao access token goes only to
  `/v1/auth/kakao` with the consent version and items. Success → signed in with the nickname shown. Cancel, Kakao
  failure, network failure, 403, 429 each show a plain Korean message and keep the user on the screen. Where the Kakao SDK
  is not installed yet, the button reports that login is not available (no crash).
- **AC-A03 session storage** — The session (token, expiry, nickname) is kept only in the Keychain
  (`WhenUnlockedThisDeviceOnly`, not synchronizable), never in the app database, logs or UserDefaults. On start an
  unexpired session is restored; an expired one is cleared and the user is asked to log in again.
- **AC-A04 bearer header** — When a session exists, `/v1/chat` and `/v1/speech` requests send
  `Authorization: Bearer <session token>`; otherwise the install token (until login ships). With neither, no request is
  made.
- **AC-A05 logout** — Logout calls `/v1/auth/logout` and clears the local session even if the call fails.
- **AC-A06 withdrawal** — Withdrawal asks for confirmation, calls `DELETE /v1/me`, clears the local session on success
  (or on 401) and returns to the consent screen; on network failure the session is kept and an error is shown.
  Amended 2026-12-05 (see Scope changes): after `DELETE /v1/me` succeeds the device records are erased too.
- **AC-A08 device erase on withdrawal** (2026-12-05) — The confirmation says exactly what is deleted: server: 계정·동의
  기록; this device: 질병 정보, 복약 일정·기록, 질문과 답변 기록, 복약 알림; and that the Kakao connection is cut. Only
  after `DELETE /v1/me` succeeds: the encrypted local store's medication schedule/doses/alarms, Q&A history and profile,
  registered conditions are deleted, every pending dose notification is removed, the Keychain session is cleared, and
  the app returns to the consent screen with no previous user's records in memory. A failed server call (or 401)
  deletes nothing on the device. When the device store is not open, withdrawal is not started.
- **AC-A09 login gate, offline start** (2026-12-05) — With login wired (iOS with a relay) the whole app is behind
  consent + login. A stored unexpired session opens the main screens without waiting for the network; only the first
  login needs network. A later relay 401 (`/v1/me` on restore, or chat/speech/transcribe) clears the session and
  returns to the consent screen with "다시 로그인해 주세요".
- **AC-A07 401 handling** — A 401 from `/v1/me` on restore clears the local session.

## Scope changes (2026-12-05, review attempt 4 W-1/W-2, Implementation round 5)

- **Whole-app login gate: in scope.** Project decision 2026-12-04 (MVP §6.1-1, §7 가입 동의: "필수 미동의 시 앱을 쓸
  수 없다"; no consent = no app use), recorded here at the coordinator's instruction of 2026-12-05. Consequences
  accepted: first launch needs network; a session past its 90-day expiry (cleared locally, AC-A03) needs network to log
  in again, even for the medication screens; while signed out `AlarmUpkeep` does not run, but already scheduled
  notifications keep firing. An unexpired stored session opens the app offline (AC-A09).
- **Withdrawal erases the device records too** (MVP §6.9.1 "기기와 서버 양쪽에서 … 함께 삭제", §7.1 "탈퇴 시 …
  즉시 삭제"): AC-A08. Logout keeps the device records (shared-device logout is not handled; follow-up if needed).

## Open questions (for 현)

1. When to switch `ALLOW_INSTALL_TOKEN` to "0" (the app gate is decided above; the relay still accepts the install
   token for builds without login).
2. Consent wording is a draft (`CONSENT_VERSION = "2026-12-04-draft"`) until the institution approves the text.
3. Kakao native app key and admin key: 현 needs to create the Kakao Developers app.
