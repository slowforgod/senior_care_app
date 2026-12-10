# carefull-pill-envelope-ocr-2026-12-09 — Implementation T3: 약봉투 파서·의료 안전

```text
Task / Stage / Attempt: carefull-pill-envelope-ocr-2026-12-09 / Implementation / 1 / part T3 (parser-safety)
Architecture: harness/02-architecture/carefull-pill-envelope-ocr-2026-12-09/design.md (§2 I5, §3 D-2·D-10·D-12 추천안 확정)
              parts/T3-parser-safety.md (구현 명세)
Scope: harness/01-planning/carefull-pill-envelope-ocr-2026-12-09/scope.md AC-03/04/05/07/08
Worktree / branch: /Users/user/Desktop/harness/carefull-impl-parser / impl-ocr-parser
Review base: 6f8e237 (arch-ocr-design)   Candidate: 6f8e237..HEAD (이 보고서 커밋 포함), 미커밋 변경 없음
Role: Claude Opus 5.5 (의료 안전 판단이 걸린 구현). 독립 리뷰 아님 — Self-Check만.
```

## 1. 커밋

| 커밋 | 내용 |
|---|---|
| be7ec48 | 계약: `MealSlot.Bedtime("bedtime")` 최소 추가 + `mealLabel`의 `MealSlot.Bedtime -> "취침"` 한 줄 |
| aa9d687 | 모델(`PillEnvelopeModel.kt`) + `DrugNameRedactionTest` |
| 30ddeed | 정규화(`TextNormalizer.kt`) + `TextNormalizerTest` |
| 2726481 | 파서(`PillEnvelopeParser.kt`) + fixture·변형·위생 테스트 + `EnvelopeFixtureTest` |
| ca95b4e | `SlotSuggester.kt`, `PillAlarmMapping.kt` + 테스트 |
| (HEAD) | 이 보고서 |

테스트는 구현보다 먼저 썼다. RED: 스텁(`TODO()`) 상태로 `iosX64Test --tests 'carefull.domain.pill.*'` → 35 tests, 29 failed(위생 4·일부 통과 6), exit 1. 그 뒤 구현해 GREEN.

## 2. 파일

commonMain `composeApp/src/commonMain/kotlin/carefull/domain/pill/`
- `PillEnvelopeModel.kt` — §2 계약 타입 그대로(`OcrLine`, `Reading`, `TimingKind`, `TimingMark`, `StorageKind`, `DrugName`, `ManualReason`, `ParseOutcome`, `PillEnvelopeParse`). I5에 따라 `hasAnyRequired`(거부 판정 필드)를 두고 `outcome`은 그 값에서 파생. `PillEnvelopeParse`·`DrugName`은 data class·`@Serializable`이 아니고 `toString`이 내용을 가린다.
- `TextNormalizer.kt` — §3.1 (`basic` / `correct` / `compact` / `normalize`).
- `PillEnvelopeParser.kt` — `parse(lines: List<OcrLine>)`, 인접 줄 결합, 패턴(`private object PillPatterns`), 집계.
- `SlotSuggester.kt` — `SlotSuggestion`(Preselected / NoPreselection / ManualFixedTime), §2.2 표.
- `PillAlarmMapping.kt` — `PillAlarmSpec`, `specFor(...)`, `alarmFor(...)`, §2.3 표.

commonTest `composeApp/src/commonTest/kotlin/carefull/domain/pill/`
- `fixtures/EnvelopeFixtures.kt`(F01–F25, N01–N12, A01–A18, E01–E02, 기대값), `fixtures/Variants.kt`(V1–V8 순수 함수), `fixtures/FixtureHygieneTest.kt`
- `EnvelopeFixtureTest.kt`, `TextNormalizerTest.kt`, `SlotSuggesterTest.kt`, `PillAlarmMappingTest.kt`, `DrugNameRedactionTest.kt`

T2 소유 파일(`AlarmCalculator.kt`, `CareModel.kt` 등)은 건드리지 않았다. 계약 파일 변경은 `SyncEvent.kt`의 enum 값 하나와 `MedicationFlowScreen.kt`의 when 한 줄뿐이다.

## 3. 검증 (Self-Check)

