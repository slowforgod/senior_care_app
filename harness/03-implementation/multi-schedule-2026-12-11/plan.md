# Implementation 계획·결과: 복약 일정 여러 개 (part 1 — T1 계약, T2 도메인·저장)

- task-id: `multi-schedule-2026-12-11`, attempt 1, part 1/2
- 담당: Implementation (Claude Opus 5.5), 보조 agent 없음(범위가 계약·도메인 한 줄기라 직렬 진행)
- worktree: `/Users/user/Desktop/harness/carefull-multi-schedule`, branch `multi-schedule`, 시작 HEAD `6199dbc`
- 근거: `harness/02-architecture/multi-schedule-2026-12-11/design.md`(APPROVED, §12 Q1–Q3 확정), `harness/01-planning/multi-schedule-2026-12-11/scope.md`
- 범위: design §10.1 T1·T2만. T3(알림 planner·notifier), T4(화면), T5(relay 배포 순서), QA는 part 2 이후.

## 1. Task와 AC 연결

| Task | 내용 | AC / 감사 | 주요 파일 |
|---|---|---|---|
| T1-a | sync-event v1.0 추가형 선택 필드 `schedule_id`(소문자 uuid: period·alarm·result), `schedule_no`(1..999, period만, `schedule_id`와 함께 있거나 함께 없음) | AC-13, AC-16, C1–C4 | `contracts/mvp-v1/sync-event.schema.json`, fixtures valid 17–22 / invalid 51–61 |
| T1-b | Kotlin codec·canonical(필드가 있을 때만 canonical에 추가 → 기존 fingerprint 불변) | C2, C3 | `contract/SyncEvent.kt`, `GeneratedContractFixtures.kt`(생성) |
| T1-c | relay Payload 타입·exactKeys·payloadOf·canonicalBody | C3, C4 | `relay/src/sync.ts` |
| T2-a | `ScheduleId`(Legacy/Id), `ScheduleView`, `CareSnapshot.schedules`, `OccurrenceEntry.scheduleId`, `SaveScheduleCommand.scheduleId`, `DeleteScheduleCommand`, `MAX_RUNNING_SCHEDULES=5` | AC-03, AC-04 | `domain/care/CareModel.kt` |
| T2-b | 엔진: 일정별 logical key(§4.1), 새 일정 id·번호(Q1 재사용), 실행 중 5개 제한, 일정 범위 편집·삭제, 모든 결과 갱신 경로의 `schedule_id` 유지(F3), `applyRemote`의 일정 변경 거부, 복원·병합(§4.5, Q3), `recordAlarmResult` slot 단위(§5.3, Q2) | AC-03, 04, 13, 14, 15, F3, F5, F8, F9, F10 | `data/engine/CareEngine.kt`, `CareState.kt` |
| T2-c | 로컬 DB v7: 세 테이블에 `schedule_id TEXT`, `schedule_no INTEGER`, 한 트랜잭션 migration, strict validate(`schedule_key`, `history_schedule`) | AC-12 | `data/sql/SqlStateCodec.kt`, `SqlStoreBootstrap.kt`, `SqlCareStore.kt` |
| T2-d | in-memory store·repository 연결, `today` 주입(ended 판정, F14 재발행) | AC-04, F14 | `data/memory/InMemoryCareStore.kt`, `data/CareRepository.kt`, `app/AppContainer.kt` |
| T2-e | 깨진 호출부 최소 적응(아래 §4) | — | 4개 파일 |

## 2. 추가·수정한 테스트

