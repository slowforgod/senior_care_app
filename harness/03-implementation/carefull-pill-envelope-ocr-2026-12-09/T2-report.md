# T2 구현 보고: 약봉투별 일정 모델·v7 저장소·알림 합치기

- 작업: carefull-pill-envelope-ocr-2026-12-09 / T2 (Implementation, Opus 5.5)
- 브랜치·worktree: `impl-ocr-model` @ `/Users/user/Desktop/harness/carefull-impl-model`
- 기준: `5d47eab` (T1 relay·계약). 설계: `harness/02-architecture/carefull-pill-envelope-ocr-2026-12-09/parts/T2-model-alarms.md`, `design.md` D-7·D-8
- 이 보고는 구현자 Self-Check이고 독립 리뷰가 아니다. 삭제 순서·마이그레이션·동기화 병합이 포함된 diff라 Code Review는 Opus 5.5로 해야 한다.

## 1. 커밋 범위

`5d47eab..HEAD` (push·PR 없음)

| 커밋 | 내용 |
|---|---|
| `30ebd53` | 모델: 약봉투별 일정(schedule_id·번호), 식사 시각 공유, 약봉투 하나 지우기, 기존 일정을 약봉투 1로 해석, apply vector 테스트 |
| `7d1747e` | 저장소 v7: 약봉투 열 추가, v6→v7 이전 |
| `9501052` | 알림: 같은 시각 합치기, 미응답만 재알림, 종료 전날 안내, 64개 상한 |
| `3dc067e` | 화면 상태 API(T5용), 동기화 기록 조회 `schema=1.1` |
| `a75f126` | 테스트 opt-in 경고 정리 |

중간 커밋은 서로 의존해 따로 빌드하지 않았다. 검증은 최종 후보(3dc067e)에서 했고, a75f126은 annotation 한 줄이다(Android 컴파일·JVM 테스트에서는 이 줄 이전 상태로 실행, §3 참조).

## 2. 변경 파일 (50개, +2552/−554)

commonMain
- `domain/alarm/AlarmCalculator.kt`: 식후 즉시(offset 0, AfterMeal만), 취침(Bedtime) 기준, `timeOfDay`
- `domain/care/CareModel.kt`: `SaveScheduleCommand(…, period, scheduleId)`, `SaveMealTimesCommand`, `DeleteScheduleCommand`, `RecordAlarmResultCommand(alarmKeys: List)`, `EnvelopeEntry`·`EnvelopeStatus`·`EnvelopeLabels`, `CareSnapshot(envelopes, nextLabelNumber)`
- `data/engine/CareEngine.kt` (재작성), `data/engine/EnvelopeMigration.kt` (신규)
- `data/CareRepository.kt`, `data/memory/InMemoryCareStore.kt`, `data/sql/SqlCareStore.kt`, `data/sql/SqlStateCodec.kt`, `data/sql/SqlStoreBootstrap.kt`
- `feature/medication/alarm/MedicationNotifications.kt` (planner v2), `PlanSchedule.kt`, `MedicationAlarmCoordinator.kt`, `checkin/CheckinModel.kt`
- `feature/medication/MedicationFlowViewModel.kt`, `TodayDoses.kt` (신규), `MedicationFlowScreen.kt` (메시지 1줄만), `app/AppContainer.kt`, `auth/AuthApi.kt`

플랫폼
- `iosMain/.../IosMedicationNotifier.kt`, `androidMain/.../AndroidMedicationNotifier.kt`, `NotificationReceivers.kt`

테스트
- 신규: `data/engine/CareEngineEnvelopeTest.kt`(15), `ApplyVectorsTest.kt` + `ApplyVectorsJson.kt`(생성물), `data/sql/LegacyStoreFixture.kt`, `feature/medication/EnvelopeViewModelTest.kt`
- 재작성: `feature/medication/alarm/MedicationAlarmTest.kt`(23)
- 갱신: CareStoreContract, SqlQaHistorySuite(v7 이전 5건 추가), SqlStateCodecPlanTest, CloudSyncTest(D-8), 기타 저장 helper에 기간 추가, androidInstrumentedTest 3개, iosTest 1개

