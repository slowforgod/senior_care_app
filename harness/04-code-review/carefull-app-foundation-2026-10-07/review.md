# Code Review — carefull-app-foundation-2026-10-07

Reviewed: 2026-10-09 (Asia/Seoul)  
Stage: Code Review, re-review after Basic QA defect repairs  
Pipeline task: `carefull-app-foundation-2026-10-07`  
Orca worker: task `task_4f3a9dfdd586`, dispatch `ctx_135f945c46b9`

## Verdict

**Status: PASS (review scope only).** D-01 and D-03 have implementation and current-candidate automated evidence sufficient for Basic QA to re-run them. D-02 is not supported as a product defect by the preserved reproduction: both failing runs inject an XCUITest `swipeUp`, and the failed tap moves the field while stopping that scroll; after the frame settles, one tap focuses the field on both tested Simulators. No P0, P1, or P2 implementation defect remains in the repaired scope.

One non-blocking P3 test-coverage finding remains: the Android system-bar test silently returns on API 26–29 even though the app supports those versions. Basic QA may proceed on the exact candidate below and should retain that version gap explicitly.

This PASS does not claim full foundation completion or participant-release readiness. By approved option (c), iOS SQLCipher integration, the iOS SQL adapter, real encrypted iOS DB/sidecar backup application, and their native contract/security tests remain deferred; AC-09 through AC-13 therefore remain `PARTIAL`, not defects introduced by this repair.

## Task / Base / Reviewed candidate

- Base: `1dfb70f2fa446a392947d31b2fb445b20bdd8b4a` on `main`.
- Comparison basis: base plus the pre-existing dirty worktree recorded by `baseline-status.txt` and `baseline-sha256.txt`, versus the current uncommitted candidate.
- Exact model receipt: Orca `launch.requested = codex / gpt-5.6-sol / null` and `launch.effective = codex / gpt-5.6-sol / null`; they match.
- Candidate manifest: `candidate-sha256.txt`, 129 entries, SHA-256 `10d62e48d56828d6df3ca583424b518df8f3d3be02af2d0a045ad712af10211b`.
- `shasum -a 256 -c candidate-sha256.txt`: PASS before this report update; all 129 entries matched.
- Pre-repair manifest: `candidate-sha256.before-d01-d03.txt`, SHA-256 `2177151060b0ef0fe426146ef81e95d4b149e9bf21b4367653f09f07ca7bc79a`.
- Manifest-to-manifest repair delta is exactly five paths: three changed (`MedicationFlowScreen.kt`, `MainActivity.kt`, `CarefullFlowUITests.swift`) and two added (`AccessibilityTreeTest.kt`, `SystemBarsTest.kt`). No domain, contract, persistence, SQLCipher, schema, fixture, product, or research file changed in the repair.
- Current repair evidence set: 116 files; deterministic sorted leaf-manifest digest `b4e109581d5ed0b4f05b60626268be41335e1eb19258a7771e4aa68bb0f8b6f8`.
- Key current evidence hashes: `verify-final3.log` `9f41a4d1…97bde2`; `TEST-android-final3.xml` `6b9b44a6…ed234`; `d01-d02-green-se.log` `3a0ca3f9…d3626`; `d01-d03-green-android-full.log` `6b11d4fc…e9b4f`.
- `git diff --check`: PASS.

The report is outside the 129-entry candidate manifest. Updating this report therefore does not change the reviewed product candidate.

### Existing user changes versus candidate changes

The dirty tree predates implementation and includes the user's modified documents, deletions, and untracked materials recorded in the baseline files. A fresh baseline hash check shows only the two D-09-authorized documents differ from their baseline hashes: `product/MVP-요구사항.md` and `research/데이터-모델-RAG-실험-구현-순서.md`. All other baseline-hashed user files still match; pre-existing deletions remain deletions; no commit, reset, staging, or candidate-file edit was performed by this review.

The current-stage repair itself is only the five-path delta listed above plus implementation plan/evidence/manifest bookkeeping. The historical iOS `downloadPlatform` attempt remains classified exactly as instructed: it preceded the no-download reply and is not a post-instruction violation.

## Focused repair review

### D-01 — accessible text-input names

