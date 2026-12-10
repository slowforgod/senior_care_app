# Code Review (4차) — 인쇄된 투약표 파서, 수정 라운드 3 후보

Task / Stage: carefull-pill-envelope-ocr-2026-12-09 / Code Review (투약표, 수정 라운드 3)
후보: branch `impl-ocr-table` commit `bd2b29c`, worktree `carefull-impl-table`, 비교 기준 `d8e6b6f`. 리뷰 전후 모두 worktree가 깨끗했다(`git status --short` 0줄).
리뷰어: Claude Opus 5.5. 새 컨텍스트에서 읽기 전용으로 검토했고, 구현과 이전 리뷰에는 참여하지 않았다. 같은 제공자 계열이 검토했다는 한계가 있다.
읽은 것: `review-table.md`(F1–F5), `rereview-table.md`(N1–N5), `review3-table.md`(G1–G6), `table-report.md`(라운드 1–3, Text-only limits), `PrintedDosingTable.kt` 전체, `PillEnvelopeParser.kt`(hook·logicalLines·aggregate), `TextNormalizer.kt`, `TableFixtures.kt`, `PrintedDosingTableTest.kt`, `FixtureHygieneTest.kt` diff.

## 판정: NEEDS_CHANGES (BLOCKER 2건)

F·N·G 라운드 finding은 모두 코드에 반영됐다. T50 실물 배치는 Read(2)/Read(7)이고, 후보의 pill 시험 44건이 통과한다.

그러나 G2 수정은 OCR 혼동 문자를 고정 목록(`l I | ! . , '`)으로 받는다. 이 목록 밖의 글자가 칸 사이에 끼면 행이 일반 줄(gap)로 조용히 빠지고, 나머지 약의 값이 Read가 된다. 가장 그럴듯한 글자는 한글 자모 `ㅣ`다. 한국어 OCR은 따로 떨어진 `1`이나 표의 세로 칸선을 `ㅣ`로 자주 읽는다. 이 프로젝트의 `TextNormalizer.prefixLetter`도 `[lI|ㅣ]`를 숫자 1의 오인식으로 다룬다.

- **BLOCKER Z**: 앵커가 없는 숫자 줄 서식에서 `1 ㅣ 3 ㅣ 7`처럼 값이 모두 맞는 행도 사라진다. 이는 G2와 같은 부류다.
- **BLOCKER A**: 사용자 실물 배치에서 X19(`[O.1g/l정] 1 l 7`)의 `l`을 `ㅣ`로 바꾸면 G2 가드를 그대로 통과한다.

둘 다 일반화한 규칙 하나로 막힌다. 스크래치 복사본에서 시험해 보니 기존 pill 시험 44건(T01–T70, TN01–TN09 포함)은 그대로 통과했다(아래 "검증한 수정안").

## 검증 방법

- **후보 worktree**: `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:testDebugUnitTest --tests '*pill*'`를 1회 실행했다. 머신 잠금 `/private/tmp/carefull-sim.lock`을 잡고, 같은 명령의 `trap`으로 해제했다.
  - 결과: **44건 통과, 실패 0, 오류 0**. 실행 시각은 2026-12-10 18:58 KST다.
  - 내역: EnvelopeFixture 14, PrintedDosingTable 7, TextNormalizer 7, SlotSuggester 7, FixtureHygiene 4, PillAlarmMapping 3, DrugNameRedaction 2.
  - 로그는 `scratchpad/cand4-test.log`다. 실행 뒤 잠금이 해제됐고 worktree는 깨끗했다.
- **프로브**: 스크래치 복사본 `scratchpad/rr4`(`.git`·build 제외)에서만 실행했다. `androidUnitTest/.../PillReview4ProbeTest.kt`가 `PillEnvelopeParser.parse` 결과를 덤프한다. 사례 68건은 이전 X·W·P 프로브를 다시 돌린 것이 아니라 새로 만든 입력이다. 칸 위치, 혼동 글자, 앵커 깨짐, 머리글 앞 행, 합쳐진 줄·나뉜 줄, 단위, 다약제, 왼쪽 영수증 패널, 처방전을 바꿔 가며 넣었다.
  - 후보 그대로: `/private/tmp/claude-501/s/808950803237/scratchpad/probe4-out.txt`
  - 수정안(`// PROBE-R4`) 적용: `/private/tmp/claude-501/s/808950803237/scratchpad/probe4-out2.txt`. 같은 실행에서 pill 시험 44건과 프로브 1건이 모두 통과했다(`scratchpad/probe4-test2.log`).