환경: macOS (Darwin 25.6.0), 이 worktree, `ANDROID_HOME=~/Library/Android/sdk`, 시뮬레이터 lock `/private/tmp/carefull-sim.lock` 획득 후 실행.

| 명령 | exit | 결과 |
|---|---|---|
| `./gradlew :composeApp:iosX64Test --tests 'carefull.domain.pill.*'` (RED, 스텁) | 1 | 35 tests, 29 failed |
| `./gradlew :composeApp:testDebugUnitTest --tests 'carefull.domain.pill.*'` (Android host JVM; `./gradlew tasks --all`로 task 확인) | 0 | 35 tests, 0 failed, 0 skipped (Redaction 2, EnvelopeFixture 12, PillAlarmMapping 3, SlotSuggester 7, TextNormalizer 7, FixtureHygiene 4) |
| `./gradlew :composeApp:iosX64Test --tests 'carefull.domain.pill.*'` (iOS Simulator, Kotlin/Native) | 0 | 35 tests, 0 failed, 0 skipped, 같은 클래스별 수 |
| `./gradlew :composeApp:testDebugUnitTest` (전체 Android host, 영향 확인용) | 1 | 537 tests, **19 failed** — 아래 open item 2 |

로그: scratchpad `green-android.log`, `green-ios.log`, `full-android.log`(세션 임시, 커밋 안 함). 테스트 결과 XML: `composeApp/build/test-results/{testDebugUnitTest,iosX64Test}/TEST-carefull.domain.pill.*.xml`.
iOS 실행 뒤 시뮬레이터 `data/Library/Caches/test.kexe`는 생기지 않아 지울 것이 없었다. `build/app-assets`는 필요하지 않았다(링크하지 않음).

정적 검사:
- `grep -rnE "println|Log\.|NSLog|logger|@Serializable|Clock|kotlinx.io|ktor" composeApp/src/commonMain/kotlin/carefull/domain/pill/` → 주석 한 줄("@Serializable이 아니다")만, 코드 0건.
- `git diff --check` → exit 0.

## 4. Fixture 수와 gate

| 묶음 | 사례 | 비고 |
|---|---|---|
| Envelope F01–F25 기본형 | 25 | |
| 변형 V1–V8 | 165 | 적용 토큰이 없어 기본형과 같아지는 변형은 건너뜀(아래) |
| NonEnvelope N01–N12 | 12 | 전부 Reject |
| Ambiguous A01–A18 + Edge E01–E02 | 20 | |
| **합계** | **222** | |

변형별 적용 fixture 수: NoSpaces 24, ExtraSpaces 25, LineSplit 24, FullWidth 24, PrefixConfusion 19, UnitConfusion 21, MlConfusion 3(ml 표기가 있는 F12–F14만), NoiseLines 25. F19(원래 전각)는 V3–V6가 바꿀 ASCII 토큰이 없어 V1·V2·V8만 적용된다.

| Gate | 결과 |
|---|---|
| G1 wrong-Read = 0 (222 사례 전부, 필드: 횟수·일수·분·시럽·보관·시기 kind·지원 안 되는 시기) | **0** |
| G2 N01–N12 Reject | 12/12 |
| G3 A01–A18(+E01–E02) 기대값 정확 일치 | 20/20, mismatch 0 |
| G4 F01–F25 × V1–V8 정확 일치 | 190/190, mismatch 0 |
| G5 한 줄 요약(값·원문 없음) | 테스트 stdout `[pill-fixtures] …` |

G5 요약(전체): `cases=222 wrongRead=0 mismatches=0 days(R/N/C)=194/27/1 dosesPerDay(R/N/C)=195/24/3 offset(R/N/C)=134/86/1 storage(R/N/C)=35/186/1 syrupMlTenths(R/N/C)=19/203/0`

추가 단위 사례: 거부 규칙 진리표 16조합 + 지원 안 되는 시기·필요시·격일·7회 신호 + 범위 밖만 있는 경우 Reject, attention·범위 경계(횟수 4/6/7, 일수 90/91/365/366, 분 120/121/240/241, ml 0.4/0.5/50/50.5/2.55), 범위 밖 후보가 다른 값을 통과시키지 않음, 약품명 10개 상한, evidence가 일치 구간뿐임, 결정성.

