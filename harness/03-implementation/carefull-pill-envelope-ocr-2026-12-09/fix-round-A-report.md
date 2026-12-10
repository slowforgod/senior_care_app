# Code Review 수정 라운드 A — carefull-pill-envelope-ocr-2026-12-09

```text
Task / 단계: carefull-pill-envelope-ocr-2026-12-09 / Implementation (리뷰 finding 수정 라운드 A)
구현자: Claude Opus 5.5 (Implementation agent, 새 컨텍스트). 독립 리뷰 아님.
Review base / 리뷰받은 후보: 9beff85 / d4a5349 (impl-ocr-ux)
작업 worktree·branch: /Users/user/Desktop/harness/carefull-impl-fixa, impl-ocr-fixa (d4a5349에서 분기)
입력: review-ac.md(요구사항·AC 검토), review-safety.md(안전·경계 검토), 03-implementation/SKILL.md, design.md·parts/T3·T5
범위: Safety F1·F6·F5, AC M-1·L-2·L-3. 다른 finding(F2·F3·F4·L-1·L-4)은 병렬 agent 담당이라 손대지 않음
  (알림·CareEngine·androidMain 카메라·문서 파일 변경 0).
```

## 1. Finding → 커밋 → 시험

| Finding | 커밋 | 수정 | 시험(test-first) |
|---|---|---|---|
| Safety F6 (P2) `N일 간격`을 일수로 읽음 | `1bff8a7` | `PillEnvelopeParser`: `daysUnit`의 `일간` 뒤 `(?!격)`; `notDaily`에 `N일간격`(1일 포함)·`N일마다`(2일 이상) 추가 → 매일 아님(`NotDaily`) → 고정 시각 직접 입력 경로 | 합성 fixture A19 `1일 1회 아침 식후 2일 간격`, A20 `3일마다 1정 식후 5일분`, A21 `1회 1정 2일 간격 복용 5일분`+`격일 복용`. RED: `A19 days expected=NotRead actual=Read(2)`(wrong-Read 1), A20 NotDaily 없음, A21 `Conflict[2,5]`. GREEN: 전체 225건 wrongRead=0, mismatches=0. `FixtureHygieneTest` A01–A21, `ambiguityFixed` 23건 |
| Safety F1 (P2) 충돌한 분 값이 기본값 30분으로 정해짐(T3 I4) | `b1e0196` | `EnvelopeUiState.minutesRequired`(읽은 시기 중 분 값 충돌이 있으면, `식사 바로 후` 외 시기는 분 필수)·`minuteCandidates`·`canFinishTimings`; `onTimingsDone`은 빈칸이면 `MinutesRequired` 오류로 머무름; `onMinuteCandidatePicked`. 수정 화면: 충돌 안내(`MINUTES_CONFLICT_NOTE`), 후보 버튼(`minutes_candidate_30/60`, 미리 선택 없음), `확인`은 분이 빌 때 비활성, "비워 두면 기본값 30분" 안내는 충돌 때 숨김 | `aConflictingMinutesValueCannotBeSettledByTheDefault`(A13 `식후 30분`+`식후 1시간`: 후보 [30,60], 빈칸 확인 거부·timingTyped null·`맞아요` 비활성, 다른 시기(식사 전)로 바꿔도 빈칸 거부, 60 선택 → Typed 60). RED 확인: 가드 한 줄을 빼면 `expected:<EditTimings> but was:<Confirm>`. `withoutAConflictBlankMinutesStillMeanTheStatedDefault`(충돌 없으면 기존 D5 기본값 유지). XCUITest `testConflictingMinutesMustBeChosenNotDefaulted` |
| AC M-1 (P2) D4 라벨이 화면에 없음 | `2de7cbe` | VM `detailLabel`/`rowLabel`/`pastLabel`/`reviewLabel`이 모두 `EnvelopeLabels.full`(단일 출처)을 씀. 내 약봉투 행 `약봉투 N · M월 D일부터 K일 · M월 D일까지`(종료일 없으면 `… (종료일 없음)`), 지난 약봉투 `… · M월 D일에 끝났어요`, 상세 본문 `detail_period`=라벨 + `detail_end` 줄, 알람 확인 화면 `review_label`=다음 번호 + 시작일 + 날 수(시작일을 옮기면 같이 바뀜). `CareModel.kt`는 바꾸지 않음(병렬 agent 파일과 충돌 회피) | `listPastAndDetailShowTheD4Label`, `theReviewScreenShowsTheLabelTheNewEnvelopeWillGet`(저장된 약봉투 라벨이 확인 화면 라벨과 같음). 새 API라 RED는 컴파일 실패. XCUITest: `review_label`, `envelope_1`, `detail_period` 라벨 확인 추가 |
| AC L-2 (P3) 공유 식사 시간 안내가 `mealsEditing`일 때만 | `032dbed` | VM `mealsOthersNotice`: "이대로 할까요?" 상태가 아니고 필요한 슬롯 중 이미 저장된 시각이 있으면 K(`othersUsingMeals`) 반환. 화면은 `mealsEditing` 조건 없이 K>0이면 C-93 안내 | `theSharedMealTimeNoticeShowsWheneverAnExistingTimeCanBeEditedHere`(아침만 있음 + 아침·저녁 필요 → 편집 전에도 K=1; 다른 약봉투 없음 → 0; 모두 알려짐 → 0, `시간 바꾸기` 후 1). 새 API라 RED는 컴파일 실패 |
| Safety F5 / AC L-3 (P3) data class `toString`에 약 이름·OCR 조각 | `8d0733b` | `DisplayExtras.toString` = 개수·유무만, `EnvelopeUiState.toString` = 단계·빈칸·개수만(약 이름·시럽 양·보관·`unsupportedTimings` 원문 없음). equals/copy는 그대로 | `EnvelopeStateRedactionTest` 2건(합성 약품명·`7.5ml`·`냉장`·`식간`·`기상직후`가 문자열에 없음). RED는 실행하지 않음: 생성된 data class `toString`이 필드 값을 그대로 출력하는 것은 언어 동작 |
| UI 시험 기대값 갱신 | `f962f26` | `EnvelopeFlowUITests`: 충돌 분 선택 시험 1건 추가, D4 라벨 assertion(review·list·detail), 화면 캡처 `s11-edit-timing-conflict`·`15-edit-timing-conflict` | 아래 Self-Check |

