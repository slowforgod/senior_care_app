# Basic QA (post-repair rerun): carefull-app-foundation-2026-10-07

## 후속 검증 목록 — 2026-11-17

이 목록은 기존 보고서의 미해결 항목을 후속 작업에 연결한다. 기존 QA 실행의 판정과 증거는 아래에 보존한다. 담당 agent는 아직 배정되지 않았다.

| 사례 / 수용 기준 | 막으려는 문제 | 실행 방법과 환경 | 기대 결과 | 실제 결과 / 판정 / 증거 | 다음 담당자 / 남은 일 / 재개 조건 |
|---|---|---|---|---|---|
| Android 시스템 바 / D-03 후속 | 구형 Android 화면 검사가 실행되지 않았는데 통과로 집계됨 | API 26–29 기기 또는 에뮬레이터에서 시스템 바 동작을 확인하고 `SystemBarsTest`의 결과 표시 검증 | 미실행 검사는 명시적 skip, 실제 화면 확인 결과는 별도 기록 | API 36 확인 PASS. API 26–29 화면 확인 NOT_RUN. 기존 테스트는 API 30 미만에서 조기 반환. [기존 결과](#d-d-03--android-system-bars-in-night-mode), [테스트 코드](../../../composeApp/src/androidInstrumentedTest/kotlin/carefull/ui/SystemBarsTest.kt) | 부모 Codex가 Implementation 담당자를 배정해 테스트의 미실행을 skip으로 표시하도록 수정하고 리뷰·QA에 넘긴다. 구형 환경의 실제 확인은 적절한 기기·이미지가 준비되면 QA가 수행한다. 담당 agent 미배정. |
| iOS 접근성 / D-04 | 화면 가장자리에 일부만 보이는 버튼의 접근성 이름 누락 가능성 | 작은 화면 iPhone에서 VoiceOver로 기존 D-04 재현 절차를 수행 | 대상 버튼의 이름과 동작이 VoiceOver에 전달됨 | Simulator 접근성 검사에서 빈 이름 관찰. 실제 VoiceOver 영향 NOT_RUN. [기존 결함과 재현 절차](#defects--repairs) | 부모 Codex가 native QA 담당자를 배정하고 실제 iPhone과 사용자 준비를 맞춘다. 실제 결과에 따라 Implementation에 반환하고, 중간 스크롤 위치의 접근성 검사 회귀 사례를 연결한다. 담당 agent 미배정. |

Executed 2026-10-09 (Asia/Seoul) by Basic QA lead Claude Opus 5.5 (`claude-opus-5-5`). Orca task `task_2685d32ee10d`, dispatch `ctx_6eda571cc090`. This report replaces the pre-repair QA report (task `task_ef74980cd409`, NEEDS_CHANGES on D-01). Pre-repair evidence remains under `evidence/` (top level). Every result below comes from this rerun on the repaired candidate, and pre-repair evidence was not reused as proof. All rerun evidence is under [`evidence/rerun/`](evidence/rerun/).

## Verdict

**Status: PASS (Basic QA scope; REPORT_ONLY).**

- All three repaired defects verify on the current candidate.
  - **D-01:** iOS labels, focus and the Xcode audit pass on iPhone 17 Pro and SE 3. On Android 16, a real TalkBack session announces the Korean label for all 5 inputs.
  - **D-02:** confirmed not to be a product defect. One tap focuses the next field after Return, both with a settled scroll and with no injected scroll at 0 s and 1 s delays, on both devices. Only a tap sent during an injected `swipeUp` deceleration is absorbed.
  - **D-03:** the system bars are dark-on-light in Android night mode on API 36.
- The automated verifier passes **14/14** with nonzero counts and zero skips: host 56, iosX64 59, Xcode 11/11, Android 87/87.
- Adjacent flows pass on iOS and Android.
- New finding **D-04** (P3, pre-existing, not in the repair delta): partly clipped controls at the viewport edge expose an empty iOS accessibility label. It needs a real VoiceOver check and does not block this repair QA.
- New finding **O-01** (P3, test quality): two candidate XCUITests assume iPhone 17 Pro geometry and fail on SE 3. This is not a product defect.
- iOS SQLCipher stays deferred by user decision (c). AC-09..AC-13 stay **PARTIAL**.
- Participant release: **NOT_IN_SCOPE**.

## Task / Mode / Candidate / Build

| Item | Value |
|---|---|
| Task | `carefull-app-foundation-2026-10-07`, Basic QA post-repair rerun (Regression + adjacent Task cases) |
| Mode | REPORT_ONLY. QA made no product, test, config or fixture edits and no commit, stage or reset. The only writes are this report and `evidence/rerun/**` (130 new files). |
| Model / auth | Requested `claude-opus-5-5`, running as `claude-opus-5-5`, so requested and effective match. `claude auth status`: `authMethod: claude.ai`, `apiProvider: firstParty`, subscription session. No `ANTHROPIC_API_KEY`, Bedrock, Vertex or Foundry environment is set. |
| Candidate | HEAD `1dfb70f2…` plus the dirty tree. The `candidate-sha256.txt` file has **129 entries** and SHA-256 **`10d62e48d56828d6df3ca583424b518df8f3d3be02af2d0a045ad712af10211b`**. Before testing, all 129 entries were OK and the digest matched. **After testing**, all 129 entries were OK and the digest was unchanged. A full-tree hash diff and `git status` diff, taken before and after, show changes only under `harness/05-basic-qa/carefull-app-foundation-2026-10-07/evidence/rerun/`. `git diff --check` exit 0. |
| Build | `scripts/verify-local.sh --with-emulator` built the Android `composeApp-debug.apk` (`carefull.foundation.dev`, min 26 / target 35) and the iOS Debug-iphonesimulator `iosApp.app` into gitignored `build/`. |
| App graph | `GraphMode.InMemoryDemo` on both platforms. The SQLCipher adapter is exercised only by Android instrumentation. |
| Data | Synthetic only: meal times, offsets and generated UUIDs. No participant data, no external transfer, no real calls, no backup restore. |

## Environment

- macOS (Darwin 25.6.0, Intel x86_64), Xcode 26.5, iOS Simulator runtime 26.5.
- **iPhone 17 Pro** `CEB78CCC…` (verifier destination; light and dark).
- **iPhone SE (3rd gen)** `A032E1EF…`: created by QA from installed device types and runtime, then **deleted** after the run. Nothing was downloaded.
- Android Emulator `Medium_Phone_API_36` (Android 16, Google Play image, Gboard, **TalkBack 16.0.0.738667889 preinstalled**). Booted with `-no-snapshot`.
- **API 26–29: no system image is installed.** The only image is `android-36/google_apis_playstore`, so those cases are NOT_RUN. Nothing was downloaded or provisioned.
- **QA-only probes.** XCUITest probes ran from a scratch copy outside the repository. That copy is byte-identical to the candidate (all non-harness manifest files compared) except for two appended test classes: the pre-repair `CarefullQAProbeUITests` and the new `CarefullQARerunUITests`. See [evidence/rerun/qa-rerun-probe-uitests.diff](evidence/rerun/qa-rerun-probe-uitests.diff). The product code under test is the candidate's.
- Android was driven with adb and uiautomator (the pre-repair helper `evidence/android/adbui.py`, copied to scratch with keyboard handling fixed).
- No QA subagents were used. The Simulator, emulator and Gradle state are shared, so parallel runners were unsafe.

## Cases

"Probe" names a QA-only XCUITest from the diff above. Log paths are relative to `evidence/rerun/`.

### A. Automated verifier (candidate itself)

| Case | AC | Command | Expected | Actual | Outcome | Evidence |
|---|---|---|---|---|---|---|
| R-A1 | AC-01 | `./scripts/verify-local.sh --with-emulator` | All steps PASS, exit 0 | **14/14 PASS, `EXIT=0`** | PASS | `qa-rerun-verify-local.log` |
| R-A2 | AC-02 | Schema runner | Valid accepted, invalid rejected | Passed inside the verifier (valid 14 / invalid 45, the same fixture set as the review) | PASS | same |
| R-A3 | AC-03..07, 09–11 (common) | Host JVM + iosX64 | >0 tests, 0 fail, 0 skip | **host 56/0/0, iosX64 59/0/0** | PASS | same |
| R-A4 | AC-08, D-01, D-02, AC-12/13 iOS partial | Simulator XCTest on 17 Pro | >0, 0 fail, 0 skip | **xcresult tests=11, passed=11, failed=0, skipped=0**. Includes `testTextInputsExposeAccessibleNames`, `testLargestTextNextFieldFocusesOnFirstTapAfterReturn` and 6 Keychain/backup hosted tests. | PASS | `qa-rerun-ios-uitest.xcresult` |
| R-A5 | AC-09..13 Android, D-01, D-03 | `connectedDebugAndroidTest` on API 36 | 0 fail/skip | **87 tests, 0 failures, 0 errors, 0 skipped**. Includes `AccessibilityTreeTest.everyTextInputHasAnAccessibleNameAndVisibleLabelRemains` and `SystemBarsTest.systemBarIconsStayDarkOnTheLightSurfaceInNightMode`. | PASS | `TEST-android-qa-rerun.xml` |
| R-A6 | AC-06, AC-14 | Clock grep, `git diff --check` | 0 hits / exit 0 | PASS | PASS | verifier log |

### B. D-01 — accessible names of text inputs

| Case | Platform | Steps | Expected | Actual | Outcome | Evidence |
|---|---|---|---|---|---|---|
| D01-i1 | iOS 17 Pro light | Candidate test `testTextInputsExposeAccessibleNames` (label + `.sufficientElementDescription` audit) | Labels present; 0 "no description" | Passed (in verifier) | PASS | R-A4 |
| D01-i2 | iOS 17 Pro **dark** | Same test with Simulator appearance dark | same | Passed | PASS | `ios-probe-r17dark.log` |
| D01-i3 | iOS **SE 3** | Same test | same | Passed. Labels: `아침/점심/저녁 식사 시간 (예: 08:00)`, `식사 몇 분 후 (기본 30분)` (value `30`), `알람 시각 (예: 21:00)` | PASS | `ios-probe-rse.log` |
| D01-i4 | iOS 17 Pro + SE 3 | Probe `testD01_FieldRoleNameAndFocus`: tap each of the 5 fields | Field takes keyboard focus; label equals the visible label; visible label stays | All 5 fields: `keyboard=true focus=true`, label correct, visible label count 1 on both devices. The probe's strict `.textField` (49) role assertion failed: Compose exposes the fields as **`.textView` (52)**, which is still an editable text role. This is a probe expectation error, not a defect. | PASS (role note) | `ios-probe-r17.log`, `ios-probe-rse.log` |
| D01-i5 | iOS 17 Pro light/dark, SE 3 | Probe `testQA11` (AX tree + full audit at top/bottom), `testQA13` (field attributes) | Buttons and chips labeled; fields named | All fields named; buttons and chips labeled; error message is a StaticText; chip `selected` exposed. Full-audit "no description" issues appeared only on the SE bottom pass, for partly clipped chips. This is **D-04**, not D-01. | PASS for D-01 | same logs |
| D01-a1 | Android 16 | uiautomator dump | Label present | Each `EditText` has an empty own `content-desc`. A non-focusable child `View` carries the Korean description, the shape the reviewer described. The visible label TextViews remain. | Observed | `android-ui-day.xml` |
| **D01-a2** | Android 16, **real TalkBack 16** | Enable TalkBack and verbose speech logging (synthetic data only). Focus each field by tap and record TalkBack's composed and spoken utterance. | The focused editable node announces its Korean label | Composed: `"Editing. Edit box. 아침 식사 시간 (예: 08:00)"`, `"… 점심 식사 시간 (예: 08:00)"`, `"… 저녁 식사 시간 (예: 08:00)"`, `"Editing. 30. Edit box. 식사 몇 분 후 (기본 30분)"`, `"Editing. Edit box. 알람 시각 (예: 21:00)"`. The spoken fragments match, with event `TYPE_VIEW_ACCESSIBILITY_FOCUSED`. | **PASS** | `android-talkback-speech.log`, `screens/A-R11-talkback-fixed-focused.png` |

TalkBack limits: an Android TTS engine produced the speech (locale `en_US` voice reading Korean text). The log, not audio, was the evidence. Focus moved by tapping a field: an adb tap gives the field input focus, and TalkBack then accessibility-focuses and announces it. TalkBack linear navigation (swipe or Alt+Arrow) could not be driven. adb key combos were ignored, emulator-console key events were not routed, and `sendevent` was denied. Afterwards, TalkBack was disabled, its log level reset to ERROR, "Display speech output" turned off, and the notification-permission flags cleared.

**VoiceOver: NOT_RUN.** VoiceOver is not available in the iOS Simulator. The AX tree and Xcode audit stand in for it.

### C. D-02 — first tap on the next field after Return at Accessibility XXXL

All cases use XXXL, type a time and press Return, then make **exactly one** tap on `offset`. "Moved" means the field frame changed between just before and just after the tap.

| Case | Device | Tap condition | 17 Pro result | SE 3 result | Outcome |
|---|---|---|---|---|---|
| D02-a | both | **Settled scroll.** Wait 2 s, slow-scroll to offset (1 swipe), wait until 3 identical frame reads, then tap. | keyboard=true, focus=true | keyboard=true, focus=true | **PASS** |
| D02-b0 | both | **No injected scroll, immediate.** Dinner and offset already on screen; Return; tap as soon as the keyboard is gone. | Frame shifted 3 pt (469.7 → 466.7) on keyboard dismissal; tap focused | Frame shifted 3.5 pt; tap focused | **PASS** |
| D02-b1 | both | **No injected scroll, 1 s after Return** | focused | focused | **PASS** |
| D02-c | both | **Tap during injected deceleration.** Original QA sequence: Return, then default-velocity `swipeUp` until hittable, then tap at once. | **moved=true** (488 → 441), **keyboard=false**; a second tap focused | **moved=true** (458.5 → 380), **keyboard=false**; a second tap focused | Reproduces the original symptom; harness artifact |
| D02-t | both | Candidate test `testLargestTextNextFieldFocusesOnFirstTapAfterReturn` (settled-scroll test) | Passed (verifier) | Passed (`D02_AFTER_TAP … keyboards=1 hasKeyboardFocus=true`) | PASS |
| D02-h | — | Human-touch replay | — | — | **NOT_RUN** (Simulator without a human operator; synthesized taps only) |

Conclusion: with no scroll injected, Return dismissal moves the field only ~3 pt, and a single tap focuses it even immediately. The lost first tap happens only when the tap lands while an injected `swipeUp` is still decelerating; the tap stops the scroll (standard scroll-view behavior). This agrees with the Implementation and Code Review classification. **D-02 is closed as a non-defect.** A human-touch replay remains a coverage gap. Evidence: `ios-probe-r17.log`, `ios-probe-rse.log`, `screens/ios/rse-D02*.png`.

The same mechanism explains the failures of the pre-repair probes `testQA06`/`testQA06b` on 17 Pro in this rerun: result taps were sent right after scroll swipes, and the host was also running the emulator. A frame-settled replay (`testR06`) recorded all three results correctly on both devices. A deliberate tap during deceleration (`testR06c`) was absorbed (`moved=true success=false`) on both devices. See section E.

### D. D-03 — Android system bars in night mode

| Case | Steps | Expected | Actual | Outcome | Evidence |
|---|---|---|---|---|---|
| D03-1 | API 36: `cmd uimode night yes`, relaunch the app, screenshot, read the window appearance | Dark status and navigation icons on the light app surface; readable | `mLastAppearance=LIGHT_STATUS_BARS LIGHT_NAVIGATION_BARS`. The screenshot shows a dark-grey clock and icons and a dark gesture bar on the light surface (pixel luminance ≈100 vs 244, about 5:1 estimated contrast). The app body stays light and readable. | **PASS** | `screens/A-R12-night-mode.png` |
| D03-2 | Night mode: open the delete confirmation | Readable | Inline confirmation "모든 기록을 삭제할까요? 되돌릴 수 없습니다." and buttons readable; cancel kept the data | PASS | `screens/A-R12b-night-delete-dialog.png` |
| D03-3 | Instrumentation `SystemBarsTest` (API 36) | Both LIGHT_* flags set | Passed within 87/87 | PASS | R-A5 |
| D03-4 | API 26–29 visual or behavior | — | No image installed; no download allowed | **NOT_RUN** | — |

Night mode was restored to `no` afterwards. The review's P3 still applies: `SystemBarsTest` returns early below API 30 and counts as passed there, so the API 26–29 gap stays open.

iOS dark appearance (17 Pro): the app keeps its fixed light scheme with a dark status-bar foreground, and the content is readable (`screens/ios/r17dark-QA-12-*.png`).

### E. Original vertical flow and adjacent regression

| Case | AC | Platform | Expected | Actual | Outcome | Evidence |
|---|---|---|---|---|---|---|
| E-01 vertical flow | AC-07/08 | iOS 17 Pro | Meals → after-meal 30 → save → open → result, read back | Candidate `testAfterMealFlowSavesScheduleAndRecordsResult` passed (verifier) | PASS | R-A4 |
| E-02 launch, read-only | AC-07 | iOS 17 Pro | Empty, no choices | Probe `testQA02` passed | PASS | `ios-probe-r17.log` |
| E-03 missing meal | AC-09 | iOS 17 Pro | Validation, no occurrences | `testQA03` passed | PASS | same |
| E-04 invalid input rejects the whole save | AC-09 | iOS 17 Pro | Correct message, no partial save | `testQA04` passed | PASS | same |
| E-05 offsets / midnight | AC-04/05 | iOS 17 Pro | Default 30; 22:15; 1440; 23:40 | `testQA05` passed | PASS | same |
| E-06 open read-only, each result on the opened occurrence | AC-07/08 | iOS 17 Pro + SE 3 | Opening changes nothing; each result lands on its own occurrence; choices close | Settled replay `testR06`, both devices: 22:00 → 건너뜀, 21:30 → 복용함, 22:30 → 기억 안 남, each `choicesClosed=true success=true recordedOnOpened=true`, and opening never changed status. The unsettled `testQA06`/`06b` failures are the scroll-deceleration artifact (C). | PASS | `ios-probe-r17c.log`, `ios-probe-rse.log`, `ios-probe-r17b.log` |
| E-07 rapid double save | AC-10 adj. | iOS 17 Pro | No duplicates | `testQA07` passed | PASS | `ios-probe-r17.log` |
| E-08 delete cancel / confirm / reuse / relaunch | AC-11 UI | iOS 17 Pro | Cancel keeps; confirm empties; new save works | `testQA08` passed | PASS | same |
| E-09 keyboard dismissal | AC-08 | iOS | Return and 저장 dismiss | Candidate flow test plus `testQA12` (`keyboard not dismissed` assertion) passed on 17 Pro light/dark and SE | PASS | logs |
| E-10 touch targets | AC-08 | iOS 17 Pro light/dark, SE 3 | ≥ 44 pt, hittable, not clipped (keyboard dismissed) | `testQA12`: save, results and delete are all 56 pt and hittable on every variant | PASS | `ios-probe-rse.log`, `ios-probe-r17dark.log` |
| E-11 largest text | AC-08 | iOS 17 Pro + SE 3 | Labels wrap without overlap; targets ≥ 44 | Candidate `testLargestAccessibilityTextSizeKeepsTargetsUsable` passed on both; `testQA14` focused each field on the first tap. Its failure was only a probe step (no keyboard "Done" key on the number pad). | PASS | logs |
| E-12 Android launch | AC-07 | Android 16 | Empty today | `오늘 예정된 알람이 없습니다.` | PASS | `android-smoke-rerun.log`, `screens/A-R01-launch.png` |
| E-13 Android validation | AC-09 | Android 16 | Missing meal; meal `25:00`; offset `0` each blocked | "식사 시간을 먼저 입력해 주세요." / "식사 시간을 시:분 형식(예: 08:00)으로 입력해 주세요." / "알람 간격을 1분에서 1440분 사이 숫자로 입력해 주세요.", with 0 occurrences | PASS | same |
| E-14 Android flow | AC-07/08 | Android 16 | 21:30/22:30 예정; open does not mutate; result on the opened occurrence | `저장했습니다.` with `21:30 · 예정` and `22:30 · 예정`. After open (no pick), both stay 예정 and the choices are shown. After 건너뜀: `기록했습니다.`, `21:30 · 응답함: 건너뜀`, `22:30 · 예정` | PASS | `screens/A-R05-saved.png`, `A-R07-recorded.png` |
| E-15 Android delete | AC-11 UI | Android 16 | Cancel keeps; confirm empties | Cancel kept the data; confirm gave `모든 기록을 삭제했습니다.` and an empty list | PASS | `screens/A-R09-deleted.png` |
| E-16 Android IME Back | adjacent | Android 16 | Back with the soft keyboard up hides the keyboard; the app stays | With the normal Gboard soft keyboard, Back hid the IME and the app stayed foreground (`app still foreground after IME Back: True`) | PASS | `android-smoke-rerun.log` |

Environment note for E-16: an earlier attempt to inject Alt+Arrow through the emulator console put Gboard into its physical-keyboard (floating toolbar) mode. In that QA-induced mode the toolbar IME did not consume Back, so Back closed the activity. After an emulator cold restart this did not recur. It is classified as an environment artifact, not a product defect (`android-back-ime-probe.log`).

## Defects / Repairs

REPORT_ONLY: QA made no repairs.

| ID | Status in this rerun | Severity | Notes |
|---|---|---|---|
| D-01 | **Verified fixed** | — | iOS: labels and audit pass on 17 Pro (light/dark) and SE 3, and every field takes focus. Android: real TalkBack announces all 5 labels. |
| D-02 | **Closed (not a product defect)** | — | Settled and no-scroll single taps focus the field. Only an injected-deceleration tap is lost. Human touch NOT_RUN. |
| D-03 | **Verified fixed on API 36** | — | Screenshot and flags pass. API 26–29 NOT_RUN (review P3 kept). |
| **D-04 (new)** | Open, pre-existing | **P3** (a11y, needs human confirmation) | **A partly clipped control at the viewport edge exposes an empty iOS accessibility label.** Repro (17 Pro dark and SE 3): save 3 meals, open an alarm, scroll to the top, then one slow `swipeUp`. The mode chips are clipped at the top edge (`mode_After` frame h=41.5 or 31 instead of 56, `label=''`). `performAccessibilityAudit(.sufficientElementDescription)` then reports "Element has no description" for `mode_Before`/`mode_After`/`mode_Fixed` plus the bottom-edge button (`result_skipped` or `delete_all`). Fully visible controls are labeled, and fully off-screen controls are not audited. Probable cause: Compose iOS derives the button label from a child text node that is clipped out of the viewport. The chips and buttons are **not** in the D-01..D-03 repair delta, so this is not a regression. Impact on a real VoiceOver user, who normally scrolls a focused element fully into view, is **unverified**. Suggested follow-up: put explicit `contentDescription`/merged semantics on the chips and result/delete buttons, and add an audit at intermediate scroll positions (as in probe `testR11`). Evidence: `ios-probe-rse3.log`, `ios-probe-r17dark.log`, `ios-probe-rse.log`. |
| **O-01 (new)** | Open | **P3** (test quality, not product) | **Two candidate XCUITests are not portable to iPhone SE 3.** `testLaunchRendersMedicationScreen` asserts title `minY ≥ 44`, but SE has a 20 pt status bar, so the title at 36 pt is correct. `testAfterMealFlowSavesScheduleAndRecordsResult` measures 저장 while the keyboard is up, so the visible frame is 12 pt high and the 44 pt assertion fails. With the keyboard dismissed, the same button is 56 pt (`testQA12`). On the verifier destination (17 Pro) both pass. Suggestion: derive the status-bar inset from the device and dismiss the keyboard or scroll before measuring targets. Evidence: `ios-probe-rse.log`. |
| Review P3 (kept) | Open | P3 | `SystemBarsTest` returns early (and counts as passed) below API 30, and no API 26–29 image is available. |

Proposed regression cases (for Implementation if these items are taken up): the `testR11` intermediate-scroll audit (D-04); SE-aware status-bar and touch-target assertions (O-01); for D-02, keep the settled-scroll test and optionally add the no-injected-scroll variant `testD02b0`.

## Original flow / Adjacent flow

- **Original flow:** meals → after-meal 30 → today → open → result, with repository read-back. Passes on iOS 17 Pro (candidate test and probes), iOS SE 3 (settled replay `testR06`) and Android 16 (E-14).
- **Adjacent flows:** validation (E-03/04, E-13); offsets and midnight (E-05); double save (E-07); delete (E-08, E-15); keyboard and IME Back (E-09, E-16); touch targets (E-10); largest text (E-11, D-02); light and dark appearance (D01-i2, D-03, E-10). All passed. The only new items are the P3 findings D-04 and O-01.

## Review after repair

QA changed no code, tests, config or fixtures. The candidate manifest digest `10d62e48…211b` is unchanged before and after. The Code Review PASS (task `task_4f3a9dfdd586` / `ctx_135f945c46b9`) therefore covers this exact candidate. A future fix for D-04 or O-01 would make a new candidate that must go Implementation → Code Review → Basic QA; these results must not be reused for it.

## Not tested / Blockers

| Item | Status | Reason |
|---|---|---|
| iOS encrypted DB: SQLCipher linkage, open/reopen/wrong-key/raw bytes, the iOS SQL adapter contract/security suite, exclusion on the real DB/WAL/SHM | NOT_RUN | Deferred by user decision (c); not in this candidate. QA did not modify or decide anything about it. The iOS hosted tests cover Keychain and synthetic files only and are **not** an encrypted-iOS-DB PASS. |
| Real VoiceOver session | NOT_RUN | Not available in the Simulator. AX tree and audit were used instead. Also needed to judge D-04. |
| TalkBack linear swipe or keyboard navigation | NOT_RUN | Could not be injected (see D01-a2). Focus-and-announce on each field was run with real TalkBack. |
| D-02 human-touch replay | NOT_RUN | No human operator; synthesized taps only. |
| D-03 on API 26–29 | NOT_RUN | No installed system image; a download was not authorized. |
| iOS repository-failure UI on the Simulator | NOT_RUN | No injection seam in the app build. Covered by VM tests (host and iosX64) and Android SQL rollback in the 87/87 run. |
| Persistent restart in the running app | NOT_RUN | The running app uses the in-memory graph by design. Reopen is proven by Android SQL instrumentation only. |
| Real backup/restore, physical devices, signing | NOT_RUN | Out of scope (D-11). Backup rules and attributes are covered by automated tests only. |
| Notifications, server sync, auth/lock, content delivery | NOT_RUN | Not implemented / out of scope. |
| Participant release | NOT_IN_SCOPE | — |

Blockers: none. Every mandatory selected case ran.

## AC status (this candidate)

| AC | Status | Basis |
|---|---|---|
| AC-01 | DONE | R-A1 14/14, exit 0 |
| AC-02 | DONE | R-A2 |
| AC-03 | DONE | R-A3 (both targets, 0 skips) |
| AC-04 | DONE | R-A3 + E-05 |
| AC-05 | DONE | R-A3 + E-05 |
| AC-06 | DONE | R-A3 + clock grep |
| AC-07 | DONE | E-01/02/06/14 |
| AC-08 | DONE | E-01, E-06, E-10, E-11, D-01. VoiceOver audio and human touch are QA gaps, not AC-08 requirements. |
| AC-09 | PARTIAL | Common and Android SQL pass; the iOS SQL failure path is deferred (c) |
| AC-10 | PARTIAL | Memory and Android SQL contract suites pass; iOS SQL deferred |
| AC-11 | PARTIAL | Memory and Android SQL pass; UI delete passes on both platforms; iOS SQL deferred |
| AC-12 | PARTIAL | Android SQLCipher/Keystore and iOS Keychain pass; iOS encrypted DB NOT_RUN (c) |
| AC-13 | PARTIAL | Android rules and paths plus iOS Keychain/synthetic-file read-back pass; iOS real DB and real restore NOT_RUN |
| AC-14 | DONE | Manifest unchanged; QA writes are confined to this stage directory; no new commit |

## Status

**PASS.** D-01 is verified fixed and D-03 is verified on API 36. D-02 is confirmed as a harness timing artifact. The verifier passes 14/14 (host 56, iosX64 59, Xcode 11, Android 87, all with 0 skips and 0 failures), and the original and adjacent flows pass on both platforms. The open P3 items (D-04, O-01, the API 26–29 test bypass) are non-blocking and recorded for follow-up.

**Participant release: NOT_IN_SCOPE.**

## Handoff

- Next owner: **coordinator**. Decide whether to send D-04 (after a real VoiceOver check) and O-01 to a follow-up Implementation task. Neither blocks this foundation candidate.
- The **iOS SQLCipher integration** (option (c) deferral) is still open; AC-09..AC-13 stay PARTIAL until it is done.
- Environment left behind:
  - The emulator is shut down, with night mode `no`.
  - TalkBack is disabled, its log level reset to ERROR, speech display off, and its notification-permission flags cleared.
  - The debug APK is still installed on the AVD (synthetic data only).
  - The QA SE 3 simulator is deleted. 17 Pro is shut down with its appearance set back to light.
  - Scratch probe copy: session scratchpad only.
