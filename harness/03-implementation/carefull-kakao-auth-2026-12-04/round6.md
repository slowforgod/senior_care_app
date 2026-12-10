# carefull-kakao-auth-2026-12-04 — Implementation 수정 라운드 6 (리뷰 라운드 5 R5-1…R5-4)

```text
Task / Stage / Attempt: carefull-kakao-auth-2026-12-04 / Implementation (fix round) / 6
Role: implementer (Claude, Remote Control session on 현's Mac, started by the project coordinator session
  session_01WYcL1HNyu8Xty2RA9GLzhf). Deviation from AGENTS.md (carefull_implementation, gpt-6.1-terra/medium): not
  used — Claude implements per 현's 2026-12-04 06:59 decision; an independent session reviews and QAs. The Self-Check
  below is not an independent review.
Inputs: review round 5 (review.md, PASS with P3 R5-1…R5-4 on 183d960), coordinator brief 2026-12-05 14:54Z, two
  uncommitted edits already in the tree (MedicationNotifier.removeDelivered() default no-op; IosMedicationNotifier
  removes delivered notifications with the `carefull.` prefix) — kept and committed here.
Review base / Candidate: 42ebb9c .. (this commit) on branch kakao-auth-followup (from kakao-auth-wire), worktree
  /Users/user/Desktop/harness/carefull-auth. Not pushed, not deployed, no remote wrangler/D1 command.
  Secrets.xcconfig is git-ignored and not committed.
Status: READY_FOR_REVIEW
```

## Changes

| Item | Files | Change |
|---|---|---|
| R5-1 erase order | `app/PhasedDeviceData.kt` (new), `app/App.kt` | The App's `DeviceData` port is now `PhasedDeviceData`: `eraseAll()` awaits the opened store (a `CompletableDeferred` completed after the first phase is set; null = Unavailable → throws), then sets the phase to `Opening` (screens and alarm upkeep leave the composition), `cancelAndJoin`s the running phase's scope, then runs `DeviceDataEraser`, then builds a fresh phase (also after a failed erase). `available()` = store opened and Ready. `AlarmUpkeep` now runs its loop on the phase scope (`DisposableEffect` + `phaseScope.launch`, cancelled on dispose) instead of the composition's `LaunchedEffect`, so the join covers it too. |
| R5-2 delivered notifications | `MedicationNotifications.kt`, `IosMedicationNotifier.kt` (the two kept edits), `app/DeviceDataEraser.kt` | New erase step `delivered_notifications` → `notifier.removeDelivered()` (iOS: `getDeliveredNotifications` → identifiers with prefix `carefull.` → `removeDeliveredNotificationsWithIdentifiers`; default no-op elsewhere). |
| R5-3 durable withdrawal | `auth/PendingWithdrawal.kt` (new port + in-memory), `auth/UserDefaultsPendingWithdrawal.kt` (iOS, new), `auth/AuthViewModel.kt`, `MainViewController.kt` | `mark()` right before `DELETE /v1/me`; `clear()` after a successful erase, or after a server failure or 401; an erase failure keeps it. iOS: `NSUserDefaults` boolean, key `carefull.auth.withdrawal_pending` (+ `.<namespace>` for debug namespaces), `synchronize()` after every write. `restore()` checks it first: with a stored session, `DELETE /v1/me` once more (401 = already deleted); without one, the server had confirmed (the session is cleared only after that); then erase the device, clear the session, open consent with `WithdrawalResumed` ("마치지 못한 탈퇴를 마쳤어요…") or `WithdrawalResumedServerUnconfirmed` (network/server failure of the retry: device erased, "서버 기록 삭제는 확인하지 못했어요. 다시 로그인해서 탈퇴하면…"); erase failure → flag kept, `WithdrawalResumeDeviceDataLeft`. Addition beyond the brief: `login()` with the flag set first erases the device (failure → stays on the login screen with that message, no Kakao call); otherwise a new session stored next to the flag would make the next start delete the new account. `WithdrawnDeviceDataLeft` text now also says the app retries on the next open. Fake-session builds use the in-memory flag. |
| R5-4 fake session | `MainViewController.kt` | `fake = fakeSession && Platform.isDebugBinary`; token `NSUUID().UUIDString()` at run time (no literal); backend is an anonymous `object : AuthBackend` inlined at the call site (no `UnreachableAuthBackend` type or helper function name). |

## Tests added

- `PhasedDeviceDataTest` (4): order opening → in-flight write (NonCancellable finally on the phase scope) → erase →
  rebuild, nothing written survives; waits for the store and `available()` false until opened; Unavailable store →
  throws, screens untouched; failed erase still rebuilds.
