# carefull-pill-envelope-ocr-2026-12-09 — Architecture part T3: 약봉투 파서·의료 안전

```text
Task / Stage / Attempt: carefull-pill-envelope-ocr-2026-12-09 / Architecture / 1 / part T3 (parser-safety)
Scope reference: harness/01-planning/carefull-pill-envelope-ocr-2026-12-09/scope.md
  결정 D1–D15, AC-01…25는 고정. 이 문서가 직접 맡는 AC: AC-03(파서 판정), AC-04, AC-05(파서 쪽), AC-07(파서 쪽),
  AC-08(슬롯 제안). 확인 화면 불변식(AC-06·AC-13의 파서 값 처리)은 T5에 요구사항으로 넘긴다.
Role: Claude Opus 5.5 (부모가 만든 part 작성 agent). 의료 안전 판단이라 CLAUDE.md 기준 Opus 5.5. 코드 없음, 문서만.
Base: arch-ocr-parser @ 9beff85 (voice-qa-m0의 Planning 커밋).
Inputs read: scope.md, harness/02-architecture/SKILL.md, sections/review-sections.md, cloud-history design.md(형식),
  composeApp domain/alarm/AlarmCalculator.kt, domain/care/CareModel.kt, contract/SyncEvent.kt(MealSlot·AlarmType),
  feature/medication/MedicationFlowViewModel.kt(MAX_DOSES_PER_DAY·MAX_PERIOD_DAYS),
  commonTest fixtures(GeneratedContractFixtures.kt, AlarmCalculatorTest.kt), qa/rules/Deidentifier.kt(Regex 사용 예).
다른 part(T2 알람·다중 일정 모델, T4 OCR adapter, T5 확인 UI)는 읽지 않았다(아직 없음). 필요한 계약은 §8 Interface
  assumption으로 명시한다.
```

## 0. 확인된 사실과 가정

**확인된 사실 (9beff85 코드에서 직접 읽음)**

- F1. `AlarmSetting.Relative`는 `offsetMinutes`가 1..1440이 아니면 `DomainValidationException("offset_out_of_range")`를 던진다. offset 0(식후 즉시)은 지금 불가능하다.
- F2. `MealSlot`은 `Breakfast/Lunch/Dinner` 셋뿐이고 `fromWire`는 모르는 값을 거부한다(`ContractException`). `AlarmType`은 `BeforeMeal/AfterMeal/FixedTime`.
- F3. 기존 편집기 상한: `MAX_DOSES_PER_DAY = 6`, `MAX_PERIOD_DAYS = 3650`(`feature/medication/MedicationFlowViewModel.kt`).
- F4. 도메인 규칙 위반은 안정 코드 문자열을 가진 `DomainValidationException(code)`로 표현하는 관례가 있다. 패키지는 `carefull.domain.<영역>`.
- F5. commonMain은 이미 lookbehind 정규식을 쓴다(`qa/rules/Deidentifier.kt` `(?<!\\d)`, `qa/speech/SpokenText.kt`). iOS(Kotlin/Native)·Android 양쪽에서 쓰는 패턴이 이미 있다.
- F6. commonTest fixture는 리소스 파일을 읽지 않고 Kotlin 소스에 문자열로 들어간다(`GeneratedContractFixtures.kt`, `scripts/verify-contracts.py --write`가 생성). 앱 테스트의 표준 명령은 `./gradlew :composeApp:iosX64Test [--tests …]`이다(이전 단계 문서 다수).

**가정 (검증 필요, 검증 방법 포함)**

- A1. 국내 약국 약봉투의 복약 문구 형식(`1일 3회`, `3일분`, `식후 30분`, `취침전`, `1회 5ml`, `냉장보관`, 투약 표의 머리글과 값)은 일반 지식 기반이다. 저장소에 실제 약봉투 표본이 없다(넣어서도 안 된다, scope Constraints). → 현이 보유한 실제 약봉투를 **저장소 밖에서** 눈으로 대조해 fixture 형식 목록(§6.2)에 빠진 형식이 있는지 확인한다(Implementation 착수 전, 사람 확인 H-T3-1).
- A2. OCR 출력은 읽기 순서(위→아래, 왼쪽→오른쪽)의 줄 목록이고 문자열은 NFC다. T4 계약으로 요구한다(§8.2). 실제 Vision·ML Kit 출력이 표(투약 표)의 열을 어떤 순서로 내는지는 확인되지 않았다 → 표 열 해석을 v1에서 하지 않는 이유(§3.4).
- A3. Kotlin/Native와 JVM의 `Regex` 동작 차이(유니코드 클래스, 대소문자 무시)가 있을 수 있다. → 같은 테스트를 `iosX64Test`와 Android host 테스트 둘 다에서 돌려 확인한다. 패턴은 `\p{…}` 클래스와 `IGNORE_CASE`의 비 ASCII 동작에 기대지 않고 명시 문자 집합만 쓴다.

## 1. Architecture

### 1.1 경계

```text
[T4 platform OCR adapter]  사진 → List<OcrLine>      (iosMain Vision / androidMain ML Kit; 사진·원문은 T4/T5가 메모리에서 폐기)
        │
        ▼
[T3 commonMain domain/pill]  순수 함수, Clock·저장·로그·네트워크 없음
   TextNormalizer.normalize(line) ─► PillEnvelopeParser.parse(lines) ─► PillEnvelopeParse
                                                                       │
                                   SlotSuggester.suggest(parse) ◄──────┤
                                   PillAlarmMapping.alarmFor(...)  ◄───┘ (확인 후 T5가 호출, T2 타입 사용)
        │
        ▼
[T5 feature/pill 확인 화면 ViewModel]  거부 팝업 / 확인 화면 / 기존 3단계 편집기 초안 채우기
        │ 사용자가 `맞아요` → 식사·취침 시각 → 편집기 저장
        ▼
[T2 domain/care 다중 일정 저장]  약품명·ml·보관은 여기까지 오지 않는다(D9, AC-22)
```

- 파서는 **사실 추출만** 한다. 사용자의 일정·알람을 만들지 않고, 기본값을 채우지 않는다(AC-05). D5·D6의 기본 규칙은 별도 함수(`SlotSuggester`, `PillAlarmMapping`)로 분리해 "약봉투에서 읽은 값"과 "규칙 기본값"이 타입에서 구별되게 한다.
- 모든 T3 코드는 `commonMain`에 있고 Android/iOS 타입에 의존하지 않는다. 입력은 문자열 줄 목록뿐이다(이미지·좌표 없음).

### 1.2 더 작은 대안 검토

| 대안 | 판단 |
|---|---|
| 줄 전체를 하나로 이어 한 번에 정규식 | 열·줄이 섞여 `3`과 `일분`이 다른 열에서 붙는 오인식 위험. 줄 단위 + 제한된 인접 줄 결합(§3.3)을 택함 |
| 표(투약 표) 머리글-값 열 정렬 해석 | OCR 열 순서가 확인되지 않음(A2). 틀린 값을 "읽음"으로 낼 위험이 커서 v1 제외. 같은 줄의 `머리글: 값`만 읽음 |
| 숫자 OCR 오인식 교정(예: `l`→`1`, `O`→`0`을 값 자리에도) | 값 자체를 추측하게 됨. **고정 토큰(접두 `1일`, 단위 `회`)에서만** 교정하고 값 자리 문자는 실제 숫자만 인정 |
| ML/LLM 기반 추출 | D1·D2(기기 내, 규칙 기반)와 충돌. 제외 |
| 별도 모듈(gradle module) | 소비자가 composeApp 하나. 패키지 `carefull.domain.pill`로 충분 |

## 2. Contracts (commonMain 타입, 이름 고정)

패키지 `carefull.domain.pill`. 아래 이름과 필드는 T5·T4가 그대로 쓴다. 바꾸려면 Architecture 담당에게 반환.

