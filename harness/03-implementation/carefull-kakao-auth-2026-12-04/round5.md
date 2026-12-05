# carefull-kakao-auth-2026-12-04 — Implementation 수정 라운드 5 (리뷰 attempt 4 W-1…W-6)

```text
Task / Stage / Attempt: carefull-kakao-auth-2026-12-04 / Implementation (fix round) / 5
Role: implementer (Claude, Remote Control session on 현's Mac, started by the project coordinator session
  session_01WYcL1HNyu8Xty2RA9GLzhf). Deviation from AGENTS.md (carefull_implementation, gpt-6.1-terra/medium): not
  used — Claude implements per 현's 2026-12-04 06:59 decision; an independent session reviews and QAs. The Self-Check
  below is not an independent review.
Inputs: review attempt 4 (faeb4bd, NEEDS_CHANGES: W-1 P2, W-2…W-6 P3), coordinator brief 2026-12-05 13:04Z.
Review base / Candidate: faeb4bd .. 183d960 (branch kakao-auth-wire, worktree /Users/user/Desktop/harness/carefull-auth).
  Not pushed, not deployed, no remote wrangler/D1 command. Secrets.xcconfig is git-ignored and not committed.
Status: READY_FOR_REVIEW
```

## Changes (183d960)

| Item | Files | Change |
|---|---|---|
| W-1 (P2) 탈퇴 = 기기 삭제 | `auth/DeviceData.kt` (new), `auth/AuthViewModel.kt`, `auth/AuthScreens.kt`, `app/DeviceDataEraser.kt` (new), `app/App.kt`, `MainViewController.kt` | `AuthViewModel` takes a `DeviceData` port. `confirmWithdraw`: `available()` false → no server call, message "기기 저장소를 열 수 없어 탈퇴하지 못했어요"; else `DELETE /v1/me` → `eraseAll()` → Keychain session cleared → consent. Server failure or 401 → nothing erased on the device. Erase failure after the server deleted the account → session cleared, message says device records are left ("앱을 삭제하면 모두 지워져요"). `DeviceDataEraser`: medication delete-all (same command as the medication screen; generation re-read, up to 3 tries), `notifier.replaceAll(empty)`, Q&A `deleteAllTurns`, `clearProfile`, `setConditions(empty)`; every step runs, failures reported at the end with step names only. `App.kt` implements the port over the opened store and then cancels the phase's coroutine scope and builds fresh view models (QaPlatform reused), so no previous user's records stay in memory. Confirmation text (`WITHDRAW_CONFIRM_TEXT`): 서버: 계정·동의 기록 / 이 기기: 질병 정보, 복약 일정·기록, 질문과 답변 기록, 복약 알림 / 카카오 연결도 끊어요. Result messages updated to say server + device. |
| W-2 gate + offline start | `scope.md`, `design.md`, `AuthViewModelTest.kt` | Whole-app gate kept and recorded as in scope (project decision 2026-12-04, MVP §6.1-1/§7; AC-A08, AC-A09 added; consequences listed). No code change needed: `restore()` already switches to SignedIn from the Keychain before `/v1/me`. New test: `/v1/me` never answers → SignedIn with nickname; a later chat/speech 401 → consent with "다시 로그인해 주세요". Expired (90-day) session still requires a network login (AC-A03 unchanged). |
| W-3 allow-list | `scripts/check-network-capability.sh`, `scripts/test_check_network_sources.sh` (new) | IosNetworkMonitor lines: tokens `nw_path_monitor_*`, `nw_path_get_status`, `nw_path_status_*`, `NWPathMonitor` are removed and the rest is checked against the full pattern again. `auth_allowed` limited to `carefull/auth/AuthApi.kt` and `AuthApiTest.kt` Ktor imports. Probe script: 12 cases on scratch copies of the sources with a Gradle stub. |
| W-4 | — | Not touched (pre-existing `ios-symbols` FAIL: Kakao SDK/Alamofire and IosNetworkMonitor imports in the app image). Still open before release evidence. |
| W-5 notices | `docs/third-party-notices.md`, `docs/third-party/kakao-ios-sdk-2.30.0-notice.html` (byte copy, SHA-256 `340b9794…f18d83`), `docs/third-party/kakao-ios-sdk-2.30.0-levantAJ-MIT.txt` | Kakao SDK `notice.html` (Alamofire MIT + Apple MIT License text) and the levantAJ MIT notice from `KakaoSDKCommon/common/extension/{Encoding,Decoding}Container+AnyCollection.swift` (identical headers) kept; redistribution note lists all four texts; no in-app license screen yet. |
| W-6 UI test seams | `KeychainSessionStore.kt` (`forNamespace`), `MainViewController.kt` (`fakeSession`), `iosApp/iosApp/{DebugLaunch,ContentView}.swift`, `iosAppTests/EncryptedStoreHostedTests.swift`, `iosAppUITests/CarefullFlowUITests.swift` | Session Keychain item namespaced by the debug `-CAREFULL_NAMESPACE` (Release passes null → unchanged service). `-CAREFULL_TEST_SESSION 1` (Swift `#if DEBUG` only; Release passes false): seeded in-memory session, account backend that always fails as offline, Q&A sends the install token (never the fake session). UI tests: `makeApp(login:)` — `.off` (`-CAREFULL_RELAY_URL ""`) default for medication tests, `.fakeSession` for Q&A tests, `.gate` (`https://relay.invalid`, never contacted). New: `testConsentThenNextShowsKakaoLoginScreen`, `testWithdrawConfirmationListsWhatIsDeletedAndOfflineDeletesNothing`. Hosted tests pass the new `fakeSession: false` (Swift sees no Kotlin defaults). |