- 전체 `testDebugUnitTest`와 `iosX64Test`는 다시 돌리지 않았다.

## (1) 이전 finding 반영 확인 (`PrintedDosingTable.kt` @bd2b29c)

| finding | 결과 | 근거 |
|---|---|---|
| F1 깨진 행을 gap으로 버림 | DONE | 공백이 있는데 행이 아니면 불신한다(`:161`). 앵커가 열린 채 끝나도 불신한다(`:176`) |
| F2 표가 gap·행 10개에서 끊김 | DONE | 표 영역을 다음 머리글이나 끝까지 본다. `ended` 뒤에 행 모양 줄이 오면 불신(`:128`), 행이 `MAX_ROWS`를 넘으면 불신(`:173`) |
| F3 불신 표가 FivePlusPerDay를 켬 | DONE | 불신 표는 `inRange=false` 표시만 넣는다(`:184-187`) |
| F4 열 단위 순서 | DONE | `assembled && rows>=2`면 불신(`:177`). 프로브 M07 NotRead |
| F5 라벨형 줄이 머리글로 잡힘 | DONE | `labelledValue`(`:83`) |
| N1 정상 앵커가 열린 앵커를 닫음 | DONE | `anchor && anchorOpen`이면 불신(`:129`) |
| N2 숫자 뒤 글자 | DONE | `:161`. 프로브 Z13·Z18·M05·U02는 NotRead |
| N3 이름에 붙은 함량 숫자 | DONE | 꼬리 앞이 `)`가 아니면 불신(`:134`). 처방전 P02·P04는 NotRead |
| G1 두 행이 한 줄로 합쳐짐 | DONE | 꼬리 앞 공백 또는 앵커 2개 이상(`:136`). 프로브 M01·M02 NotRead. 남은 변형은 아래 Z4 |
| G2 숫자만 있는 행이 붙음 | **PARTIAL** | `garbledRow`(`:44`, `:162`)가 고정 문자 집합만 본다. 아래 Z1·Z2 |
| G3 머리글 창이 행을 삼킴·머리글 앞 행 | PARTIAL | 머리글 창 검사(`:81`)는 동작한다. 머리글 앞 검사(`:67`)는 앵커 정규식과 `^N N N$`만 본다. 아래 Z3 |
| G4 `)` 뒤 꼬리를 허용 | 담당자 결정으로 미변경 | 프로브 L05는 Conflict, L06은 아래 잔여 위험 |
| G5 쓰지 않는 정규식 | DONE | `rowTail`·`START` 삭제 |
| G6 fixture | DONE | T51–T70이 있고 시험이 통과한다 |

## (2) 새 프로브 결과 (후보 그대로)

입력 표기: `H` = `1회 투약량 일투여횟수 총투약일수`, `H2` = 두 줄 머리글, `ROW` = `[0.1g/1정] 1 2 7`, `ROW2` = `10mg [10mg/1정] 1 2 7`, `N1`·`N2` = 허용 목록 약품명. 사례마다 실제 횟수는 3·2다.

### wrong-Read

