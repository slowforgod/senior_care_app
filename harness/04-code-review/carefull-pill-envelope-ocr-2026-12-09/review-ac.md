# Code Review — 요구사항·AC 검토 (carefull-pill-envelope-ocr-2026-12-09)

```text
Task / Base / Reviewed candidate: carefull-pill-envelope-ocr-2026-12-09 / Code Review / 요구사항·AC 검토자
  Base 9beff85 (Planning scope) → candidate impl-ocr-ux d4a5349 (worktree /Users/user/Desktop/harness/carefull-impl-ux)
  git status --short: clean (build/app-assets symlink is gitignored). Diff 172 files, +15153/−997 (T1–T5 merged).
Reviewer: Claude Opus 5.5, independent fresh context, read-only (no candidate edits). Did not write any of this code.
Inputs read: 04-code-review/SKILL.md, scope.md (AC-01..25, D1–D15), design.md (§2 I1–I11, §3 D-1..D-15), parts/T5 (labels),
  T1..T5 reports (claims treated as non-independent), code of every AC path listed below.
User decision noted (not a defect): Android ML Kit OCR stays enabled with participant disclosure (D-1).
```

## 1. Fresh evidence run on d4a5349 (this review)

| Command | Env | Result |
|---|---|---|
| `python3 scripts/verify-contracts.py` | host python3 | exit 0, `schemas=1 valid=29 invalid=70 failures=0` |
| relay `npx tsc --noEmit -p .` (git-archive copy of d4a5349 relay+contracts in scratchpad, node_modules symlinked from main checkout) | node ≥23.6 | exit 0 |
| relay `node --test test/cloud-history.test.ts` (same copy) | | 25/25 pass (1.0/1.1 validation, canonical golden, AC-22 allowlist, apply vectors incl. per-envelope delete & gap tombstone, `?schema=` restore filter) |
| relay `npm test` (same copy) | | 187 tests, 175 pass, 4 fail, 8 skip. The 4 failures are qa-rules parity tests that read app/research files my partial copy did not include (environment of the copy, not the candidate); sync tests all pass |
| `./gradlew --no-daemon :composeApp:testDebugUnitTest --rerun` (lock held, 05:28) | macOS, JVM host | exit 0, **639 tests, 0 failures, 0 errors** |
| `./gradlew --no-daemon :composeApp:iosX64Test --rerun --tests carefull.feature.medication.* carefull.domain.* carefull.data.engine.* carefull.contract.* carefull.envelope.*` (lock held) | iosX64 Simulator | exit 0, **248 tests in 27 classes, 0 failures** (05:28–05:31); flaky test passed in 19.33 s |

Not run by me: XCUITest (EnvelopeFlowUITests), androidInstrumentedTest, any real device / camera / airplane-mode / packet capture. Those rows stay UNVERIFIED or rely on T4's emulator logs.

## 2. Acceptance (AC-01..25)