**iOS: resolved.** `MedicationFlowScreen.kt:202-213` adds the field label through Compose semantics on the actual `OutlinedTextField`. The current XCUITest at `CarefullFlowUITests.swift:89-124` checks all five fields' labels and runs the sufficient-element-description audit. Current-candidate evidence reports 11/11 Xcode tests passing and shows the field accessibility labels populated on both iPhone 17 Pro and SE 3.

**Android: materially accessible to current Google TalkBack; not an unresolved implementation finding.** The Android node exported by Compose keeps the editable `EditText` focus target unnamed on its own node and exposes the new content description on a non-focusable child. That shape is unusual, but it matches current TalkBack behavior rather than relying only on the implementation note:

- `AccessibilityTreeTest.kt:47-75` observes the actual platform `AccessibilityNodeInfo` tree and confirms each editable node has the expected Korean description in a non-focusable descendant while the visible label remains present.
- The current Android result XML records this test and the system-bar test in the 87/87, zero-failure, zero-skip run.
- Google TalkBack source at commit `229212fdf5842191d0a93fc95d9ca1423b346866` treats a focusable node with a non-actionable speaking child as speakable (`AccessibilityNodeInfoUtils.java:883-924, 1001-1090`) and, when the focused node's own content description is empty, recursively appends visible, non-accessibility-focusable child descriptions (`TreeNodesDescription.java:275-340`). See [focus/speaking-node logic](https://github.com/google/talkback/blob/229212fdf5842191d0a93fc95d9ca1423b346866/utils/src/main/java/com/google/android/accessibility/utils/AccessibilityNodeInfoUtils.java#L883-L924) and [description aggregation](https://github.com/google/talkback/blob/229212fdf5842191d0a93fc95d9ca1423b346866/talkback/src/main/java/com/google/android/accessibility/talkback/compositor/roledescription/TreeNodesDescription.java#L275-L340).

This establishes material TalkBack accessibility for the observed tree. It does not prove identical behavior for every Android accessibility service, and no real TalkBack audio session was run; that remains a Basic QA coverage gap, not a confirmed defect.

### D-02 — first tap after Return at Accessibility XXXL

**Closed as an automation/scroll timing artifact; no product change required.** The original QA probe and repair reproduction both call `scrollTo`, which performs `swipeUp`, before tapping the offset field. In the failing SE run the offset frame moves from y=354 to y=344.5 during the tap and no keyboard appears; in the original QA replays the first tap similarly moves the field by 16–20pt, while the second focuses it. The same repair test passes on 17 Pro, and on SE after waiting for a stable frame.

The evidence therefore supports the implementation's narrow classification: XCUITest delivered the first synthesized tap while the scroll view was still moving, so the tap stopped scrolling. It does not show that Return alone leaves the product unable to focus the next field. Risk is limited to the largest Dynamic Type layout and automated synthesized scrolling; default-size focus and individually focused XXXL fields passed.

Test-quality caveat: `CarefullFlowUITests.swift:126-150` proves one tap works after an explicit two-second delay, `scrollTo`, and frame stabilization. It is not a regression test for a literal immediate human tap after Return, and `waitForStableFrame` logs rather than fails on timeout. Basic QA should describe it as a settled-scroll focus test and, if D-02 is revisited, use a human-touch replay or an assertion that distinguishes Return relayout from test-injected scroll deceleration.

### D-03 — Android system bars in night mode

**Resolved on the tested API 36 target.** `MainActivity.kt:14-19` explicitly applies `SystemBarStyle.light` to both transparent system bars, matching the app's fixed light theme. `SystemBarsTest.kt:32-45` switches night mode on and asserts both `APPEARANCE_LIGHT_STATUS_BARS` and `APPEARANCE_LIGHT_NAVIGATION_BARS`; current evidence records appearance `24`, the expected bitwise combination, and the 87/87 run passes. The implementation restores night mode in teardown.

The repair does not add a dark theme, which was not required. Basic QA still needs a current-candidate screenshot/visual check because flag state alone does not prove contrast over every rendered surface.

## Acceptance matrix