빌드 파일·`domain/pill`(T3)·새 화면(T5)은 건드리지 않았다. `build/app-assets`는 symlink이며 커밋하지 않았다.

## 3. 실행한 명령과 결과

모든 Gradle 실행은 `/private/tmp/carefull-sim.lock`을 잡고 했고, iOS 테스트 뒤 simulator `test.kexe` 캐시를 지웠다.

| 명령 | 결과 |
|---|---|
| `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:compileTestKotlinIosX64` | 1차 exit 1(`MedicationFlowScreen` when 분기 누락), 2차 exit 1(기존 테스트 fake 5곳), 3차 exit 0 |
| `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:iosX64Test --continue` (1차) | exit 1, 656건 중 5건 실패: 설계 변경으로 기대값이 바뀐 기존 테스트(SqlStateCodecPlan 3, MedicationFlowViewModel 1 식후 0분, CloudSync 1 D-8 병합). 테스트를 새 규칙에 맞게 고침 |
| 같은 명령 (2차, 후보 3dc067e 내용) | **exit 0, 656 tests, 0 failed, 0 skipped**. 새 테스트: CareEngineEnvelopeTest 15, MedicationAlarmTest 23, ApplyVectorsTest 1, EnvelopeViewModelTest 1 모두 통과 |
| `./gradlew :composeApp:tasks --all` | Android 태스크명 확인: `compileDebugKotlinAndroid`, `compileDebugAndroidTestKotlinAndroid`, `assembleDebug`, `testDebugUnitTest`, `connectedDebugAndroidTest` |
| `./gradlew :composeApp:assembleDebug :composeApp:compileDebugAndroidTestKotlinAndroid :composeApp:testDebugUnitTest` | **exit 0**. `testDebugUnitTest`는 commonTest를 JVM에서 실행: **542 tests, 0 failed** (67 class) |

- e5 관련 실패: **0건**. 이 suite의 iosX64Test 결과에는 e5/Core ML 테스트 class가 없었다.
- `connectedDebugAndroidTest`(androidInstrumentedTest)는 실행하지 않았다(에뮬레이터 미사용). 컴파일만 확인. → UNVERIFIED
- 앞선 문맥에서 baseline 실행을 멈추며 `./gradlew --stop`을 한 번 썼다. 머신 전체 Gradle daemon을 멈추므로 같은 시간대 다른 worktree의 빌드를 끊었을 수 있다. 이후로는 쓰지 않았다.

## 4. AC 상태 (T2 담당분)

