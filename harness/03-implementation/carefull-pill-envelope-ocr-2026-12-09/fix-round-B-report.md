# 수정 라운드 B 보고서: 알림 계획·삭제·카메라 한 칸·예산 시험

브랜치 `impl-ocr-fixb` (리뷰 후보 `d4a5349`에서 분기), worktree `carefull-impl-fixb`. 구현: Claude Opus 5.5.
이 보고서는 구현자의 Self-Check이며 독립 Code Review가 아니다. 같은 시각 다른 agent가 UI·파서 finding(F1, F5, F6, M-1, L-2 등)을
다른 worktree에서 고친다. 이 라운드는 `feature/medication/envelope`와 `domain/pill`을 건드리지 않았다.

입력: `review-safety.md`(F2, F3, F4), `review-ac.md`(L-1), `harness/03-implementation/SKILL.md`, `parts/T2-model-alarms.md` §7.6.

## 1. finding → 커밋 → 시험

| finding | 커밋 | 바꾼 것 | 시험(먼저 작성, RED 확인) |
|---|---|---|---|
| 안전 F2 (P2, 의료 안전) 마지막 날 자정 넘어 울리는 복약이 빠짐 | `9620f9b` | `EnvelopeEntry.mayRingOn`(종료일+1까지), planner `members()`가 이를 사용. `CareEngine.Envelope.mayRingOn`을 `refreshOccurrences`에 사용(`checkTimeCap`의 `runsOn`은 그대로). 끝이 정해진 시각을 날짜별로 까는 단계도 종료일+1까지(`lastRing`). 울릴지는 기존 복약별 "식사 날짜가 기간 안" 검사가 정한다 | `MedicationAlarmTest.bedtimeAfterMidnightOnTheLastDayStillRingsThatNight`, `afterDinnerAcrossMidnightOnTheLastDayStillRingsThatNight`, `MedicationPeriodEngineTest.refreshAfterMidnightOfTheEndDateCreatesTheLastNightsDoseOnly` |
| 안전 F4 (P3) 한 약봉투 삭제가 다른 약봉투의 합친 알림을 지움 | `ac32bc8` | `NotificationPlanner.namesAny` → `namesOnly`(키가 비어 있지 않고 모두 삭제된 알람일 때만). iOS·Android 알림기 `removeDeliveredForKeys` 둘 다 | `MedicationAlarmTest.deleteRemovesOnlyNotificationsWhoseAlarmsAreAllDeleted`, 기존 `deliveredNotificationLeavesOnlyWhenAllItsAlarmsAreAnswered` 단언 갱신 |
| 안전 F3 (P3) Android 카메라 비트맵이 프로세스 메모리에 남을 수 있음 | `e29b24e` | `EnvelopeCaptureHandoff`를 `CaptureHandoff<T>`(open/put/take/close/clear/clearIfIdle)로. `capture()`가 `open()` → `try { … } finally { close() }`, 기다리는 쪽이 없을 때 온 사진은 즉시 지움. 꺼낸 비트맵이 정규화 전에 취소되면 지움. `MainActivity.onStop` → `clearIfIdle()`, `onDestroy`(현재 host일 때) → `close()` | 새 `androidUnitTest/.../CaptureHandoffTest.kt` 6건(JVM, 비트맵 대신 가짜 객체) |
| AC L-1 (P3) 예산 시험이 부하 때 `UncompletedCoroutinesError` | `49a3e88` | 시험만: `runTest(timeout = 5.minutes)`. 40회·검사 항목 그대로. 답 기록 때 영수증 generation 재사용(효과 미미) | 실행 시간 아래 표 |

### F2에서 추가로 찾은 것

RED 실행에서 리뷰가 적은 "자정 뒤 재계획"뿐 아니라 **종료일 낮(10:00)에 계획을 만들어도** 마지막 밤 알림이 빠졌다
(`at 2026-12-04T01:00:00Z(=KST 10:00): the last night's dose (2026-12-05T00:30) is planned, got []`). 원인은 끝이 정해진 시각을
`takeWhile { it <= end }`로 까면서 7일 창에서 고른 종료일+1 항목을 빈 목록으로 덮어쓴 것. 같은 커밋에서 고쳤다.
`refreshOccurrences` RED: 종료일에 앱을 열지 않으면 다음 날 00:05 refresh 뒤에도 카드가 없었다(`got [3일 0:30]`).

시험이 확인하는 것: 종료일 10:00 / 23:55 / 다음 날 00:05 세 시점에서 마지막 밤 복약이 dated 요청으로 있고 그보다 늦은 요청이
없으며 Daily 요청이 없음, 그 복약의 10분 재알림 5회, 다음 날 23:00과 이틀 뒤 00:05에는 복약 요청 0건. refresh는 마지막 밤 카드만
만들고(Scheduled) 다음 밤(6일)은 만들지 않음.

## 2. 실행 결과 (macOS, 2026-12-10, `/private/tmp/carefull-sim.lock` 보유)

