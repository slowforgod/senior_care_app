# Code Review (6차) — 인쇄된 투약표 파서, 수정 라운드 5 후보

Task / Stage: carefull-pill-envelope-ocr-2026-12-09 / Code Review (투약표, 수정 라운드 5)
후보: branch `impl-ocr-table` commit `e838859`, worktree `carefull-impl-table`, 비교 기준 `d8e6b6f`. 리뷰 전후 worktree는 깨끗했다(`git status --short` 0줄).
리뷰어: Claude Opus 5.5. 새 컨텍스트에서 읽기 전용으로 검토했다. 구현과 이전 리뷰에는 참여하지 않았다. 같은 제공자 계열의 검토라는 한계가 있다.
읽은 것: `review5-table.md`, `table-report.md`(라운드 5까지), `PrintedDosingTable.kt` 전체, `TextNormalizer.kt`, `PillEnvelopeParser.kt`(logicalLines·표 호출), `TableFixtures.kt`(T01–T05, T50, T98–T114), `Variants.kt`(NoiseLines).

## 판정: NEEDS_CHANGES (BLOCKER 2건: K, P)

5차의 Q1·Q2는 각각 따로 들어오면 막힌다(T98–T114). 하지만 `leadCells`·`brokenCells`·`garbledRow`는 셋 다 **창(window) 블랙리스트**다. 줄의 특정 구간만 보고 "행처럼 보이면" 불신한다. 창 밖에 숫자가 있으면 보지 않는다. 그래서 두 오류를 겹치거나 `)`를 하나 더하면 다시 뚫린다.
- K: 한 덩어리 깨진 행 뒤에 한글이 붙는 경우. Q1과 Q2를 합친 것이다.
- P: 줄 끝에 `)`가 오는 경우. 이때 `substringAfterLast(')')` 창이 빈다.

둘 다 T50 실물 4약 배치의 마지막 행이나 설명 줄 없는 둘째 행에서 wrong-Read(Read(2)/Read(7), 실제 1회)가 재현된다.

아키텍처 질문에 대한 답: **현재 코드는 화이트리스트 반전을 사실상 하고 있지 않다.** 아래 반전 규칙 하나로 기존 세 검사를 대체할 수 있다. 스크래치에서 pill 시험 44건이 그대로 통과했고, T50은 Read(2)/Read(7)로 유지됐다. 이번 K·P·M 사례 20건 가운데 19건이 막혔다(M03은 후보에서도 이미 막힘). 과잉 불신도 오히려 줄었다.

## 검증 방법

**후보 worktree 시험**
- 명령: `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:testDebugUnitTest --tests '*pill*'`을 1회 실행했다.
- 잠금: `/private/tmp/carefull-sim.lock`을 잡고 같은 명령의 `trap`으로 해제했다.
- 결과: **44건 통과, 실패 0** (2026-12-10 19:34 KST). 결과 XML의 시각을 확인해 실제로 실행됐음을 확인했다.
- 로그: `scratchpad/cand6-test.log`. 실행 뒤 잠금 해제와 worktree 0줄을 확인했다.

**프로브**
- 위치: 스크래치 복사본 `scratchpad/rr6`(`.git`·build 제외)의 `androidUnitTest/.../PillReview6ProbeTest.kt`.
- 사례: 새로 만든 41건이다. 이전 J·R·T·Z 입력을 다시 돌린 것이 아니라, 두 오류의 조합, 줄 끝 `)`, 왼쪽에 합쳐진 한글을 넣었다.
- 모드: 같은 실행에서 `PrintedDosingTable.PROBE_MODE`를 바꿔 세 모드를 비교했다.
  - m0 = 후보 그대로
  - m1 = 반전 규칙으로 기존 세 검사를 대체
  - m2 = 반전 규칙을 기존 검사에 추가
- pill fixture 시험은 m1(대체)로 돌렸다. **45건 통과**(pill 44 + 프로브 1). 로그: `scratchpad/probe6-test2.log`.
  - 첫 실행에서는 NoiseLines 변형 18건이 실패했다. 원인은 `약제비 총액: ₩0`의 `0`이었다. `₩`(왼쪽)와 `원`(오른쪽 단위)을 허용하도록 고친 뒤 모두 통과했다.