- `ContractFixtureTest`: fixture 수 22/61, C2 golden 3건(17·18·19, Python으로 독립 계산), C3 `eventsWithoutScheduleFieldsKeepTheirCanonicalBody`, 직접 생성 검사.
- `relay/test/cloud-history.test.ts`: C2 canonical vector, C3 기존 body 불변, C4 `encodeEvent(validateEvent(x))` = 모든 valid fixture, apply→restore 왕복(일정 필드 유지, 암호문에 SID 평문 없음, 대문자 id·id만 있는 period·meal의 schedule_id는 invalid).
- `CareEngineScheduleTest`(신규 23건): 번호·id·재시도 멱등, Legacy=일정 1, 번호 재사용(Q1), AC-03 편집 범위, 없는 일정 편집 `schedule_not_found`, AC-04 삭제 범위·답한 회차 유지, AC-14 지연 upsert·복원 fence, 재삭제, AC-15 deleteAll, 5개 제한(종료 일정 미포함, 종료→실행 편집도 제한), ended의 today 판정(F14), F3 모든 갱신 경로, 원격 일정 변경 `record_schedule_change`, F8 같은 시각 3일정·2이벤트 다른 id·Q2 덮어쓰지 않음, 앱 미실행 시 일정마다 회차 생성, F9 지운 일정의 저장 회차, 없는 slot 거부, AC-13 같은 시각 2일정 복원 연결, Q3 병합, F10 period 없는 alarm 미표시·미생성, 같은 번호 정렬, store invariant.
- `SqlQaHistorySuite`(실제 SQLCipher, iOS): `V7_DROP` 추가·`V6_DROP`에 포함, `exactV6StoreBecomesScheduleOneAndItsAlarmsGoOn`(AC-12), `aFailedV7MigrationRollsBackAndTheNextOpenMigrates`, `v7StrictLoadRejectsScheduleFieldsThatDoNotFit`(5가지 변조).
- `CloudSyncTest`: `scheduleEventsRefusedAsInvalidByAnOlderRelayLeaveTheOutbox`(F1 동작 고정 — relay 선배포 필요의 근거).
- 기존 테스트 적응: `.alarms/.period` → 테스트 전용 view `allAlarms/firstPeriod`(`SnapshotTestViews.kt`), test double에 `deleteSchedule`, 같은 일정 재저장 helper에 `scheduleId`, `SqlStateCodecPlanTest` bind 수 18→20, v3 migration 테스트가 기존 일정을 고치도록 `scheduleId` 전달.
- Q2로 기대값이 바뀐 기존 테스트: `MedicationPeriodEngineTest.notificationActionWithTheSameAnswerAgainIsNotRecordedButADifferentOneIsACorrection` → `notificationActionOnAnAnsweredDoseIsNotRecordedAgainNorOverwritten`. 알림 버튼의 다른 답은 이제 덮어쓰지 않는다(현 결정 Q2). 기대값 완화가 아니라 승인된 동작 변경이다.

## 3. 설계와 다른 점(이유)

1. `ScheduleView.period`는 nullable이다. Legacy 일정에 기간 없는 하루 알람(기존 계약)이 남아 있을 수 있어서다. planner는 지금처럼 그 일정을 건너뛴다.
2. 명령의 식사 시각은 계속 upsert한다(사람 단위, 일정 저장·삭제로 지우지 않음). 설계는 "일정 저장이 식사를 만들거나 지우지 않는다"고 했지만, 아직 도달 가능한 식사 기준 편집 모드가 조용히 깨지지 않도록 쓰기만 유지했다. T4가 그 모드를 없애면 제거할 수 있다.
3. `OccurrenceEntry.scheduleId`는 non-null(기본 Legacy)이다. 설계의 `ScheduleId?`와 의미가 같고 null 분기를 줄인다.
4. `SaveScheduleCommand(scheduleId = Legacy)`는 빈 저장소에서도 허용한다(기존 key로 원래 일정을 씀). v6 fixture를 실제 경로로 만들기 위한 것이며 UI는 이 값을 새 일정에 쓰지 않는다.
5. 기간 없는 명령에는 null/Legacy id만 허용한다(`schedule_needs_period`). 새 일정은 항상 기간을 가진다는 §3.2 전제를 코드로 고정했다.
6. orphan schedule id(기간 없이 alarm만 남은 일정, 병합 뒤)는 알림 버튼에서도 새 회차를 만들지 않는다(F10과 일관).

## 4. part 2가 대체해야 할 최소 적응