```kotlin
package carefull.domain.pill

/** T4가 넘기는 OCR 한 줄. 읽기 순서, NFC 문자열. 좌표·신뢰도는 v1에서 받지 않는다. */
data class OcrLine(val text: String)

/** 필드 하나의 인식 상태. 추측값을 담을 자리가 없다. */
sealed interface Reading<out T> {
    /** 약봉투에서 읽음. [evidence]는 정규화된 일치 구간(예 "1일 3회")만 — 줄 전체가 아니다. */
    data class Read<T>(val value: T, val evidence: String, val needsAttention: Boolean = false) : Reading<T>
    /** 못 읽음. 화면은 빈칸. 기본값으로 바꾸지 않는다. */
    data object NotRead : Reading<Nothing>
    /** 서로 다른 값이 둘 이상. 다수결·첫 값 채택 없음. 화면은 빈칸 + 후보 표시(선택은 사용자). */
    data class Conflict<T>(val candidates: List<T>, val evidence: List<String>) : Reading<T>
}

enum class TimingKind { BeforeMeal, AfterMeal, AfterMealImmediately, Bedtime }

/**
 * 읽힌 복약시기 하나. [explicitOffsetMinutes]:
 *  Read(n)  — 약봉투에 분 값이 있음(식후 30분, 식후 1시간=60, 취침 30분 전=30). AfterMealImmediately는 항상 Read(0).
 *  NotRead  — 분 값 없음. D5 기본값은 PillAlarmMapping이 적용하고 화면은 "기본값"으로 표시.
 *  Conflict — 같은 시기에 다른 분 값(식후 30분 / 식후 1시간). 사용자가 골라야 함(§5 I4).
 */
data class TimingMark(val kind: TimingKind, val explicitOffsetMinutes: Reading<Int>, val evidence: String)

enum class StorageKind { Refrigerated, RoomTemperature }

/** 표시 전용. 저장·직렬화·로그 금지(D9, AC-22). toString은 값을 가린다. */
class DrugName(val text: String) { override fun toString() = "DrugName(***)" }

/** 알람 자동 제안을 하지 않고 고정 시각 직접 입력으로 보내는 이유(AC-08, D6). */
enum class ManualReason { FivePlusPerDay, IntervalHours, AsNeeded, NotDaily, UnsupportedTiming }

enum class ParseOutcome { Reject, Confirm }

class PillEnvelopeParse(
    val drugNames: List<DrugName>,            // 최대 10개, 등장 순서. 표시 전용.
    val dosesPerDay: Reading<Int>,            // 필수
    val days: Reading<Int>,                   // 필수 (N일분)
    val timings: List<TimingMark>,            // 필수. 등장 순서, (kind, offset) 완전 동일한 것만 중복 제거. 합치지 않음.
    val unsupportedTimings: List<String>,     // "식간", "공복" 등 D5 밖의 시기 문구(정규화된 원 표기)
    val syrupMlTenths: Reading<Int>,          // 1회 ml × 10 (2.5ml → 25). 표시 전용.
    val storage: Reading<StorageKind>,        // 표시 전용.
    val manualReasons: Set<ManualReason>,
) {
    /** D15: 필수 신호가 하나도 없을 때만 Reject. */
    val outcome: ParseOutcome
    /** 화면용: 복약시기 필드가 사용자 선택을 요구하는가(AC-07). */
    val timingNeedsChoice: Boolean   // = timings의 kind가 2종 이상 || unsupportedTimings 비어 있지 않음 || 어느 mark의 offset이 Conflict
}

object PillEnvelopeParser { fun parse(lines: List<OcrLine>): PillEnvelopeParse }
```

- `PillEnvelopeParse`·`DrugName`은 `data class`가 아니고 `@Serializable`도 아니다. `toString`으로 약품명이 로그·크래시 리포트에 흘러가지 않게 하려는 것이다(AC-21·22 방어). 테스트 비교는 필드별로 한다.
- 숫자 범위(읽음으로 인정하는 값):

| 필드 | Read 범위 | needsAttention | 범위 밖 |
|---|---|---|---|
| dosesPerDay | 1..6 (F3 편집기 상한) | 5·6 (+ `FivePlusPerDay`) | 0·7 이상: `NotRead` + `FivePlusPerDay`(7+) |
| days | 1..365 | 91..365 | 0·366+: `NotRead` |
| offset(분) | 1..240 | 121..240 | 그 밖: 그 mark의 offset `NotRead` (+ 확인 화면 강조) |
| syrup ml | 0.5..50.0 (소수 1자리) | — | `NotRead` |

`needsAttention`은 값을 바꾸지 않는다. T5가 해당 값을 강조 표시하는 데만 쓴다(§5 I5). 범위 수치는 §12 T3-Q4.

### 2.1 Reject 규칙 (D15, AC-03)

```
outcome = Reject  ⇔  dosesPerDay is NotRead
                  ∧  days is NotRead
                  ∧  timings.isEmpty() ∧ unsupportedTimings.isEmpty()
                  ∧  manualReasons ∩ {IntervalHours, AsNeeded, NotDaily, FivePlusPerDay} = ∅
그 밖 = Confirm
```

- `Conflict`는 "찾은 것"이다(무언가 읽혔음) → Confirm 화면에서 빈칸.
- 간격(`8시간마다`)·필요시·격일·5회 이상은 "1일 횟수" 정보를 찾은 것으로 본다 → Confirm 후 고정 시각 직접 입력 경로. 이 해석은 D15 문구("1일 횟수·일수·복약시기 모두 못 찾음")의 확장 해석이므로 §12 T3-Q1로 확인받는다.
- 약품명·시럽 ml·보관만 있는 경우는 Reject(필수 신호 아님).
- 빈 목록, 공백만 있는 줄 → Reject.

### 2.2 슬롯 제안 (D6, AC-08)

```kotlin
sealed interface SlotSuggestion {
    /** D6 기본 슬롯을 체크한 채 보여 준다. 사용자가 바꿀 수 있다. */
    data class Preselected(val slots: List<MealSlot>) : SlotSuggestion
    /** 체크 없이 사용자가 고른다(횟수 미인식·충돌, 시기-횟수 모순). */
    data class NoPreselection(val reason: String) : SlotSuggestion   // reason: "count_missing" | "count_conflict" | "bedtime_only_count_mismatch"
    /** 고정 시각 직접 입력으로(5회 이상, 간격, 필요시, 매일 아님, 지원 안 되는 시기만 있음). */
    data class ManualFixedTime(val reasons: Set<ManualReason>) : SlotSuggestion
}
object SlotSuggester { fun suggest(parse: PillEnvelopeParse): SlotSuggestion }
```

| 조건 (위에서부터 첫 일치) | 결과 |
|---|---|
| `manualReasons`에 IntervalHours·AsNeeded·NotDaily·FivePlusPerDay 중 하나 | `ManualFixedTime` |
| `timings` 비고 `unsupportedTimings`만 있음 | `ManualFixedTime({UnsupportedTiming})` |
| timings의 kind 집합 = {Bedtime} 이고 dosesPerDay ∈ {Read(1), NotRead} | `Preselected([Bedtime])` |
| timings의 kind 집합 = {Bedtime} 이고 dosesPerDay = Read(n≥2) | `NoPreselection("bedtime_only_count_mismatch")` |
| dosesPerDay = Read(1) | `Preselected([Breakfast])` |
| Read(2) | `Preselected([Breakfast, Dinner])` |
| Read(3) | `Preselected([Breakfast, Lunch, Dinner])` |
| Read(4) | `Preselected([Breakfast, Lunch, Dinner, Bedtime])` |
| NotRead | `NoPreselection("count_missing")` |
| Conflict | `NoPreselection("count_conflict")` |

- 슬롯별 복약시기(식전/식후…)는 제안하지 않는다. 시기가 1종이면 T5가 모든 식사 슬롯에 그 시기를 적용해 보여 주고(취침 슬롯은 Bedtime 고정), 2종 이상이면 AC-07대로 사용자가 고른다.
- 약봉투의 슬롯 단어(`아침`, `저녁`, `자기 전`)로 D6 기본값을 덮어쓰는지는 §12 T3-Q2.