| AC | 상태 | 근거 |
|---|---|---|
| AC-10 식사 시각 변경 시 미래·미응답 회차만 재계산 | DONE | `CareEngineEnvelopeTest.mealChangeRecalculatesOnlyFutureUnanswered`, `aDoseWhoseNewTimeHasAlreadyPassedIsRemoved` |
| AC-11 식전/식후/식후 즉시/취침전 시각 | DONE | `AlarmCalculatorTest`, `MedicationFlowViewModelTest.malformedInputsAreValidationMessages`(식전 0분 거부) |
| AC-12 시작·종료일, 오늘 지난 시각 없음 | DONE | `anEnvelopeSavedAtNoonHasNoPastDoseToday`, `shortPeriodUsesOneRequestPerDay…`, `futureStartGetsOneShots…` |
| AC-13 저장 전 알람 없음 | DONE(상태 계층) | `EnvelopeViewModelTest`(저장 전 notifier 호출 0). 새 화면 흐름은 T5 |
| AC-14 같은 시각 알림 1개·약봉투별 응답 | DONE | `sameMinuteOfTwoEnvelopesIsOneRequestWithoutButtons`, `aNotificationAnswerRecordsOnlyItsOwnEnvelope`, `EnvelopeViewModelTest` |
| AC-15 미응답 약봉투만 재알림 | DONE | `followUpsNameOnlyTheEnvelopesNotAnsweredYetAndStopWhenAllAre`, `requestTextHasNoVariablePartButLabels` |
| AC-16 iOS 64개 상한 | DONE(계산) | `planStaysWithinTheIosBudgetForAnyMixOfEnvelopes`(무작위 40회, ≤60+체크인 2) |
| AC-17 라벨·번호 재사용 없음 | DONE | `labelsAreNeverReused`, `envelopeLabelsAndStatus`, SqlQaHistorySuite `envelopeNumbersAreNeverReusedAcrossReopen` |
| AC-18 종료 후 알람 멈춤·지난 약봉투·전날 안내 1회 | DONE | `anEndedEnvelopeStopsRingingAndKeepsItsRecords`, `eveNoticeOncePerDate…`, `atMostThreeEveNotices…` |
| AC-19 약봉투 하나 지우기 | DONE(엔진·알림) / UNVERIFIED(실기기 알림 센터) | `deleteScheduleOrderAndScope`, `deleteScheduleAtMaximumRevisionDeletesNothing`, `afterDeleteReplacesThePlanThenRemoves…`, apply vector "per-envelope delete" |
| AC-20 기존 일정 → 약봉투 1 | DONE | `exactV6StoreBecomesEnvelopeOneKeepingRecordsHistoryAndOutbox`, `failedV7MigrationLeavesTheV6StoreAsItWas…`, `theOldScheduleIsEnvelopeOne…`, 구 알림 키 `notificationActionWithAnOldKeyRecords…` |
| AC-22 (앱 쪽) 약품명 없음 | DONE | `v7SchemaHasEnvelopeColumnsAndNoMedicineText` |
| AC-24 (앱 쪽) 복원 시 약봉투별 연결 | DONE(로컬) | `restoreLinksEachDoseToItsOwnEnvelopeAtTheSameMinute`, `restoredV10RecordsAreTheLegacyEnvelope`. relay 왕복은 T1·QA |
| AC-25 (앱 쪽) 구버전 기록 | DONE(로컬) | `ApplyVectorsTest`(7 case, relay와 같은 파일), `mergeOfTwoLegacySchedulesKeepsTheDevicesOne` |

## 5. 설계와 다른 점·결정 (이유)

1. 기존 일정의 schedule_id는 고정값 `LEGACY_SCHEDULE_ID`로 **읽을 때 해석**하고 v1.0 payload를 다시 쓰지 않는다. 서버·outbox의 기존 이벤트를 바꾸지 않아 revision 충돌이 없다. 이전은 로컬 키(`env:<sid>:…`)만 바꾼다.
2. 다음 번호는 저장하지 않고 `max(counter.lastNumber, 살아 있는 기간의 envelopeNo ?: 1) + 1`로 계산한다. store_meta 열·서버 `next_label_number` 없음. 이전(v6→v7)은 counter를 만들지 않는다(기간이 번호 1을 가진다).
3. `schema_version`은 outbox에만 저장한다(record_current·history는 payload의 v1.1 필드로 충분).
4. iOS는 합친 키를 `userInfo["alarmKey"]`에 `|`로 이어 넣어 Swift host(`iOSApp.swift`)를 바꾸지 않았다. Android는 `EXTRA_ALARM_KEYS` 문자열 배열.
5. planner: 시작 전 약봉투는 그 시작일부터 창을 연다. 유한 기간 upgrade(끝이 가까운 시각부터 끝까지 dated, 48개 안에서) 때문에 긴 기간에서 한 시각은 끝날까지 dated, 나머지는 daily일 수 있다.
6. 저장 시 기간은 이제 필수다(기간 없는 일정은 약봉투가 아님). v3 시절 기간 없는 알람만 있는 저장소는 약봉투로 보이지 않는다(T2-Q9, 테스트로 고정).
7. 첫 동기화 병합은 D-8대로 바꿨다(두 약봉투 유지, 서버 식사 시각만 tombstone, 기기 약봉투를 서버 번호 뒤로 재번호). 같은 sid(둘 다 LEGACY)가 겹치면 기존 "기기가 이긴다" 규칙을 유지한다.
8. 시각 상한 24개(`too_many_alarm_times`)를 저장 시 거부하고 `UiMessage.TooManyAlarmTimes`를 추가했다. 그래서 T5 소유인 `MedicationFlowScreen.kt`에 문구 한 줄을 넣었다(빌드에 필요).
9. `androidUnitTest` 소스셋은 없지만 `testDebugUnitTest`가 commonTest를 JVM에서 실행한다(542건). 이전 메모의 "Android 단위 테스트 없음"은 틀렸다.