## 2. Self-Check (마지막 후보 f962f26, `git status --short` 비어 있음, 기계 공용 lock `/private/tmp/carefull-sim.lock` 보유 중 실행)

| 명령 | 환경 | 결과 |
|---|---|---|
| `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:iosX64Test` (전체) | macOS, iosX64 Simulator, 05:58–06:06 | exit 0, **771건, 실패 0, 오류 0, skip 0** (JUnit XML `composeApp/build/test-results/iosX64Test`). 이전 flaky `MedicationAlarmTest.planStaysWithinTheIosBudgetForAnyMixOfEnvelopes`도 이번에는 통과 |
| `./gradlew :composeApp:assembleDebug :composeApp:compileDebugAndroidTestKotlinAndroid :composeApp:testDebugUnitTest` | JVM host, 06:06–06:07 | exit 0, 단위 시험 **646건, 실패 0, 오류 0, skip 0**. pill fixture: `all cases=225 wrongRead=0 mismatches=0` |
| `xcodebuild test -scheme iosApp -destination 'id=<Carefull SE3 senior-ui>' -only-testing:iosAppUITests/EnvelopeFlowUITests` | iPhone SE 3 Simulator (iOS 26.5 runtime), Debug, 06:07–06:24 | exit 0, `** TEST SUCCEEDED **`, **11건, 실패 0** (새 `testConflictingMinutesMustBeChosenNotDefaulted` 포함, 화면 캡처 시험 기본 글자 크기만) |
| `git diff --check d4a5349..HEAD` | | 출력 없음 |

중간 실행(각 수정 직후): `:composeApp:testDebugUnitTest --tests 'carefull.domain.pill.*'` 35건 RED 2건 → GREEN; `--tests 'carefull.feature.medication.envelope.*'` 42 → 44 → 45 + 2건, 모두 exit 0.

미실행: Android instrumented/UI 시험(컴파일만), 최대 글자 크기 화면 캡처(`ENVELOPE_UX_LARGE=1`), `CarefullFlowUITests`·`CheckinFlowUITests`(이번 변경과 화면 공유 없음), 실제 기기.

환경 정리: `build/app-assets`는 메인 worktree를 가리키는 심볼릭 링크, `iosApp/iosApp/Secrets.xcconfig`는 메인에서 복사(둘 다 git 무시, 커밋 안 함). 시험 뒤 Simulator의 `data/Library/Caches/test.kexe`를 찾았으나 남아 있는 것이 없었다(0개). XCUITest DerivedData는 scratchpad에 두고 삭제.

## 3. 남은 위험·인계

- F1 정책: 분 값 충돌이 하나라도 있으면 사용자가 다른 시기(예: 식사 전)를 골라도 분을 비울 수 없게 했다(더 보수적). 후보 버튼은 고른 시기가 충돌한 시기와 같을 때만 보인다.
- F6: `1일 간격`도 매일 아님으로 본다(직접 입력으로 감, 안전 쪽). `1일마다`는 매일이라 건드리지 않았다. `N일에 한 번`은 이번 범위 밖(현재 NotDaily 아님, 일수로도 읽지 않음).
- M-1: 상세 화면 제목은 짧은 `약봉투 N`을 유지하고 본문 첫 줄에 전체 라벨을 둔다.
- 다른 finding(F2 마지막 밤 복용, F3 Android 카메라 handoff, F4 합쳐진 알림 삭제, L-1, L-4)은 병렬 agent 담당. 병합 시 `EnvelopeFlowViewModel.kt`·`EnvelopeState.kt`·`EnvelopeFlowViewModelTest.kt`가 겹치면 단순 추가 위치 충돌일 가능성이 크다.
- Basic QA 대상: 분 값 충돌 사진 → 후보 선택 → 저장 알람 시각, `N일 간격` 약봉투 → 직접 입력 편집기, 내 약봉투·지난 약봉투·상세·알람 확인 라벨(SE3/ProMax 최대 글자 크기 잘림), 아침만 저장된 상태에서 새 약봉투가 아침·저녁 필요할 때 C-93 안내.

Status: READY_FOR_REVIEW (수정 후보는 Code Review부터 다시 통과해야 한다)
