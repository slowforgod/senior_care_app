# Code Review (re-review of fix rounds A+B+docs): carefull-pill-envelope-ocr-2026-12-09

```text
Candidate (frozen): /Users/user/Desktop/harness/carefull-impl-cand2, branch impl-ocr-cand2, HEAD 8442240
Compared: git diff d4a5349..8442240 (29 files, +826/-75) against review-ac.md and review-safety.md (d4a5349)
Reviewer: Claude Opus 5.5. New context, read-only, wrote none of this code. Candidate not edited:
  `git status --short` was clean after all runs. The only addition is the gitignored build/app-assets symlink.
  Repro tests went into a git-archive copy in the scratchpad, never into the candidate.
```

## 1. Fresh evidence on 8442240 (sim lock held)

| Command | Exit | Result |
|---|---|---|
| `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:iosX64Test` (full) | 0 | **775 tests, 0 failures/errors/skipped** (8m40s). `planStaysWithinTheIosBudgetForAnyMixOfEnvelopes` took 20.785 s against its new 5-minute limit |
| `./gradlew :composeApp:testDebugUnitTest :composeApp:assembleDebug` | 0 | **656 tests, 0 failures/errors/skipped** (includes 6 new `CaptureHandoffTest`); APK assembled |
| `python3 scripts/verify-contracts.py` | 0 | `schemas=1 valid=29 invalid=70 failures=0` |
| relay `node --test test/*.test.ts` (git-archive copy of 8442240, node_modules symlinked from main, node v23.11.0) | 0 | 187 tests: 179 pass, 0 fail, 8 skipped. The skips depend on the environment of the copy |
| relay `npx tsc --noEmit -p .` (same copy) | 0 | clean |
| Repro `carefull.zzreview.ReviewReproTest` (scratch copy only) | 1 | parser probe: 13 cases as expected. Cap test fails, which is finding R-1 |

Not run: XCUITest (the new `testConflictingMinutesMustBeChosenNotDefaulted` and the label assertions), Android instrumented tests, and real-device flows.

## 2. Previous findings: status

| Finding | Status | Evidence |
|---|---|---|
| AC M-1: D4 label not shown | FIXED | `EnvelopeFlowViewModel.kt` `detailLabel/rowLabel/pastLabel/reviewLabel` all use `EnvelopeLabels.full`. Wired into `EnvelopeManageScreens` (list, past, detail) and `EnvelopeSetupScreens.ReviewScreen` (`review_label`). The review label uses `snapshot.nextLabelNumber`, and the label after save equals the review label. Tests: `listPastAndDetailShowTheD4Label`, `theReviewScreenShowsTheLabelTheNewEnvelopeWillGet` (pass) |
| AC L-1 / known flake | FIXED (test only) | `runTest(timeout = 5.minutes)`, same 40 rounds and checks. iosX64 20.8 s, JVM 0.85 s |
| AC L-2: shared-meal notice | FIXED | `mealsOthersNotice` is shown whenever an already-saved needed slot is editable on this screen (partly pre-filled, or after `시간 바꾸기`). Test `theSharedMealTimeNoticeShows…` |
| AC L-3 / safety F5: toString | FIXED | `DisplayExtras.toString` prints counts and set/none only. `EnvelopeUiState.toString` prints step, values, `unsupportedTimings.size` and the redacted extras. Equality is unchanged. `EnvelopeStateRedactionTest` (2) |
| AC L-4: docs | ADDRESSED AS DRAFT | See §4 |
| Safety F1: conflict settled by default 30 | FIXED | `minutesRequired`: any read timing with `minutes == null && candidates ≠ ∅`, and a kind other than `AfterMealImmediately` is picked. `canFinishTimings` keeps `timings_done` disabled while blank. `onTimingsDone` refuses blank with `MinutesRequired`, also if called directly. Candidates appear as unselected `CheckRow`s. The "비워 두면 30분" hint is hidden in this case. Switching to another meal kind still needs a typed value. No other path settles it: `timingBlank` keeps `Timing` in `blankRequired` until `timingTyped` is set, and the only writer of `timingTyped` is `onTimingsDone`. Manual mode does not use minutes. Tests: `aConflictingMinutesValueCannotBeSettledByTheDefault`, `withoutAConflictBlankMinutesStillMeanTheStatedDefault` |
| Safety F2: last-night dose after midnight | FIXED (regression R-1 below) | `mayRingOn` (end+1) in planner `members()` and `refreshOccurrences`. The finite loop now lays out to `lastRing = end+1`. Per dose, `doseOn` and the refresh loop still require `mealDate in period`, so no dose beyond the real last night: Fixed alarms on end+1 have mealDate end+1 and are excluded. There is no duplicate card (`occurrenceKey` dedup) and no late card (`scheduledAt <= now` skipped). Daily requests are impossible because the signature changes at end+1. Eve notice still uses `status != Ended` and stays once per end date. The iOS cap math still holds: `times.take(24)` and window(2) give ≤ 48 dose requests, plus ≤ 3 eve notices and follow-ups ≤ 60. Android uses the same `plan()`. Tests: `bedtimeAfterMidnightOnTheLastDayStillRingsThatNight` (00:30), `afterDinnerAcrossMidnight…` (23:50+30), and `refreshAfterMidnightOfTheEndDateCreatesTheLastNightsDoseOnly`. These cover now = end 10:00 / 23:55 / end+1 00:05, 5 follow-ups, and nothing on end+1 23:00 or end+2 |
| Safety F3: Android handoff bitmap | FIXED | `CaptureHandoff`: `open()` before `startForResult`, `try/finally close()`. `put()` with no waiter wipes at once. `take()` on OK. A taken bitmap cancelled before normalization is wiped (`normalizing` flag). `MainActivity.onStop` calls `clearIfIdle()` (no clear while the camera covers the screen and a capture waits), and `onDestroy` (current host) calls `close()`. Every exit path clears the slot. `CaptureHandoffTest` (6). Real-device "Don't keep activities": NOT_RUN |
| Safety F4: merged delivered notification removed | FIXED | `namesOnly` (non-empty, all keys deleted) used by both the iOS and the Android notifier. `deleteRemovesOnlyNotificationsWhoseAlarmsAreAllDeleted`. Accepted residual, as the implementer reported: a merged notification where one envelope was answered and the other deleted stays on screen |
| Safety F6: `N일 간격` read as days | FIXED | `daysUnit` `일간(?!격)`. `notDaily` adds `N일간격` and `N일마다` (N ≥ 2). Fixtures A19–A21, `ambiguityFixed` 23 cases, wrong-Read gate still 0 (suite passes). My probe found no regression for `3일간 복용`, `3일분`, `7일치`, `14일간`, `3 일간`, `투약일수 5일`, or `(1일마다)` (stays daily). `2일 간격` and `10일간격` give days NotRead + NotDaily, so the field is left blank, not read wrong. `3일간 격일` loses its days value (NotRead, blank) but is still NotDaily, so it is safe |