| AC | Result | Code evidence | Test / run evidence |
|---|---|---|---|
| AC-01 entry buttons; manual → 3-step editor → new envelope | DONE | `MedicationFlowScreen.kt` TodayScreen (`open_scan_entry` = `약봉투 찍어서 알람설정하기`, `open_manual_entry` = `직접 입력하기`; manual becomes primary if no platform); `EnvelopeFlowViewModel.kt:79-88` → `MedicationFlowViewModel.beginEnvelopeDraft` (`creatingNew=true`, `editing()=null` → `scheduleId=null` → new `약봉투 N`) | `EnvelopeFlowViewModelTest.scanEntryOpensTheChooserAndManualEntryTheEditor`, `withoutAPlatformOnlyDirectEntryListAndDeleteExist` (JVM run pass); XCUITest per T5 (not re-run) |
| AC-02 camera + gallery, same rules; denied → settings + gallery + manual | DONE (logic) / UNVERIFIED (real device) | `EnvelopeFlowViewModel.kt:92-122` (Camera/Gallery share `afterPhoto`), `EnvelopeCaptureScreens.kt:37-51` (denied: ask again or open settings, gallery, manual; no camera: gallery, manual); iOS PHPicker/`UIImagePickerController`, Android Photo Picker + CameraX, `NSCameraUsageDescription` in pbxproj | `galleryPhotoTakesTheSamePathToTheConfirmScreen`, `deniedCameraShowsTheDeniedScreen…`, `firstDenialCanAskAgain…` pass. Real permission flow/settings round trip: not run |
| AC-03 nothing found → D15 popup, 3 buttons, photo released, nothing created; non-envelope fixtures | DONE | `PillEnvelopeParse.hasAnyRequired`; `EnvelopeFlowViewModel.kt:142-174` (`reject()` releases first; each button releases); `EnvelopeCopy.REJECT_NO_INFO` = D15 text verbatim; buttons `EnvelopeCaptureScreens.kt:67-76` | `EnvelopeFixtureTest` N01–N12 Reject + truth table; `aPictureWithoutAnyRequiredValueIsRejected…`, `everyRejectButtonStarts…CreatesNothing` pass |
| AC-04 parser ≥20 formats + variants, every field | DONE | `domain/pill/PillEnvelopeParser.kt`, `TextNormalizer.kt` | `EnvelopeFixtureTest` F01–F25 × V1–V8 (190 exact), A01–A18, E01–E02, wrong-Read 0 gate; JVM pass (iOS see §1) |
| AC-05 unread required → blank, `다음` disabled, no defaults | DONE | `EnvelopeLogic.intValue` (NotRead/Conflict → `IntValue(null)`), `EnvelopeUiState.blankRequired/canConfirm`, `ConfirmScreen` `enabled = s.canConfirm` | `unreadRequiredValuesStayBlankAndBlockConfirmWithoutAnyDefault`, `noDefaultsAreFilled` |
| AC-06 thumbnail + all values large, tap to fix, `맞아요` gate | DONE per D-3 | `EnvelopeConfirmScreens.kt:44-112`: thumbnail, 3 editable required rows, drug/syrup/storage read-only (D-3). Scope text of AC-06 was not amended as D-3 says (doc gap, see L-4) | `allReadValuesAreShownWithTheirSource…`, `confirmReleasesThePhotoAndDropsTheDisplayExtras` |
| AC-07 several timings → notice, user picks, not merged | DONE | `EnvelopeUiState.timingNeedsChoice`, `TimingChoiceScreen` (nothing preselected, `toggleTiming` keeps meal kinds exclusive, bedtime separate) | `severalTimingsAreNotMergedAndNothingIsPreChosen`, `mealBasedTimingsExcludeEachOther…` |
| AC-08 D6 default slots, changeable; 5+/interval → fixed-time editor | DONE | `SlotSuggester.kt`, `EnvelopeFlowViewModel.enterSlotPick`, `onConfirm` manualMode → `beginManual(prefill)` | `SlotSuggesterTest`, `fourDosesWithMealAndBedtime…`, `fivePlusDosesAndIntervalsGoToTheManualEditor…`, `correctingFiveDosesDownToThree…` |
| AC-09 only needed meal/bed times; known → "이대로 할까요?" | DONE | `neededSlots`, `mealsAllKnown`, `MealTimesScreen` (`meals_ask`, `meals_keep`/`meals_change`) | `knownMealTimesAreOnlyAskedAboutAndMissingOnesBecomeInputs` |
| AC-10 meal change → only future unanswered doses of every envelope on that slot | DONE (engine) | `CareEngine.Writer.recalculate` (`isRecalculable` = scheduled/notification_failed and future), called from `saveMealTimes` and `saveSchedule` (other envelopes) | `CareEngineEnvelopeTest.mealChangeRecalculatesOnlyFutureUnanswered`, `aDoseWhoseNewTimeHasAlreadyPassedIsRemoved`, `mealTimesCanBeChangedOnTheirOwn…`. UX disclosure gap: L-2 |
| AC-11 before −30 / after +30 / immediate 0 / bedtime −30; envelope minutes; midnight | DONE | `AlarmCalculator.kt` (offset 0 only AfterMeal, Bedtime only BeforeMeal, `BEDTIME_NIGHT_END` 04:00), `PillAlarmMapping.specFor` | `AlarmCalculatorTest` (+70 lines incl. midnight/bedtime), `PillAlarmMappingTest` |
| AC-12 start today (movable), end = start+N−1, past slots today no alarm | DONE | `EnvelopeFlowViewModel.onSave` (`start.plus(days-1)`), `StartDateScreen` (no earlier than today), `planEnvelope` filters `scheduledAt > occurredAt`, planner `it.at > now`; Review flags past times | `startDateShiftsAndTodaysAlreadyPassedTimesAreFlagged`, `anEnvelopeSavedAtNoonHasNoPastDoseToday` |
| AC-13 nothing scheduled before save | DONE | only `createEnvelope` → `syncAlarmsAfterSave`; no other path calls the notifier from the flow | `nothingIsScheduledBeforeSaveAndSaveCreatesTheEnvelopeWithItsAlarmsOnce`, `closingHalfWayWritesNothing`, `EnvelopeViewModelTest` |
| AC-14 same minute → one notification with both labels; per-envelope answer in app | DONE (logic) / UNVERIFIED (device) | `NotificationPlanner.plan` groups by `timeOfDay`, `doseRequest` lists `약봉투 N` labels, `answerable = envelopes.size == 1` (D-7, iOS `carefull.dose.merged` no buttons); TodayScreen card label per envelope; `recordAlarmResult(alarmKeys)` | `sameMinuteOfTwoEnvelopesIsOneRequestWithoutButtons`, `aNotificationAnswerRecordsOnlyItsOwnEnvelope`. iOS/Android delivery not run |
| AC-15 follow-ups while any unanswered, only unanswered labels, stop when all; no disease/drug on lock screen | DONE | `followUps()` filters `Responded`; body = constant + labels only | `followUpsNameOnlyTheEnvelopesNotAnsweredYetAndStopWhenAllAre`, `requestTextHasNoVariablePartButLabels`, `anUnansweredDoseIsRemindedEveryTenMinutesFiveTimes` (5×10 min, unchanged rule) |
| AC-16 iOS pending < 64 for any number of envelopes; test kept | DONE (calc) | `ONCE_BUDGET 48`, `EVE_BUDGET 3`, `PENDING_BUDGET 60` (+2 check-ins = 62); 24-time cap (D-5) | `planStaysWithinTheIosBudgetForAnyMixOfEnvelopes` (JVM pass 1.1 s; iOS timing/flake see §4) |
| AC-17 `약봉투 N · M월 D일부터 K일` labels; numbers never reused | **PARTIAL** | Numbering: `nextLabelNumber`, `raiseCounter` before delete, counter record synced — correct. Label text: `EnvelopeLabels.full` exists but **no screen uses it** (see M-1) | `labelsAreNeverReused`, `envelopeNumbersAreNeverReusedAcrossReopen`, `deletingOneEnvelope…NeverReusesTheNumber` |
| AC-18 ended → alarms stop, listed under "지난 약봉투" with records; eve notice once per envelope | DONE | planner `members()`/`eveNotices()` skip `Ended`; `refreshOccurrences` skips `!runsOn`; `PastListScreen`, `EnvelopeDetailScreen` (records kept) | `anEndedEnvelopeStopsRingingAndKeepsItsRecords`, `eveNoticeOncePerDate…`, `anEnvelopePastItsEndDateIsListedAmongThePastOnes`. No XCUITest for Past (T5 says) |
| AC-19 delete one envelope after confirm; meals + others stay; delete-all unchanged | DONE (logic) / UNVERIFIED (delivered-notification removal on device) | `CareEngine.deleteSchedule` (results → alarms → period, outbox upserts dropped, fences), `deleteEnvelope` → `afterDelete(keys)`; delete-all moved to the list screen with the same 2-step confirm | `deleteScheduleOrderAndScope`, `afterDeleteReplacesThePlanThenRemoves…`, `deletingOneEnvelopeNeedsConfirmation…`, apply vector "per-envelope delete" (relay) |
| AC-20 existing single schedule → `약봉투 1`, alarms and records continue | DONE (fixture) | `EnvelopeMigration` (re-key only, payload/outbox untouched), `LEGACY_SCHEDULE_ID`, v6→v7 store migration, old notification keys resolved | `exactV6StoreBecomesEnvelopeOne…`, `failedV7MigrationLeavesTheV6StoreAsItWas…`, `notificationActionWithAnOldKeyRecords…`. Real v6 participant DB not tried (T2) |
| AC-21 no photo bytes / OCR text on disk, logs, DB, outbox, network; released on leaving | PARTIAL | Session-only photo, `EnvelopeOcrText.clear()` right after parse, 5 release points, no logging in envelope code (grep 0), state not saveable | `EnvelopePhotoSessionTest`, `theOcrTextIsClearedRightAfterParsing`, `appStoppedReleasesThePhoto…`, `closeReleasesThePhoto`; Android emulator container/log probe (T4). iOS container/packet probe NOT_RUN; Android ML Kit usage stats go to Google (accepted by user with disclosure — disclosure text not yet in repo, residual R-1) |
| AC-22 no drug name / ml / storage in DB, sync-event, server | DONE | display-only `DisplayExtras`, no field in `SaveScheduleCommand`/payloads; schema allowlist; v7 columns | `verify-contracts.py` (fixtures 65–68 rejected) exit 0, `ContractFixtureTest` AC-22 keys, relay AC-22 test, `v7SchemaHasEnvelopeColumnsAndNoMedicineText` |
| AC-23 OCR offline on iOS and Android | PARTIAL | Vision on-device; ML Kit bundled Korean model | Android emulator airplane mode 5/5 (T4 log, not re-run). iOS airplane mode not run |
| AC-24 per-envelope upload; empty-device restore same labels/schedules/records; per-envelope tombstone not restored | DONE (unit/contract) / UNVERIFIED (end-to-end) | `AuthApi.records` `?schema=1.1`; `restoreSnapshot`/`mergeSnapshot` per-sid linking; relay gap tombstone + fence | `restoreLinksEachDoseToItsOwnEnvelopeAtTheSameMinute`, `ApplyVectorsTest` (7, shared with relay), relay cloud-history 25/25. No real relay round trip |
| AC-25 old server data → `약봉투 1`; old app events accepted or policy documented | DONE | relay accepts 1.0, 1.0 records read as legacy envelope; restore filtered by `?schema` (D-9 documented in design) | relay vectors + `restoredV10RecordsAreTheLegacyEnvelope`, `mergeOfTwoLegacySchedulesKeepsTheDevicesOne` |

