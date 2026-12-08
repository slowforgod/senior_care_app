# HANDOFF: senior UI rework (senior-ui branch)

## 실기기 확인 (2026-12-08, 현)
- voice-qa-m0 c57a848 Release 빌드를 현의 iPhone 17에 덮어 설치(데이터 유지, 프로필 만료 2026-12-09 15:31 KST).
- 현이 확인 완료: 119 버튼 없음(복약·건강 질문·설정), 내 정보 > 앱 사용시 유의사항의 고지 두 개, 음성 질문 뒤 읽는 동안 취소 유지·읽기만 멈춤, 알림 버튼 3개("기억이 안남" 포함)와 잠금 화면 동작.
- 남은 현 확인 필요: 연구윤리 문서(research/연구윤리-및-동의-절차.md:41,108)와 design-draft.md:70의 "고지와 119 연락 동작" 배포 조건 정리, harness/archive의 옛 Q&A 고지 문구(기록으로 둠).

## 읽는 동안 취소 유지 (2026-12-07, senior-ui-stop-read)

현 2026-12-07 결정: 답 글자가 다 나온 뒤(Done 등)에도 읽는 중이면 취소 버튼(`qa_cancel`)을 계속 보인다. 누르면 읽기만 멈추고 답·줄·라벨·저장 기록은 그대로다. 읽기가 끝나거나 멈추면 취소가 사라지고 마이크/글자 입력이 나온다. "그만 읽기"는 되살리지 않았다. 이전 리뷰 N2의 해결.
- 흐름: `TextToSpeech.isSpeaking` → `AnswerReadout.isSpeaking` → `QaReadout.isSpeaking` → `QaViewModel.finish()`가 `QaUiState.speaking`을 켜고 250ms 간격으로 확인해 끝나면 끈다. 화면은 `speaking`이면 `onStopReading`을 부르는 취소를 보인다. 새 질문·onCancel은 확인 작업을 취소한다.
- 테스트: QaViewModelTest 3건 추가, AnswerReadoutTest 1건 추가. 병합은 하지 않음.

## 119 버튼 제거 (2026-12-07, senior-ui-119)

### 독립 리뷰 (Opus, 읽기 전용): PASS
- 응급 표현 감지 시 고정 안전 안내, 고지 문구(단일 상수), 답별 '출처 없음' 표시, 음성 질문 후 자동 읽기와 취소 모두 유지 확인. 빌드 설정 변경 없음.
- N3 반영: 두 고지 전문을 assertEquals로 고정(MedicationWordingTest). N4 반영: 낡은 주석과 쓰지 않는 import 삭제.
- **현 확인 필요 N1**: `research/연구윤리-및-동의-절차.md:41,108`과 `harness/UI_degin/design-draft.md:70`이 "기록·정보 화면에 고지와 규칙과 무관한 119 연락 동작"을 참여자 배포 조건으로 둔다. 지금 빌드는 이 조건을 만족하지 않는다. 연구윤리 문서 수정과 IRB 보고가 필요한지 현이 정한다(문서는 고치지 않았다).
- **현 확인 필요 N2**: 답 표시가 끝난 뒤에도 남은 음성이 계속 읽히는데, 그때 화면에는 취소가 없어 새 질문을 시작해야만 멈춘다(QaScreen.kt:133, QaViewModel.kt:225). 고친다면 읽는 동안 취소 버튼을 계속 보이게 하는 것이 최소 수정.

현 2026-12-07 결정: 119 전화 버튼 제거, 실기기에서 배너가 너무 큼 (처음 요청은 축소였으나 제거로 바뀜). 병합은 하지 않음, 코디네이터가 한다.