## 6. T5가 쓸 Kotlin API

`MedicationFlowViewModel` (`feature/medication`)
- `activeEnvelopes(s = state.value): List<EnvelopeEntry>`: 진행 중·시작 전, 번호순
- `pastEnvelopes(s = state.value): List<EnvelopeEntry>`: 종료일이 지난 약봉투("지난 약봉투")
- `todayDoses(s = state.value): List<TodayGroup>`: 오늘 드실 약, 시각별 묶음
- `createEnvelope(period: MedicationPeriod, meals: Map<MealSlot, LocalTime>, alarms: List<AlarmSetting>)`
- `saveMealTimes(meals: Map<MealSlot, LocalTime>)`: 모든 약봉투의 미래 회차 재계산
- `deleteEnvelope(scheduleId: String)`: 기록 삭제 후 `coordinator.afterDelete(keys)`
- `recordDose(occurrenceRecordId: String, result: UserResult)`
- 결과는 기존 `state.success / state.error`(`UiMessage`)로 온다. 신규 `UiMessage.TooManyAlarmTimes`.

모델 (`domain/care/CareModel.kt`, `feature/medication/TodayDoses.kt`)
- `EnvelopeEntry(scheduleId, labelNumber, period, zone, alarms, periodRecordId, periodRevision)`, `status(today): EnvelopeStatus { Upcoming, Active, Ended }`
- `EnvelopeLabels.full(e)` → `약봉투 2 · 12월 9일부터 7일` / `… (종료일 없음)`, `EnvelopeLabels.short(e | n)` → `약봉투 2`
- `CareSnapshot.envelopes`, `nextLabelNumber`, `envelope(sid)`, `alarms`(모든 약봉투)
- `TodayGroup(time, items)`, `TodayItem(scheduleId, labelNumber, label, occurrenceRecordId, scheduledAt, systemStatus, userResult)`

저장소·알림
- `CareRepository.saveMealTimes(SaveMealTimesCommand)`, `deleteSchedule(DeleteScheduleCommand)`
- `MedicationAlarmCoordinator.afterDelete(deletedAlarmKeys)`, `onNotificationAction(alarmKeys: List<String>, firedAt, result)`
- 합친 알림(`answerable = false`, iOS category `carefull.dose.merged`)을 누르면 앱이 "오늘 드실 약"을 열어야 한다(D-7). 이 연결은 T5.

## 7. 남은 항목

- androidInstrumentedTest(`connectedDebugAndroidTest`) 미실행: 알림 버튼 없음·키 배열 전달은 컴파일만 확인. 에뮬레이터 QA 필요.
- iOS 실기기: 합친 알림 category, 삭제 후 전달된 알림 제거(`removeDeliveredForKeys`), 업데이트 전 예약된 구 알림 응답은 Basic QA에서 확인 필요.
- 합친 알림 탭 → 오늘 드실 약 이동, 새 약봉투 화면은 T5.
- 기존 편집 화면(`save()`)은 번호가 가장 큰 약봉투를 고친다. T5가 약봉투 선택 편집을 붙일 때 바꿔야 한다.
- 실제 v6 사용자 DB로 이전 시험은 없다(fixture로 만든 v6만). 참여자 기기 업데이트 전 한 대에서 확인 권장.
- `ApplyVectorsJson.kt`는 `contracts/mvp-v1/apply-vectors.json`에서 생성(sha256 접두 기록). vector가 바뀌면 다시 생성해야 한다.
- `./gradlew --stop` 사용 이력(§3)으로 다른 worktree 빌드가 끊겼는지 확인 필요.