Count: DONE 21 (01, 03–16, 18–20, 22, 24, 25; of these 14, 19, 24 have device-level parts UNVERIFIED), PARTIAL 3 (17, 21, 23), UNVERIFIED 1 (02: logic/tests done, real camera/permission path not run), MISSING 0.

## 3. Findings

### M-1 (Medium / P2) AC-17·D4 label text is not shown anywhere in the UI
- Files: `composeApp/src/commonMain/kotlin/carefull/feature/medication/envelope/EnvelopeManageScreens.kt:35-39, 53, 79-80, 96`; `EnvelopeSetupScreens.kt:101-123` (Review); `EnvelopeCopy.kt:170`.
- Scenario: save an envelope of 7 days starting 12-09 → `내 약봉투` row reads `약봉투 1 · 12월 9일부터 12월 15일까지`; open-ended → `… 끝나는 날 없음`; detail title is only `약봉투 1`; the Review screen ("알람 확인") shows no label at all.
- Requirement: D4 / AC-17 fix the automatic label as `약봉투 N · M월 D일부터 K일` / `… (종료일 없음)`; T5 design §242/§386 makes `envelopeLabel` the single source and puts it on the Review screen and list rows (C-112). `EnvelopeLabels.full()` implements exactly that but is only referenced by `CareEngineEnvelopeTest`.
- Impact: the user-approved label (product decision D4) is not what participants see; the Review screen gives no hint which number the new envelope will get. Distinguishability itself still holds (numbers unique).
- Fix: render `EnvelopeLabels.full(e)` in list/past/detail rows (keep the "…까지 / 끝났어요" line as a second line if wanted), and on Review show `약봉투 ${snapshot.nextLabelNumber} · …` built from start + days. Add one VM/UI assertion on the label text.

