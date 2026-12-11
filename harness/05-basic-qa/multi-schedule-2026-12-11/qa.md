# Basic QA: 복약 일정 여러 개 (multi-schedule-2026-12-11)

Task / Mode: multi-schedule-2026-12-11 / Task (REPORT_ONLY)
Candidate: branch `multi-schedule`, HEAD `0acb52d` (작업 트리 clean 확인, Code Review round 3 PASS)
QA 실행자: Claude Sonnet 5.5 (구현·리뷰에 참여하지 않음). 후보 코드·테스트는 수정하지 않음.

## Environment
- macOS 26.6.2, Xcode 26.5 (17F42), iOS Simulator 26.5, iPhone SE (3rd gen) `Carefull SE3 senior-ui` (44087A30-…), 한 대만 사용·QA 후 종료.
- derivedData `/private/tmp/claude-501/s/540369572641/scratchpad/dd-multi`, `lockf -k /private/tmp/carefull-sim.lock` 사용.
- 명령: `xcodebuild build-for-testing`, `xcodebuild test-without-building -only-testing:iosAppUITests/CarefullFlowUITests`(전체 22개), 실패 2건 재실행.
- Android: AVD `Medium_Phone_API_36`(headless), `./gradlew :composeApp:connectedDebugAndroidTest` (클래스 `AndroidMedicationNotifierTest`, `NotificationDeliveryTest`).
- 증거 폴더: `/private/tmp/claude-501/s/540369572641/scratchpad/qa-multi/` (flow.log, rerun.log, android.log, shots/, att2/ 첨부, medalarm.log).
- 자동 단위·계약 스위트(iosX64, Android, relay, contracts)는 Code Review에서 세 번 재실행되어 이번에는 반복하지 않음.

## iOS UI 테스트 (CarefullFlowUITests 22개)
결과: 20 PASS, 2 FAIL(둘 다 같은 원인, 아래). CheckinFlowUITests(10개)는 이번 변경과 무관해 NOT_RUN.

| 테스트 | 결과 | 비고 |
|---|---|---|
| testAddTwoSchedulesThenDeleteOneKeepsTheOther | PASS | AC-01/02/04 |
| testScheduleCardButtonsStayUsableAtLargestText | PASS | AC-07 |
| testDeleteCancelKeepsDataConfirmEmptiesAcrossRestart | PASS | AC-04 |
| testAfterMealFlowSavesScheduleAndRecordsResult | PASS | plan §11 NOT_RUN이던 것 |
| testRestartKeepsMealTimesAlarmTodayAndTheChosenResult | PASS | |
| testPostCommitSafetyFailureStopsWritingAndRestartShowsTheCommittedResult | PASS | |
| testLostKeyShowsUnavailableAndNeverCreatesNewData | PASS | |
| testInjectedStorageFailureShowsErrorNeverSuccessAndRestartKeepsThePreviousValue | PASS (재실행) | 첫 실행은 `dose_count_plus` 탭의 event synthesis가 7200초 timeout(시뮬레이터 정지, BLOCKED_ENV/TOOL_ERROR). 재실행 PASS 3084s |
| testFirstScrollInSettingsDoesNotFreeze / …AtLargeText / …AtEveryTextSize | PASS ×3 | |
| testLargestAccessibilityTextSizeKeepsTargetsUsable | PASS | |
| testTextInputsExposeAccessibleNames, testLaunchRendersMedicationScreen, testQaConditionsAndSymptomFollowUp, testQaAnswerHasNoReadAloudControls, testAccountShowsAppUsageNoticeAtLargestText, testConsentThenNextShowsKakaoLoginScreen, testWithdrawConfirmation…, testSeniorUiScreenshots | PASS | |
| testLargestTextNextFieldFocusesOnFirstTapAfterReturn | FAIL (2회 재현) | TEST_DEFECT |
| testSettingsHasNo119ButtonAndFocusedFieldVisibleWhileTyping | FAIL | TEST_DEFECT (같은 원인) |