단위 fixture는 결정적이므로 실제 OCR 잡음의 인식률은 여기서 판정하지 않는다(Basic QA 실기기, D-12).

## 5. AC 상태 (T3 담당 부분)

| AC | 상태 | 근거 |
|---|---|---|
| AC-03 (파서 판정) | DONE | `hasAnyRequired`/`outcome`, N01–N12 Reject, `rejectRuleTruthTable`. 팝업·사진 해제는 T5·T4 |
| AC-04 | DONE | 25형식 × 변형 190사례 정확 일치, `TextNormalizerTest` 7건. iOS·Android host 둘 다 |
| AC-05 (파서) | DONE | NotRead 유지(`noDefaultsAreFilled`, F25, A17·A18), 기본값은 SlotSuggester/PillAlarmMapping에만. `다음` 비활성은 T5 |
| AC-07 (파서) | DONE | F16·F17·F18·A09·A13: 시기 합치지 않음, `timingNeedsChoice` |
| AC-08 | DONE (규칙) | `SlotSuggesterTest` §2.2 표 전 행 + fixture별 기대 슬롯, 5회 이상·간격·필요시·격일·지원 안 되는 시기 → ManualFixedTime. 화면 체크·수정은 T5 |
| AC-11 입력 쪽 | PARTIAL | `specFor` 표 전부 검증. `alarmFor`는 offset ≥1 조합만 검증 — 식후 즉시(offset 0)는 T2가 offset 0을 허용해야 성공(open item 1) |

## 6. 설계와 다른 점 (Deviations)

1. **정규화 순서**: §3.1은 compact(4) → 교정(5)이지만 교정을 compact 전에 한다. `1회 5ml l일 3회`에서 compact하면 `5mll일`이 되어 접두 `l일`의 경계를 알 수 없다. 교정 정규식은 숫자–단위 사이 공백 하나를 허용한다. 교정 목록·"값 자리 비교정" 원칙은 그대로.
2. **접두 `1일` 교정 조건**: 뒤에 (공백 하나 허용) 숫자가 올 때만 교정한다(`l일 3회`→`1일3회`, `l일분`은 일수 값 자리라 그대로). 설계의 "숫자 1 자리가 고정 상수인 토큰에서만"을 구체화한 것.
3. **인접 줄 결합**: "결합 문자열을 한 번 더 검사하고 같은 위치 일치를 중복으로 센다" 대신, 조건을 만족하는 줄을 **이어 붙인 논리 줄 하나만** 검사한다(연쇄 결합 가능). 중복 계산이 구조적으로 없고, `식후`/`즉시`가 갈라졌을 때 단독 줄의 `식후`(AfterMeal)가 따로 생기는 오인식도 막는다. 단위 시작 목록에 `일간`과 단위 OCR 오인식 형(`외`, `희`, `일븐`, `mI` 등)을 추가했다.
4. **범위 밖 후보**: 한 필드에 범위 밖 값이 하나라도 있으면 그 필드는 NotRead(다른 정상 값도 Read로 채택하지 않음). §2 표의 "범위 밖 → NotRead"를 여러 후보로 확장한 보수적 해석. 횟수 5 이상(7+ 포함) 검출 시 `FivePlusPerDay`.
5. **분 값 없는 언급과 있는 언급**: 같은 kind에서 `식후`(분 없음)와 `식후 30분`이 함께 있으면 Read(30). 분 값이 서로 다를 때만 Conflict(A13).
6. **PillAlarmMapping**: 명세의 `alarmFor` 외에 `specFor(...)`와 `PillAlarmSpec`(순수 값)을 추가했다. 현재 base의 `AlarmSetting.Relative`가 offset 0을 거부해 식후 즉시 조합을 T2 병합 전에도 표 전체로 검증하기 위해서다. `alarmFor`는 `specFor` 결과로 `Relative`를 만든다.
7. **약품명 추출**: compact 형(공백 제거)에서 줄 시작의 이름이 줄 끝 또는 `(`·`,`·`/` 앞에서 끝날 때만 인정하고, 복약·보관·시럽 일치가 있는 줄은 건너뛴다. 따라서 `가상시럽 60ml`은 `가상시럽60ml`로 표시된다(F14). 표시 전용이라 안전 영향 없음.
8. **FixtureHygieneTest (a)**: `Deidentifier`의 phone 정규식이 private이라 같은 패턴을 테스트에 복사했다.
9. **SlotSuggester 방어 분기**: 직접 만든 결과에서 `Read(5/6)`인데 `FivePlusPerDay`가 없으면 ManualFixedTime(FivePlusPerDay)를 반환(기본 슬롯을 만들지 않음). 파서 출력에서는 일어나지 않는다.