| AC | Status | Current-candidate review basis |
|---|---|---|
| AC-01 | **DONE** | `verify-final3.log` records the one-command verifier completing 14/14 steps: schema checks, 56 host tests, 59 iosX64 tests, Android APK, iOS framework/Xcode Simulator build, 11/11 Xcode tests, and Android 87/87; failures propagate nonzero in the script. |
| AC-02 | **DONE** | Candidate still contains exactly one external JSON Schema and the current verifier reports valid 14/14 and invalid 45/45. Repair delta does not touch schema/fixtures/codec. |
| AC-03 | **DONE** | Current host and iosX64 suites pass with no skips; codec/fixture hashes are unchanged from the pre-repair manifest. Content/Delivery remain domain fixtures only. |
| AC-04 | **DONE** | Alarm calculator and tests are unchanged and included in both current target suites; default/custom before/after/fixed cases pass. |
| AC-05 | **DONE** | Midnight/date-boundary and immutability tests are unchanged and pass in the current suites. |
| AC-06 | **DONE** | Clock seam/source-set files are unchanged; fixed-clock/current target tests pass, and no new system-clock path was introduced. |
| AC-07 | **DONE** | UI repair does not alter ViewModel/repository state transitions; current vertical-flow tests still pass and opening remains read-only until explicit result selection. |
| AC-08 | **DONE** | Current iOS XCUITest retains the complete synthetic vertical flow and 56pt targets, and adds passing field-name and settled-scroll/XXXL checks. D-01 is resolved on iOS. Real VoiceOver/TalkBack audio and human-touch D-02 replay remain QA gaps, not AC-08 requirements. |
| AC-09 | **PARTIAL** | Common failure/missing-meal tests and Android SQL rollback pass in the current suites. Actual iOS SQL failure/rollback and Simulator failure injection remain deferred/not run. |
| AC-10 | **PARTIAL** | Memory and encrypted Android SQL contract suites pass; iOS SQL adapter suite remains deferred by option (c). |
| AC-11 | **PARTIAL** | Memory and Android SQL deletion/tombstone/outbox/reopen cases pass; iOS SQL persistence/reopen remains deferred. |
| AC-12 | **PARTIAL** | Android SQLCipher/Keystore security tests pass and iOS Keychain tests pass; actual iOS encrypted DB linkage, wrong-key/reopen/raw-byte checks remain NOT_RUN by option (c). |
| AC-13 | **PARTIAL** | Android backup-rule wiring/path tests and iOS Keychain/synthetic-file exclusion read-back pass. Real iOS encrypted DB/sidecar application and real restore remain NOT_RUN. |
| AC-14 | **DONE** | Current 129-file manifest verifies. The repair adds no data field, schema, fixture, persistence, logging, or external-transfer path; baseline preservation check has only the two authorized document differences. |

## Findings

### P0

None.

### P1

None.

### P2

None. D-01 is resolved for the current iOS accessibility tree and materially accessible to current Google TalkBack on Android; real screen-reader audio remains a QA gap.

### P3 — older Android versions silently bypass the D-03 assertion

- Location: `composeApp/src/androidInstrumentedTest/kotlin/carefull/ui/SystemBarsTest.kt:34`.
- Reproduction: execute the test on an API 26–29 emulator. It returns before checking either icon-appearance flag, but JUnit records the case as passed rather than skipped or unverified.
- Evidence: app `minSdk` is 26; the current evidence only covers Android 16/API 36, and the test guards on API 30 because it reads the platform `WindowInsetsController` API directly.
- Impact: no current API 36 defect is shown, but the test suite can overstate D-03 coverage across supported Android versions.
- Minimal fix: use a compatible observable assertion on API 26–29 and run one representative older emulator, or report the case with an explicit assumption/skip and preserve the version limitation in QA results.

This P3 is non-blocking for the approved Android build/automated-test maintenance target and does not require another Implementation cycle before Basic QA unless the coordinator expands the supported-version verification scope.

## Checklist applicability