| id | 입력 | 후보 | 수정안 적용 |
|---|---|---|---|
| Z01 | H, N1, `1 ㅣ 7`, N2, `1 2 7` (앵커 없는 숫자 줄 서식, 횟수 1→자모 ㅣ) | **Read(2)/Read(7)** | NotRead |
| Z01b | 같은 입력, 깨진 행이 마지막 | **Read(2)/Read(7)** | NotRead |
| Z16 | H, N1, `1 ㅣ 3 ㅣ 7` (칸선을 ㅣ로 읽음, 값은 모두 맞음), N2, `1 2 7` | **Read(2)/Read(7)** | NotRead |
| Z02/Z05/Z06/Z07 | 가운데 칸 `i` / `Z` / `ㄹ` / `S` | **Read(2)/Read(7)** | NotRead |
| Z03/Z03b | `1 / 3 / 7`, `1/3/7` (칸선을 `/`로 읽음) | **Read(2)/Read(7)** | NotRead |
| Z04 | `1 - 7` (빈 칸을 `-`로 인쇄) | **Read(2)/Read(7)** | NotRead |
| Z09/Z10/Z15 | `1 [ 7` (`[`가 `(`로 바뀜) / `1 : 7` / `1 " 3 " 7` | **Read(2)/Read(7)** | NotRead |
| Y03 | 머리글이 반복된 둘째 표에 `1 ㅣ 7` | **Read(2)/Read(7)** | NotRead |
| A02 | H, `[O.1g/1정] 1 ㅣ 7`, ROW2 (앵커의 0→O, 횟수 1→ㅣ) | **Read(2)/Read(7)** | NotRead |
| **A02b** | **실물 배치** HEAD+H2, N1, `[O.1g/1정] 1 ㅣ 7`, N2, ROW2, TAIL | **Read(2)/Read(7)** | NotRead |
| A03 | `[0.1g 1정] 1 ㅣ 7` (앵커의 `/` 탈락) | **Read(2)/Read(7)** | NotRead |
| A04/A08 | `[O.1g/1정] 1 / 3 / 7`, `[O.1g/1정] 1 - 7` | **Read(2)/Read(7)** | NotRead |
| A06/A07 | `{0.1g/1정} 1 l 7`, `\|0.1g/1정\| 1 l 7` (괄호 오인식) | **Read(2)/Read(7)** | NotRead |
| A10 | `[O.1g/1정]`, `1 ㅣ 7`, `[10mg/1정]`, `1 2 7` | **Read(2)/Read(7)** | NotRead |
| B01/B02 | `[O.1g/1정] 1 3 7` 또는 `{10mg/1정} 1 3 7`이 머리글 앞에 옴 | **Read(2)/Read(7)** | NotRead |
| B03/B04 | 머리글 앞에 `1 3 7 \|` 또는 `10mg (10mg 1정) 1 3 7` | **Read(2)/Read(7)** | NotRead |
| M03/M04 | 합쳐진 두 행 중 앞 행이 붙음 + 뒤 앵커 깨짐: `[10mg/1정] 1ㅣ7 [O.1g/1정] 1 2 7`, `[10mg/1정] 137 [0.1g 1정] 1 2 7` | **Read(2)/Read(7)** | NotRead |
| A13/A14 | `[O.1g/1정]` 뒤 숫자가 전부 빠짐 / `ㅣ ㅣ ㄱ`만 남음 | **Read(2)/Read(7)** | 그대로(아래 잔여 위험) |
| L06 | 표 행이 빠지고 영수증 `(본인부담) 1 2 7`이 그 자리에 옴 | **Read(2)/Read(7)** | 그대로(행 탈락 한계) |
| U03 | `1정 3회 7일분` 행과 `1 2 7` 행이 섞임 | **Read(2)/Read(7)** | 그대로(X03e, 문서화된 한계) |

### 안전 (후보 그대로)

| 묶음 | 결과 |
|---|---|
| A01·A09 | 앵커가 맞고 `ㅣ` 행 → NotRead. 열린 앵커 규칙이 잡는다 |
| A05 | 앵커가 깨졌지만 숫자는 맞음 → Conflict[3,2] |
| A11·A12 | 횟수 칸 누락 → NotRead |
| Z08·Z11·Z12·Z13·Z14·Z17·Z18 | NotRead |
| M01·M02·M05·M06·M07·M08 | NotRead |
| L01·L03·L05 | 영수증 패널이 행에 붙거나 사이에 낌 → Conflict[3,2] |
| L02·L04 | NotRead |
| P01 | 처방전에 함량 앵커가 있음 → Conflict, 값 일치 |
| P02–P04 | NotRead |
| U01·U02·Y01 | NotRead |
| Y02 | 머리글 반복 → Conflict |

### 실물 배치 · 과잉 불신

| id | 결과 |
|---|---|
| R1 (T50형 4약) | Read(2)/Read(7) ✔ |
| R2 (둘째 약 3회) | Conflict[2,3] ✔ |
| R3·R4 | 실물 배치의 반 알 행 `0.5 3 7`·`½ 3 7` → 표 전체 NotRead/Reject. 안전한 쪽이지만 고령자 처방에서 흔하므로 인식률 문제다(Low, 아래 Z5) |

## Findings