| 단계 | 명령 | 종료 코드 | 결과 |
|---|---|---|---|
| RED | `./gradlew :composeApp:testDebugUnitTest --tests …MedicationAlarmTest --tests …MedicationPeriodEngineTest --tests …CaptureHandoffTest` (namesOnly·CaptureHandoff는 옛 동작 stub) | 1 | 48건 중 8건 실패: F2 3건, F4 1건, F3 4건(나머지 2건은 기존 동작과 같아 통과) |
| GREEN JVM | 같은 명령, 수정 후 | 0 | 48건 통과 (16 + 6 + 26) |
| GREEN iOS (L-1 전 기준) | `./gradlew :composeApp:iosX64Test --tests …MedicationAlarmTest --tests …MedicationPeriodEngineTest` | 0 | 42건 통과, 예산 시험 19.998 s |
| 전체 iOS | `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:iosX64Test --continue` | 0 | 768건, 실패 0, 오류 0, skip 0 (6분 44초) |
| Android | `./gradlew :composeApp:assembleDebug :composeApp:compileDebugAndroidTestKotlinAndroid :composeApp:testDebugUnitTest --continue` | 0 | 빌드·instrumented 컴파일 성공, 단위 시험 649건 실패 0, skip 0 (38초) |
| 최종 후보 재확인 (L-1 커밋 뒤, 주석만 바뀜) | `./gradlew :composeApp:iosX64Test --tests …MedicationAlarmTest :composeApp:testDebugUnitTest --continue` | 0 | iOS 26건, JVM 단위 시험 전체 통과 |

L-1 실행 시간(iosX64 디버그 바이너리, 같은 기계): 이전 19.998 s / 이후 19.437 s, 20.458 s. JVM 0.539 s. 시간 자체는 거의 그대로이고
(비용은 저장·계획 계산이며 스냅샷 재생성이 아님), 한도를 60 s → 300 s로 올려 부하 때 약 15배 여유를 둔 것이 수정의 핵심이다.

로그: `/private/tmp/claude-501/s/808950803237/scratchpad/fixb-red.log`, `fixb-green-jvm.log`, `fixb-ios-before.log`,
`fixb-ios-full.log`, `fixb-android.log`, `fixb-final.log`. JUnit XML: `composeApp/build/test-results/{iosX64Test,testDebugUnitTest}`.
`git diff --check` 깨끗. `build/app-assets`는 원본 worktree를 가리키는 symlink(커밋 안 함, `build/`는 ignore). 시뮬레이터
`test.kexe` 캐시는 실행 뒤 확인했고 없었다.

## 3. 남은 위험·검증 못 한 것

- F3: `CaptureHandoff`의 동작은 JVM 단위 시험으로, Android 연결(`capture()`·`MainActivity`)은 컴파일로만 확인했다. 실제 기기에서
  "활동 유지 안 함"을 켠 채 촬영하는 흐름은 Basic QA 대상. 메인 화면이 재생성되고 촬영 코루틴이 취소되지 않은 채 남는 경우
  (기존 `ResultPrompter` 결과가 오지 않음)는 그대로이며, 이때도 `onDestroy`의 `close()`로 사진은 남지 않는다.
- F4: 합친 알림에서 한 약봉투는 답했고 다른 약봉투가 삭제된 경우, 이 알림은 화면에 남는다(답 기록 쪽 `allAnswered`는 삭제된 키의
  답을 찾지 못함). 리뷰가 제안한 "삭제 또는 답함" 결합은 범위를 넘어 하지 않았다. 재알림은 계획에서 이미 빠진다.
- F2: 종료일+1에 그 약봉투는 "지난 약봉투" 목록에 있으면서도 마지막 밤 복약을 울린다(`status()`는 바꾸지 않음). `eveNotices`·
  `checkTimeCap`은 바꾸지 않았다. 날짜를 하나 더 까므로 dated 요청이 최대 1건 늘 수 있으나 `ONCE_BUDGET` 계산 안에서 처리되고
  예산 시험이 통과한다.
- 원 설계 §7.6 문장("`status(today) == Ended`인 약봉투는 planner·refreshOccurrences 대상에서 빠진다")은 이번 수정으로
  "종료일 다음 날까지 대상, 복약별 식사 날짜로 판정"이 됐다. Architecture 문서 갱신이 필요하다.

## 4. 인계

```text
Task: carefull-pill-envelope-ocr-2026-12-09 수정 라운드 B (F2, F3, F4, L-1)
Review base / Candidate: d4a5349 / impl-ocr-fixb 49a3e88 (커밋 4개 + 이 보고서 커밋), 미커밋 변경 없음
Changed files: domain/care/CareModel.kt, data/engine/CareEngine.kt, feature/medication/alarm/MedicationNotifications.kt,
  platform/IosMedicationNotifier.kt, platform/AndroidMedicationNotifier.kt, envelope/capture/EnvelopeCameraActivity.kt,
  envelope/capture/AndroidEnvelopePhotoSource.kt, MainActivity.kt; 시험 MedicationAlarmTest.kt, MedicationPeriodEngineTest.kt,
  androidUnitTest/.../CaptureHandoffTest.kt(신규 source set 디렉터리, build.gradle.kts 변경 없음)
Basic QA targets: 취침 00:30·01:00 / 저녁 23:50 약봉투의 종료일 밤 알림·재알림·카드(자정 뒤 앱 열기, 알림 버튼),
  두 약봉투 합친 알림에서 하나 삭제, Android "활동 유지 안 함" 촬영
Status: READY_FOR_REVIEW (F2는 알림 계획 핵심을 건드리므로 Opus 리뷰 권장)
```