Tests added: `DeviceDataEraserTest` (2), `AuthViewModelTest` +5 (`withdrawalErasesDeviceDataOnlyAfterTheServerDeletedTheAccount`,
`withdrawalWhenTheDeviceCouldNotBeErasedSaysSo`, `withdrawalIsNotStartedWhileTheDeviceStoreIsClosed`,
`confirmationNamesWhatIsDeletedWhere`, `aStoredSessionOpensTheAppWithoutNetworkAndALater401SignsOut`) and erase-not-called
assertions in the existing failure/401 withdrawal test.

## Self-Check (candidate 183d960)

| Check | Command | Result |
|---|---|---|
| Relay tests | `cd relay && npm test` | exit 0: 123 tests, 121 pass, 0 fail, 2 skipped (bge-m3 eval cache missing; pre-existing) |
| Kotlin iOS tests | `./gradlew :composeApp:iosX64Test` | BUILD SUCCESSFUL; test-results XML: 418 tests, 0 failures, 0 errors, 0 skipped |
| Network sources | `scripts/check-network-capability.sh sources` | PASS (68 allowed hits, no host literal, Android classpath Ktor/OkHttp only) |
| Allow-list probes | `scripts/test_check_network_sources.sh` | 12/12 as expected (nw_browser/nw_connection/nw_ws/nw_resolver/NSURLSession in IosNetworkMonitor → FAIL; nw_path_monitor elsewhere → FAIL; Ktor import in AuthViewModel or non-import Ktor use in AuthApi → FAIL; allowed path-status tokens and AuthApi imports → PASS) |
| Debug simulator build | `xcodebuild build-for-testing … -configuration Debug -destination 'platform=iOS Simulator,id=D381E8EA-…' -derivedDataPath build/ios-derived` | `** TEST BUILD SUCCEEDED **` (first attempt failed: hosted tests missing the new `fakeSession` argument; fixed) |
| Hosted unit tests (Simulator, iPhone 17 iOS 26.5) | full scheme run | EncryptedStore/KeychainBackup tests all passed. `NetworkControlHostedTests` failed by design ("run only by scripts/ios_ac05_session.py"). |
| UI tests (same Simulator) | `-only-testing` the 4 auth/Q&A tests | `testConsentThenNextShowsKakaoLoginScreen` PASS (after adding a wait for the swipe to settle before tapping 다음 — test defect), `testWithdrawConfirmationListsWhatIsDeletedAndOfflineDeletesNothing` PASS, `testQaAnswerIsReadAloudByCloudVoice` PASS (but see below), `testQaConditionsAndSymptomFollowUp` FAIL twice |
| `-CAREFULL_RELAY_URL ""` | `simctl launch … -CAREFULL_RELAY_URL ""` + screenshot | No consent screen, no 내 계정 tab: the empty argument does disable the gate |
| Whitespace | `git diff --check` | clean |

UI findings outside this change (not fixed here):
- The medication UI tests are stale since e473a77 (2026-12-02, already in base): they wait for the title "복약 시간 관리",
  but the screen now says "복약 알람" and the flow changed (기간 → 식사 → 알람). `testAfterMealFlowSavesScheduleAndRecordsResult`
  failed on that; the full suite run was stopped after it. They need rewriting for the new screen (separate task).
- The deployed relay answers `POST /v1/ask` with 404 (checked with curl using the build's relay host and install token;
  status only). So every Q&A answer in the Simulator is the fixed "지금은 답할 수 없어요": the symptom test fails, and the
  read-aloud test passes only because that fixed message is readable. The deployed Worker predates `/v1/ask`; not
  related to login. Deploying is out of scope here.

Not run: Android; real Kakao login (needs the user's Kakao account on a device); a withdrawal that succeeds against a
deployed relay with D1 (the kakao-auth relay is not deployed); the erase on the real SQLCipher store through the UI
(covered by `DeviceDataEraserTest` on the in-memory stores and by the existing delete-all on the SQL store).

## Acceptance

- AC-A06/AC-A08 (withdrawal + device erase, confirmation text): DONE in unit tests; UI: confirmation text and the
  offline-failure path DONE on the Simulator; the success path UNVERIFIED on screen (needs a deployed relay).
- AC-A09 (gate, offline start, later 401): DONE in unit tests; consent → 다음 → login screen DONE on the Simulator.
- AC-A03 unchanged (expired session → login).

## Remaining risks / notes for review

- Logout keeps the device records (only withdrawal erases them); a shared device keeps the previous user's records
  after logout. Not asked for; listed in scope.md.
- If the erase fails after the server deleted the account, there is no automatic retry; the user is told to delete
  the app.
- The fake-session seam's Kotlin code is in the Release framework but unreachable (Release Swift passes false), the
  same pattern as `namespace`/`faults`.
- W-4 (`ios-symbols`) still open.
