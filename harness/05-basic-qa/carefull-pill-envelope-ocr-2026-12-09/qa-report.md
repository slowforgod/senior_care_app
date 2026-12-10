# Basic QA report: carefull-pill-envelope-ocr-2026-12-09

```text
Task / Mode: carefull-pill-envelope-ocr-2026-12-09 / Task (REPORT_ONLY)
Candidate: /Users/user/Desktop/harness/carefull-impl-cand2, branch impl-ocr-cand2, HEAD 30fddb1 (code = Code-Review-PASSED 8442240; later commit docs only)
Build: Android debug+release APK, iOS Debug (x86_64 Simulator) + Release (simulator)
Environment: macOS Darwin 25.6 (Intel), Xcode sim iOS 18.x SE3 "Carefull SE3 senior-ui" 44087A30 and iPhone 17 Pro Max AB3946AE, Android emulator Medium_Phone_API_36, node 23.11, machine-wide sim lock held for every run.
Candidate untouched: git status clean after all runs (git-ignored additions only: iosApp/iosApp/Secrets.xcconfig, android-secrets.properties, build/*). Scratch copies: qa/probe, qa/relaycopy.
Status: NEEDS_CHANGES (2 FAIL attributable to the candidate: stale Android tests/script; see defects)
Participant release: NOT_IN_SCOPE
```

Evidence files are in this directory (logs A-*, B-*, C-*, D-*, E-*, xcresults, shots/, parser-probe-output.txt).

## A. Automated / policy

| ID | Case | Command | Expected | Actual | Result | Class |
|---|---|---|---|---|---|---|
| A1 | iOS native unit tests | `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:iosX64Test` (A-iosx64.log) | all pass | 775 tests, 0 fail/skip, 6m07s | PASS | N/A |
| A2 | Android JVM unit + APKs | `./gradlew :composeApp:testDebugUnitTest :composeApp:assembleDebug :composeApp:assembleRelease` (A-android-unit.log) | all pass, both APKs built | 656 tests, 0 fail/skip, BUILD SUCCESSFUL | PASS | N/A |
| A3 | Contract verify | `python3 scripts/verify-contracts.py` | 0 failures | schemas=1 valid=29 invalid=70 failures=0 | PASS | N/A |
| A4 | Relay tests + tsc | `node --test test/*.test.ts` in git-archive copy with build/app-assets linked; `tsc --noEmit` (relay-test.log) | pass | 187 tests, 185 pass, 0 fail, 2 skipped (environment); tsc clean | PASS | N/A |
| A5 | check-network-capability android-manifest | script mode | only reviewed perms (CAMERA included) | rc=0 | PASS | N/A |
| A6 | check-network-capability sources | script mode | rc 0 | rc=0 (68 allowed hits, only Ktor stack) | PASS | N/A |
| A7 | check-network-capability release-apk | script mode | debug-only strings 0 in release | debug 4 / release 0 | PASS | N/A |
| A8 | check-backup-rules.sh | script | both rule sets exclude store | rc=0 | PASS | N/A |
| A9 | check-network-capability ios-linkage | script mode (Debug app) | SQLCipher embedded, no system SQLite | rc=0 | PASS | N/A |
| A10 | check-network-capability ios-symbols | script mode | rc 0 | FAIL: `NWPathMonitor` / `nw_path_monitor_*` imports in iosApp.debug.dylib. They come from `IosNetworkMonitor.kt` (path status only, allowed by `sources` mode); that file and the symbols mode are unchanged by the candidate (script diff vs 0c731d7 = 4 lines, unrelated). Pre-existing gate inconsistency, not envelope code | FAIL (pre-existing, not candidate-caused) | TEST_DEFECT |
| A11 | check-network-capability ios-release | script mode after `mkdir -p build/evidence` (first try failed: TOOL_ERROR, script needs that dir) | debug-only strings absent from Release | debug 5 / Release 0, rc=0 | PASS | N/A |
| A12 | Release builds carry no fixture strings | `strings` on Release iOS image and release APK dex for `CAREFULL_TEST_ENVELOPE`, `carefull.test_envelope`, `가상시럽` | 0 | iOS Release app 0, Android release dex 0 (review concern from T5 §7.1 cleared) | PASS | N/A |
| A13 | envelope_privacy_probe selftest | `python3 -I scripts/envelope_privacy_probe.py selftest` | controls behave | rc=0 | PASS | N/A |
| A14 | AC-22 schema/payload (contract) | inspected `contracts/mvp-v1/sync-event.schema.json` properties of every payload def; grep contracts/relay/migrations/contract package for drug/syrup/storage/ml; own jsonschema probe adding drug_name, syrup_ml, storage, label, medication_name to a valid v1.1 period event at payload level and top level | no such field; extras rejected | no property in schema (only `envelope_no`, dates, schedule_id; schema text says the label is never sent); all 10 probes REJECTED; relay "AC-22 allowlist" test and Kotlin `ContractFixtureTest` pass; SqlQaHistorySuite asserts no medicine/drug/name/_ml/storage columns | PASS | N/A |
| A15 | Parser safety probes of my own design (scratch copy only, qa/probe, output parser-probe-output.txt) | 33 inputs through `PillEnvelopeParser` + `SlotSuggester` + `PillAlarmMapping` | see below | 32 as expected; O2 (100일분) read as Read(100) which is within the parser's 1..365 range with attention flag from 91 (my expectation was wrong, not a defect) | PASS | N/A |