### Z1 — BLOCKER (wrong-Read): 혼동 문자 목록 밖의 글자(특히 `ㅣ`)가 끼면 숫자만 있는 행이 조용히 빠진다
- 위치: `PrintedDosingTable.kt:44` (`garbledRow` 문자 집합 `[0-9lI|!.,']`), `:162`.
- 원인: compact 과정에서 숫자–숫자 사이가 아닌 공백이 지워진다. 그래서 `1 ㅣ 7`은 `1ㅣ7`이 된다. 이 줄은 정수 셋 행도, 숫자만 있는 줄도 아니고 공백도 없으며 혼동 목록에도 없다. 결국 gap으로 처리된다.
- 입력: Z01, Z01b, Z16, Z02–Z07, Z09, Z10, Z15, Y03.
- 그럴듯함:
  - 숫자 줄 서식은 G2(High)에서 이미 그럴듯한 서식으로 인정됐다.
  - `ㅣ`는 한국어 OCR에서 따로 떨어진 `1`과 세로 칸선을 읽을 때 가장 흔한 출력 가운데 하나다. 이 저장소의 `TextNormalizer.prefixLetter`도 `ㅣ`를 1의 오인식으로 교정한다.
  - Z16은 값이 모두 맞는 행(칸선만 `ㅣ`)도 사라진다는 것을 보여 준다.
- 영향: 하루 3회 약이 빠지고 다른 약의 2회가 Read된다. Confirm 화면에 틀린 횟수가 미리 채워진다.

### Z2 — BLOCKER (wrong-Read, 사용자 실물 배치): 앵커가 깨지면(0→O, `/` 탈락, 괄호 오인식) 행 꼬리가 같은 이유로 빠진다
- 위치: `:41` (`doseAnchor`는 `\([0-9]…/[0-9]`만 받는다), `:162`.
- 원인: 앵커가 인식되지 않으면 `anchorOpen`이 켜지지 않는다. 꼬리 `1ㅣ7`은 Z1과 같은 이유로 혼동 목록을 통과하지 못한다.
- 입력: **A02b(실물 배치)**, A02, A03, A04, A06, A07, A08, A10.
- 그럴듯함: X19(`[O.1g/l정] 1 l 7`)와 같은 두 오류 조합이다. 3차 리뷰는 이를 High로 보고 T61로 고정했다. 이번 후보는 `l` 한 글자만 막았다.

### 검증한 수정안 (Z1·Z2 공통, 스크래치에서 확인)
고정 문자 목록 대신 칸 모양을 본다. 줄의 마지막 한글 음절 또는 `)`·`}` 뒤 꼬리를 잘라낸다. 그 꼬리에서 천 단위 쉼표(`,ddd`)를 지운 뒤, 1–3자리 숫자 덩어리가 2개 이상이고 4자리 이상 덩어리가 없으면 깨진 행으로 본다. 쪽 표기 `^d{1,2}/d{1,2}$`는 제외한다.
```kotlin
private val lastWordOrParen = Regex("[가-힣)}]")
private val thousands = Regex("(?<=[0-9]),(?=[0-9]{3}(?![0-9]))")
private val pageMark = Regex("^[0-9]{1,2}/[0-9]{1,2}$")
private fun brokenCells(line: String): Boolean {
    val k = lastWordOrParen.findAll(line).lastOrNull()?.range?.first ?: -1
    val suf = thousands.replace(line.substring(k + 1), "")
    if (pageMark.matches(suf)) return false
    val runs = Regex("[0-9]+").findAll(suf).map { it.value.length }.toList()
    return runs.size >= 2 && runs.all { it <= 3 }
}
// else 분기: if (brokenCells(line)) trusted = false
```
- 이 규칙은 TAIL의 `17,640`·`5,200`(덩어리 1개), 사업자번호·날짜·전화(4자리 이상 덩어리), 쪽 표기 `1/2`(T69)·`- 1 -`(T70), 설명 `1일최대2정`(음절 뒤 꼬리 없음)을 그대로 둔다.
- 결과: 후보의 pill 시험 44건(T01–T70, TN01–TN09, 변형 포함)이 통과했고, 위 Z·A·Y 사례는 모두 NotRead가 됐다.
- fixture: Z01·Z16·Z03·Z04·A02b·A03·A06을 NotRead 기대로 추가하면, 수정이 빠졌을 때 시험이 실패한다.