- 결과 파일:
  - 프로브 결과: `/private/tmp/claude-501/s/808950803237/scratchpad/probe6-out.txt`
  - 수정안 전문: `/private/tmp/claude-501/s/808950803237/scratchpad/pdt6-patched.kt`
  - diff: `/private/tmp/claude-501/s/808950803237/scratchpad/pdt6.diff`
- 다시 돌리지 않은 시험: 전체 JVM, `iosX64Test`.

## (1) 5차 finding 반영 (`PrintedDosingTable.kt` @e838859)

| finding | 결과 | 근거 |
|---|---|---|
| Q1 한 덩어리 깨진 행 | DONE(단독 입력) | `leadCells`(`:70`), T98–T107 통과. 뒤에 한글이 붙으면 다시 뚫림(K) |
| Q2 깨진 행 + 뒤 한글 | DONE(덩어리 2개 이상) | 같은 규칙, T108–T114. 줄 끝 `)`이면 뚫림(P) |
| Q3 `1/7` 쪽 표기 | 보류(담당자 결정) | 변경 없음 |
| Q4·Q5 | Q4 미변경(text-only), Q5는 `leadCells` 머리글 앞 적용으로 해소 | `:99` |

## (2) 새 프로브 — wrong-Read (후보 m0)

모든 사례에서 바꾼 행의 실제 횟수는 2가 아니다. Read(2)는 틀린 값이다.

배치 표기:
- AL = `H, 테스트정…, <행>, 예시캡슐, 1 2 7`
- T50last = 실물 4약 배치에서 넷째 행만 바꿈
- ND2 = 설명 줄 없는 실물 배치의 둘째 행
- merged = 넷째 약 이름이 행과 한 줄로 합쳐짐

| id | 입력 | m0 후보 | m1 반전 |
|---|---|---|---|
| K01 / K02 | AL `ㅣ ㅣ 7 식후` / `ㅣ ㅣ 7 식후30분` | **Read(2)/Read(7)** | NotRead |
| **K03** | **T50last `[O.1g/1정] ㅣ ㅣ 7 식후30분`** | **Read(2)/Read(7)** | NotRead |
| K04 | T50last `[2.5mg/ㅣ정] ㅣ ㅣ 7 식후` (1→ㅣ가 줄 전체에 반복) | **Read(2)/Read(7)** | NotRead |
| K05 | AL `ㅣ 3 ㄱ 아침저녁` | **Read(2)/Read(7)** | NotRead |
| **K06** | **ND2 `[O.1g/1정] ㅣ ㅣ 7 식후30분`** | **Read(2)/Read(7)** | NotRead |
| K07 | T50last `ㅣ ㅣ 7 아침,저녁` (앵커 탈락) | **Read(2)/Read(7)** | NotRead |
| P01 | AL `1 ㅣ 7 (식후)` | **Read(2)/Read(7)** | NotRead |
| **P02** | **T50last `[O.1g/1정] 1 ㅣ 7 (식후30분)`** | **Read(2)/Read(7)** | NotRead |
| P03 / P04 | AL `ㅣ ㅣ 7)` / `1 ㅣ 7)` (칸 테두리가 `)`로 읽힘) | **Read(2)/Read(7)** | NotRead |
| P05 | T50last `[O.1g/1정] 1 ㅣ 7 ]` (테두리가 `]`→`)`) | **Read(2)/Read(7)** | NotRead |
| P06 | ND2 `[O.1g/1정] ㅣ 3 ㄱ (식후)` | **Read(2)/Read(7)** | NotRead |
| P07 | T50last `(O.1g/1정) 1-7 (아침,저녁)` | **Read(2)/Read(7)** | NotRead |
| M01 | AL `테스트정10밀리그램 ㅣ ㅣ 7` (이름이 왼쪽에 합쳐짐) | **Read(2)/Read(7)** | NotRead |
| M02 | T50last `혈압을 낮춥니다 ㅣ ㅣ 7` (설명 줄이 합쳐짐) | **Read(2)/Read(7)** | NotRead |
| M04 | merged `샘플서방정 ㅣ ㅣ 7` | **Read(2)/Read(7)** | NotRead |
| M05 / M06 | AL `식후30분 ㅣ ㅣ 7` / T50last `아침 ㅣ 3 ㄱ` | **Read(2)/Read(7)** | NotRead |
| M03 | merged `샘플서방정 [O.1g/ㅣ정] ㅣ ㅣ 7` | NotRead | NotRead |
| Z01 / Z02 | `… ㅣ ㅣ ㄱ` (숫자가 하나도 없음) | Read(2)/Read(7) | Read(2)/Read(7) |
| Z03 | merged `샘플서방정 1 이 7` (음절 오인식) | Read(2)/Read(7) | Read(2)/Read(7) |
| Z04 | AL `ㅣ ㅣ 7 정제` (단위 음절이 붙음) | Read(2)/Read(7) | Read(2)/Read(7) |