### L-1 (Low / P3) `planStaysWithinTheIosBudgetForAnyMixOfEnvelopes` is a timeout flake, not a product defect
- File: `composeApp/src/commonTest/kotlin/carefull/feature/medication/alarm/MedicationAlarmTest.kt:316-343`.
- Evidence: earlier iosX64 standalone result in `composeApp/build/test-results/iosX64Test/…MedicationAlarmTest.xml` = 20.29 s for this one test (whole class 21.06 s); JVM run today = 1.1 s. Today's lock-held iosX64 run: passed in 19.33 s (exit 0). The body is CPU-bound (40 rounds × ≤12 `InMemoryCareStore` saves through the copy-on-write `CareEngine`, then `plan`), there is no delay/leaked job; `runTest`'s default 60 s wall-clock dispatch timeout throws `UncompletedCoroutinesError` when the debug K/N binary is slowed ~3× by parallel builds.
- Impact: CI/QA noise only. Production devices run a release binary with a handful of envelopes; the plan computation per call is far below this test's volume.
- Fix (test only): `runTest(timeout = 3.minutes)` or fewer rounds on Native, or build the snapshots once outside `runTest` (the planner is pure).

### L-2 (Low / P3) Shared meal-time change is not disclosed when the setup flow pre-fills some existing times
- File: `EnvelopeSetupScreens.kt:89-95`, `EnvelopeFlowViewModel.kt:293-300, 311-312`.
- Scenario: breakfast 08:00 exists (used by `약봉투 1`), new envelope needs breakfast + dinner → `mealsAllKnown` false → both fields editable with breakfast pre-filled, but `meals_others` ("다른 약봉투도 바뀌어요") is shown only when `mealsEditing` is true. Editing 08:00 → 09:00 here silently moves `약봉투 1`'s future doses (correct per AC-10/D7) without the notice.
- Fix: show the notice whenever any needed slot already has a saved time and `othersUsingMeals > 0`.