- **제거한 것**: `Call119Button`과 `tel:119` 열기, 태그 `qa_call_119`·`medication_call_119`·`settings_call_119`·`account_call_119`, `QaUiState.showEmergencyCall`, 설정 화면의 키보드용 119 소형 분기. 안전 고지 문구와 응급 표현 감지 시 Q&A에 나오는 고정 안내 문장은 그대로.
- **안전 고지·AI 고지 이동**: 복약 화면의 고정 고지(`medication_disclaimer*`)와 건강 질문의 고지(`qa_disclaimer*`)를 없애고, 내 정보(AccountScreen)에 "앱 사용시 유의사항" 칸(제목 + 본문 카드, 항상 펼침, 20sp)을 만들어 `MEDICATION_SAFETY_NOTICE` 전문 다음에 `QaFeature.DISCLAIMER` 두 문장을 그대로 보여 줌. 태그 `app_usage_notice`, `app_usage_notice_title`, `app_usage_notice_medication`, `app_usage_notice_qa_0/1`. `MEDICATION_SAFETY_NOTICE_SHORT`는 안 쓰여서 삭제(FIRST는 전문의 일부라 유지). 답마다 붙는 출처/출처 없음 라벨은 그대로.
- **읽어 주기 제거**: 건강 질문의 "읽어 주기"(`qa_read`), "그만 읽기"(`qa_stop_reading`, 답하는 중 줄과 답 뒤 줄), "답을 소리로 읽어 주기" 스위치(`qa_reading_toggle`) 삭제. `현 2026-12-07: 자동 읽기는 유지` (음성 질문 뒤 자동 읽기와 취소 버튼은 그대로, 결정됨). `QaViewModel.onReadingEnabledChanged`는 기존 테스트가 쓰므로 남김(화면에서는 안 씀). 저장된 값·TTS/중계 코드 변경 없음.
- **문서**: MVP §6.7·§8·§9, `docs/voice-qa-pipeline-spec.md` §9·§11, 지침 10에 이유 줄과 함께 반영. 동의·윤리 문서는 수정하지 않음.
- **테스트**: commonTest `./gradlew :composeApp:iosX64Test` BUILD SUCCESSFUL, 512 tests, 0 failed, 0 skipped (`build/senior-ui-119-iosX64Test.log`). SE UI 8건 모두 통과 (`build/senior-ui-119-SE3.log`): testLaunchRendersMedicationScreen, testAfterMealFlowSavesScheduleAndRecordsResult, testSettingsHasNo119ButtonAndFocusedFieldVisibleWhileTyping(이름 변경), testLargestAccessibilityTextSizeKeepsTargetsUsable, testQaConditionsAndSymptomFollowUp, testQaAnswerHasNoReadAloudControls(testQaAnswerIsReadAloudByCloudVoice에서 이름 변경, 세 컨트롤 없음과 답 표시 확인), testAccountShowsAppUsageNoticeAtLargestText(신규), testWithdrawConfirmationListsWhatIsDeletedAndOfflineDeletesNothing. 119만 제거한 중간 후보의 SE 6건도 통과(`build/senior-ui-119-SE3-removal.log`). 자동 읽기(음성 질문)는 시뮬레이터에서 음성 입력을 못 해 UI 테스트로는 확인하지 못했고 AnswerReadoutTest 등 단위 테스트가 지킨다.
- **스크린샷**(SE 3세대, 가장 큰 글자): `build/senior-ui-shots/SE3-largest-v2-*.png` (01 복약, 03b 설정 키보드, 09 건강 질문, 10·11 내 정보와 앱 사용시 유의사항). 복약·건강 질문에 119와 고지가 없고 하단 탭 위까지 목록이 쓰임을 확인.
- **동의·윤리 문서 중 119 또는 고지 위치를 전제하는 문장(수정 안 함)**:
  - `research/연구윤리-및-동의-절차.md:41` "응급 미감지 고지와 규칙 비의존 의료기관·119 연락 동작이 기록 화면과 정보 화면 모두에 표시되는지 확인한다."
  - `research/연구윤리-및-동의-절차.md:108` "구현 계획의 최종 수용 테스트에서 응급 미감지 고지와 규칙 비의존 연락 동작이 기록 화면과 정보 화면 모두에 표시된다는 증거를 남긴다."
  - `research/연구윤리-및-동의-절차.md:85` 동의 내용에 "몸이 이상하면 앱과 관계없이 의료기관 또는 119에 연락해야 한다"는 고지(문구는 그대로 유효, 버튼 전제는 아님).
  - `research/연구윤리-및-동의-절차.md:57, 71` 소리로 읽어 줄 답변 문장의 클라우드 음성 합성 전송(자동 읽기 유지로 계속 유효).
  - `docs/archive/고혈압-당뇨병-케어-흐름.md:54, 148` 옛 문서, 고지가 기록 화면에 있다는 전제.
- **현 확인 필요**: 실기기에서 복약·건강 질문 화면에 고지가 없고 내 정보에만 있다는 점, 응급 표현 감지 때 119 버튼 없이 안내 문장만 나오는 점 확인. 위 연구윤리 문서의 41·108행을 새 위치(내 정보 > 앱 사용시 유의사항, 119 버튼 없음)에 맞게 고칠지 결정.
- 병합은 현 답 이후.