## Findings

### K — BLOCKER (wrong-Read, 실물 배치): 한 덩어리 깨진 행 + 뒤 한글
- 위치: `:70–77` `leadCells`(`return runs.size >= 2 || h == null`), `:58–63` `brokenCells`(마지막 음절 뒤만 봄).
- 원인: `ㅣㅣ7식후30분`의 첫 음절 앞 구간은 `ㅣㅣ7`이다. 숫자 덩어리가 하나이고 구간에 한글이 있으므로 `leadCells`는 false다. 마지막 음절 `분` 뒤는 비어 있어 `brokenCells`도 false다. 그래서 일반 줄(gap)로 처리된다.
- 그럴듯함: 5차에서 각각 BLOCKER로 판정한 두 현상을 합친 것이다. 하루 1회 약(`1 1 7`)의 1→ㅣ 오인식과 행 오른쪽의 복용법 문구다. 같은 서식이면 두 현상이 같이 나오는 것이 자연스럽다.
- 실물 배치 재현: K03(마지막 행), K06(설명 줄 없음).

### P — BLOCKER (wrong-Read, 실물 배치): 줄 끝 `)`가 검사 창을 비움
- 위치: `:71` `line.substringAfterLast(')')`, `:195` `garbledRow.matches(line.substringAfterLast(')'))`, `:55` `syllable`에 `)` 포함.
- 원인: `)`가 줄 끝에 있으면 세 검사가 모두 빈 문자열을 본다.
  - 해당하는 줄: `1ㅣ7(식후)`, `(O.1g/1정)1ㅣ7(식후30분)`, `ㅣㅣ7)`
  - `)`가 생기는 경로: 괄호로 인쇄된 복용법, 또는 오른쪽 칸 테두리 `|`·`]`가 `)`로 읽힘(`]`는 `basic`이 `)`로 바꾼다)
- 그럴듯함: 괄호 복용법 `(식후30분)`은 흔하다. 칸 테두리를 괄호로 읽는 것도 칸선 표에서 흔한 OCR 오류다. 5차 T14는 가운데 행이라 `ended` 덕분에 우연히 안전했다. 마지막 행(P02)이나 앵커 없는 서식(P01·P03)에서는 보호가 없다.

### M — High (wrong-Read): 왼쪽에 한글이 합쳐진 한 덩어리 깨진 행
- 원인: `샘플서방정ㅣㅣ7`에서 `leadCells`의 lead는 빈 문자열이다. `brokenCells`가 보는 꼬리 `ㅣㅣ7`에는 숫자 덩어리가 하나뿐이다. 그래서 gap으로 처리된다.
- 등급: 기울어진 사진에서 이름이나 설명 줄이 깨진 행과 합쳐져야 한다. 두 사건이 겹쳐야 하므로 K·P보다 드물어 High로 둔다. 반전 규칙으로 함께 막힌다.

### Z — Low / text-only 한계
- Z01·Z02: 숫자가 하나도 없는 행(`ㅣ ㅣ ㄱ`). 칸 셋이 모두 오인식돼야 한다. 숫자가 없으므로 숫자 기반 규칙으로는 원리상 잡을 수 없다.
  - 선택 보완: 표 안에서 `ㅣ`·`ㄱ` 같은 혼동 자모만으로 된 2–6자 줄을 불신한다. 칸 테두리 잡음과 구분하기 어려워 검증하지 않았다.
- Z03(`1 이 7`, 음절 오인식)·Z04(단위 음절 `정`이 바로 뒤에 붙음): Q4와 같은 부류다.

### 등급 메모 (Confirm 화면)
- Confirm 화면에 파싱 값이 미리 채워지므로 wrong-Read가 사용자에게 보이지 않는 것은 아니다. 그래도 이 등급을 낮추지 않았다.
  - 고령 사용자가 미리 채워진 "하루 2회"를 그대로 확인하기 쉽다.
  - 하루 1회 강압제를 2회 알람으로 받으면 과량 복용 위험이 있다.
  - 이전 다섯 차례 리뷰도 같은 기준(실물 배치 wrong-Read = BLOCKER)을 썼다.