- `DeviceDataEraserTest` +1 and an assertion: `removeDelivered` called once; its failure is reported as
  `delivered_notifications` and the other steps still run.
- `AuthViewModelTest` +5: flag cleared on NETWORK/SERVER/401 and kept on erase failure; app killed during DELETE
  (job cancelled) → next start retries DELETE once, erases, no `/v1/me`, `WithdrawalResumed`; resumed DELETE
  401 → `WithdrawalResumed`, NETWORK/SERVER → `WithdrawalResumedServerUnconfirmed` (device still erased); flag without a
  session → erase only; resumed erase failure keeps the flag and `login()` erases before storing a session. The
  success-order test now asserts `mark, withdraw, erase, clear`.
- `UserDefaultsPendingWithdrawalTest` (iosTest, 2): flag survives a new instance, clear removes the key, namespaces
  are separate, null/blank namespace = production key.

## Self-Check

| Check | Command | Result |
|---|---|---|
| Relay tests | `cd relay && npm test` | exit 0: 123 tests, 121 pass, 0 fail, 2 skipped (bge-m3 eval cache; pre-existing). No relay diff. |
| Kotlin iOS tests | `./gradlew :composeApp:iosX64Test` | Final run on the committed code: BUILD SUCCESSFUL, test-results XML 430 tests, 0 failures, 0 errors (418 before + 12 new). An earlier run had 2 failures: my `PhasedDeviceDataTest` used `CompletableDeferred(null)` (the `parent` overload → never completes; fixed) and `IosAudioCaptureTest.recordingToSttCreatesNoFile` saw Simulator-system temp files (`CFNetworkDownload_*`, `com.apple.chrono`); it passed in the next two runs (environment, not this change). |
| Android compile | `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:compileDebugKotlinAndroid` | success (App.kt is shared) |
| Network sources | `scripts/check-network-capability.sh sources`; `scripts/test_check_network_sources.sh` | PASS (68 allowed hits, no host literal); probes all as expected |
| Debug Simulator build | `xcodebuild build-for-testing … -configuration Debug -destination 'platform=iOS Simulator,id=D381E8EA-…' -derivedDataPath build/ios-derived` | `** TEST BUILD SUCCEEDED **` |
| Auth UI tests (iPhone 17, iOS 26.5) | `xcodebuild test-without-building -only-testing` `testConsentThenNextShowsKakaoLoginScreen`, `testWithdrawConfirmationListsWhatIsDeletedAndOfflineDeletesNothing`, `testQaAnswerIsReadAloudByCloudVoice` | all 3 passed, `** TEST EXECUTE SUCCEEDED **` (the last two use the fake session, so `Platform.isDebugBinary` is true in the Debug framework) |
| Release Simulator build | `xcodebuild build … -configuration Release -destination 'generic/platform=iOS Simulator' -derivedDataPath <scratch>` | `** BUILD SUCCEEDED **` |
| Release `iosApp.app` scan (all files, ASCII and UTF-16LE) | scratch python scan | `debug-ui-test-session`, `UnreachableAuthBackend`, `unreachableAuthBackend`, `CAREFULL_TEST_SESSION`: absent. (First Release build still had the helper function name `unreachableAuthBackend` as a symbol; the anonymous object was then inlined at the call site and Release rebuilt → absent.) `carefull.auth.withdrawal_pending` present (production flag key, expected). |
| Whitespace | `git diff --check` | clean |

Not run: the full UI suite (medication UI tests are stale since e473a77, see round5.md); a withdrawal that succeeds against a
deployed relay; killing the real app mid-`DELETE` on the Simulator (covered by `anAppStoppedDuringDeleteFinishesTheWithdrawalAtTheNextStart`
with a cancelled job); delivered-notification removal on a real Notification Center (iOS code path only built, no automated test).

## Remaining risks / notes for review

- A resumed withdrawal whose `DELETE` retry fails (offline) still erases the device and clears the session; the server
  account may remain until the user logs in and withdraws again (as the brief asked; the message says so).
- Edge: if a 401 from another route clears the session while `DELETE` is in flight and the app is then killed, the next
  start treats the server deletion as confirmed (no session to retry with).
- During a withdrawal the main area shows "저장소를 여는 중입니다…" briefly (phase `Opening`) before consent.
- The nickname "테스트" literal of the fake session remains (shared with other UI text, not a token).
- W-4 (`ios-symbols`) still open, unchanged.