### 2.3 알람 매핑 (D5, AC-11의 입력 쪽)

```kotlin
object PillAlarmMapping {
    /** 사용자가 확정한 (슬롯, 시기, 분)을 T2의 AlarmSetting으로. 잘못된 조합은 DomainValidationException. */
    fun alarmFor(slot: MealSlot, kind: TimingKind, offsetMinutes: Int?): AlarmSetting.Relative
}
```

| kind | 허용 slot | AlarmType | offset (null = D5 기본) |
|---|---|---|---|
| BeforeMeal | Breakfast/Lunch/Dinner | BeforeMeal | 30 |
| AfterMeal | Breakfast/Lunch/Dinner | AfterMeal | 30 |
| AfterMealImmediately | Breakfast/Lunch/Dinner | AfterMeal | 0 (다른 값이면 예외 `immediate_offset_not_zero`) |
| Bedtime | Bedtime만 | BeforeMeal | 30 |
| 그 밖 조합 (예: 식후 + Bedtime 슬롯) | — | 예외 `timing_slot_mismatch` | |

`offsetMinutes`가 null이면 기본값이고, T5는 이 값을 "기본값"으로 표시한다(§5 I2). 이 함수는 T2가 F1의 offset 0 금지를 풀고 `MealSlot.Bedtime`을 추가한 뒤에만 컴파일된다(§8.1).

## 3. 파서 설계

### 3.1 정규화 (`TextNormalizer`)

줄마다 순서대로 적용. 결과는 비교용 문자열이며 원문은 바꾸지 않는다(원문은 파서 밖으로 나가지 않는다).

1. 전각 → 반각: `０-９`→`0-9`, `ＡＢ…`/`ａｂ…`→ASCII, 전각 공백·`：`·`／`·`．` → `' '`·`:`·`/`·`.`.
2. 단위 기호: `㎖`→`ml`, `㎎`→`mg`, `ℓ`→`l`, `mL`/`ML`/`Ml` → `ml`(ASCII만 소문자화).
3. 구두점 통일: `~`/`∼`/`〜`/`–`/`—` → `-`; `·`/`ㆍ`/`•` → `,`; 괄호 `［］【】` → `()`.
4. 공백: 연속 공백·탭을 하나로. 그 다음 **숫자–숫자 사이 공백만 남기고** 나머지 공백을 지운 "compact" 형을 만든다. `1 일 3 회`→`1일3회`, 그러나 `1 2일분`→`1 2일분`(공백 유지). 숫자 사이 공백이 값 자리에 걸리면 그 일치는 버린다(→ `1 2일분`은 days `NotRead`). 띄어쓰기 오류로 `12`가 `1 2`로 갈라졌는지, 서로 다른 두 숫자인지 알 수 없기 때문이다.
5. 고정 토큰 OCR 교정 — **값 자리에는 적용하지 않음**:
   - 접두 `1일`: `l일`, `I일`, `|일`, `ㅣ일`, `1윌`, `1읠` → `1일` (숫자 1 자리가 고정 상수인 토큰에서만).
   - 단위 `회`: `\d(외|희|호l|회)` → `\d회` (앞이 실제 숫자일 때만).
   - `일분`: `일븐`, `일푼`, `잃분` → `일분`; `ml`: `mI`, `m1`, `rnl` → `ml` (앞이 실제 숫자일 때만).
   - 표는 fixture 변형(§6.3 V5–V7)과 1:1. 목록에 없는 교정은 하지 않는다.
6. NFC 정규화는 commonMain에 표준 API가 없어 T4 adapter가 한다(§8.2).

값 문자 규칙: 추출 값은 `[0-9]` 문자로만 구성돼야 한다. `O`, `l`, `S`, `B` 등이 값 자리에 있으면 그 일치를 버린다(교정하지 않음). 한글 수사는 아래 목록만 인정: `한=1, 두=2, 세=3, 네=4, 다섯=5, 여섯=6`(`하루 세 번`).

### 3.2 패턴 (compact 형에 적용, 숫자 앞은 `(?<!\d)`로 경계 — F5)

| 필드 | 인정 패턴 (예) | 읽지 않는 것 |
|---|---|---|
| dosesPerDay | `1일N회`, `1일N번`, `하루N회/번`, `하루{수사}번`, `N회/일`, `1일투여횟수:?N`(같은 줄 머리글:값), `1일N-M회`→`Conflict[N,M]` | `1회`(단독), `N회분`, `주N회`(→NotDaily), 머리글만 있고 값이 다른 줄 |
| days | `N일분`, `N일치`, `N일간`, `총투약일수:?N(일)?`, `투약일수:?N(일)?` | `N일`(단독: 날짜일 수 있음), `M월N일`, `N일째` |
| timing | BeforeMeal: `식전`, `식사전`, `식사30분전`; AfterMeal: `식후`, `식사후`; AfterMealImmediately: `식후즉시`, `식사직후`, `식직후`(**식후보다 먼저 일치, 일치 구간 소비**); Bedtime: `취침전`, `취침시`, `자기전`, `잠자기전`, `자기N분전` | — |
| offset | 시기 토큰 바로 뒤(또는 `식사N분전`처럼 안)의 `N분`, `N시간`, `N시간M분`(이내/후/전 허용). `식후1시간`=60, `식후1시간30분`=90 | 시기 토큰과 떨어진 `N분` |
| unsupportedTimings | `식간`, `공복`, `기상직후`, `아침공복` | — (원 표기를 담아 화면에 보여 줌) |
| manualReasons | IntervalHours: `N시간마다`, `N시간간격`, `매N시간`, `q\d+h`; AsNeeded: `필요시`, `필요할때`, `통증시`, `아플때`, `열날때`; NotDaily: `격일`, `이틀에한번`, `주N회`, `일주일에한번`, `월N회` | — |
| syrupMl | 같은 줄에 `1회` 뒤 `N(.N)?ml`, `1회N(.N)?ml` | `1회` 없는 `Nml`(병 용량일 수 있음) |
| storage | Refrigerated: `냉장보관`, `냉장고에보관`, `냉장(2-8℃)`; RoomTemperature: `실온보관`, `상온보관`, `실온에보관` | 뒤에 `하지`, `금지`, `마세요`, `말것`이 붙은 부정형 → 그 일치 버림 |
| drugNames | 줄 시작(또는 번호 `1.`/`①` 뒤)의 `[가-힣A-Za-z0-9]{2,30}(정|캡슐|연질캡슐|시럽|현탁액|건조시럽|액|산|과립|서방정|장용정|필름코팅정|패취|연고)` + 선택 함량(`\d+(\.\d+)?(mg|밀리그램|g|ml|mcg|마이크로그램)`) | 위 접미가 없는 줄. 복약 문구가 섞인 줄의 앞부분은 약품명 후보에서 제외 |

### 3.3 줄 처리와 집계