### Z3 — Medium (wrong-Read, 기울어진 사진 + 앵커 깨짐): 머리글 앞 행 검사가 정확한 앵커와 `^N N N$`만 본다
- 위치: `:67`.
- 입력: B01–B04. 머리글 위로 올라간 첫 행의 앵커가 깨졌거나(`O`, `{`, `/` 탈락) 끝에 잡음이 붙은 경우다.
- 판단: G3 자체가 Medium(드문 y 정렬)이었고, 여기에 OCR 오류가 하나 더 필요하다. 그래서 BLOCKER로 보지 않는다. 다만 수정 비용이 작다.
- 수정(스크래치 확인): 머리글 앞 줄에 `(^|[^0-9 ])N N N(?![0-9])`이 어디든 있거나 `brokenCells`이면 불신한다. HEAD(전화·날짜)는 걸리지 않았다.

### Z4 — Low (wrong-Read, 세 오류 동시): 합쳐진 두 행에서 앞 행이 붙고 뒤 앵커도 깨짐
- 위치: `:136`. 꼬리 앞 공백·앵커 개수만 본다.
- 입력: M03, M04.
- 수정(스크래치 확인): 꼬리 앞부분에 `\)[^()]*[0-9][^()]*\(`(앞 괄호 뒤 숫자 다음 새 괄호)가 있으면 불신한다.

### Z5 — Low (인식률): 실물 배치의 반 알 행이 표 전체를 NotRead로 만든다
- R3 `10mg [10mg/1정] 0.5 3 7`, R4 `½ 3 7` → Reject. 안전한 쪽이지만, 고령 다약제 봉투에서 반 알은 흔하다.
- 투약량은 읽지 않으므로 `)` 바로 뒤 첫 토큰에 한해 `0.5`·`1/2`·`½`를 허용하는 방안을 Basic QA 측정 뒤 검토할 수 있다. 이번 판정에는 영향이 없다.

## (3) 실물 배치 T50과 개인정보

| 항목 | 결과 | 근거 |
|---|---|---|
| T50 Read(2)/Read(7) | DONE | fixture가 통과하고, 프로브 R1도 Read(2)/Read(7)이다. 수정안을 적용해도 같다 |
| fixture 개인정보 | DONE | 새 줄은 `홍○○`, `○○약국`, `000-0000-0000`, 모양만 같은 `123-45-67890`·`17,640`·`5,200`, 주소 `○○시 ○○로`, 처방 코드 모양 `641900040`뿐이다. 약품명은 `ALLOWED_DRUG_NAMES`에 있고 `FixtureHygieneTest`(T01–T70·TN01–TN09 id 검사 포함)가 통과한다. 실명·실제 번호·사진 원문은 없다 |
| 저장 범위 | DONE | 표 경로는 횟수·일수만 내보낸다. evidence는 `투약표 횟수N/일수N`이고, 투약량·약품명은 쓰지 않는다 |
| PillEnvelopeParser hook | OK | 6줄이고 후보만 더한다. 판정은 aggregate가 한다 |

## 분류 요약

| 분류 | 항목 |
|---|---|
| **BLOCKER** | Z1(앵커 없는 숫자 줄 + `ㅣ`·기타 글자), Z2(실물 배치 앵커 깨짐 + `ㅣ`, X19의 연장) |
| 비차단, 고칠 것 | Z3 Medium, Z4 Low |
| 인식률 | Z5 Low, N4(표 뒤 숫자 줄) |
| 문서화된 text-only 한계(수용) | 한 자리 숫자 오인식·탈락, 한 행 전체 탈락(A13·A14·L06 포함: 숫자 칸이 통째로 안 읽히면 텍스트로는 행이 빠진 것과 구분할 수 없음), 단위 붙은 행 서식(U03·X03e), 4열 빈 칸(X13e), 기울어진 사진의 줄 묶음 |

## 잔여 위험
- A13·A14·L06은 "한 행 전체가 OCR에서 빠짐" 한계와 같은 부류다. 근본 대책은 bounding box다. 값싼 보완으로는 표 영역에서 행 수와 약품명·앵커 모양 줄 수를 비교하는 방법이 있다. 다만 약품명 인식도 불안정하므로 결정은 담당자가 한다.
- 수정안은 스크래치 복사본에서 pill 시험으로만 확인했다. 실제 수정은 Implementation이 하고, 그 후보는 Code Review부터 다시 거친다.
- 실제 사진으로 한 end-to-end 확인이 없다. QA 사진 세트에는 한국어 OCR이 `ㅣ`를 내는 사례(칸선 있는 표, 하루 1회 약)를 넣는다.
- 전체 JVM·iosX64 시험은 이번 리뷰에서 다시 돌리지 않았다.