## 라운드 7 (2026-12-07 11:30 KST): 알림 같은 답 처리 확인, 병합 준비됨 (병합 안 함)

- **알림에서 같은 답을 다시 누름**: 고칠 필요가 없었다. `CareEngine.recordAlarmResult`(9ee1c68부터)가 이미 같은 결과면 아무것도 쓰지 않고 Success(변경 0건)를 돌려주고, 다른 결과면 같은 회차를 정정한다. 라운드 4의 "알림 경로는 막혀 있지 않다"는 기록은 틀렸다. 이를 고정하는 commonTest `notificationActionWithTheSameAnswerAgainIsNotRecordedButADifferentOneIsACorrection` 추가(848e665). 저장 값·알림 문구는 그대로.
- commonTest `./gradlew :composeApp:iosX64Test`: BUILD SUCCESSFUL, 417 tests, 0 failed, 0 skipped (`build/senior-ui-iosX64Test-r7.log`). 이전의 424건보다 적은 것은 voice-qa-m0에서 가져온 8ca9048(e5 Core ML iosTest 3개 파일 제외) 때문이다.
- **병합 준비됨, 병합은 하지 않음**: 메인 폴더(~/Desktop/harness/carefull, voice-qa-m0)에 커밋되지 않은 변경이 있다(문서 7개 삭제, research 문서 1개 수정, docs/kcc-report 등 미추적 파일, `.merge-backup/`; stash 1개). 조정 지시에 따라 이 상태에서는 병합하지 않았다.
  - `git merge-tree --write-tree voice-qa-m0 senior-ui`: 충돌 없음. senior-ui는 voice-qa-m0보다 39커밋 앞, 8커밋 뒤.
  - senior-ui가 바꾸는 파일과 메인 폴더의 미커밋 파일은 겹치지 않는다.
  - 현 확인 필요: 메인 폴더의 미커밋 변경을 커밋하거나 정리한 뒤, 메인 폴더에서 `git merge --no-ff senior-ui`, 이어서 `./gradlew :composeApp:iosX64Test`.
- 남은 현 확인 필요: 실제 아이폰에서 알림 버튼 3개와 잠금 화면 동작, harness/archive의 옛 Q&A 고지 문구, 위 병합.

## 라운드 6 (2026-12-07): UI 테스트의 벽시계 의존 제거, 스위트 16/16 통과