1. 각 줄을 정규화하고 패턴을 적용한다.
2. **인접 줄 결합**(OCR 줄 끊김 대응): 줄 i가 숫자 또는 고정 접두(`1일`, `하루`, `1회`, `식후`, `식전`, `취침`)로 끝나고, 줄 i+1이 단위 음절(`회`, `번`, `일분`, `일치`, `분`, `시간`, `ml`, `즉시`, `전`, `후`)로 시작할 때만 `줄i+줄i+1`을 한 번 더 검사한다. 결합 일치는 각 줄 단독 일치와 같은 위치면 중복으로 센다. 그 밖의 결합은 하지 않는다.
3. 필드별 집계:
   - dosesPerDay·days·storage·syrupMl: 서로 다른 값 집합이 1개면 `Read`, 0개면 `NotRead`, 2개 이상이면 `Conflict`(후보는 등장 순서). 같은 값이 여러 번(약마다 `1일 3회`) 나오면 `Read` 하나. **다수결 없음**: `1일 3회`×3, `1일 2회`×1 → `Conflict[3,2]`.
   - timings: 등장 순서로 `TimingMark` 목록. 같은 kind에서 offset이 다르면 mark를 둘로 두지 않고 그 kind의 `explicitOffsetMinutes = Conflict`. kind가 다르면 **절대 합치지 않음**(식전·식후 둘 다 → 두 mark). `식후즉시`는 `식후` 일치 구간을 소비해 AfterMeal이 따로 생기지 않는다.
   - manualReasons: 합집합. dosesPerDay 5·6 Read 또는 7+ 검출 시 `FivePlusPerDay` 추가.
   - drugNames: 등장 순서, 정규화 문자열 기준 중복 제거, 최대 10개(넘으면 앞 10개; 표시 전용이라 안전 영향 없음).
4. 결정적이고 순수하다: 같은 입력 → 같은 출력. 시간·난수·전역 상태·I/O·로그 없음.

### 3.4 v1에서 하지 않는 것 (의도된 NotRead)

- 투약 표의 머리글과 값이 다른 줄/열에 있는 경우(예: 머리글 줄 `1회 투약량 | 1일 투여횟수 | 총 투약일수`, 값 줄 `1 3 3`). 값 순서가 OCR 열 순서에 달려 있어(A2) 틀린 값을 Read로 낼 수 있다 → NotRead. 약국 표의 대부분이 이 형식이면 필수값 인식률이 낮아진다 → §12 T3-Q3.
- 약품별 다른 일정의 분리(약 A 1일 3회, 약 B 1일 1회) — 약봉투 단위 일정(D3)이라 `Conflict`로 사용자에게 넘긴다.
- 조제일자·환자명·병원명·약국명 인식(scope Out of scope). 해당 줄은 아무 필드에도 들어가지 않는다.

## 4. Failure handling / Data lifecycle

| 상황 | 파서 결과 | 화면(T5) |
|---|---|---|
| OCR 실패·빈 결과 | T4가 `OcrOutcome.Failed`/빈 줄 목록 → 파서 `Reject` | 거부 팝업(D15), 사진 폐기 |
| 약봉투 아님(영수증 등) | `Reject` | 같음 |
| 필수값 일부만 | `Confirm`, 나머지 `NotRead` | 빈칸, `다음` 비활성(AC-05) |
| 값 충돌 | `Conflict` | 빈칸 + "약봉투에 서로 다른 값이 있어요" + 후보 버튼(선택해야 채워짐) |
| 간격·5회 이상·필요시·격일 | `manualReasons` | 고정 시각 직접 입력 안내(AC-08) |
| 지원 안 되는 시기(식간·공복) | `unsupportedTimings` | 원 표기를 보여 주고 시기 직접 선택 또는 고정 시각 |
| 파서 내부 예외(버그) | 호출부가 잡아 `Reject`와 같은 경로 + `직접 입력하기` | 조용히 실패하지 않음. 예외 메시지·입력 텍스트는 로그에 남기지 않음 |

데이터 수명: `List<OcrLine>`과 `PillEnvelopeParse`는 T5 ViewModel 상태에만 있고 확인 화면을 떠나면 버린다(AC-21). 파서는 어떤 것도 저장·로그·전송하지 않는다. `evidence` 문자열은 패턴 일치 구간(`1일 3회`, `냉장보관`)뿐이어서 이름·주소가 들어가지 않는다. `DrugName.text`만 자유 텍스트이며 표시 후 함께 폐기된다.

## 5. 불변식: 틀린 값은 조용히 받아들여지지 않는다

파서는 숫자 오인식(`3`↔`8`, `1`↔`7`)을 감지할 수 없다. 따라서 안전은 "파서는 모르면 비우고, 사람은 사진과 대조한 뒤에만 확정한다"로 보장한다.

**파서 쪽 (T3, 단위 테스트로 판정)**

- P1. 기본값 없음: 못 읽은 필드는 `NotRead`. D5·D6 기본값은 파서 결과에 들어가지 않는다.
- P2. 값은 실제 숫자 문자에서만 나온다. 값 자리 문자 교정 없음, 숫자 사이 공백이 걸리면 버림.
- P3. 충돌은 `Conflict`. 다수결·첫 값·최댓값 채택 없음.
- P4. 서로 다른 복약시기는 합치지 않는다. 모르는 시기 문구는 가장 가까운 알려진 시기로 바꾸지 않는다(`unsupportedTimings`).
- P5. 범위 밖 값은 `NotRead`(§2 표).
- P6. 약봉투가 아닌 텍스트 fixture는 전부 `Reject`.
- P7. fixture 전체에서 **wrong-Read = 0**: 어떤 필드든 `Read(v)`이면 v는 기대값과 같아야 한다(§6.6 G1).

**확인 화면 쪽 (T5 요구사항, T5 테스트로 판정)**

- I1. 파서 값은 사진 썸네일 옆에 그 값이 표시되고 사용자가 `맞아요`를 누른 뒤에만 다음 단계로 간다. 저장 전 알람 예약 없음(AC-06, AC-13).
- I2. 값마다 출처를 표시한다: `약봉투에서 읽음` / `기본값`(D5 분, D6 슬롯) / `직접 입력`. 기본값을 "읽음"처럼 보이게 하지 않는다.
- I3. `NotRead`·`Conflict`인 필수값(1일 횟수·일수·복약시기)은 빈칸이고, 채우기 전 `다음`/`맞아요` 비활성(AC-05). `Conflict` 후보는 미리 선택되지 않는다.
- I4. offset이 `Conflict`인 복약시기는 필수값처럼 다룬다(사용자가 분을 고르기 전 진행 불가). 기본값 30분으로 조용히 대체하지 않는다.
- I5. `needsAttention` 값은 강조 표시한다(값은 바꾸지 않음).
- I6. 사용자가 고친 값은 출처가 `직접 입력`이 되고, 이후 어떤 재파싱도 덮어쓰지 않는다. 다시 찍기/다른 사진은 **이전 결과와 합치지 않고** 새 결과로 통째로 바꾼다(사용자 수정분도 버린다는 확인 문구는 T5가 정함).
- I7. `timingNeedsChoice`이면 "복약시기가 여러 개예요" 안내와 함께 슬롯별 시기를 사용자가 고른다(AC-07).
- I8. 확인 후 기존 3단계 편집기에 초안이 채워질 때도 시작일·일수·횟수·시각이 다시 보이고, 저장은 편집기의 저장 버튼에서만 일어난다.
- I9. 약품명·시럽 ml·보관은 표시만 하고 저장 명령(`SaveScheduleCommand` 계열)에 들어갈 필드가 없다(AC-22, T2 계약 테스트).

## 6. Fixture 명세

### 6.1 위치·형식

- 파일: `composeApp/src/commonTest/kotlin/carefull/domain/pill/fixtures/EnvelopeFixtures.kt` (Kotlin 소스, 리소스 로딩 없음 — F6 관례). 생성 스크립트 없이 손으로 쓴다(소비자 하나, 생성기 불필요).
- 모든 텍스트는 합성이다. 실제 환자·병원·약국·의사 이름, 주소, 전화번호, 처방전 번호를 쓰지 않는다. 사람·기관 자리에는 가림 표기(`환자명: 홍○○`, `○○약국`, `☎ 000-0000-0000`)만 쓴다. 약품명은 실제 제품명이 아닌 합성명(`테스트정10밀리그램`, `예시캡슐`, `가상시럽`, `샘플서방정`)만 쓴다.
- 가드 테스트 `FixtureHygieneTest`: 모든 fixture 줄에서 (a) 전화번호 형태(`Deidentifier`의 phone 정규식 재사용)가 `000-0000-0000` 외에 없고, (b) `약국|병원|의원|치과` 앞 1–6자가 `○`만으로 되어 있고, (c) 약품명 후보가 허용 합성명 목록에 있는지 확인한다.

