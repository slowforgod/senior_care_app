# Code Review — safety/privacy-boundary reviewer (independent, read-only)

```text
Task / Base / Reviewed candidate: carefull-pill-envelope-ocr-2026-12-09 / 9beff85 / impl-ocr-ux d4a5349 (worktree
  /Users/user/Desktop/harness/carefull-impl-ux, `git status --short` clean at review start)
Role: 안전·경계 검토자 (Claude Opus 5.5, new context, wrote none of the code). Read-only; nothing in the candidate edited.
Inputs: harness/04-code-review/SKILL.md, scope.md, design.md + parts/T1..T5, T1..T5-report.md (claims treated as
  non-evidence), `git diff 9beff85..d4a5349` (172 files).
Accepted by 현 (not a finding): Android ML Kit OCR enabled with participant disclosure; its Google datatransport
  diagnostics upload is known.
```

## Scope

- No new network path in app code: the diff adds no HTTP client/URL/socket use; the only `openURL` is the iOS Settings
  deep link. Android merged permissions gain only `CAMERA`; no storage/media permission; no `NSPhotoLibrary*` key.
  Remaining outbound traffic on this feature = ML Kit datatransport (accepted item).
- Debug fixture (`EnvelopeFixturePlatform`) is unreachable in Release: Android release `DebugLaunchOptions.envelopeFixture`
  is a constant `null` (androidRelease source set), iOS is gated twice (`#if DEBUG` in `DebugLaunch.swift` and
  `Platform.isDebugBinary` in `MainViewController.kt`). The class itself is compiled into release but never constructed.
- Out-of-scope changes: none found in the privacy/sync/alarm area.

## Acceptance (safety/boundary subset; full AC table is the 요구사항·AC 검토자's)

| AC | Result | Evidence / note |
|---|---|---|
| AC-21 photo/OCR not persisted, released on leaving | DONE (code) / UNVERIFIED (device) | Session single owner (`EnvelopePhotoSession.kt`), release at confirm, reject buttons, back/retake, background (`onAppStopped` via `EnvelopeSignals` from Android `onStop` / iOS scenePhase `.background`), dispose/logout (`EnvelopeLifecycle` → `close()`). Camera via in-memory CameraX callback, gallery via `openInputStream` read into a wiped buffer, iOS `loadDataRepresentation` (no file representation). Shield: Android recents/FLAG_SECURE, iOS cover view while photo held. See F3 (Android handoff leak), F5 (toString). Container/airplane checks not run by me. |
| AC-22 no drug/ml/storage in DB/sync/server | DONE | Payload allowlist in schema/TS/Kotlin; v7 columns are only schedule_id/envelope_no/last_number; `DisplayExtras` never reaches a command; contract fixtures 65–68 invalid; `verify-contracts.py` 29/70/0. |
| AC-23 offline OCR | PARTIAL (code) | Bundled `text-recognition-korean` + Vision on-device; airplane run not done by me. |
| AC-11/12 alarm time, past slots | DONE except F2 | `AlarmCalculator` bedtime anchor < 04:00 = next date, offset 0 after-meal only; `planEnvelope`/`refreshOccurrences` skip `scheduledAt <= now`; Daily trigger next-fire is strictly after now. |
| AC-14/15 merged + re-notify only unanswered, lock text | DONE | `NotificationPlanner.doseRequest/followUps`; text = `복약 알림` / `약 드실 시간이에요 · 약봉투 N`; merged has no buttons (`MERGED_CATEGORY`, Android `answerable`). See F4. |
| AC-16 iOS 64 cap | DONE (code) | dose ≤ 48 (`ONCE_BUDGET`, 24-time cap at save), follow-ups+eve ≤ 60, + 2 check-ins. |
| AC-19/24 per-envelope delete + tombstones | DONE | `CareEngine.deleteSchedule` (results→alarms→period, unsent upserts dropped, counter raised first, fences); relay applies gap tombstone only when unfenced (`sync.ts` applyEvent), same in `applyRemote`. |
| AC-20/25 migration / 1.0 compat | DONE | `migrateV6ToV7` single transaction, rollback on any failure; `EnvelopeMigration` re-keys only logical keys; relay accepts 1.0, `?schema=1.1` filter, app requests `schema=1.1`. |
| T3 I1–I9 (confirm invariants) | PARTIAL | I4 weakened by F1. Others hold in `EnvelopeState`/`EnvelopeLogic`/`EnvelopeFlowViewModel`. |
| T3 P7 wrong-Read = 0 | PARTIAL | holds on the repo fixtures; F6 is an unfixtured wrong-Read. |

## Findings