- Confirm 화면은 완화 요인으로만 기록한다.

## (3) 아키텍처 판단 — 화이트리스트 반전

### 현재 코드가 하는 일
표 안의 "행 아닌 줄"은 아래 검사 중 하나에 걸릴 때만 불신한다.
1. 숫자–숫자 공백
2. `)` 뒤 꼬리가 혼동 문자뿐(`garbledRow`)
3. 마지막 음절 뒤 덩어리가 2개 이상(`brokenCells`)
4. 첫 음절 앞 구간의 덩어리가 2개 이상이거나, 1개이고 한글이 없음(`leadCells`)

나머지는 모두 gap으로 믿는다. 즉 "행처럼 보이는 모양"을 열거하는 블랙리스트다. 숫자가 창 밖에 있거나(음절 사이, 마지막 `)` 뒤의 빈 창), 창 안에 덩어리가 하나뿐이면 통과한다. 다섯 라운드의 우회가 모두 이 틈에서 나왔다. **반전을 사실상 하고 있지 않다.**

### 제안: 행 아닌 줄의 숫자 화이트리스트
표 영역(scanRows) 안에서 정수 셋 행도, 숫자만 있는 줄도 아닌 줄을 대상으로 한다. 줄 **전체**의 숫자 덩어리 각각이 아래 중 하나로 설명되지 않으면 표를 믿지 않는다.
- 숫자 덩어리 정의: `[0-9]+(?:[.,:/-][0-9]+)*`. 천 단위 쉼표는 먼저 합친다.
- 허용 조건:
  - (a) 덩어리 안에 4자리 이상 숫자가 있음: 금액·연도·전화·사업자번호·날짜
  - (b) 왼쪽 문자(공백·`:` 건너뜀)가 한글 음절이거나 `₩`: 라벨·이름에 붙은 숫자. 예: `테스트정10…`, `조제일수:7`, `식후30분`, `조제시각14:30`, `○○로12`
  - (c) 오른쪽이 알려진 단위로 시작
    - 라틴 단위: `mg g ml mcg µg IU kg % ℃ °`
    - 한글 단위: `일 회 정 알 분 시 번 개 포 캡 세 주 월 년 차 병 통 장 매 봉 원 방울 밀리 마이크로 그램 단위 팩 스푼 층 호 동`
  - (d) 줄 전체가 쪽 표기 `1/2`·`- 1 -`(기존 `pageMark`·`dashPage`)
  - (e) 줄 처음의 목록 번호 `1.` 바로 뒤에 한글 음절이 옴

이 검사가 `garbledRow`·`brokenCells`·`leadCells` 세 개를 대체한다. 공백 규칙과 앵커·`ended`·합쳐진 행 규칙은 그대로 둔다. 머리글 앞(`:99`)은 기존 블랙리스트를 유지한다. 약국 주소 등 머리 글자가 다양해 반전하면 인식률 손실이 크다.

핵심은 실패 방향이 뒤집힌다는 점이다. 모르는 모양의 숫자는 불신 쪽으로 간다. 앞으로의 OCR 변형은 "행을 못 읽음"(인식률)으로 끝나고, wrong-Read가 되지 않는다.

```kotlin
private val numChain = Regex("[0-9]+(?:[.,:/-][0-9]+)*")
private val UNITS = listOf("mg","g","ml","mcg","µg","μg","IU","kg","%","℃","°",
    "일","회","정","알","분","시","번","개","포","캡","세","주","월","년","차","병","통","장","매","봉",
    "원","방울","밀리","마이크로","그램","단위","팩","스푼","층","호","동")
private val listMark = Regex("^[0-9]{1,2}\\.(?=[가-힣])")
private fun strayNumber(raw: String): Boolean {
    val line = thousands.replace(raw, "")
    if (pageMark.matches(line) || dashPage.matches(line)) return false
    for (m in numChain.findAll(line)) {
        if (Regex("[0-9]+").findAll(m.value).any { it.value.length >= 4 }) continue
        var l = m.range.first - 1
        while (l >= 0 && (line[l] == ' ' || line[l] == ':')) l--
        if (l >= 0 && (line[l] in '가'..'힣' || line[l] == '₩')) continue
        val rest = line.substring(m.range.last + 1)
        if (UNITS.any { rest.startsWith(it) }) continue
        if (m.range.first == 0 && listMark.containsMatchIn(line)) continue
        return true
    }
    return false
}
// scanRows else 분기: garbledRow/brokenCells/leadCells 세 줄을 `if (strayNumber(line)) trusted = false`로 교체
```