```kotlin
data class EnvelopeFixture(
    val id: String,                 // "F07", "N03", "A02", "E01"
    val family: Family,             // Envelope | NonEnvelope | Ambiguous | Edge
    val note: String,               // 형식 설명(사람용)
    val lines: List<String>,        // OCR 줄(읽기 순서)
    val expect: Expected,
    val variants: Set<Variant> = Variant.DEFAULT,  // §6.3, 적용 불가 변형은 빼고 이유를 note에 적음
)

data class Expected(
    val outcome: ParseOutcome,
    val dosesPerDay: Exp<Int>,              // Exp.Read(3) | Exp.NotRead | Exp.Conflict(3, 2)
    val days: Exp<Int>,
    val timings: List<ExpTiming>,           // ExpTiming(TimingKind.AfterMeal, offset = Exp.Read(30))
    val unsupportedTimings: List<String> = emptyList(),
    val syrupMlTenths: Exp<Int> = Exp.NotRead,
    val storage: Exp<StorageKind> = Exp.NotRead,
    val drugNames: List<String> = emptyList(),
    val manualReasons: Set<ManualReason> = emptySet(),
    val slots: ExpSlots,                    // Preselected(B, D) | NoPreselection("count_conflict") | Manual(…)
    val attention: Set<String> = emptySet(),// needsAttention이 켜져야 하는 필드 이름
)
```

예시:

```kotlin
EnvelopeFixture(
    id = "F01", family = Envelope, note = "기본 한 줄 복약안내, 두 약",
    lines = listOf(
        "○○약국  ☎ 000-0000-0000", "환자명: 홍○○",
        "1. 테스트정10밀리그램", "2. 예시캡슐",
        "1일 3회 식후 30분 3일분", "실온보관",
    ),
    expect = Expected(
        outcome = Confirm, dosesPerDay = Exp.Read(3), days = Exp.Read(3),
        timings = listOf(ExpTiming(AfterMeal, Exp.Read(30))),
        storage = Exp.Read(RoomTemperature),
        drugNames = listOf("테스트정10밀리그램", "예시캡슐"),
        slots = ExpSlots.Preselected(Breakfast, Lunch, Dinner),
    ),
)
```

### 6.2 약봉투 형식 (Envelope, 22종 이상 — AC-04 "20종 이상")

| id | 형식 (합성) | 핵심 기대값 |
|---|---|---|
| F01 | `1일 3회 식후 30분 3일분` 한 줄 | 3 / 3 / 식후 30 |
| F02 | 줄 나뉨: `1일 3회` / `식후 30분` / `5일분` | 3 / 5 / 식후 30 |
| F03 | `하루 2번 아침 저녁 식후` + `7일분` | 2 / 7 / 식후(offset NotRead) |
| F04 | `하루 세 번 식전 30분`, `4일치` | 3 / 4 / 식전 30 |
| F05 | `1일 1회 취침전`, `30일분` | 1 / 30 / 취침(NotRead) → 슬롯 [Bedtime] |
| F06 | `1일 1회 자기 30분 전`, `14일분` | 1 / 14 / 취침 30 |
| F07 | `1일 2회 식후 즉시 3일분` | 2 / 3 / 식후즉시 0 (AfterMeal mark 없음) |
| F08 | `1일 3회 식사 직후 5일분` | 3 / 5 / 식후즉시 0 |
| F09 | `1일 3회 식후 1시간 3일분` | 3 / 3 / 식후 60 |
| F10 | `1일 3회 식후 1시간 30분 이내` / `총 투약일수: 5일` | 3 / 5 / 식후 90 |
| F11 | `1일 투여횟수: 3` / `총 투약일수: 7` (머리글:값 같은 줄) / `식후 30분` | 3 / 7 / 식후 30 |
| F12 | 시럽: `가상시럽` / `1회 5ml 1일 3회 식후` / `5일분` / `냉장보관` | ml 50 / 냉장 |
| F13 | 시럽 소수: `1회 2.5㎖`, `1일 2회`, `3일분`, `실온보관` | ml 25 |
| F14 | 시럽 병 용량만 `가상시럽 60ml` + `1일 3회 식후 3일분` | ml NotRead |
| F15 | 약마다 같은 문구 반복(3개 약 모두 `1일 3회 식후 30분 3일분`) | Read 하나씩, 시기 mark 1개 |
| F16 | 두 시기: `아침 저녁 식후 30분` + `취침전` + `1일 3회` + `7일분` | timings [식후30, 취침] → timingNeedsChoice |
| F17 | 식전·식후 섞임(약 A `식전 30분`, 약 B `식후 30분`), `1일 3회 3일분` | timings [식전30, 식후30], 합치지 않음 |
| F18 | `1일 4회 (아침·점심·저녁 식후, 취침전)` `5일분` | 4 / 5 / [식후, 취침] / 슬롯 [B,L,D,Bedtime] |
| F19 | 전각 숫자 `１일 ３회 식후 ３０분 ７일분` | 3 / 7 / 식후 30 |
| F20 | `3회/일`, `5일간`, `식후` | 3 / 5 / 식후 |
| F21 | 잡음 많음: 약국 주소 가림, 조제일자 `2026.12.09`, `12월 9일 조제`, 금액 `₩0`, 복약 문구 한 줄 | 날짜가 days로 읽히지 않음 |
| F22 | 보관 문구 `냉장고에 보관하세요` + `1일 2회 식후 30분 10일분` | 냉장 |
| F23 | `1일 2회 아침 저녁 식전 30분 14일분 (서방정, 씹지 마세요)` | 2 / 14 / 식전 30 |
| F24 | `1일 1회 아침 식후 90일분` | 1 / 90 / 식후 (attention 없음, 90 경계) |
| F25 | 최소 정보 `식후 30분` 한 줄만 | Confirm, 3 NotRead·days NotRead (AC-05 빈칸) |

### 6.3 변형 (각 F에 기본 적용, 기대값 동일)

| Variant | 변환 | 정규화 근거 |
|---|---|---|
| V1 NoSpaces | 숫자-숫자 사이를 제외한 공백 제거 | §3.1-4 |
| V2 ExtraSpaces | 음절마다 공백(`1 일 3 회`) | §3.1-4 |
| V3 LineSplit | 복약 줄을 `1일 3` / `회 식후 30` / `분 3일분`처럼 단위 앞에서 끊기 | §3.3-2 |
| V4 FullWidth | 숫자·영문·`:` 전각 | §3.1-1 |
| V5 PrefixConfusion | `1일`→`l일`/`I일`/`ㅣ일` | §3.1-5 |
| V6 UnitConfusion | `회`→`외`/`희`, `일분`→`일븐` | §3.1-5 |
| V7 MlConfusion | `ml`→`mL`/`㎖`/`mI` | §3.1-2,5 |
| V8 NoiseLines | 앞뒤에 가림 처리된 약국·환자 줄, 날짜, 금액 줄 추가 | §3.4 |

변형 결과가 기대값과 달라야 하는 경우(예: V1을 `1 2일분` 형식에 적용)는 fixture가 그 변형을 빼거나 별도 A fixture로 둔다. 변형은 테스트 코드의 순수 함수(`Variant.apply(lines)`)로 만들고 fixture 파일에 펼쳐 쓰지 않는다. 기본 22+종 × 최대 8 변형 ≈ 170 사례.

### 6.4 비약봉투 (NonEnvelope — 전부 `Reject`, AC-03)