- `feature/medication/alarm/MedicationNotifications.kt`: `plannedSchedule(snapshot) = snapshot.schedules.firstOrNull()` — planner·`answeredDoses`가 첫 일정만 본다. T3에서 모든 실행 중 일정 + slot 묶음(§5.1–5.2)으로 교체.
- `feature/medication/alarm/MedicationAlarmCoordinator.kt`: `schedules.any { it.alarms.isNotEmpty() }`.
- `feature/medication/MedicationFlowScreen.kt`: `noSchedule = schedules.none { it.alarms.isNotEmpty() }`.
- `feature/medication/MedicationFlowViewModel.kt`: `editedSchedule(snap) = snap.schedules.firstOrNull()`로 savedTimes·hydrate·usesTimes를 만들고 저장 시 그 id를 넘긴다. T4의 목록·카드·고치기·지우기(`DeleteScheduleCommand`)로 교체.
- notifier(iOS/Android)는 이미 `alarm:fixed_time:HH:mm` slot key를 그대로 `RecordAlarmResultCommand.slotKey`로 넘긴다(필드 이름만 바뀜). 같은 시각 알림 묶음·식별자 체계는 T3.

## 5. 검증(마지막 후보 = 이 문서와 같은 커밋 세트)

| 명령 | 결과 |
|---|---|
| `python3 scripts/verify-contracts.py` | exit 0, `schemas=1 valid=22 invalid=61 failures=0`. schema 변경을 stash하면 새 valid 6건이 거부됨(fixture가 변경을 실제로 검사) |
| `cd relay && npm test` | tests 186, pass 178, fail 0, skipped 8 (기준선 182/174/0/8) |
| `cd relay && npm run typecheck` | exit 0 |
| `ANDROID_HOME=… SQLCIPHER_ARCHIVE_SOURCE=… lockf -k /private/tmp/carefull-sim.lock ./gradlew :composeApp:iosX64Test` | 아래 §5.1 |
| `./gradlew :composeApp:compileDebugKotlinAndroid :composeApp:compileDebugUnitTestKotlinAndroid` | 아래 §5.1 |
| `git diff --check` | 깨끗함 |

Lint: 프로젝트에 ktlint/detekt/spotless 설정이 없다(빌드 스크립트 검색). 컴파일 경고 외 lint 단계는 미실행으로 남긴다.

### 5.1 Gradle 결과

- `:composeApp:iosX64Test`: exit 1, **640 tests, 4 failed, 0 skipped** (기준선 613/4). 새·적응 테스트는 모두 통과했다. 실패 4건은 아래 환경 실패뿐이다. 로그: scratchpad `run2-ios.log`.
- `:composeApp:compileDebugKotlinAndroid :composeApp:compileDebugUnitTestKotlinAndroid`: exit 0, BUILD SUCCESSFUL.

환경 실패 4건(기준선과 동일): `RealAnswerReplayTest`, `GoldenQuestionsTest`×2, `RefusalTestSetTest` — 이 worktree에 `build/app-assets`·QA 자료가 없어서다. 이번 변경과 무관하며 기준선 run(변경 전)에서도 같은 4건이 실패했다.

## 6. 남은 위험·열린 항목

- 배포 순서(F1): 옛 relay는 `schedule_id`가 있는 이벤트를 `invalid`로 답하고 앱은 이를 최종으로 보고 outbox에서 버린다. relay를 앱보다 먼저 배포해야 한다(T5). 테스트로 동작을 고정했다.
- 식사 시각 upsert 유지(§3-2)는 T4 이후 정리 대상.
- iOS Simulator UI·알림 흐름, Android 실행 테스트는 part 2/QA 소관이라 실행하지 않았다(`iosX64Test`는 프로젝트의 단위 테스트 gate로, lock 아래 직렬 실행).
- `relay/node_modules`는 메인 worktree의 node_modules를 가리키는 심볼릭 링크다(git 무시, 읽기 전용 사용).

---

# part 2 — T3 알림, T4 화면, T5 문서

- attempt 1, part 2/2. 담당: Implementation (Claude Sonnet 5.5), 보조 agent 없음. 시작 HEAD `99246a0`.
- 커밋: `b2f28bc`(T3), `25cde89`(T4), `c5af4c4`(T5 README), 이 문서는 마지막 커밋.
- part 1의 공유 domain/engine/계약 API는 바꾸지 않았다.

## 7. Task와 AC 연결