### F1 — P2 (Medium) — offset Conflict can be resolved to the silent 30-minute default (T3 I4)
`composeApp/src/commonMain/kotlin/carefull/feature/medication/envelope/EnvelopeFlowViewModel.kt:228-238`,
`EnvelopeConfirmScreens.kt:141-158`
Scenario: envelope reads `식후 30분` and `식후 1시간` (fixture A13). Confirm shows the timing blank with the conflict note
(correct). User taps `채우기` → EditTimings opens with AfterMeal preselected and an empty minutes field; the screen shows
"비워 두면 기본값 30분으로 해요." and `timings_done` is enabled. Pressing it stores `TimingItem(AfterMeal, 30, Default)`,
`canConfirm` becomes true, and the alarm is saved at meal + 30 although the envelope also said 60. The candidates (30/60)
are not offered as choices on the edit screen. Design T3 §4/§5 I4: "offset이 Conflict인 복약시기는 … 사용자가 분을 고르기 전
진행 불가. 기본값 30분으로 조용히 대체하지 않는다", §4 "후보 버튼(선택해야 채워짐)". Existing test
`aConflictingMinutesValueIsBlankUntilTheUserChooses` only covers the typed-60 path.
Impact: a conflicting dosing instruction is resolved by a rule default with one tap, not by the user comparing the photo.
Fix: when the timing being edited came from a `Conflict` (candidates non-empty) require an explicit minutes value: show
the candidates as choices, disable `timings_done` while minutes are blank (or make blank invalid for that case); add a
test for the blank path.

### F2 — P2 (Medium) — final night's wrapped dose loses its alarm/follow-ups once the calendar passes the end date
`composeApp/src/commonMain/kotlin/carefull/feature/medication/alarm/MedicationNotifications.kt:243-249` (members filter
`status(today) != Ended`), `domain/care/CareModel.kt:231-235`, `data/engine/CareEngine.kt:321-324` (`runsOn(today)`).
Scenario: envelope ends 12-15, bedtime 00:30 (or 01:00; D-6 treats 00:00–03:59 as the previous night). The 12-15 bedtime
dose has mealDate 12-15 and rings 12-16 00:00 (00:30 bedtime → 00:30). Any plan rebuild after 00:00 on 12-16 (app
brought to foreground, or a notification button answering the earlier dinner dose at 00:05, which calls `run()`) computes
`status(12-16) == Ended`, drops all of the envelope's members, and `replaceAll` removes the still-pending dose request and
its 10-minute follow-ups. Likewise `refreshOccurrences` on 12-16 skips the envelope (`runsOn` false), so if the app was
not opened on 12-15 the dose card is never created. Same for after-dinner alarms that cross midnight (dinner 23:50 + 30).
Impact: last scheduled dose of a course can go unannounced / un-reminded (missed-dose risk), only for late bedtimes or
late dinners and a rebuild between midnight and the dose.
Fix: keep an envelope in `members()` / `refreshOccurrences` while `today <= endDate + 1` and let the existing per-dose
`mealDate in period` filter (`doseOn`, `refreshOccurrences`) decide; add a planner test "end date + bedtime 00:30, now =
end+1 00:05 → the 00:00 dose + follow-ups still planned".

### F3 — P3 (Low) — Android camera handoff bitmap can outlive the flow
`composeApp/src/androidMain/kotlin/carefull/envelope/capture/EnvelopeCameraActivity.kt:134,174-194`,
`platform/AndroidHost.kt` (`ResultPrompter`).
Scenario: MainActivity is destroyed while `EnvelopeCameraActivity` is in front (low-memory reclaim of the backgrounded
activity, "Don't keep activities"); the old `captureJob` is cancelled, the user takes the picture, `put()` stores the
full-resolution bitmap in the process-global `EnvelopeCaptureHandoff`, and the result reaches a new launcher whose
`pending` is null. Nobody calls `take()`/`clear()`; the envelope photo stays in process memory until the next camera
open (or process death), outside the session's release/shield accounting. Same if the capture coroutine is cancelled
between RESULT_OK and `take()`.
Fix: clear the handoff in `AndroidEnvelopePhotoSource.capture()` via `try/finally` (also on cancellation), and on
`MainActivity.onStop`/`EnvelopeSignals.appStopped` when no capture is in progress; or have the camera activity only hand
off when a waiter is registered.

### F4 — P3 (Low) — deleting one envelope clears a merged delivered notification of another, still-unanswered envelope
`feature/medication/alarm/MedicationNotifications.kt:350-352` (`namesAny`), used by `removeDeliveredForKeys`
(iOS/Android notifiers) from `MedicationAlarmCoordinator.afterDelete`.
Scenario: 약봉투 1 and 2 ring together at 08:30 (one merged notification); the user deletes 약봉투 2 → the delivered
08:30 notification is removed although 약봉투 1 is unanswered. Follow-ups (rebuilt plan) still name 약봉투 1, so the
reminder resumes within ≤10 min; only the on-screen one disappears.
Fix: remove only notifications whose keys are all deleted (or all deleted/answered), mirroring `allAnswered`.