## 7. Open items / 잔여 위험

1. **T2 의존**: `alarmFor(slot, AfterMealImmediately, …)`은 T2가 `AlarmSetting.Relative`에서 AfterMeal offset 0을 허용하기 전까지 `offset_out_of_range`를 던진다. T2 병합 후 `PillAlarmMappingTest.alarmForBuildsRelativeSetting`에 식후 즉시 사례를 추가해야 한다.
2. **`MealSlot.Bedtime` 중복**: T1·T2 브랜치도 같은 값을 추가한다. 병합 때 한 번만 남기고 `mealLabel`은 T1 문구(`"취침"`)와 같다. **Bedtime 추가로 기존 테스트 19건이 실패한다**(전체 Android host: `MedicationAlarmTest` 7, `MedicationPeriodEngineTest` 11, `CheckinPlannerTest` 1). 세 테스트 모두 `MealSlot.entries.map { Relative(AfterMeal, it, 30) }`로 알람을 만드는데, 이제 식사 시각이 없는 Bedtime 알람이 끼어 일정이 비게 된다(실패 메시지: `expected:<8> but was:<0>`, `expected:<[2일 13:00, 2일 19:00]> but was:<[]>`). base 커밋에서 같은 세 클래스를 돌려 인과를 확정하려 했지만 공유 시뮬레이터 lock을 다른 agent가 30분 넘게 잡고 있어 실행하지 못했다(UNVERIFIED, 원인은 위 코드·메시지로 추정). 지시대로 enum 값과 when 한 줄 외의 T2 소유 테스트·엔진은 고치지 않았다. **T2(또는 T1) 병합에서 Bedtime 처리(식사 시각 없는 슬롯, 테스트의 `MealSlot.entries` 사용)가 들어와야 전체 suite가 녹색이 된다.** 그 전에는 이 브랜치 단독으로 전체 suite가 실패한다.
3. **범위 밖 분 값 강조**: 설계 §2 표의 "범위 밖 분 → NotRead (+ 확인 화면 강조)"에서 강조를 실을 필드가 계약에 없다. 지금은 NotRead(→ 화면 "기본값 30분")로만 나간다. T5가 강조를 원하면 Architecture에서 필드 추가를 정해야 한다. 숫자 사이 공백(`식후 3 0분`)도 같은 결과다.
4. **D15 한계(E02)**: 식당 영수증의 `식후 디저트`처럼 시기 단어 하나만 있어도 Confirm으로 간다(설계에 기록된 알려진 한계, 빈칸·진행 불가라 안전 영향 없음).
5. **형식 대조 H-T3-1/D-15**: fixture 형식은 일반 지식 기반이다. 실제 약봉투 대조(저장소 밖)는 아직 없다. 투약 표의 머리글/값 분리 형식은 의도적으로 NotRead(T3-Q3).
6. **Kotlin/Native·JVM 정규식 차이(A3)**: 같은 commonTest를 iOS(Kotlin/Native)와 Android host(JVM) 둘 다에서 돌려 같은 결과를 확인했다. 패턴은 명시 문자 집합만 쓴다.
7. 독립 Code Review(의료 안전이 걸린 diff → Opus 5.5)와 Basic QA(합성 약봉투 인쇄물 실기기, wrong-Read 0)는 아직이다.

## Handoff

```text
Status: READY_FOR_REVIEW (T3 파서 범위). 브랜치 단독 전체 suite는 Bedtime 추가로 19건 실패 — T2 병합 전제(open item 2)
Basic QA targets: 합성 약봉투 인쇄물 사진 → T4 OCR → parse: wrong-Read 0, 필수 3필드 인식률 보고(D-12),
                  N 계열 비약봉투 사진 → 거부 팝업.
```