A15 detail (all PASS): non-envelope text (receipt, empty, blank lines, prose with "3일 후", 진료비 내역) all Reject with no value read; conflicting doses 3 vs 2 -> Conflict, NoPreselection; conflicting days 3 vs 5 -> Conflict; 식후 30분 vs 1시간 -> Conflict(30,60) and needsChoice; 식전+식후 both kept and needsChoice; `8시간마다` -> IntervalHours, ManualFixedTime; `1일 5회`, `6회`, `30회` -> FivePlusPerDay manual (30회 doses NotRead); 필요시 -> AsNeeded manual; 격일 and `2일 간격` -> NotDaily manual, `2일 간격` not read as 2 days; `식후 즉시` and the OCR-split `식후 / 즉시` and `식사 직후` -> AfterMealImmediately Read(0); `취침전`, `취침 30분 전` (30), `자기 전` -> Bedtime; 취침전 with 1일 3회 -> NoPreselection; 식후 1시간 -> 60; `식후 0분` and `1500분` -> offset NotRead (never settled by a bad number); 식간 -> unsupported, manual; syrup 5ml -> 50 tenths, 2.5ml -> 25, 냉장/실온 read but display-only: they do not change SlotSuggester output, ml+storage alone Reject, `PillEnvelopeParse.toString()` prints only the outcome (no drug name leak); spaced OCR `1 일 3 회` read; `0일분` and `1일 0회` not read. PillAlarmMapping: Before 30, After 30, Immediately offset 0, Immediately+30 rejected, Bedtime 30 (45 explicit), mismatched slot/kind rejected, After 0 and 1441 rejected, After 60 ok.

## B. iOS Simulator (build: `xcodebuild ... build-for-testing`, SE3, Debug, derivedData build/ios-derived)

Full scheme run on SE3 (B-full.xcresult, `-skip-testing:iosAppTests/NetworkControlHostedTests`): 54 tests, 51 pass, 3 fail.

