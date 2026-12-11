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