| Task | 내용 | AC / 감사 | 주요 파일 |
|---|---|---|---|
| T3-a | planner를 시각 슬롯(`alarm:fixed_time:HH:mm`) 단위로 재작성. 같은 시각의 진행 중 일정은 알림 하나, 본문 `약 드실 시간이에요 (일정 1·일정 2)`. 구성원이 바뀌는 시각은 날짜별 one-shot(끝난·시작 전 일정은 본문에서 제외), 바뀌는 날이 예산 밖이면 번호 없는 일반 문구 Daily | AC-08, AC-09, F5, F6 | `alarm/MedicationNotifications.kt` |
| T3-b | 종료 안내 id: 기존 일정 `carefull.period.ending`, 그 밖에 `carefull.period.ending.<schedule_id>`. 예산: 종료 안내 → 슬롯 요청(Daily+one-shot ≤ 60) → 재알림, 체크인 ≤ 2는 밖에서 추가(최악 62) | AC-10, F9 | 같음 |
| T3-c | 재알림은 (일정, 예정 시각) 단위, 미응답 일정만 본문에 나열. `answeredDoses`는 슬롯의 모든 저장 회차가 응답일 때만 전달된 알림을 제거. 지운 일정만 쓰던 슬롯의 전달된 알림은 `afterScheduleDeleted`로 제거 | AC-11, F10 | `MedicationNotifications.kt`, `MedicationAlarmCoordinator.kt` |
| T4-a | `내 복약 일정` 카드 목록(일정 N · M월 D일부터 K일, 알림 시각), `고치기`, `이 일정 알람 지우기`(카드 안 확인), `새 복약 일정 추가`(같은 3단계 편집기, `editing: ScheduleId?`), 실행 중 5개 안내, 접힌 `끝난 일정`, `알람 설정 바꾸기` 제거, `모든 기록 지우기`는 맨 아래, 회차 카드에 `일정 N`/`지운 일정` | AC-01, 02, 05, 06 | `MedicationFlowViewModel.kt`, `MedicationFlowScreen.kt` |
| T4-b | part 1의 첫 일정만 보던 최소 적응(§4) 제거 | — | 위 4개 파일 |
| T5 | README 복약 절 갱신. MVP 개정 제안은 §10 | — | `README.md`, 이 문서 |

## 8. 추가·수정한 테스트

- `NotificationPlannerTest`(신규, 24개): AC-08 묶음 본문·id, AC-09/F6 구성원 경계, AC-10 종료 안내 id, AC-11 재알림·응답 제거, F5/F9/F10 예산(30개 Daily + 재알림, 최악 조합이 62 이하로 Daily로 후퇴).
- `MedicationSchedulesViewModelTest`(신규, 12개): AC-01 추가, AC-02 고치기, AC-03/04 번호·5개 제한과 지운 뒤 재추가, AC-05 일정 알람 지우기가 기록을 남김, AC-06 라벨.
- `MedicationAlarmTest` slot key 기준으로 적응. `MedicationPeriodViewModelTest`·`MedicationTimesFlowTest`·`MedicationFlowStorageStateTest`·`MedicationFlowHydrationTest`는 재시작 뒤 `editFirstSchedule()`(신규 `MedicationFlowTestViews.kt`)로 고치기 화면을 연다.
- `iosAppUITests/CarefullFlowUITests.swift`: `open_alarm_settings`·`settings_done` 의존 제거(`add_schedule`/`edit_schedule_1`), 신규 `testAddTwoSchedulesThenDeleteOneKeepsTheOther`, `testScheduleCardButtonsStayUsableAtLargestText`.

## 9. 검증

| 명령 | 결과 |
|---|---|
| `./gradlew :composeApp:iosX64Test` (전체, 수정 전 후보) | 676개 중 5 실패: 내 테스트 1(시간 문자열 `010:00`, 수정 후 아래 재실행 통과) + 알려진 환경 4(`build/app-assets` 없음: RealAnswerReplay, GoldenQuestions×2, RefusalTestSet) |
| `./gradlew :composeApp:iosX64Test --tests 'carefull.feature.*'` (수정 후) | BUILD SUCCESSFUL, 실패 0 |
| `./gradlew :composeApp:compileDebugKotlinAndroid :composeApp:compileDebugUnitTestKotlinAndroid` | BUILD SUCCESSFUL |
| iOS UI 테스트 | §11 |

## 10. 설계와 다른 점, MVP 개정 제안