| ID | Case | Result | Notes |
|---|---|---|---|
| B1 | EnvelopeFlowUITests, 10 tests (entries/chooser, full read -> confirm -> meals -> review -> save creates alarms only at save, blank values block confirm, several timings never merged, conflicting minutes must be chosen, many doses -> manual editor, reject popup D15 text + 3 fixed buttons + nothing created, denied camera, background drops photo, list/detail/delete one envelope keeps meal times) + screenshot test | PASS (all 11) | B-full.xcresult |
| B2 | Existing suites: CarefullFlowUITests, hosted Keychain/encrypted-store tests, others | PASS | 40 of 43 non-envelope pass |
| B3 | CheckinFlowUITests.testQuestionReplyRoutesToAsk | PASS when the repo's fake relay (`docs/qa-evidence/checkin/fake_relay.py`, 127.0.0.1:8787) is running (B2.xcresult); FAIL in the full run without it | BLOCKED_ENV in the full run (needs live/fake relay), PASS with relay |
| B4 | CheckinFlowUITests.testPopupSendShowsBubbles | FAIL in full run and in B2 run, PASS in a third isolated run with fake relay (D-testPopupSendShowsBubbles) | flaky, check-in code untouched except removal of `alarmKey = null` argument in CheckinModel.kt; cause UNKNOWN (timing), classify BLOCKED/known flake, not envelope |
| B5 | CheckinFlowUITests.testOver1000CharsKeepsTextAndShowsMessage | FAIL x3 (full, B2, isolated D) even with fake relay: types 1001 characters and expects "1000자" message | not envelope related; cause UNKNOWN (possibly keyboard/typing speed in this simulator); should be re-run on the base 0c731d7 to prove pre-existing (NOT done) | 
| B6 | Manual drive on SE3 with `-CAREFULL_TEST_ENVELOPE full` (simctl launch + simulator tool): home -> 약봉투 찍어서 알람설정하기 -> chooser (camera/gallery/manual) -> synthetic photo -> confirm -> slots (3 preselected "기본으로 골랐어요") -> meal times | PASS up to meal times; the simulator text tool could not enter text into the Compose time fields (paste ignored), so review -> save was not manually completed | review -> save is covered by B1 `testFullReadingConfirmedAndSaved...` |
| B7 | Reject popup (3 buttons) | PASS (B1 + screenshots) | |
| B8 | Multi-timing chooser; conflicting minutes forced choice | PASS (B1 tests + screenshots s08, s11) | |
| B9 | Two envelopes at the same time -> merged dose card (UI) | NOT_RUN in UI (no existing UI test, manual text entry blocked); covered by unit tests `MedicationAlarmTest` (merge, per-envelope response, reminder text) which pass in A1/A2 | needs UI/real-device confirmation |
| B10 | Per-envelope delete keeps other envelope and meal times | PASS (B1 `testListDetailAndDeleteOne...`) | |
| B11 | 전체 삭제 unchanged | PASS (CarefullFlowUITests `testDeleteCancelKeepsDataConfirmEmptiesAcrossRestart`) | |
| B12 | Existing-user single schedule appears as 약봉투 1 | NOT_RUN in UI: no fixture/migration seed path in the app. Unit/contract coverage passes (`CareEngineEnvelopeTest`, `EnvelopeViewModelTest`, relay legacy tests, `28-v11-result-legacy-schedule` fixture) | needs a seeded-upgrade run on a device |
| B13 | Screenshots, 4 combos x 11 screens (SE3/Pro Max, default/XXXL) | captured, judged below | shots/ |
| B14 | Real camera, gallery picker, permission re-grant, OCR accuracy on real envelopes, app-switcher shield | NOT_RUN | real iPhone |
| B15 | Airplane-mode OCR, iOS container file diff, packet capture | NOT_RUN | needs real device / sudo collector |

### UX judgement against senior guidelines (screenshots in shots/)
- Default size, both phones: one primary action per screen, large type, buttons full width (>= 56 pt tall, well above 44 pt), "돌아가기" boxed button. Slots screen (check rows with text "선택됨/선택 안 됨", not color only) and meal-time screen are clear. PASS.
- Reject popup default size: three stacked buttons, text complete. Pro Max XXXL: complete. **SE3 XXXL: the third button (직접 입력하기) is cut off at the bottom of the popup** (shots/se3-large-s09-reject.png). The XCUITest passes only by scrolling. A person with the largest text on the smallest phone sees a popup with two actions and no sign of a third. UX finding (needs a scroll hint or a scrollable popup body). Not a functional failure.
- SE3 XXXL confirm screen (s03, s07): after title, photo strip and intro sentence, the list of values is entirely below the fold (about 170 pt scroll window, "▼ 아래에 더 있어요" shown); the title "사진에서 읽은 내용" breaks mid-word ("내 / 용"). SE3 XXXL timing chooser (s08) shows one option clipped under the fade. Implementer already flagged this (T5 §7.4). Content is reachable and nothing is lost, but the central review task needs scroll on the smallest phone at the largest size. UX concern, left to the design owner.
- SE3 default confirm screen: only the first value card ("하루에 먹는 횟수 3번") is visible before scrolling; fixed bottom buttons take about 40 percent of the height. Acceptable with the scroll hint, noted.
- Pro Max XXXL: review (s06) readable, button visible, "아래에 더 있어요" hint present. No truncation of key text found.

## C. Android emulator (Medium_Phone_API_36, cold boot ~50 s, emulator killed afterwards)