### F5 — P3 (Low) — drug names are reachable through data-class `toString`
`feature/medication/envelope/EnvelopeState.kt:40-46,92` (`DisplayExtras`, `EnvelopeUiState` are `data class`).
T3 made `DrugName`/`PillEnvelopeParse` non-data with a redacting `toString` so drug names cannot leak via logs/crash
text; `EnvelopeLogic.draftFrom` then copies `it.text` into `DisplayExtras.drugNames: List<String>` and
`unsupportedTimings` (raw OCR fragments) into the data-class state, whose generated `toString` prints them. No current
log/crash path prints the state (grep), so this is defence-in-depth only.
Fix: override `toString` on `DisplayExtras` (and redact `unsupportedTimings`) or keep `DrugName` in the state.

### F6 — P2 (Medium, low frequency) — `N일 간격` is read as `N일분` (wrong-Read) and not flagged as non-daily
`composeApp/src/commonMain/kotlin/carefull/domain/pill/PillEnvelopeParser.kt:139` (`daysUnit` accepts `일간`),
`:151` (`notDaily` has `격일` but no `N일간격`).
Scenario: line `1회 1정 2일 간격 복용 5일분` → compact `…2일간격복용5일분` → days candidates {2, 5} → `Conflict` (safe), but
`1일 1회 2일 간격` (no explicit 일분) → days `Read(2)` with evidence `2일간`, and no `NotDaily` reason, so the D6
preselection (아침, daily) is offered for an every-other-day drug and the period is 2 days. Breaks P7 (wrong-Read = 0)
for an input class not in the fixtures; the user still sees "2일" next to the photo (I1), hence Medium not High.
Fix: `daysUnit` negative lookahead `(?!격)` for `일간`, add `[0-9]+일(?:간격|마다)` to `notDaily`, add fixture
(`2일 간격`, `3일마다`).

## Checks / Coverage gaps

Run by me (candidate d4a5349, macOS, 2026-12-10):
- `node --test test/*.test.ts` (relay, node v23.11.0): 187 tests, 185 pass, 0 fail, 2 skipped.
- `python3 scripts/verify-contracts.py`: `schemas=1 valid=29 invalid=70 failures=0`.
- `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:testDebugUnitTest --tests 'carefull.domain.*'
  --tests 'carefull.data.engine.*' --tests 'carefull.feature.medication.*' --tests 'carefull.envelope.*'
  --tests 'carefull.contract.*'` (under the sim lock): exit 0, 237 tests, 0 failures/errors/skipped (JUnit XML in
  composeApp/build/test-results/testDebugUnitTest, 05:33). Worktree still clean afterwards. iOS/Native tests and UI tests
  not run. The passing suite does not cover F1 (blank-minutes path), F2 (end+1 rebuild) or F6 (`N일 간격`).

Read and found consistent (no finding): relay `validateEvent`/`payloadOf` vs Kotlin `SyncEvent.init`/`checkVersion`
(1.0 rejects schedule_id/envelope_no/envelope_counter/bedtime/offset 0; 1.1 requires schedule_id, envelope_no,
before_meal ≥ 1, bedtime before_meal only; unknown keys rejected), canonical bodies (schedule_id lower-cased, own
schema_version, envelope_no/last_number), tombstone gap rule (server and `applyRemote`: only unfenced tombstones skip
revisions; fence = event revision), `snapshot` version filter, `recordsSchema`; `deleteSchedule` order and outbox drop;
`deleteAll` (counter included); `migrateV6ToV7` single transaction and two-period refusal; `PlanCodec` v1 decode
(`alarmKey` → one key, answerable); `resolveAlarmKey` for pre-update keys; iOS/Android notification text (no drug or
disease name, `VISIBILITY_PUBLIC` text is generic); 24-time cap and iOS budget arithmetic.

Not verified (need device/QA):
- Container/tmp/album file listing after capture on iOS (UIImagePickerController camera, PHPicker `loadDataRepresentation`)
  and Android (CameraX `toBitmap`, Photo Picker); ML Kit model/file writes; airplane-mode OCR (AC-23).
- Vision `usesLanguageCorrection = true` may "correct" tokens; not measured (parser still requires digits).
- App-switcher snapshot cover (iOS) and recents blocking (Android 26–32 FLAG_SECURE / 33+) on real devices.
- Behaviour of the iOS shield when the camera sheet is up and the app is backgrounded (capturing → background ignored by
  design; the photo is not held yet).
- Old (1.0) app against the new relay in a real deployment; D1 not touched (no migration file needed per T1 §6).

## QA handoff

Flows: capture/gallery → confirm (conflict minutes, multi-timing, manual 5+/interval) → slots → meal/bedtime → review →
save; per-envelope delete with a merged notification pending; bedtime 00:00–03:59 on the last day (F2); background at
Recognizing/Confirm on both OSes; airplane-mode OCR; container diff after each photo path. Residual: ML Kit telemetry
(accepted), F3 memory residue, D-14 (unopened app keeps daily requests past end).

## Status

NEEDS_CHANGES — P0 0, P1 0, P2 3 (F1, F2, F6), P3 3 (F3, F4, F5). No privacy boundary break found (no new network path,
no persistence of photo/OCR/drug data, fixture not reachable in Release); the P2s are medical-safety correctness issues
that should be fixed in an Implementation round (Sonnet scope; F2 touches alarm planning, F1/F6 confirm/parser).