설계와 다른 점(모두 화면·문구 수준, 계약 변경 없음):
1. `(일정 N)`·`일정 N 복약 기간이…` 라벨은 실행 중 일정이 2개 이상일 때만 붙는다. 일정이 하나면 기존 문구 그대로(소음 방지, 기존 테스트 유지).
2. 일정 지우기 확인은 모달이 아니라 카드 안 문구와 버튼 두 개(기존 `모든 기록 지우기` 방식).
3. 저장하면 편집기를 닫고 목록으로 돌아가 `저장했어요.`를 보여 준다. 새 일정 초안은 시각 입력 방식(`doseCount=1`, 빈 시각)으로 시작한다. 식사 기준 편집 경로는 기존 테스트 때문에 남겨 두었다.
4. 구성원이 바뀌는 시각이 one-shot 예산 밖이면 Daily 일반 문구(`약 드실 시간이에요`)로 후퇴한다. 종료일 없는 일정이 있는 슬롯은 one-shot 구간 뒤에 Daily 공백이 없도록 같은 규칙을 쓴다.
5. `answeredDoses`는 지운 일정의 회차와 저장된 회차가 없는 구성원은 무시한다.

MVP 개정 제안 (현 확인 대상, `product/MVP-요구사항.md`는 수정하지 않음): §6.2의 "한 번 설정", "알람마다 매일 반복 알림 1개", 단일 복약 일정 문구는 여러 일정·시각별 묶음 알림 동작과 어긋난다. 제안: "복약 일정은 최대 5개까지 실행 중으로 둘 수 있고, 같은 시각의 알림은 하나로 묶어 일정 번호를 함께 보여 준다. 일정 알람을 지워도 기록은 남는다."

## 11. iOS UI 테스트(iPhone SE 3rd Simulator `44087A30-…`, derivedData `/private/tmp/claude-501/s/540369572641/scratchpad/dd-multi`)

`xcodebuild test -only-testing:iosAppUITests/CarefullFlowUITests/<name>`로 선택 실행. 앱이 idle이 되지 않아 동작마다 최대 60초 대기가 있어 한 테스트가 3~13분 걸린다. 그래서 전체 스위트는 돌리지 않고 이번 변경과 맞닿은 12개를 골랐다.

| 테스트 | 결과 |
|---|---|
| testAddTwoSchedulesThenDeleteOneKeepsTheOther (신규) | PASS |
| testScheduleCardButtonsStayUsableAtLargestText (신규, XXXL) | PASS (수정 후) |
| testSeniorUiScreenshots | PASS |
| testDeleteCancelKeepsDataConfirmEmptiesAcrossRestart | PASS (수정 후) |
| testRestartKeepsMealTimesAlarmTodayAndTheChosenResult | PASS |
| testLostKeyShowsUnavailableAndNeverCreatesNewData | PASS |
| testPostCommitSafetyFailureStopsWritingAndRestartShowsTheCommittedResult | PASS |
| testLaunchRendersMedicationScreen | PASS |

합계 실행 8개(고유), 실패 0(수정 전 실패 3건은 모두 테스트 코드 문제: pinned 하단 버튼에서 `revealFully`가 헛돌던 것, XXXL에서 `dose_count_plus` 탭 누락, 삭제 뒤 `edit_schedule_1` 기대). 수정은 `CarefullFlowUITests.swift` helper·기대값뿐이다.
NOT_RUN(이번 변경 영향이 작거나 시간 한도): testTextInputsExposeAccessibleNames, testLargestTextNextFieldFocusesOnFirstTapAfterReturn, testFirstScrollInSettings*, testSettingsHasNo119Button…, testLargestAccessibilityTextSizeKeepsTargetsUsable, testAfterMealFlowSavesScheduleAndRecordsResult, testInjectedStorageFailure…, QA/계정 화면 테스트. 이 중 설정 화면을 여는 것들은 `openSettings` helper를 새 흐름으로 바꾼 것이라 Code Review 뒤 QA에서 실행이 필요하다.

스크린샷: `/private/tmp/claude-501/s/540369572641/scratchpad/shots/`(xcresult에서 추출, `manifest.json`이 이름 대응). 대표: 일정 목록 `DCB49EB6-16BB-4818-9349-39E046FFDC0C.png`, XXXL 일정 카드 `15D953D9-EC2E-4DB1-8927-9E8218129C75.png`, XXXL 삭제 확인 `3A29333E-8215-47CB-82FE-D484C985B21D.png`.