| Section | Result | Evidence / N/A reason |
|---|---|---|
| 1. Scope and contracts | **OK** | Repair delta is exactly the three behavior/test files plus two new tests; no contract/schema/storage/privacy scope drift. |
| 2. Logic and error handling | **OK** | Accessibility semantics do not change input values/actions; edge-to-edge setup precedes content; teardown restores night mode. No success/failure state path changed. |
| 3. Tests and complexity | **OK with P3/gaps** | Current suites are nonzero and green. Android name test inspects the platform node tree; TalkBack source validates descendant aggregation. D-02 is a settled-scroll test, not human-touch proof. API 26–29 D-03 coverage is silently bypassed (P3). |
| 4. Storage/delete/sync | **OK with declared gap** | Repair is isolated from these files. Current full verifier includes memory and Android encrypted-SQL contract/security suites; iOS SQL remains deferred. |
| 5. Security/privacy | **OK with declared gap** | No new data/log/network path. Android SQLCipher and platform-key tests remain green; iOS encrypted DB is still explicitly unclaimed. |
| 6. Content/model boundary | **N/A** | No content delivery, model, or free-query path changed or added. |
| 7. Time/notifications | **OK / N/A** | Clock/alarm logic is unchanged and current tests pass. OS notification behavior is out of scope and absent. |
| 8. UI/accessibility | **OK with QA gaps** | D-01 iOS labels/audit pass; Android tree plus TalkBack source supports the descendant label; D-02 is reclassified from the actual scroll evidence; D-03 flags pass on API 36. Real screen-reader audio, human-touch replay, and current visual contrast remain QA work. |
| 9. Build/deploy | **OK with P3/gap** | Both target builds/tests pass in current evidence. Android older-version bar behavior is unverified; iOS SQL native linkage and participant deployment remain deferred/out of scope. |

## Checks / coverage gaps

Reviewer-executed read-only checks:

- Orca worker receipt/model inspection: requested/effective `gpt-5.6-sol` match.
- `git rev-parse HEAD`, branch/status inspection, baseline/candidate manifest comparison.
- `shasum -a 256 -c candidate-sha256.txt`: 129/129 matched.
- Baseline hash verification: only the two D-09-authorized documents differ.
- `git diff --check`: exit 0.
- Direct inspection of all five repair-delta files, the pre/post repair manifests, current verifier/instrumentation/XCUITest evidence, QA D-01..D-03 reproductions, and pinned current Google TalkBack focus/description source.

Inspected but not independently rerun by this reviewer:

- `verify-final3.log`: 14/14 verifier steps, host 56/56, iosX64 59/59, Xcode 11/11, Android 87/87, no recorded skips/failures.
- `TEST-android-final3.xml`: 87 tests, zero failures/errors/skips, including both new Android tests.
- D-01 iOS 17 Pro/SE logs and D-02 SE failure/stable-pass logs.

NOT_RUN by Code Review: Gradle compilation/tests, Android emulator/instrumentation, Xcode build/XCTest/XCUITest, real VoiceOver/TalkBack audio, physical devices, API 26–29 system-bar verification, human-touch D-02 replay, and real backup/restore. The reviewer did not rerun build-producing commands because this dispatch authorized only the stage report as a write; current-candidate implementation evidence was inspected instead of treating earlier Code Review or Basic QA as proof.

## QA handoff

Next owner: **Basic QA — Claude Opus 5.5**, after confirming its Orca requested/effective model receipt.

Freeze against the 129-entry candidate manifest above, then re-run at minimum:

1. iOS D-01 on 17 Pro and SE: all five input labels, roles/focus, sufficient-description audit, visible-label layout, and the complete vertical flow.
2. Android D-01: accessibility node tree plus an actual TalkBack focus/announcement session if available. Record whether the focused editable node announces the descendant Korean label; do not require the description to live on the `EditText` node itself if TalkBack announces it correctly.
3. D-02: XXXL Return → next-field interaction on 17 Pro and SE. Separate a settled-scroll single tap from a tap intentionally delivered during scroll deceleration; a human-touch replay is preferred for the latter.
4. D-03: API 36 night-mode screenshot and system-bar flag verification. If feasible, add one API 26–29 visual/behavior case or report it `NOT_RUN` rather than covered.
5. Adjacent regression: meal input/save/open/result, missing-meal error, delete flow, keyboard dismissal, large text, touch targets, light/dark appearance, and Android native smoke.
6. Keep iOS SQLCipher, iOS SQL adapter/security suite, real backup restore, physical-device signing, notifications/server/auth/content, and participant release explicitly `PARTIAL`, `NOT_RUN`, or `NOT_IN_SCOPE` as applicable.

If QA changes code, tests, fixtures, build/config, or evidence-bearing behavior, return the resulting candidate to Code Review before reusing this PASS.