## 3. New findings

### R-1: Low (P3), regression from the F2 fix. On the day after an envelope ends, a running envelope's late doses can be dropped from the plan
- Files: `feature/medication/alarm/MedicationNotifications.kt:188` (`times = …distinct().sorted().take(CareEngine.MAX_DOSE_TIMES)`) with `:251` (`members` now uses `mayRingOn`), versus `data/engine/CareEngine.kt:768-774` (`checkTimeCap` counts only `runsOn(today)` envelopes).
- Scenario (reproduced, scratch test `capMismatchOnTheDayAfterAnEnd`, JVM):
  1. 약봉투 1 has 12 fixed times 06:00–11:30 and ends on 12-02.
  2. On 12-03, 약봉투 2 is saved with 24 distinct times 12:01–23:31. The save cap accepts it because 약봉투 1 no longer `runsOn`.
  3. `plan()` on 12-03 counts 36 times and keeps the first 24. Twelve of 약봉투 2's real times are dropped (18:01–23:31: no request, no follow-up). 약봉투 1's dropped-in times ring nothing because their meal date is outside its period. Result: "B planned 12/24".
- Before the fix, members used `status != Ended`, the same rule as the cap, so this could not happen.
- Impact: missed dose alarms for the whole day after an end date (the plan is rebuilt with the right set the next day). It is reachable only when running and just-ended envelopes together have more than 24 distinct times of day, which is practically out of reach for the target users. Hence Low, but the failure is silent on a medical alarm.
- Minimal fix: in `members()`, on `today > endDate` (end+1), keep only alarms that have a dose on that day whose meal date is in the period (`doseOn(m, meals, today, zone) != null`). Alternatively, build `times` only from members with a dose in the window. Add the test above.

### R-2: Low (P3, docs). One amended MVP bullet lacks the draft marker
- File: `product/MVP-요구사항.md` §6.2, the new bullet `**약봉투별 일정.** …` (directly after the `약봉투로 알람 설정 … (초안: H2 승인 대기)` bullet).
- `doc-changes.md` §0 says every amended sentence ends with `(초안: H2 승인 대기)`, but this bullet does not. A reader could take it as approved.
- Fix: append `(초안: H2 승인 대기)`.

## 4. Docs drafts check (e)
- `doc-changes.md` is headed "상태: 초안(사람 승인 필요)". The MVP §2.2, §6.2 (first bullet, data bullet), §7 and §10 edits and the research §4 row, §4.2 items and §7 checklist are marked 초안 / 사람 승인 필요. The exception is R-2. The docs do not decide H1 (IRB) or H2.
- Android ML Kit evidence is stated as logcat only: `firebaselogging.googleapis.com` requests with status 200 ×2, the CCT exclusion breaking OCR, and the app DB/log sentinel = 0. They say explicitly that the TLS body was not inspected, that the emulator pcap shows nothing, and that Google's payload content is not claimed. The listed field categories (device/app info, image format/size, error codes) are attributed to Google's public data disclosure, not to inspection. The participant text says "보낼 수 있습니다 … 모두 확인하지는 못했습니다". No overclaim found.
- Statements in MVP §7 ("파일·앨범·…·네트워크 … 남기거나 보내지 않는다") are requirement wording, not verified claims. iOS container, packet and airplane checks remain NOT_RUN and are listed as such.

## 5. Residual / QA handoff
- XCUITest for F1 and the labels was not run by me. Real-device checks to run: Android "Don't keep activities" capture (F3), a two-envelope merged notification with one deleted (F4), and a bedtime 00:30 or dinner 23:50 envelope on its end night with the app opened after midnight (F2).
- The design §7.6 wording ("Ended envelopes leave planner/refresh") is now outdated. Architecture doc update pending (noted by the implementer).
- R-1 should be fixed in a small follow-up, or accepted explicitly. The 24-time cap rule and the planner should use the same envelope set.

## Status
**PASS**: Critical 0, High 0, Medium 0, Low 2 (R-1, R-2). All 11 previous findings are fixed or addressed as drafts. No privacy-boundary or medical-safety blocker remains. R-1 is a real, reproduced regression, but it is reachable only past the 24-time design envelope.