### L-3 (Low / P3) Screen state holds drug names in a plain data class
- File: `EnvelopeState.kt:40-46, 92-137`.
- `DisplayExtras.drugNames: List<String>` inside the `data class EnvelopeUiState` means `toString()` prints the names, unlike T3's redacted `DrugName`/`PillEnvelopeParse`. No log call exists today (grep of envelope/capture code: 0), so this is defence in depth for AC-21/22.
- Fix: override `toString` in `DisplayExtras` (or keep a redacting wrapper type).

### L-4 (Low / P3, docs) Scope/AC text and in-scope documents not updated
- D-3 says "AC-06 문구 개정"; scope.md AC-06 still says every value is tappable. Scope "In scope · 문서" asks for MVP §6.2·§7·§10 amendment drafts — `product/MVP-요구사항.md` is unchanged in the diff (233/307 still exclude camera/OCR). Not an implementation defect but needed before H2 can close.

## 4. Known flaky failure — verdict
`MedicationAlarmTest.planStaysWithinTheIosBudgetForAnyMixOfEnvelopes` (UncompletedCoroutinesError under load) = **timeout flake caused by a slow test body on debug Kotlin/Native**, not a real defect (no suspended work left behind; standalone it passes in ~20 s against the 60 s `runTest` limit; JVM 1.1 s). See L-1 for the test-only fix.

## 5. Scope drift
- None functional beyond scope. Out-of-scope-looking changes are mechanical: `CheckinModel.kt` (removed `alarmKey=null` after the `PlannedNotification` field change), regenerated `project.pbxproj` (object id churn, adds `NSCameraUsageDescription`, test files), `check-network-capability.sh` allow-list + CAMERA, `MedicationAlarmTest/CheckinPlannerTest/MedicationPeriodEngineTest` fixtures excluding Bedtime.
- Product deviations by design decision (accepted): D-3 read-only extras, D-4 no editing of an existing envelope (edit = delete + new; manual editor only creates), delete-all moved from the editor to `내 약봉투`, T2-Q9 period-less v3 alarms are not shown as envelopes (still awaiting 현 confirmation in T2 part doc; no notifications before either).
- `EnvelopeFixturePlatform` (synthetic camera/OCR) lives in commonMain and ships in release binaries; it is reachable only from debug hosts (`Platform.isDebugBinary`, androidRelease `envelopeFixture = null`, Swift `#if DEBUG`). Acceptable; flagged for the safety reviewer.

## 6. Checks / coverage gaps
- Not run: XCUITest suite, Android instrumented/UI tests (T5: NOT_RUN on emulator), real-device camera/gallery/permission/settings round trip, iOS airplane mode, iOS container/packet probe, delivered-notification removal on device, relay round trip on a deployed worker.
- Android system back inside the envelope flow exits the activity (no BackHandler, T5 open item 3); photo is released via onStop, so privacy holds, but the flow is lost — senior-UX follow-up, not an AC.

## 7. Residual risks / QA handoff
- R-1 Android ML Kit usage statistics to `firebaselogging.googleapis.com` (user decided: keep with disclosure). The disclosure text (research consent doc, chooser hint "기기 안에서만 읽고 저장하지 않아요") must be updated before participant builds; the current repo text claims no external transmission only for the photo, which stays true, but the SDK telemetry is not mentioned.
- R-2 H2 (MVP doc amendment) and H1 IRB reporting still open (scope).
- QA flows: photo → confirm → slots → meals → review → save on SE3/ProMax large text; merged 2-envelope notification (no buttons, tap opens today), follow-ups naming only unanswered; per-envelope delete removes delivered notifications; v6 → v7 upgrade on a real participant DB; empty-device restore with 2 envelopes at the same minute; airplane-mode OCR on both platforms.

Status: NEEDS_CHANGES (one P2: M-1 AC-17 label). No P0/P1 found in the AC scope.
