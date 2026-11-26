# Case 8 repair — focused Basic QA

Task `carefull-offline-storage-2026-10-10`; Basic QA repair-case8 attempt 1, `/root/qa_repair`, REPORT_ONLY. Requested `carefull_qa` gpt-6.1-terra / high; effective configuration evidence held by parent. Independent review passed the scoped repair delta; original test failure cause remains UNKNOWN. No product, test, or configuration changes. Participant release NOT_IN_SCOPE.

Candidate: HEAD `1dfb70f2fa446a392947d31b2fb445b20bdd8b4a`; reviewed repair manifest SHA-256 `779f257e30982fb1cd3d9dc55084a897eb1ea9547bdffd82e165c8f5dae1a12f`. All 170 listed files matched before and after (`identity-before.txt`, `identity-after.txt`); identity outside manifest is not established. Environment: Xcode 26.5 (17F42), assigned iPhone 17 Pro simulator `CEB78CCC-1804-44BB-83EB-3436F44A5E8A`, iOS 26.5; isolated derived data `/private/tmp/carefull-qa-repair-case8-derived`, shared Gradle/Xcode dependencies reserved. Synthetic XCTest namespace `xct-`; test schedule 08:00, 12:00, 18:00; after-meal offset 30. No real participant data.

Exact command, escalated for CoreSimulator access:

```sh
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -destination 'platform=iOS Simulator,id=CEB78CCC-1804-44BB-83EB-3436F44A5E8A' -derivedDataPath /private/tmp/carefull-qa-repair-case8-derived -resultBundlePath /Users/user/Desktop/harness/carefull/harness/05-basic-qa/carefull-offline-storage-2026-10-10/evidence/repair-case8/focused.xcresult -only-testing:iosAppUITests/CarefullFlowUITests/testAfterMealFlowSavesScheduleAndRecordsResult -only-testing:iosAppUITests/CarefullFlowUITests/testRestartKeepsMealTimesAlarmTodayAndTheChosenResult test
```

Test session ended 2026-11-18 12:45:21 KST; exit 0, 2 passed, 0 failed, 0 skipped (`focused.log`, `focused.exit`, `focused.xcresult`). Sandbox `simctl list devices` before escalation could not connect to CoreSimulator, reporting Operation not permitted and connection invalid; no test was run in that probe. Escalation succeeded.

| Case / AC | Expected | Actual / outcome / classification |
|---|---|---|
| Original corrected single-tap flow / AC-03 | Save three occurrences, opening alone does not record, result choices appear, taking first is recorded while next remains scheduled. | All assertions passed in 52.890 s; PASS / N/A. Open target recorded at y=498 pt. `FRAME_NEVER_STABLE` absent in entire log. This one run does not prove reliability or original failure cause. |
| Adjacent installed-app persistence / AC-03 | Save schedule and taken result; terminate and relaunch retains fields, taken and other scheduled occurrences; change to skipped, restart retains latest result. | All assertions passed in 62.391 s; PASS / N/A. Test explicitly confirms app state `notRunning` before each relaunch. |

Full-stage status **BLOCKED**, not overall QA PASS. AC-01 whole `verify-local.sh --with-emulator` and AC-05 fresh privileged iOS packet observation were not run on this candidate; the collector requires a coordinated human READY/deadline checkpoint. Other mandatory final-candidate cases remain as in prior handoff, including AC-13/14 actual restore NOT_RUN. Focused passing results do not replace them. Prior P3 harness findings remain as recorded in `delta-review-3.md`. Parent should coordinate the collector and remaining mandatory QA; any candidate edits return to implementation and independent review before affected QA.

Resource release: xcodebuild completed; simulator was already Shutdown when checked. Explicit shutdown returned code 405 because already Shutdown; subsequent listing still showed Shutdown. Process listing found no xcodebuild or iosAppUITests-Runner. No device data removed; build output and result bundle retained. The earlier sandbox CoreSimulator access failure is BLOCKED_ENV, not a product defect.