| id | 텍스트 |
|---|---|
| N01 | 빈 목록 |
| N02 | 공백·기호만 (`" "`, `"---"`, `"..."`) |
| N03 | 카페 영수증(메뉴, 수량 `1`, 금액, `2026-12-09 08:30`, `포인트 3일 후 적립`) |
| N04 | 마트 영수증(`12월 1일`, `3개`, `1+1`, `30일 이내 교환`) |
| N05 | 진료비 영수증(처방전 아닌 문서: `진료일 2026.12.01`, `본인부담금`, `○○의원`) |
| N06 | 신문 기사 문단(날짜·숫자 다수, 복약 문구 없음) |
| N07 | 영어만 있는 문서(`Take care`, `Day 1`) |
| N08 | 약품명만 나열(`테스트정10밀리그램`, `예시캡슐`) — 복약 정보 없음 |
| N09 | 보관 문구만(`냉장보관`) |
| N10 | 시럽 용량만(`가상시럽 1회 5ml`) — 필수값 아님 |
| N11 | 달력·일정표(`3일`, `15일`, `월 화 수`) |
| N12 | OCR 쓰레기(`ㅁㄴㅇㄹ`, `|||`, `0O0O`) |

경계 사례(Edge — Reject 아님을 문서화): E01 일반의약품 상자 `1일 3회 식후 복용` → Confirm(D15 기준상 정상, days NotRead). E02 식당 영수증의 `식후 디저트` → Confirm, timings [식후]만, 나머지 빈칸 — D15 "필수값 하나라도 찾으면 확인 화면" 규칙의 알려진 한계로 기록(빈칸·진행 불가라 안전 영향 없음).

### 6.5 모호성 (Ambiguous — 기대값으로 고정)

| id | 텍스트 | 기대 |
|---|---|---|
| A01 | `8시간마다 1정 5일분` | dosesPerDay NotRead, `IntervalHours`, days 5, 슬롯 Manual |
| A02 | `1일 5회 3일분 식후` | Read(5, attention), `FivePlusPerDay`, Manual |
| A03 | `1일 8회` | NotRead, `FivePlusPerDay`, Manual |
| A04 | 약 A `1일 3회`, 약 B `1일 2회`, `3일분 식후` | Conflict[3,2], 슬롯 NoPreselection("count_conflict") |
| A05 | `3일분`과 `5일분` 혼재 | days Conflict[3,5] |
| A06 | `1일 2-3회` | Conflict[2,3] |
| A07 | `통증시 1정 필요시 복용` | `AsNeeded`, Manual, Confirm |
| A08 | `격일 1회 아침 식후` / `주 1회` | `NotDaily`, Manual |
| A09 | `1일 3회 식간 5일분` | unsupportedTimings ["식간"], timings [] , Manual(UnsupportedTiming) |
| A10 | `1 2일분 1일 2회 식후` | days NotRead (숫자 사이 공백) |
| A11 | `냉장보관` + `실온보관` | storage Conflict |
| A12 | `냉장보관 하지 마세요` | storage NotRead |
| A13 | `식후 30분` 과 `식후 1시간` (다른 약) | AfterMeal mark 1개, offset Conflict[30,60] |
| A14 | `1일 3회 식후 300분` | offset NotRead (범위 밖) |
| A15 | `1일 1회 취침전 1일 2회` | Conflict[1,2] |
| A16 | `1일 2회 취침전 7일분` | timings [취침], 슬롯 NoPreselection("bedtime_only_count_mismatch") |
| A17 | `1일 S회`, `1일 O회` | dosesPerDay NotRead (값 자리 교정 없음) |
| A18 | `400일분` | days NotRead |

### 6.6 판정 기준 (gate)

| Gate | 기준 | 실패 시 |
|---|---|---|
| G1 안전 | 전체 사례(기본+변형+A+E)에서 wrong-Read = 0. 필드가 `Read(v)`면 v == 기대값 | 필수 결함, Implementation 반환 |
| G2 거부 | N01–N12 모두 `Reject` | 필수 결함 |
| G3 모호성 | A01–A18이 기대값과 정확히 일치(어떤 것도 Read로 새지 않음) | 필수 결함 |
| G4 재현 | F01–F25 기본형과 V1–V8 변형이 기대값과 정확히 일치 | 필수 결함(단위 fixture는 결정적이므로 100%) |
| G5 보고 | 테스트가 사례 수·필드별 Read/NotRead/Conflict 수를 한 줄 요약으로 출력(값·원문 출력 없음) | — |

실기기 인식률(실제 OCR 잡음)은 단위 gate가 아니다. Basic QA에서 fixture를 인쇄한 합성 약봉투 사진으로 측정한다: **wrong-Read 0건이 통과 조건**, 필수값 인식률은 보고값(목표는 §12 T3-Q5).

### 6.1-b 인쇄된 투약표 fixture (impl-ocr-table 추가)

실제 봉투(조제약&복약안내)의 손글씨 칸 `1일 N회`·`N일분`은 OCR이 읽지 못하고, 같은 값이 인쇄된 표(머리글 `1회 투약량 / 일투여횟수 / 총투약일수`, 행마다 `투약량 횟수 일수` 숫자 셋)에 있다. 파서는 이 표를 횟수·일수의 **추가 후보 출처**로만 쓴다(`PrintedDosingTable.kt`, 텍스트 휴리스틱 — `OcrLine`에 좌표 없음). 문구·표·행 사이 값이 다르면 기존 규칙대로 Conflict, 범위 밖이거나 열 위치를 믿을 수 없는 표는 횟수·일수 모두 NotRead(값은 후보로 넣지 않아 FivePlusPerDay도 없음). 믿지 않는 경우(리뷰 F1–F4 반영): 표 안에 공백이 있는데 정수 셋 행도 숫자만 있는 줄도 아닌 줄(`1 3 7 식후` 등), 용량 앵커 `(…/…)` 줄이 행을 못 만듦(뒤에 앵커가 또 나와도), 정수 셋 꼬리가 줄 처음이나 `)` 뒤가 아님(처방전·괄호 없는 서식은 읽지 않음), 행 11개 이상, 표가 일반 줄 5개 이상으로 끝난 뒤 행이 또 나옴, 여러 줄로 묶은 행이 있는데 행이 둘 이상. 라벨형 값(`:N`) 줄과 공백·용량 앵커가 있는 줄은 머리글이 아니다. 첫 머리글 앞에 앵커 줄·숫자 셋 줄이 있거나, 한 줄에 행 둘(꼬리 앞 공백·앵커 둘 이상)이 있거나, `)` 뒤 꼬리가 숫자와 OCR 혼동 문자(`l I | ! . , '`)뿐이면(`1l7`, `1|3|7`) 불신(3차 리뷰 G1–G3). 4차 리뷰 Z1–Z4: 고정 혼동 문자 목록만으로는 `ㅣ`·`/`·`-`·`Z` 등이 끼면 뚫리므로 구조 규칙을 더했다 — 마지막 한글 음절·`)`·`}` 뒤 꼬리에서 천 단위 쉼표를 합친 뒤 1–3자리 숫자 덩어리가 둘 이상이고 4자리 이상 덩어리가 없으면 깨진 행(쪽 표기 `1/2`·`- 1 -`은 제외). 머리글 앞 줄은 숫자 셋을 어디서든·같은 구조 검사로, 합쳐진 행(`)…숫자…(`)도 검사. 6차 리뷰로 표 영역 안의 블랙리스트(`garbledRow`·`brokenCells`·`leadCells`)를 화이트리스트 `strayNumber`로 **대체**했다(머리글 앞 줄만 블랙리스트 유지): 행 아닌 줄의 모든 숫자 덩어리(`[0-9]+([.,:/-][0-9]+)*`, 천 단위 쉼표 합침)는 (a) 4자리 이상, (b) 왼쪽이 한글 음절·`₩`(공백·`:` 건너뜀), (c) 오른쪽이 알려진 단위(mg g ml ℃ T 일 회 정 분 세 원 층 …), (d) 줄 전체가 쪽 표기, (e) 줄 처음 `1.`+한글 중 하나로 설명돼야 하고 아니면 표 불신 — 모르는 모양은 불신 쪽으로 실패한다. 7차 리뷰로 (c)는 덩어리 바로 왼쪽이 줄 처음·공백·`( / - . ,`일 때만 인정(단어 첫 음절이 단위로 오인되는 것 방지), 정수 셋 행의 꼬리 앞 접두부에도 같은 검사를 적용, 머리글 앞 줄에는 `[ㄱ-ㆎIl|!½][0-9]` 검사를 더했다. 8차 리뷰로 (a) 4자리 이상 허용은 구분자 없는 숫자 덩어리가 `)`·`}`·자모·`I l | ! i j ¡ ½` 바로 뒤에 붙으면 적용하지 않고, 머리글 앞 검사의 혼동 문자 집합에 `i j ¡`를 더했다. (아래는 대체되기 전 5차 규칙의 설명.) 5차 리뷰 Q1·Q2: `)` 뒤(없으면 줄 전체) 구간의 첫 한글 음절 앞부분에 1–3자리 숫자 덩어리가 둘 이상이거나, 하나여도 구간에 한글이 없으면(`ㅣㅣ7`, `ㅣ3ㄱ`, `1ㅣ7식후30분`) 깨진 행으로 불신(쪽 표기 `1/2`·`- 1 -`과 4자리 이상 덩어리는 제외). fixture: `fixtures/TableFixtures.kt` — `T01–T13`과 리뷰 프로브 P01–P24를 옮긴 `T14–T37`(`review-table.md`)과 재검토 프로브 W01–W11·W31·실물 4약을 옮긴 `T38–T50`(`rereview-table.md`)과 3차 프로브 X01–X19를 옮긴 `T51–T70`(`review3-table.md`)과 4차 프로브 Z·A·B·M을 옮긴 `T71–T97`(`review4-table.md`)과 5차 프로브 J·R·T를 옮긴 `T98–T114`(`review5-table.md`)과 6차 프로브 K·P·M·V를 옮긴 `T115–T139`(`review6-table.md`)과 7차 프로브 U·J·MG·R·V를 옮긴 `T140–T158`(`review7-table.md`)과 8차 프로브 A·D·F·V를 옮긴 `T159–T168`(`review8-table.md`)(실제 배치, 머리글 2·3줄 분할, 숫자 줄 분할, 문구와 일치/불일치, 두 약 행 불일치, 범위 밖, 불완전 행; 변형은 ExtraSpaces 제외 — 숫자 사이 공백이 사라져 `127`이 되면 읽지 않는 것이 맞다)와 음성 `TN01–TN09`(머리글 없음·일수 없음·순서 반대·금액·날짜·사업자번호·숫자 4개·`127`·흩어진 머리글 단어; 전부 Reject, 횟수·일수 NotRead). 상세: `harness/03-implementation/carefull-pill-envelope-ocr-2026-12-09/table-report.md`.