- Cause of the r5c failures (5 tests "occurrence 08:30 not scheduled" etc.): CareEngine never creates occurrences already in the past and marks Scheduled ones NoResponse after 3h, and the tests enter meal times 08:00/12:00/18:00 (08:30 after meal). So the suite only passed before 08:30 KST. It was NOT a regression of 0d70654 (scrollTo wait stays).
- Fix (Debug only): `DebugClockOffset.millis` (iosMain, default 0) is added by the iOS `SystemAppClock`; Swift `DebugLaunch.applyClockOffset()` sets it from `-CAREFULL_CLOCK_OFFSET_SEC <sec>` and is called from `iOSApp.init()`. The Swift body exists only under `#if DEBUG`, so in Release nothing writes the holder and the offset stays 0. The value is read from `ProcessInfo.arguments`, not UserDefaults (a negative value like -18000 is parsed by UserDefaults as the next option name; this was the first r6 attempt's failure).
- UI tests: `makeApp` always passes the offset, computed once per test process (static let) so the app runs at today's 03:00 KST; relaunches in a test share the frame. No commonMain change, so commonTest was not rerun.
- Commits: dfb2c01 (hook + tests), a98574f (raw-argument read).
- Independent review (Opus, read-only, new context) of dfb2c01..a98574f: PASS, nothing blocking. Release: the only writer of the offset is under `#if DEBUG`, and `SWIFT_ACTIVE_COMPILATION_CONDITIONS = DEBUG` is set only in the Debug configuration. Ordering and the 03:00 KST computation are correct (no DST in Korea; zone is fixed in the app).
  - Non-blocking a (applied as a comment only): with the offset set, iOS fires notifications at real time while the app plans and records on the shifted clock, so notification delivery and actions are not valid in such a run. UI tests do not use notifications.
  - Non-blocking b (not changed): a negative offset sits in the middle of `launchArguments`; the reviewer could not confirm by reading that later UserDefaults options stay aligned. r6 shows they do (the Q&A tests that need `-CAREFULL_RELAY_URL` passed). If it ever breaks, move the offset pair to the end of `launchArguments` in `makeApp`.
- Round 5's "BLOCKED" (16/16 in one run) is resolved by r6.
- Result: `build/senior-ui-xcodebuild-SE3-r6.log` (run at about 11:00 KST, daytime): Executed 16 tests, 0 failures, `** TEST SUCCEEDED **`, 1862s. FOCUS_RETAP 0, TAB_RETAP 0. The earlier "settings did not open" flake did not recur.

## 라운드 5 (2026-12-07): 독립 리뷰 4 반영 — 코드 반영 끝, UI 스위트 16/16 재확인은 BLOCKED

Review 4 verdict PASS with 5 findings, all applied:

| # | Finding | Commit | Status |
|---|---|---|---|
| 1 | Already* messages showed red with tag `error` at the bottom of the settings screen | 5f45de2 | Fixed (excluded in `shown` like ResultFailed). No screenshot retake (error state only). |
| 2 | Missing cases: failed first write then same result; Skipped/Unsure Already messages | 38ef94d | commonTest added, BUILD SUCCESSFUL (`build/senior-ui-iosX64Test-r5.log`) |
| 3 | SHORT notice assertion too weak | 38ef94d | contains("감지 못") added, others kept |
| 4 | MVP §6.7 had no line for the short form | a3a372b | Added, points to 지침 10 |
| 5 | scrollTo read isHittable while the list moved (r4 "Activation point invalid") | 0d70654 | waitForStableFrame(e, 3s) after each swipe |

### UI suite status: NOT 16/16 in one run yet
- r5 (`build/senior-ui-xcodebuild-SE3-r5.log`, candidate 0d70654): 13 passed, 3 failed: testDeleteCancel... and testInjectedStorageFailure... ("settings did not open", CarefullFlowUITests.swift:180) and testLaunchRendersMedicationScreen (title y=16 h=15.5 vs 32/31 in r4, i.e. read while still laying out). FOCUS_RETAP 1, TAB_RETAP 0. The machine load was high; cause NOT established. The openSettings failures go through the new scrollTo wait, so a regression from 0d70654 is not ruled out.
- Reruns did not finish: the xcodebuild Kotlin build script hung >1h once (killed), and the r5b full run (`build/senior-ui-xcodebuild-SE3-r5b.log`) was killed at 08:56 after the first test took 2532s (normally ~100s) with system load average 52–96 (mediaanalysisd, diagnosticd, mysqld and others busy; Mac up 4 days). r5b results before the kill: testAfterMealFlow... passed, testConsentThenNext... passed.
- Next step: let the Mac settle (reboot or quit heavy processes), then run the full SE suite once; if openSettings fails again with normal load, check 0d70654 first (revert or shorten the wait).

현 확인 필요 (unchanged): (a) real-device check of the 3 notification buttons and locked-phone behaviour, (b) whether the notification path should also ignore a repeated identical answer, (c) harness/archive documents still quoting the old Q&A sentence.


## 라운드 4 (2026-12-07): 짧은 고정 고지, 설정 119, 알림 세 번째 버튼, 같은 답 재입력, Q&A 고지 문구

- Not merged; main folder and build settings untouched. Last test candidate = the HEAD commit before this HANDOFF commit.
- Commits: f3e7b67 (short pinned notice + compact 119), 648b4c7 (UI test + keyboard shot), 9f42491 (notification 3rd button), 3cf0486 (Q&A notice wording), 328e79e + follow-up (same result pressed again), then docs.
- **Pinned short notice** at fontScale >= 1.35: wording (a) "위험 수치·응급을 감지 못 해요. 이상하면 119·병원에" renders in 2 lines on SE at the largest text (screenshot SE3-largest-07: 2 lines, about 100pt vs 166.5pt before). The full notice is at the top of the scroll. The medication scroll area grew from about 131pt to roughly 190-200pt (estimated from the screenshot; not measured by a test).
- **Settings 119**: always present. Keyboard up on a short window or at largest text: `Call119Button(compact = true)`, min 56dp, text 20sp, padding 4dp (measured 58.5pt on SE at largest text). The slot is never inserted/removed. New UI test `testSettingsKeepsCompact119AndFocusedFieldVisibleWhileTyping` checks 119 on screen, >= 44pt, the focused field hittable and above the 119 button for all three meal fields (field y 68-147, 119 at y 211, keyboard from y 451 on SE).
- **Notification**: third action "기억이 안남" (ACTION_UNSURE -> UserResult.Unsure). Not testable in commonTest/iosX64Test (UNUserNotificationCenter bridge in iosMain, compiled by iosX64Test but not executed); the mapping is a one-line `when`. Real-device check of the three buttons: 현 확인 필요.
- **Same result pressed again**: guard in `MedicationFlowViewModel.selectResult`: already-recorded same result -> no write, message "이미 '약 먹음'으로 기록했어요." (tag `already_recorded`); different result -> correction as before. commonTest `samePressedResultIsNotRecordedAgainButADifferentOneIsACorrection`. The notification path (CareEngine.onNotificationAction) is NOT guarded: pressing the same notification button twice still records again (narrowest layer = screen/VM; engine change would touch the shared contract). 현 확인 필요 if the notification path should also skip.
- **Q&A notice** (`QaFeature.DISCLAIMER`) reworded; MVP-요구사항.md:106,164 updated. The harness/ and archive copies quoting the old sentence are history and left unchanged.

### 현 대신 내린 결정 (parent's recommendations, authorized by 현)

1. Pinned medication notice at the largest text = "위험 수치·응급을 감지 못 해요. 이상하면 119·병원에" (full text at the top of the scroll). Reason: the visible list got about 60pt taller; the notice still names what the app cannot do and 119/hospital.
2. Settings 119 is always visible; compact 56dp above the keyboard instead of hiding. Reason: guideline 10 has no exception; the slot stays so the layout does not jump.
3. iOS notification gets a third button "기억이 안남". Reason: same three answers as the screen; stored value `unsure` unchanged.
4. Pressing the already-chosen result again does not record again (message only); a different result is a correction. Reason: avoids accidental duplicate history writes and tells the user it is already saved.
5. Q&A notice: "AI는 진단하거나 처방을 바꾸지 않아요." / "'출처 없음' 표시가 있는 답은 AI가 일반 지식으로 만든 설명이라 틀릴 수 있어요. 약과 치료는 의료진과 상의하세요." Reason: 해요체 and matches the on-screen "출처 없음" label.

현 확인 필요: (a) notification button on a real device (3 buttons, locked-phone behaviour), (b) whether the notification path should also ignore a repeated identical answer, (c) the harness/archive documents that still quote the old Q&A sentence.


## 최종 상태: 2026-12-07 03:10 KST

- Final candidate: **e9d6722** on `senior-ui` (worktree `~/Desktop/harness/carefull-ui`). Not merged into voice-qa-m0; the main folder and the build settings are untouched.
- Commits after b156f45:
  - 510d6a7: 건강 질문, tighter spacing while typing on a compact screen.
  - 7a96182: settings 119, BoxWithConstraints removed. 119 is hidden only while the keyboard is up on a short window (<700dp) or at largest text (≥1.35).
  - b4b0027: UI test, the preparation tap into a field waits for the keyboard and retaps once (logs FOCUS_RETAP). The tap under test stays a single tap.
  - 7114216: UI test, buttons are brought fully inside the scroll area with small held drags before the size check or tap.
  - e9d6722: UI test, wait for the scroll to stop before the breakfast preparation tap (review recommendation).
- **Cause of the meal-time focus failure:** test side. The test tapped the field while the list was still decelerating after a swipe, and that tap only stopped the scroll. After e9d6722 the focus test passed 3/3 with no FOCUS_RETAP (`build/senior-ui-focus-x3.log`). The tap under test (the first tap on the next field after Return) always passed with a single tap. A product-side cause (the relayout when 119 hides as the keyboard rises) is not fully ruled out, but no evidence for it remains.

### Tests

| Test | Candidate | Result |
|---|---|---|
| commonTest `:composeApp:iosX64Test` | 7a96182 (later commits change UI tests only) | BUILD SUCCESSFUL, `build/senior-ui-iosX64Test-final.log` |
| iOS UI, iPhone SE 3rd gen (iOS 26.5), all 15 | 7114216 | **15/15 passed**, `build/senior-ui-xcodebuild-SE3-final2.log`. One FOCUS_RETAP (fixed in e9d6722), no TAB_RETAP. |
| Focus test ×3 | e9d6722 | 3/3 passed, no FOCUS_RETAP, `build/senior-ui-focus-x3.log` |

### Screenshots: `build/senior-ui-shots/`, 40 files, all from 7114216 or its test-identical predecessor

- SE3-default 01–10 and 17ProMax-default 01–10 (00:42–00:57, test code b4b0027; the app code is the same as 7114216).
- SE3-largest 01–10 and 17ProMax-largest 01–10 (02:1x–02:2x, 7114216).

### Independent review 3 (Sonnet 5.5, fresh context, b156f45..7114216): conditional PASS

| Severity | Finding | Status |
|---|---|---|
| Recommended | The breakfast preparation tap happens before the scroll stops, which is the likely FOCUS_RETAP cause. | Fixed in e9d6722; 3/3 with no retap. |
| Recommended | FOCUS_RETAP and TAB_RETAP only print. They don't fail the test. | Open: check the logs per run. |
| Recommended | On SE or at largest text, settings 119 hides while the keyboard is up. This partly conflicts with guideline 10. | Open, for 현: document it ("comes back when the keyboard closes") or put a small 119 above the keyboard. |
| Note (Medium usability) | At largest text on SE the 복약 scroll area is only about 130pt, because the pinned notice (3 lines), the hint, 119 and the tall tab bar take the rest. Getting to a result button needs several small drags. | Open, for 현: shorten the pinned notice to 1–2 lines at largest text, or make the tab bar lower. |

### Decisions for 현

All of §6 below, plus the last two review items above.

---

## (History) Stop at 2026-12-06 12:10Z

- Resumed at 11:56Z on "다시 진행해" and paused again at 12:10Z. No test, simulator or subagent of this work is running. A gradle process for `carefull-auth` belongs to another task, so I left it running.
- Commits: committed code candidate **b156f45**, HANDOFF 64d7faa. The latest commit, **8ca9048**, was made by another task: the storage cleanup removed 3 e5 Core ML iosTests. It is not part of this work.
- **Uncommitted changes (kept in the working tree on purpose; not verified yet):**

| File | Change | Status |
|---|---|---|
| `composeApp/src/commonMain/kotlin/carefull/qa/ui/QaScreen.kt` | While typing on a compact screen, padding and gaps shrink to 4dp, so the answer area gets room back with 119 and the notice still pinned. | **Verified:** `testQaConditionsAndSymptomFollowUp` passed on SE, answer area 58 → 114pt (`build/senior-ui-xcodebuild-SE3-check.log`). |
| `composeApp/src/commonMain/kotlin/carefull/feature/medication/MedicationFlowScreen.kt` | Removed the BoxWithConstraints around the settings screen. Whether to hide 119 is now decided from the window height (`LocalWindowInfo.containerSize < 700dp`) or fontScale ≥ 1.35, together with the keyboard. | It compiles (`compileKotlinIosX64`), **but the focus bug is not fixed**: `testLargestTextNextFieldFocusesOnFirstTapAfterReturn` still fails with "Neither element nor any descendant has keyboard focus" on meal_breakfast. |

- **Revised cause estimate for the focus bug:** BoxWithConstraints is now gone and the bug remains, so it is not the main cause. What is left of the b156f45 change on this screen is that on a short screen 119 disappears when the keyboard rises, which still re-lays the screen. On c20d185 it also disappeared whenever the keyboard was up and the test passed, so compare the full b156f45 diff for this screen (QaScreen and the test changes too). The test itself (`assertOnScreen`, `selectTab`) is unrelated to this input, but check it as well.
- **Next first step:** `git diff c20d185 b156f45 -- composeApp/src/commonMain/kotlin/carefull/feature/medication/` and isolate the cause. The quickest check: restore the settings 119 rule to c20d185's (hide whenever the keyboard is up) and run just `testLargestTextNextFieldFocusesOnFirstTapAfterReturn` on SE.
- Cleanup: I deleted the old result bundles and attachment exports this work created (about 0.8GB; logs kept). `build/` is now about 1.4GB, of which `dd-senior` (DerivedData) is 506MB. When the work is done, deleting `build/dd-senior` and `build/*.xcresult` is fine.

---

## Previous stop: 2026-12-06 10:37Z

- Paused: 2026-12-06 10:37Z, at 현's "잠시 중단". I stopped every running test and simulator job; no xcodebuild or gradle process is left.
- Worktree: `~/Desktop/harness/carefull-ui`, branch `senior-ui`, created from `voice-qa-m0`. Not merged into voice-qa-m0. The main folder was not touched.
- Code candidate: **b156f45**. This HANDOFF commit sits on top of it and changes only documents.
- Standard: `docs/ux/시니어-UX-UI-지침.md`.
- Build settings (gradle, build.gradle.kts, pbxproj): unchanged.

## 1. Done (commits 2e3a134 … b156f45)

| Area | Content |
|---|---|
| Theme and parts | `ui/CarefullTheme.kt`: high contrast (≥ 7:1), every style ≥ 18sp, body 22sp, titles 28sp.<br>`ui/Components.kt`: Primary 64dp, Secondary/Danger 56dp, ChoiceRow, ScreenHeader ("← 돌아가기" top left), MoreBelowHint, SafetyNotice, Call119Button, BottomTabBar. |
| Navigation | Fixed bottom tabs 복약 / 건강 질문 / 내 정보. The tab bar is hidden while the keyboard is up. |
| Medication | Home is "오늘 드실 약", with the result buttons on each card. Settings in 3 steps (기간 → 식사 시간 → 알람 방식), with ChoiceRow, "예시:" and "기본값" labels, and delete-all at the bottom of step 3. Messages in 해요체. The VM is unchanged. |
| Wording | Screen and iOS notification buttons say "약 먹음 / 약 안 먹음 / 기억이 안남". The stored values taken/skipped/unsure are unchanged. |
| Q&A | General-knowledge label "출처 없음 · AI가 만든 설명"; sources shown as "출처: …" at 18sp. "내 질환"/"지난 대화" at equal width. Recording shows ■, red and "듣고 있어요…". The voice preface is unchanged. |
| Other screens | Consent, login and 내 정보: ScreenHeader, body 22sp, wording unchanged. Clearing the profile asks first. 119 on the 내 정보 screen. |
| Documents | MVP §5, §6.2, §6.3, §6.9, §8, and voice-qa spec §7.1, §9, §11. |
| Tests | commonTest `MedicationWordingTest` added. iOS UI tests updated to the new flow and wording, plus the screenshot test `testSeniorUiScreenshots`. No test was skipped or deleted. |

## 2. Reviews

- **Review 1 (independent subagent):** findings fixed in 26175fe: keyboard and tab bar, disabled contrast, 119 on settings and 내 정보, consent body size, login back while busy, confirmation before clearing the profile.
- **Review 2 (independent subagent, scope 26175fe..c20d185 plus uncommitted changes): NEEDS_CHANGES.**

| # | Severity | Finding | Status |
|---|---|---|---|
| 1 | Must fix | On compact Q&A screens the notice scrolls off when an answer comes in. | Fixed in b156f45: the notice's first sentence is pinned word for word, and the full text sits at the top of the scroll (`qa_disclaimer_full`). |
| 2 | Must fix | On compact Q&A screens, while typing or with the microphone denied, 119 goes into the scroll and disappears. | Fixed in b156f45: 119 is always pinned. |
| 3 | Recommended | On compact medication screens the notice scrolls off. | Fixed in b156f45: the first sentence (`MEDICATION_SAFETY_NOTICE_FIRST`) is always pinned. |
| 4 | Recommended | Settings 119 is hidden whenever the keyboard is up, on any screen. | Changed in b156f45 to hide only on short screens or largest text. **This causes the new failure (see §3).** |
| 5 | Recommended | The tab retry (`selectTab`) can hide a real tap problem. | Each retry prints `TAB_RETAP`; check the logs. Not yet turned into a failure. |
| 6 | Recommended | The `qa_send` retap can hide a real tap problem. | Existing retap, kept. |
| 7 | Note | `typeAndCommit` means the flow "keyboard up, tap the next field" is no longer tested here. | `testLargestTextNextFieldFocusesOnFirstTapAfterReturn` still covers that flow. |

- b156f45 has not been reviewed again yet; the next step is a delta review.

## 3. Test results

| Test | Candidate | Result |
|---|---|---|
| commonTest `./gradlew :composeApp:iosX64Test` | b156f45 | **BUILD SUCCESSFUL**, log `build/senior-ui-iosX64Test-final.log`. The run before had 424 tests, 0 failed, 0 skipped. |
| iOS UI, iPhone SE 3rd gen (iOS 26.5) | c20d185 | **15/15 passed.** Run 3 had 13/15; the 2 failures were test-side scrolling and passed again after the fix (`build/senior-ui-xcodebuild-SE3-run4.log`, `-run5.log`). |
| iOS UI, iPhone SE 3rd gen | **b156f45** | **6 passed, 9 failed.** Log `build/senior-ui-xcodebuild-SE3-final.log`. Details below. |

Failures on b156f45:

- **8 tests fail with the same error** at the first `meal_breakfast` input: "Neither element nor any descendant has keyboard focus".
  - Tests: AfterMeal, DeleteCancel, InjectedStorageFailure, LargestTextNextField, LostKey, PostCommitSafety, RestartKeeps, SeniorUiScreenshots.
  - Suspected cause: b156f45 wrapped `AlarmSettingsScreen` in `BoxWithConstraints` and decides whether to hide 119 from the keyboard height and maxHeight. When the keyboard comes up, maxHeight changes; the re-layout or 119 hiding then most likely takes focus off the field.
  - On c20d185, without BoxWithConstraints, the same input passed.
  - Fix options:
    - (a) Remove the BoxWithConstraints and decide with `fontScale` only, or with the screen height measured once.
    - (b) Keep the 119 slot's space while the keyboard is up (show it disabled, or reserve the space) so the layout does not jump.
  - This is a **real product defect**: entering meal times on the settings screen is broken. It must be fixed before the next candidate.
- **1 test fails the space check:** `testQaConditionsAndSymptomFollowUp` reports "answer area collapsed while typing", with the answer area at 58pt against a 60pt minimum.
  - Cause: on SE with the keyboard up, the pinned 119 button (56dp) takes the space.
  - Options:
    - (a) While typing, put 119 on the same row as "묻기".
    - (b) Lower the minimum for the answer area. This is a product decision for 현.
- `iosAppTests.NetworkControlHostedTests` (the "AC05 control is run only…" message) fails for environment reasons and existed before this work. The UI runs use `-only-testing:iosAppUITests`.

## 4. Screenshots: `build/senior-ui-shots/`

| Set | Files | Status |
|---|---|---|
| SE3-default | `SE3-default-01 … 10` | 01 and 02 are from b156f45 (18:46). **03–10 are from the earlier candidate (04:19, before b156f45).** |
| SE3-largest | `SE3-largest-01 … 08` | 01 and 02 are from b156f45. 03–08 are from the earlier candidate. **09-qa and 10-my-info are missing.** |
| 17ProMax-default | `17ProMax-default-01, 02` | Stopped after 02. |
| 17ProMax-largest | none | Not taken. |

- File names: 01-medication-empty, 02-settings-1-period, 03-settings-2-meals, 04-settings-3-alarm, 05-settings-3-bottom, 06-settings-saved, 07-medication-today, 08-medication-recorded, 09-qa, 10-my-info.
- After the fix, retake all 4 sets in one go with `build/run-all.sh`. It runs commonTest, then the SE UI suite, then the 4 sets of shots.
- Simulators:
  - "Carefull SE3 senior-ui": 44087A30-355C-406F-9C36-63479786C789
  - "Carefull 17ProMax senior-ui": 76F1892F-377A-4C43-807F-C95DEC943845

## 5. Next steps (in order)

1. Fix the settings input focus loss from §3 (BoxWithConstraints / 119 hiding), and the Q&A answer-area space while typing on SE.
2. Run `build/run-all.sh`: commonTest, SE UI 15 tests, and the 4 screenshot sets.
3. Independent delta review of b156f45 and the fixes; fix anything it finds and retest.
4. Update this file with the final results, commit, and report.

## 6. Open items and decisions for 현

- The iOS notification has only 2 action buttons (약 먹음 / 약 안 먹음); there is no "기억이 안남" button. Add a third one?
- The Q&A notice sentence "출처 표시가 없는 내용은 …" may need rewording now that general answers carry the label "출처 없음 · AI가 만든 설명". The wording is unchanged for now.
- On compact screens only the notice's first sentence is pinned, and the full text is at the top of the scroll. Does that meet guideline 10 ("항상 보여 준다")?
- Pressing a result that is already chosen records it again.
- The test tags `open_` and `result_` changed on purpose.
- AccountScreen is now a tab, so it has no back button.
- `product/고혈압-당뇨병-케어-흐름.md:83` still has the old wording. That file is deleted in the main working tree, so I left it.
- Local copies, not committed (gitignored): `iosApp/iosApp/Secrets.xcconfig` and `build/app-assets/`, copied from the main folder.
