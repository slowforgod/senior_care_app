# carefull-kakao-auth-2026-12-04 — Implementation 수정 라운드 7 (리뷰 라운드 6 R6-1, R6-2, 알림 액션 residual)

```text
Task / Stage / Attempt: carefull-kakao-auth-2026-12-04 / Implementation (fix round) / 7
Role: implementer (Claude, Remote Control session on 현's Mac, started by the project coordinator session
  session_01WYcL1HNyu8Xty2RA9GLzhf). Deviation from AGENTS.md (carefull_implementation, gpt-6.1-terra/medium): not
  used — Claude implements per 현's 2026-12-04 06:59 decision; an independent reviewer agent reviews and QAs. The
  Self-Check below is not an independent review.
Inputs: review round 6 (review.md, PASS with P3 R6-1, R6-2 and a residual note on c7b4251), coordinator brief
  2026-12-05 18:27Z.
Review base / Candidate: c7b4251 .. (this commit) on branch kakao-auth-followup, worktree
  /Users/user/Desktop/harness/carefull-auth. Not pushed, not deployed, no remote wrangler/D1 command.
  Secrets.xcconfig is git-ignored and not committed.
Status: READY_FOR_REVIEW
```

## Changes

| Item | Files | Change |
|---|---|---|
| R6-1 resumed-withdrawal notice over-claimed the server deletion | `auth/PendingWithdrawal.kt`, `auth/UserDefaultsPendingWithdrawal.kt` (iOS), `auth/AuthViewModel.kt` | The flag now has three states: none / started (1) / server confirmed (2) (`markServerConfirmed`, `isServerConfirmed`). `confirmWithdraw` marks it confirmed right after a successful `DELETE /v1/me`, before the erase. `resumeWithdrawal`: confirmed = the stored state; if not confirmed and a session is stored, `DELETE` is retried once and only a success confirms (and is stored, so an erase failure afterwards keeps "confirmed" for the next start). No session, a 401 (may only mean the session expired) or any failure = unconfirmed → `WithdrawalResumedServerUnconfirmed` ("서버 기록 삭제는 확인하지 못했어요. 다시 로그인해서 탈퇴하면 서버 기록도 지워져요."). An already-confirmed state skips the retry. iOS stores an integer (`setInteger`/`integerForKey`); a round-6 boolean `true` reads as 1 = started, unconfirmed. |
| R6-2 per-user memory kept across the erase | `qa/integration/QaFeature.kt` (`QaPlatform.forgetUser()`), `app/PhasedDeviceData.kt` (`forgetMemory` step), `app/App.kt` | After the phase scope is joined and before the erase, `forgetMemory` runs `QaPlatform.forgetUser()` (only if the platform was already built): registered condition codes → empty, speech output stopped (a previous answer still being read aloud), recording stopped. The rebuilt phase reloads conditions from the emptied store; if that load fails they stay empty, so nothing of the previous user is sent with a question. Other state of the reused platform checked: `RelayClient.sessionWasRejected` (not user data; reset by the next session), `bundleSha`/network monitor/rules (not per-user). |
| Notification action residual | `platform/IosMedicationNotifier.kt` (`MedicationNotificationBridge`) | `handleResponse` ignores a 복용함/건너뜀 action while the pending-withdrawal flag of that namespace is set (completion called at once, nothing opened or written); `record` checks again after the store opened. The flag is set before `DELETE` and cleared only after the erase, so actions from the start of a withdrawal to the end of the erase are dropped. Not covered: an action already past the second check when the erase starts (one store write). |

## Tests added / changed