### 실패 원인 (TEST_DEFECT, 제품 결함 아님)
- 증상: `tapStable(add_time)`에서 `"add_time" Any missing` (CarefullFlowUITests.swift:494).
- 근거: 실패 시점 UI 계층(att2/58A207B9…, 528187D5…)에 `times_summary`가 "하루 1번 드시니 … 1개"이고 `time_0`만 있다. 제품 코드는 `times.size < count`일 때만 `add_time`을 그린다(MedicationFlowScreen.kt:590). 즉 직전의 `element(app, "dose_count_plus").tap()`이 눌리지 않아 횟수가 1로 남았다.
- 재현: XXXL(`UICTContentSizeCategoryAccessibilityXXXL`)에서 2/3 단계는 "한 번 늘리기"가 하단 고정 바 뒤에 있고 "▼ 아래에 더 있어요"가 보인다(`xxxl-step2-plus-below-fold.png`). 두 테스트는 스크롤·`tapStable` 없이 `.tap()`만 한다. plan §11이 이미 같은 문제를 새 테스트 두 개에서 고쳤고(`tapStable`), 이 두 오래된 테스트(openSettings 전환 때 수정됨)는 고치지 않았다.
- 조치 제안: 두 테스트의 `element(app,"dose_count_plus").tap()`을 `tapStable(app, …)`로 교체(테스트만 수정). 수정 후보는 Code Review(테스트 diff, 단순) 후 해당 2개 재실행.
- 참고(UX): XXXL 2/3 단계에서 "한 번 늘리기"가 처음에 화면 밖이라 스크롤이 필요하다. 힌트 문구가 있어 AC-07 위반으로 보지는 않지만 실기기에서 확인 권장.

## 수동·스크립트 사례

| 사례 | AC | 기대 | 실제 | 상태 / 분류 | 증거 |
|---|---|---|---|---|---|
| 일정 없음 화면 | AC-01 | "아직 복약 일정이 없어요" + 추가 버튼만, `알람 설정 바꾸기` 없음 | 화면 그대로 확인(직접 실행 + UI 테스트) | PASS | UI 캡처 20-schedules-empty, 수동 스크린샷 |
| 일정 2개 추가, 목록 일정 1·2 | AC-02 | 카드 `일정 N · …`, 기존 일정 불변 | UI 테스트 PASS(시각 08:30/12:30/18:30 과 20:00) | PASS | shots/21-schedules-two…png |
| **같은 시각(08:00) 두 일정** | AC-08 | 목록에 일정 1·2, 한 slot | 시뮬레이터에서 입력할 수 없어 실행 못 함(아래 도구 한계). 단위 테스트에 의존 | NOT_RUN | - |
| 6번째 추가 시 상한 안내 | AC-05 | 추가 버튼 대신 안내 | 위와 같은 이유로 실행 못 함 | NOT_RUN | - |
| 일정 삭제 확인문 → 취소 → 삭제 | AC-04 | 문구 "더 이상 울리지 않아요 … 복용 기록은 남아요", 취소하면 유지, 확인하면 그 카드만 사라지고 다른 일정 유지 | UI 테스트 PASS | PASS | shots/22…, 23… |
| 삭제 후 기록 "지운 일정" 표시 | AC-04 | 기록 유지 | UI 미검증(단위 테스트만) | NOT_RUN | - |
| 고치기 후 저장 | AC-03 | 목록 갱신 | savedSettings(edit 경로 열기)는 PASS, 값 수정 후 저장은 UI 미검증 | NOT_RUN(부분) | - |
| XXXL 카드·삭제 확인 | AC-07 | 버튼 잘림 없음 | 고치기/삭제/지우기/취소 모두 화면 안, 세로 배치 | PASS | shots/24…, 25… |
| 대기 알림 요청 수 ≤62·본문 | AC-10 | slot 하나=요청 하나, 일정 번호만 | 시뮬레이터에서 알림 권한 `NotDetermined`(simctl privacy 부여 거부: Operation not permitted)이라 `MED_ALARM sync … requests=0`만 관찰 | NOT_RUN(단위 테스트 의존) | medalarm.log |
| 업그레이드 v6→v7 | AC-12 | 기존 일정이 `일정 1`로 | v6 fixture·launch hook 없음 | NOT_RUN | - |
| 알림 버튼(약 먹음 등) | AC-08/09 | 그 시각 일정 전체 기록 | 시뮬레이터에서 알림 액션 구동 불가 | NOT_RUN | - |
| 서버 동기화·복원 | AC-13/14/15 | - | 서버 없음(릴레이 비활성 launch) | NOT_RUN | - |