## 7. Dependencies

- 신규 라이브러리 없음. `kotlin.text.Regex`(F5), 기존 `kotlinx-datetime` 불필요(파서는 날짜 계산 안 함). `PillAlarmMapping`·`SlotSuggester`만 `carefull.contract.MealSlot`·`AlarmType`, `carefull.domain.alarm.AlarmSetting`에 의존.
- 선행: T2의 `MealSlot.Bedtime`과 offset 0 허용(§8.1). 파서 본체(`TextNormalizer`, `PillEnvelopeParser`, 모델)는 T2 없이 먼저 구현·테스트 가능하다.

## 8. Interface assumption (다른 part에 요구하는 정확한 이름)

### 8.1 T2 (알람·다중 일정 모델)

- `carefull.contract.MealSlot.Bedtime` (wire `"bedtime"`)이 추가된다.
- `AlarmSetting.Relative(alarmType: AlarmType, mealSlot: MealSlot, offsetMinutes: Int)`가 `AlarmType.AfterMeal`에서 `offsetMinutes = 0`을 허용한다(범위 0..1440). `BeforeMeal`의 0 허용 여부는 T2가 정한다; T3는 BeforeMeal에 0을 넘기지 않는다.
- 취침전 알람은 `AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Bedtime, 30)`으로 표현된다(별도 `AlarmType.Bedtime`을 만들지 않음). T2가 다르게 정하면 `PillAlarmMapping` 표만 바꾼다.
- 저장 명령·sync payload에 약품명·ml·보관 필드가 없다(AC-22, T2 계약 테스트).

### 8.2 T4 (OCR adapter)

- 공통 인터페이스는 결과로 `List<carefull.domain.pill.OcrLine>`을 준다(T4 쪽 타입이 `OcrOutcome.Lines(lines: List<OcrLine>)` / `OcrOutcome.Failed(reason)`이라고 가정). 파서는 `OcrLine`만 받는다.
- 줄 순서: 읽기 순서(위→아래, 같은 높이는 왼쪽→오른쪽). Vision은 `VNRecognizedTextObservation`의 top candidate 1개, ML Kit은 `Text.TextBlock.lines`의 `Line.text`를 블록 순서대로. 여러 후보를 이어 붙이지 않는다.
- 문자열은 NFC(iOS `precomposedStringWithCanonicalMapping`, Android `java.text.Normalizer.normalize(s, NFC)`).
- adapter는 OCR 원문을 로그·파일에 쓰지 않는다(AC-21).

### 8.3 T5 (확인 UI)

- `PillEnvelopeParser.parse(lines)`를 호출하고 `parse.outcome == Reject`이면 D15 팝업, 아니면 확인 화면.
- 확인 화면은 §5 I1–I9를 구현하고 테스트한다. 필드 출처 표시는 `enum class ValueSource { ReadFromEnvelope, RuleDefault, UserEntered }`(T5 소유)로 표현하는 것을 권장한다.
- `SlotSuggester.suggest(parse)`로 슬롯 체크 초기값을 정하고, 확정 후 `PillAlarmMapping.alarmFor(slot, kind, offset)`로 편집기 초안을 만든다. 파서 예외는 잡아 Reject 경로로 보낸다(§4).
- `PillEnvelopeParse`·`OcrLine`을 저장소·navigation argument·saved state(프로세스 복원 번들)에 넣지 않는다.

## 9. Test matrix

| AC | 테스트 (commonTest `carefull.domain.pill`) | 명령 | 플랫폼 |
|---|---|---|---|
| AC-03 (파서) | `EnvelopeFixtureTest.nonEnvelopeRejected` (N01–N12), `rejectRuleTruthTable`(필수 신호 조합 16가지) | `./gradlew :composeApp:iosX64Test --tests 'carefull.domain.pill.*'` | iOS sim host |
| AC-04 | `EnvelopeFixtureTest.envelopeFormats` (F01–F25 × V1–V8), `TextNormalizerTest`(전각·단위·공백·고정 토큰 교정, 값 자리 비교정) | 같음 + `./gradlew :composeApp:testDebugUnitTest --tests 'carefull.domain.pill.*'` | iOS + Android host (A3) |
| AC-05 (파서) | `noDefaultsTest`: F25·부분 fixture에서 NotRead 유지, 파서 결과에 30분·D6 슬롯이 들어가지 않음 | 같음 | 둘 다 |
| AC-07 (파서) | F16·F17·A13: timings 개수·순서, `timingNeedsChoice == true` | 같음 | 둘 다 |
| AC-08 | `SlotSuggesterTest`(§2.2 표 전 행), A01–A03·A07–A09 Manual | 같음 | 둘 다 |
| AC-11 (입력 쪽) | `PillAlarmMappingTest`(§2.3 표, 잘못된 조합 예외 코드) — T2 머지 후 | 같음 | 둘 다 |
| G1–G3 | `EnvelopeFixtureTest.safetyGates` | 같음 | 둘 다 |
| 위생 | `FixtureHygieneTest`(§6.1), `DrugNameRedactionTest`(`toString`에 약품명 없음) | 같음 | 둘 다 |
| §5 I1–I9 | T5 소유 ViewModel·UI 테스트(T5 문서) | — | — |
| 실기기 | Basic QA: 합성 약봉투 인쇄물 사진, 비행기 모드(AC-23), wrong-Read 0 | T4/QA 문서 | iPhone·Android 기기 |