| ID | Case | Result | Notes |
|---|---|---|---|
| C1 | `./gradlew :composeApp:connectedDebugAndroidTest` (C-connected.log) | 743 tests, 742 pass, 1 FAIL | includes envelope capture tests (AndroidImageNormalizerTest, EnvelopePhotoSessionTest, MlKitTextRecognizerTest, OrderReadingRowsTest) and the shared SQL, notifier and delivery suites: PASS |
| C1a | `AccessibilityTreeTest.everyTextInputHasAnAccessibleNameAndVisibleLabelRemains` | **FAIL** "no EditText nodes found in the accessibility tree" after 30 s | PRODUCT/TEST: the test (not changed by the candidate, last touched in 549c7b6) expects >= 4 text inputs on the first medication screen. The candidate intentionally replaced that screen with the two entry buttons (D-4, D-8), so the test is stale. Needs an updated test (point it at the manual editor or meal-time screen). Class: TEST_DEFECT introduced by the UI change, was not updated or run by the implementer (T5 says Android UI tests NOT_RUN) |
| C2 | `scripts/android_installed_flow.py` (all 5 scenarios: restart, failure, postcommit, lostkey, delete) | **FAIL** all 5, "timed out waiting for first screen" (C-flow.log, C-installed/FAIL-*.png) | script waits for the text "복약 시간 관리", which does not exist in commonMain at base 0c731d7 either; and it does not pass `carefull.test_session=1`, so the app stops at the consent/login screen (screenshot). Pre-existing stale script, not caused by the candidate. Class: TEST_DEFECT, BLOCKED for installed-app flows. The emulator also still had airplane mode on from an earlier offline run |
| C3 | No envelope scenario exists in android_installed_flow.py; Android fixture camera path (`carefull.test_envelope`) manual drive | NOT_RUN | not driven; only compiled. Needs a debug-session launch with extras `carefull.test_session=1` + `carefull.test_envelope=full` (not done for time) |
| C4 | Android onStop photo release, Photo Picker, CameraX, ML Kit on real camera, "Don't keep activities" capture | NOT_RUN | real device |
| C5 | `envelope_privacy_probe.py selftest` | PASS (A13) | the app-container diff/pcap probes need a driven flow: NOT_RUN |

## Defects

1. **QA-D1 (FAIL, TEST_DEFECT, candidate-introduced): Android instrumented `AccessibilityTreeTest` fails.** Repro: boot Medium_Phone_API_36, `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:connectedDebugAndroidTest`; the one failing test is `carefull.ui.AccessibilityTreeTest.everyTextInputHasAnAccessibleNameAndVisibleLabelRemains`. Cause: first screen no longer has text inputs. Suggested fix: retarget the test to a screen with inputs (manual editor, meal times), then re-run.
2. **QA-D2 (FAIL, TEST_DEFECT, pre-existing): `scripts/android_installed_flow.py` cannot start any scenario**, so restart/failure/postcommit/lostkey/delete flows on Android are unverified for this candidate. Repro: `python3 -I scripts/android_installed_flow.py` on the emulator. Fix: add the session extra and the new first-screen text to the script. Not caused by the candidate, but leaves the Android persistence flows unverified.
3. **QA-D3 (FAIL, pre-existing gate): `check-network-capability.sh ios-symbols`** reports NWPathMonitor imports (path-status monitor allowed elsewhere). Policy owner to reconcile the gate with the `sources` allow-list.
4. **QA-D4 (FAIL, cause UNKNOWN, unrelated to envelope): `CheckinFlowUITests.testOver1000CharsKeepsTextAndShowsMessage`** fails 3 of 3; and `testPopupSendShowsBubbles` is flaky (fail, fail, pass). Repro: `xcodebuild ... -only-testing:iosAppUITests/CheckinFlowUITests/testOver1000CharsKeepsTextAndShowsMessage test-without-building` on the SE3 sim with the fake relay on port 8787. A baseline run on 0c731d7 was not done, so I cannot claim it pre-existing.
5. UX findings (not FAIL): SE3 largest text clips the third reject-popup button and shows almost no values on the confirm screen (see section B).

Residual from the Code Review that I did not test: R-1 (24-time planner cap on the day after an envelope ends) is low and reproduced by the reviewer only; I did not re-run it. R-2 (docs marker) is docs only.

## Counts

PASS 20 (A1-A9, A11-A15, B1, B2, B7, B8, B10, B11); FAIL 4 (A10 pre-existing gate, B5 unrelated check-in test, C1a stale Android a11y test, C2 stale Android installed-flow script); BLOCKED 2 (B3 needs relay, passes with fake relay; B4 flaky check-in test); NOT_RUN 6 (B9 UI, B12 UI, B14, B15, C3, C4). B6 manual drive is partial (stopped at meal-time entry because the simulator tool could not type into Compose fields).