도구 한계: Simulator.app 없이(headless) 하드웨어 키보드 모드라 `control text`가 필드에 입력되지 않고 소프트 키보드도 뜨지 않는다. 그래서 시각 입력이 필요한 수동 흐름은 기존 UI 테스트가 이미 하는 범위까지만 확인했다. 새 테스트를 추가하는 것은 QA 권한 밖이라 하지 않았다.

## Android (선택)
`connectedDebugAndroidTest` 알림 관련 4개: aDailyRequestIsArmedForItsNextTimeOfDay, aOneShotIsArmedAtItsMomentAndAnEmptyPlanRemovesIt, checkinNotificationHasNoButtonsAndAOneShotLeavesThePlanAfterFiring, doseNotificationHasThreeButtonsAndADailyRequestStaysArmed: 4/4 PASS (android.log). 일정 번호 본문·같은 시각 묶음 알림은 이 테스트들이 직접 다루지 않아 Android 실제 표시는 NOT_RUN.

## 실기기 확인이 필요한 것 (NOT_RUN 요약)
1. 알림 권한 허용 후 같은 시각 두 일정: 알림이 한 번, 본문에 `일정 N` 번호만 있고 약·질병 이름 없음, 잠금화면 표시.
2. 알림 버튼(약 먹음/안 먹음/기억이 안남) → 그 시각 모든 일정에 기록, 재알림이 미응답 일정만 대상.
3. 진행 중 일정 5개 × 6회 + 체크인 알림에서 대기 알림 ≤ 64개(`getPendingNotificationRequests`).
4. 업데이트 설치(구 버전 → 후보): 기존 일정이 `일정 1`, 알람 지속.
5. XXXL에서 2/3 단계 "한 번 늘리기" 접근성.
6. 서버 동기화·복원·삭제 tombstone(AC-13~15).

## 결함
- 제품 결함: 발견하지 못함.
- TEST_DEFECT 2건: 위 두 UI 테스트의 `dose_count_plus` 직접 탭(수정은 Implementation 담당).
- BLOCKED_ENV 1건: testInjectedStorageFailure 첫 실행 hang, 재실행 PASS.

Review after repair: 해당 없음(수정 없음).
Status: NEEDS_CHANGES (테스트 코드 2건 수정 필요, 제품 코드는 영향 없음. 상기 NOT_RUN 항목 때문에 AC-05/08/09/10/12/13~15의 native 증거는 비어 있음)
Participant release: NOT_IN_SCOPE

## 재검증 (attempt 4, 2026-12-12)

- 변경: `a7b190a` UI 테스트 2줄(`dose_count_plus`를 `tapStable`로). 제품 코드는 QA 후보 `0acb52d`와 같다.
- 리뷰: 부모 조정자(Claude Opus 5.5, 작성자 아님)가 diff를 확인했다. 테스트 helper 교체뿐이고 단언은 바뀌지 않았다. 변경이 테스트 2줄이라 별도 리뷰 agent는 생략했다.
- 재실행(Carefull SE3 senior-ui, iOS 26.5): `testLargestTextNextFieldFocusesOnFirstTapAfterReturn` PASS(58.5s), `testSettingsHasNo119ButtonAndFocusedFieldVisibleWhileTyping` PASS(59.4s). 증거: scratchpad `a4-*.log`, `a4-*.xcresult`.
- 결과: iOS UI 22/22 PASS. 남은 NOT_RUN(알림 버튼, 대기 알림 수, 업그레이드, 동기화·복원)은 실기기 확인 항목으로 유지한다.