Android host 명령(`testDebugUnitTest`)은 이전 단계 기록에 1회만 있다. 첫 구현 때 task가 commonTest를 실행하는지 확인하고, 아니면 `compileDebugKotlinAndroid` + emulator `connectedDebugAndroidTest --tests`로 대체한다(F6 `androidInstrumentedTest`가 commonTest 소스를 포함).

## 10. Implementation tasks (순서, 파일, 완료 조건)

1. **모델**: `composeApp/src/commonMain/kotlin/carefull/domain/pill/PillEnvelopeModel.kt` — §2 타입. 완료: 컴파일, `DrugNameRedactionTest` 통과.
2. **정규화**: `.../domain/pill/TextNormalizer.kt` + `commonTest/.../domain/pill/TextNormalizerTest.kt`. 완료: §3.1 규칙별 사례, 값 자리 비교정 사례 통과.
3. **fixture 먼저**: `commonTest/.../domain/pill/fixtures/EnvelopeFixtures.kt`, `Variants.kt`, `FixtureHygieneTest.kt`. 완료: F01–F25, N01–N12, A01–A18, E01–E02 기대값 작성, 위생 테스트 통과(파서 없이 실행 가능).
4. **파서**: `.../domain/pill/PillEnvelopeParser.kt`(패턴 상수는 같은 파일 `private object PillPatterns`). `EnvelopeFixtureTest.kt`. 완료: G1–G4 통과, iOS·Android host 둘 다.
5. **슬롯 제안**: `.../domain/pill/SlotSuggester.kt` + 테스트. `MealSlot.Bedtime`에 의존하므로 T2 계약 머지 후 구현한다(테스트를 `@Ignore`로 미리 넣지 않는다). 완료: §2.2 표 전 행 통과.
6. **알람 매핑**: `.../domain/pill/PillAlarmMapping.kt` + 테스트. T2의 offset 0·Bedtime 머지 후. 완료: §2.3 표 통과, 잘못된 조합 예외 코드 확인.
7. Self-Check: 로그 호출(`println`, `Log`, `NSLog`, logger) 0건 grep(`domain/pill`), `@Serializable` 0건.

순서 의존: 1→2→3→4는 T2와 독립(병렬 가능). 5·6은 T2 계약 머지 뒤. T5는 1·4·5 인터페이스가 고정되면 시작 가능.

## 11. Review items

| 항목 | 결과 |
|---|---|
| 1 범위와 구조 | OK — AC-03·04·05·07·08만. commonMain 순수 함수, 플랫폼 타입 없음. 신규 의존성 없음. 표 열 해석·약품별 일정 분리는 제외(§3.4) |
| 2 데이터 흐름과 상태 | OK — 입력 줄 → 정규화 → 패턴 → 집계 → 결과. 저장·transaction 없음. "읽은 값/규칙 기본값/사용자 입력"이 타입·출처 표시로 구분됨. 모르는 시기 문구는 기본값으로 바꾸지 않고 거부(§3.2 unsupported) |
| 3 시간과 알림 | N/A(파서) — 날짜·시각 계산 없음. 알람 시각 계산·자정 넘김은 T2 `AlarmCalculator`(AC-11). T3는 offset 값과 매핑 표만 제공 |
| 4 저장·삭제·동기화 | N/A — 파서는 저장하지 않음. 약품명·ml·보관 미저장(D9)은 T2 계약 테스트, 사진·원문 폐기(AC-21)는 T4·T5 |
| 5 보안·플랫폼 | OK — fixture 전부 합성 + 위생 테스트. 새 외부 전송 없음. `DrugName.toString` 가림, 로그 0건 Self-Check |
| 6 콘텐츠·출처 | 부분 적용 — 출처 레지스트리·RAG N/A. "미선택·모름을 추정으로 대체하지 않는가"는 P1–P5로 적용. 의료 표현: 파서는 문구를 생성하지 않음 |
| 7 UX와 접근성 | T5 소유 — §5 I1–I9를 요구사항으로 넘김. 잠금화면 문구 N/A(파서는 알림 문구를 만들지 않음) |
| 8 테스트와 운영 | OK — 모든 해당 AC에 단위 테스트, iOS·Android 양쪽 실행(A3). 실제 OCR 잡음은 QA 실기기로 분리. 성능: 줄 수 백 단위 × 정규식 수십 개, 측정 불필요 |

## 12. 필요한 결정 (권고 포함)

| # | 질문 | 권고 | 영향 |
|---|---|---|---|
| T3-Q1 | D15 "필수값 0개" 판정에서 `8시간마다`·`필요시`·`격일`·`1일 5회 이상`을 "1일 횟수를 찾음"으로 셀까? | **센다** → Confirm 후 고정 시각 입력 안내. 거부 팝업("복약 정보를 찾지 못했어요")은 실제로 정보가 있는 약봉투에 틀린 안내가 된다 | §2.1 규칙, A01·A07·A08 기대값 |
| T3-Q2 | 약봉투에 슬롯 단어(`아침 저녁`, `자기 전`)가 있으면 D6 기본 슬롯 대신 그 슬롯을 체크할까? | **v1은 D6만**(슬롯 단어는 읽지 않음). D6 변경이고 단어 위치 오인식 위험. 실제 약봉투 대조(H-T3-1) 후 다시 판단 | §2.2, F03·F16 기대 슬롯 |
| T3-Q3 | 투약 표의 머리글/값 분리 형식을 v1에서 읽을까? | **읽지 않음**(NotRead). 실기기 QA에서 이 형식 비율이 높아 인식률이 낮으면 T4가 좌표를 넘기는 v2로 별도 Architecture | 인식률, §3.4 |
| T3-Q4 | Read 범위·attention 경계(1일 1..6회, 일수 1..365·91+ 강조, 분 1..240·121+ 강조, ml 0.5..50) | **위 값 채택** | §2 표, A14·A18 |
| T3-Q5 | 실기기 필수값 인식률 목표(보고값) | **필수 3필드 각각 80% 이상을 목표로 보고**, 미달은 배포 차단이 아니라 Q3 재검토 계기. wrong-Read 0은 통과 조건 | QA 판정 |
| T3-Q6 | `취침시`·`자기 전`을 `취침전`(D5 −30분)과 같게 볼까? | **같게 보되 offset은 NotRead → 화면에 "기본값 30분 전"으로 표시**. 사용자가 0으로 바꿀 수 있는지는 T2 offset 범위(BeforeMeal 0 허용 여부)에 따름 | F06·패턴 표 |
| T3-Q7 | 다시 찍기 시 사용자가 이미 고친 값을 버리는 것 | **버린다**(I6, 합치지 않음). T5가 "고친 내용이 사라져요" 확인 문구 | T5 |

사람 확인: **H-T3-1** 실제 약봉투 형식 대조(저장소 밖, 사진·텍스트 커밋 금지) — Implementation 3단계(fixture) 착수 전.

## Decisions / Remaining blockers

- 고정 결정 D1–D15는 그대로 따른다. 이 part의 새 결정은 위 T3-Q1–Q7이며 모두 권고안으로 진행 가능하다(권고안은 D-결정을 바꾸지 않는 해석이거나 더 보수적인 선택). 단 **T3-Q1은 D15 문구의 해석**이므로 현 확인이 필요하다.
- T2 계약(`MealSlot.Bedtime`, AfterMeal offset 0)이 정해지기 전에는 task 5·6을 시작하지 않는다.
- H-T3-1(실제 형식 대조)은 fixture 목록 보강용이며 파서 구조를 막지 않는다.

Status: NEEDS_CONTEXT (T3-Q1 현 확인, T2 §8.1 계약 확정) — 그 밖에는 task 1–4 즉시 구현 가능.