## 12. Attempt 2 (Code Review NEEDS_CHANGES 수정 라운드, 시작 fc8be24)

| finding | 변경 | 테스트 |
|---|---|---|
| R1 필수: 종료일 없는 진행 일정 + 경계 있는 일정이 한 슬롯이면 날짜별 one-shot만 남아 앱을 안 열면 알람이 멈춤 | `layOut`: 오늘 진행 중이고 종료일 없는 구성원이 있는 슬롯은 one-shot 후보에서 제외 → 항상 `Daily` 1개(one-shot과 같이 두지 않음). 본문은 구성원이 전혀 안 바뀔 때(모두 시작됨·종료일 없음)만 번호, 아니면 `약 드실 시간이에요`. 모두 끝이 있는 슬롯은 기존 날짜별 one-shot | `NotificationPlannerTest`: `anOpenEndedScheduleSharingASlotWithAnEndingOneStillHasADailyRequest`, `theSameHoldsWithSixSlotsAnd…`, `aSlotWithoutBoundariesKeepsItsNumbers…`. F6 두 테스트는 열린 일정이 있는 슬롯이 이제 Daily 일반 문구이므로 기대값을 바꾸고(`aScheduleThatEndsNeverAppearsInAnOpenEndedSlotsDailyBody`, `…StartsLater…`), 날짜별 번호 검증은 모두 유한한 슬롯용 `finiteSlotsKeepDatedOneShots…`, `aFiniteSlotWithAFutureSchedule…`로 옮김 |
| R2 권장: 알림 뒤 추가된 일정에 버튼이 `Responded` 회차를 만듦 | `CareEngine.recordAlarmResult`: 새 회차(`toCreate`)는 그 알람 record와 일정 period record의 `updatedAt <= firedAt`일 때만. 알림 뒤 다시 저장된 일정은 만들지 않음. 이미 저장된 회차는 종전대로 기록 | `CareEngineScheduleTest.aScheduleAddedAfterTheNotificationFiredIsNotRecordedByItsButton` |
| 작은 수정 1 | `answeredDoses`: 슬롯의 진행 중 구성원 중 저장된 회차가 없는 일정이 있으면 응답 완료로 보지 않음 | `aRunningScheduleWithoutAStoredDoseKeepsTheDeliveredNotification` |
| 작은 수정 2 | `withLabels`: 라벨 중복 제거(순서 유지) | `aNumberSharedByTwoSchedulesIsNotRepeatedInTheBody` |
| 작은 수정 3 | README 복약 절: 종료 해제는 앱을 열 때 적용되고 그 전엔 대체 매일 알람이 울릴 수 있음 | — |

RED(fc8be24 코드, 새 테스트만 추가한 상태): `iosX64Test --tests NotificationPlannerTest --tests CareEngineScheduleTest` → 55개 중 8 실패(R1 4 + 번호·묶음 라벨 2 + answeredDoses 1 + R2 1), 로그 scratchpad `a2-red.log`. GREEN: 같은 두 클래스와 `alarm.*`·`data.engine.*` 필터 BUILD SUCCESSFUL.

전체 검증(후보 38edbd1): `ANDROID_HOME=~/Library/Android/sdk SQLCIPHER_ARCHIVE_SOURCE=build/third-party/SQLCipher.swift-4.10.0.tar.gz lockf -k /private/tmp/carefull-sim.lock ./gradlew :composeApp:iosX64Test` → 684 tests, 4 failed(알려진 환경: RealAnswerReplay, GoldenQuestions×2, RefusalTestSet), 0 skipped. `./gradlew :composeApp:compileDebugKotlinAndroid :composeApp:compileDebugUnitTestKotlinAndroid :composeApp:testDebugUnitTest` → BUILD SUCCESSFUL, 572 tests, 0 실패. UI 테스트는 알림 본문을 참조하지 않아 미실행.

남은 위험: 오늘 시작 전(미래 시작)이면서 종료일 없는 일정만 있는 슬롯은 Daily가 시작 전에 울리므로 기존처럼 날짜별 one-shot이며(예산 안 최대 약 47일), 그 뒤 앱을 열지 않으면 멈춘다. 이 경우는 요청 범위 밖이라 두었다. 알림 버튼의 R2 판정은 일정 알람·기간 record가 알림 뒤 다시 저장되면(고치기) 새 회차를 만들지 않는 쪽으로 보수적이다.