### 스크래치 검증 결과 (m1 = 대체)
- pill 시험 44건이 모두 통과했다. T01–T114, 모든 Variant, NoiseLines 포함이다.
  - 기존 NotRead fixture(T51–T114)가 세 검사 없이도 전부 NotRead로 남는다. 반전이 이전 다섯 라운드의 부류를 모두 포함한다는 뜻이다.
  - T50은 Read(2)/Read(7)이다.
- 이번 K·P·M 사례 20건 가운데 후보에서 wrong-Read였던 19건이 모두 NotRead가 됐다. M03은 후보에서도 이미 NotRead였다.
- 과잉 불신 비교(V00–V17):
  - 그대로 Read: T50, `1일 2회 복용`, `식후 30분`, `1. 식후 복용`, `1회 1정`, `조제일수 7`·`- 1 -`·`1/2`, 주소 `12, 3층`, 분할 행(T04형)
  - 개선(m0 NotRead → m1 Read):
    - V05 `실온보관 1~30℃`(5차 O08)
    - V06 복합제 `테스트정 5/80mg`(O09)
    - V08 `TEL 02-123-4567`·`조제시각 14:30`
    - V10 금액 오인식 `17.640`(O07)
    - V11 `65세 이상`·`2~8℃`
  - 악화(m0 Read → m1 NotRead): V16 `[500mg/1T]` 앵커만 있는 분할 행. `T`를 단위 목록에 넣으면 풀린다. 안전 쪽 결과다.
  - 둘 다 NotRead: V15 `No. 12`, V13 `(1/1)`, V17 `2026.11.30 14:30`(공백 규칙).
  - m2(기존 검사에 추가)는 안전성은 m1과 같지만, 5차 인식률 항목을 되살리지 못한다. **m1(대체)을 권한다.** 코드도 더 단순하다.

### 반전의 남은 틈
- 모든 숫자가 한글 음절에 붙거나 단위 앞에 있는 깨진 행: Z03 `정1이7`, Z04 `ㅣㅣ7정제`
- 숫자가 하나도 없는 행: Z01·Z02

두 경우 모두 오류가 둘 이상 겹쳐야 한다. 단위 목록은 허용 목록이므로, 목록을 넓힐수록 이 틈도 넓어진다. 단위는 꼭 필요한 것만 둔다.

## 분류 요약

| 분류 | 항목 |
|---|---|
| **BLOCKER** | K(한 덩어리 깨진 행 + 뒤 한글, 실물 K03·K06), P(줄 끝 `)`가 검사 창을 비움, 실물 P02·P05) |
| High (같은 수정으로 해소) | M(왼쪽에 이름·설명이 합쳐진 깨진 행) |
| Low / text-only | Z01·Z02(숫자 없는 행), Z03·Z04(음절·단위 인접), Q3(`1/7`, 담당자 보류 유지) |
| 인식률 | V16(`1T` 단위). 반전 적용 시 O07·O08·O09·시각/전화 줄은 오히려 개선 |

## 권고 (Implementation에 반환)
1. 위 `strayNumber`로 scanRows else 분기의 `garbledRow`·`brokenCells`·`leadCells`를 대체한다. 머리글 앞 검사는 유지한다. `T`(정제) 단위 추가 여부는 담당자가 정한다.
2. fixture를 추가한다.
   - NotRead 기대: K01·K03·K04·K06·P01·P02·P03·P05·M02·M04
   - Read 기대(인식률 회귀 방지): V05·V06·V08·V10·V11
3. 수정 후보는 Code Review부터 다시 거친다. 이 수정안은 스크래치에서 pill 시험으로만 확인했다.

## 잔여 위험
- 근본 대책은 여전히 OCR bounding box로 칸 단위로 읽는 것이다(T4·adapter 계약 변경).
- 반전 후에도 숫자 없는 행과 음절·단위에 붙은 오인식은 남는다. QA 실물 사진 세트에 아래 사례를 넣을 것을 권한다.
  - 하루 1회 약의 칸선 표
  - 행 오른쪽에 괄호 복용법이 있는 서식
  - 기울어진 사진
- 전체 JVM·iosX64 시험은 이번 리뷰에서 다시 돌리지 않았다.