- `AuthViewModelTest` (19): success order now `mark, withdraw, confirmed, erase, clear`; erase failure after a successful
  DELETE keeps the flag as confirmed; `onlyASuccessfulDeleteConfirmsTheServerDeletionOfAResumedWithdrawal` (401, NETWORK,
  SERVER → unconfirmed notice; success → `confirmed` stored, `WithdrawalResumed`; notice texts checked for "확인하지 못했");
  `aFlagWithoutASessionIsUnconfirmedUnlessTheDeleteHadSucceeded`; `anAppStoppedAfterASuccessfulDeleteDoesNotRetryAndSaysTheServerIsDone`;
  `aFailedRetryAndAFailedEraseNeverTurnIntoAServerDeletionClaimAtTheStartAfter` (the reviewer's two-start case R6-1 (a)).
- `UserDefaultsPendingWithdrawalTest` (3): confirmed state survives a new instance; a round-6 boolean reads as started,
  not confirmed.
- `PhasedDeviceDataTest` (4, updated): `forget` runs after the join and before the erase, also when the erase fails.
- `QaPlatformForgetUserTest` (1, new): codes emptied, TTS and capture stopped.
- `MedicationNotificationBridgeWithdrawalTest` (iosTest, 1, new): with the flag set (started or confirmed) the action
  completes at once without starting a write; cleared flag → not blocked.

## Self-Check

| Check | Command | Result |
|---|---|---|
| Relay tests | `cd relay && npm test` | exit 0: 123 tests, 121 pass, 0 fail, 2 skipped (bge-m3 eval cache; pre-existing). No relay diff. |
| Kotlin iOS tests | `./gradlew :composeApp:iosX64Test` | Final run: BUILD SUCCESSFUL, XML 435 tests, 0 failures, 0 errors (430 before + 5 new). The run before it (interrupted session, 26 min under load) had 1 failure: `IosAudioCaptureTest` hit the 1-minute `runTest` timeout — the same Simulator-timing test as in round 6, not touched here; passed in the final run. Targeted run of app/auth/qa.integration/bridge tests: 57 tests, 0 failures. |
| Android compile | `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:compileDebugKotlinAndroid` | exit 0 |
| Network sources | `scripts/check-network-capability.sh sources`; `scripts/test_check_network_sources.sh` | PASS (68 allowed hits, no host literal); all probes as expected |
| Debug Simulator build | `xcodebuild build-for-testing … -configuration Debug -destination 'platform=iOS Simulator,id=D381E8EA-…' -derivedDataPath build/ios-derived` | `** TEST BUILD SUCCEEDED **` |
| Auth UI tests (iPhone 17, iOS 26.5) | `-only-testing` `testConsentThenNextShowsKakaoLoginScreen`, `testWithdrawConfirmationListsWhatIsDeletedAndOfflineDeletesNothing`, `testQaAnswerIsReadAloudByCloudVoice` | all 3 passed, `** TEST EXECUTE SUCCEEDED **` |
| Release Simulator build | `xcodebuild build … -configuration Release -destination 'generic/platform=iOS Simulator' -derivedDataPath <scratch>` | `** BUILD SUCCEEDED **` (first attempt interrupted by the session stop; rebuilt) |
| Release `iosApp.app` scan (ASCII, UTF-16LE) | scratch python scan | `debug-ui-test-session`, `UnreachableAuthBackend`, `unreachableAuthBackend`, `CAREFULL_TEST_SESSION`: absent; `carefull.auth.withdrawal_pending` present (production key) |
| Whitespace | `git diff --check` | clean |

Not run: the full UI suite (medication UI tests stale since e473a77); a real 복용함/건너뜀 tap during a withdrawal on the
Simulator; a withdrawal against a deployed relay.

## Remaining risks / notes for review

- A resumed withdrawal whose retry fails still erases the device and clears the session; the server account may remain
  until the user logs in and withdraws again (the notice now says so honestly in every unconfirmed case).
- The notification action is blocked by the flag, not joined: one store write already in progress when the erase starts
  can still land (seconds-long window at most; R5-2 removes delivered notifications in the same erase).
- Fake-session builds use the in-memory flag, so the bridge (which reads NSUserDefaults) never sees a fake withdrawal.
- W-4 (`ios-symbols`) still open, unchanged.