## 13. Attempt 3 (Code Review round 2 PASS의 잔여 P2·P3 수정, 시작 6511e9f)

| finding | 변경 | 테스트 |
|---|---|---|
| P2(의료 안전): 같은 시각에 오늘 진행 중인 일정 A(종료일 있음)와 나중에 시작하는 종료일 없는 B가 있으면 날짜별 one-shot만 남아 앱을 안 열면 B 알람이 멈춤 | `layOut`: 오늘 진행 중인 구성원이 있고 종료일 없는 구성원(진행 중이거나 나중 시작)이 있으면 슬롯을 Daily 하나로 둔다(본문 `약 드실 시간이에요`, 번호 없음). A 종료 후 B 시작 전 공백에는 일반 문구로 울릴 수 있음(README의 대체 매일 알람과 같은 성격, README 문구 보강) | `NotificationPlannerTest`: `aRunningScheduleAndALaterOpenEndedOneSharingASlotKeepOneGenericDaily`, `theSameWithFourSuchSlotsKeepsFourGenericDailies` |
| P3: 알림 뒤 고친 일정(종료일 변경)의 버튼 응답이 저장 회차가 없으면 버려짐 | `existedAt`: record `updatedAt` 대신 `state.history`로 판정. 알람 record에 firedAt 이전 버전이 있고 그 payload가 같은 슬롯이며, 일정 period record에도 firedAt 이전 버전이 있어야 함 | `CareEngineScheduleTest`: `aScheduleEditedAfterTheNotificationFiredStillRecordsItsButtonAnswer`(수정 후 기록됨), `aScheduleCreatedAfterTheNotificationFiredIsNotRecordedEvenOnADayWithoutStoredDoses`, `anAlarmMovedIntoTheSlotAfterTheNotificationFiredIsNotRecorded`(기록 안 됨) |

RED(새 테스트만 추가): 두 클래스 60개 중 3 실패(P2 2, P3 편집 1; 나머지 둘은 보호용), 로그 scratchpad `a3-red.log`. GREEN: 같은 두 클래스 BUILD SUCCESSFUL.

전체 검증: `iosX64Test`(lockf) 689 tests, 4 failed(알려진 환경: RealAnswerReplay, GoldenQuestions×2, RefusalTestSet). Android `compileDebugKotlinAndroid compileDebugUnitTestKotlinAndroid testDebugUnitTest --rerun` BUILD SUCCESSFUL.

남은 위험(기존 동작 유지): 오늘 진행 중인 구성원이 없고 모든 구성원이 나중에 시작하는 슬롯은 시작 전에 Daily가 울리지 않도록 날짜별 one-shot이며, 종료일 없는 구성원이 있으면 예산 안(약 47일, 슬롯 4개면 약 12일) 뒤 앱을 열지 않으면 멈춘다. `existedAt`의 슬롯 확인은 알람 payload 기준이라 식사 시각 변경은 반영하지 않는다.

## 14. Attempt 4 (Basic QA 테스트 결함 2건, 테스트만 수정, 시작 428200f)

원인: XXXL 글자에서 2/3단계 `dose_count_plus`가 하단 고정 바 뒤에서 시작해 맨 `.tap()`이 빗나가고 횟수가 1로 남아 `add_time`이 (제품 동작대로) 숨겨짐. 제품 코드는 바꾸지 않았다.

변경: `CarefullFlowUITests.swift`의 `testLargestTextNextFieldFocusesOnFirstTapAfterReturn`, `testSettingsHasNo119ButtonAndFocusedFieldVisibleWhileTyping` 두 곳에서 `element(app, "dose_count_plus").tap()`을 `tapStable(app, element(app, "dose_count_plus"))`로 교체(2줄).

검증(Carefull SE3 senior-ui 시뮬레이터 1대, lockf): 두 테스트 모두 PASS (각 약 59초 실행, 빌드 포함 355초/335초). 로그·xcresult는 scratchpad `a4-test*.log`, `a4-test*.xcresult`.
