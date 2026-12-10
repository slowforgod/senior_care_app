# Code Review (5차) — 인쇄된 투약표 파서, 수정 라운드 4 후보

Task / Stage: carefull-pill-envelope-ocr-2026-12-09 / Code Review (투약표, 수정 라운드 4)
후보: branch `impl-ocr-table` commit `5ab94eb`, worktree `carefull-impl-table`, 비교 기준 `d8e6b6f`. 리뷰 전후 worktree는 깨끗했다(`git status --short` 0줄).
리뷰어: Claude Opus 5.5. 새 컨텍스트에서 읽기 전용으로 검토했다. 구현과 이전 리뷰에는 참여하지 않았다. 같은 제공자 계열의 검토라는 한계가 있다.
읽은 것: `review4-table.md`(Z1–Z5), `table-report.md`(라운드 4, Text-only limits), `PrintedDosingTable.kt` 전체, `PillEnvelopeParser.kt`(parse·logicalLines·aggregate), `TextNormalizer.kt`, `TableFixtures.kt`(T50, T71–T97).

## 판정: NEEDS_CHANGES (BLOCKER 2건)

4차의 Z1·Z2는 코드에 반영됐고 fixture T71–T97로 고정됐다. Z3(머리글 앞 `preRow`·`brokenCells`)와 Z4(`mergedPrefix`)도 반영됐다. T50 실물 배치는 Read(2)/Read(7)이다.

남은 문제는 `brokenCells`의 두 가정이다. 첫째, 깨진 행에는 숫자 덩어리가 둘 이상 남는다고 가정한다. 둘째, 꼬리를 **마지막** 한글 음절 뒤에서 자른다. `garbledRow` 문자 목록에는 여전히 `ㅣ`가 없다. 그래서 아래 두 부류가 정상 행을 일반 줄(gap)로 조용히 빼고, 나머지 약의 횟수가 Read된다.

- **Q1** 숫자 덩어리가 하나만 남는 깨진 행: `ㅣ ㅣ 7`, `ㅣ 3 ㄱ`, `1 ㅣ ㄱ`, `i i 7`
- **Q2** 깨진 행 뒤에 한글이 붙은 줄: `1 ㅣ 7 식후30분`, 기울어 합쳐진 다음 약 이름, 영수증 문구

둘 다 사용자 실물 배치(T50형 4약)에서 wrong-Read가 재현된다.

## 검증 방법

- **후보 worktree**: `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:testDebugUnitTest --tests '*pill*'`를 1회 실행했다. `/private/tmp/carefull-sim.lock`을 잡고 같은 명령의 `trap`으로 해제했다.
  - 결과: **44건 통과, 실패·오류·건너뜀 0** (2026-12-10 19:15 KST).
  - 내역: EnvelopeFixture 14, PrintedDosingTable 7, TextNormalizer 7, SlotSuggester 7, FixtureHygiene 4, PillAlarmMapping 3, DrugNameRedaction 2.
  - 로그: `scratchpad/cand5-test.log`. 실행 뒤 잠금 해제와 worktree 0줄을 확인했다.
- **프로브**: 스크래치 복사본 `scratchpad/rr5`(`.git`·build 제외)의 `androidUnitTest/.../PillReview5ProbeTest.kt`에서만 실행했다. 사례 77건은 새로 만들었다.
  - 이전 Z·A·X 입력을 다시 돌린 것이 아니다. 한 칸만 남는 깨진 행, 자모 `ㄱ`(7), 깨진 행 뒤에 붙은 한글(식후30분·`[식후]`·다음 약 이름·영수증), 쪽 표기 모양 `1/7`, 음절 오인식, 실물 4약 배치의 마지막 행과 설명 줄 없는 행을 넣었다.
  - 과잉 불신 점검으로 공백 추가, 행 줄의 `식후30분`, 설명 2·4줄, 영수증 패널(앞·사이·뒤·값 열), 금액 오인식, 보관 온도, 복합제 함량, 시각, 2자리 연도, 쪽 표기, 전화, 손글씨 표시도 넣었다.
  - 후보 그대로: `/private/tmp/claude-501/s/808950803237/scratchpad/probe5-out1.txt`
  - 수정안(`// PROBE-R5`) 적용: `/private/tmp/claude-501/s/808950803237/scratchpad/probe5-out2.txt`. 같은 실행에서 pill 시험 44건과 프로브 1건, 모두 45건이 통과했다(`scratchpad/probe5-test2.log`). 수정안 전문은 `scratchpad/pdt-patched.kt`에 있다.
- 전체 `testDebugUnitTest`와 `iosX64Test`는 다시 돌리지 않았다.

## (1) 이전 finding 반영 (`PrintedDosingTable.kt` @5ab94eb)

| finding | 결과 | 근거 |
|---|---|---|
| Z1 앵커 없는 숫자 줄 + 목록 밖 글자 | DONE (2개 덩어리 한정) | `brokenCells`(`:57`, `:180`). T71–T83 통과. 숫자 덩어리가 하나만 남는 변형은 아래 Q1 |
| Z2 앵커 깨짐 + `ㅣ` | DONE (2개 덩어리 한정) | 같은 규칙. T84–T91 통과. 꼬리에 한글이 붙는 변형은 아래 Q2 |
| Z3 머리글 앞 깨진 행 | DONE | `:83` `preRow`·`brokenCells`. T92–T95 통과. 남은 변형 B01은 Low(아래 Q5) |
| Z4 합쳐진 두 행, 앞 행 붙음 | DONE | `mergedPrefix`(`:65`, `:153`). T96·T97 통과 |
| Z5 반 알 행 | 미변경(인식률, 담당자 판단) | — |

## (2) 새 프로브 — wrong-Read (후보 그대로)

배치 표기:
- `AL` = 앵커 없는 숫자 줄 배치 `H, 테스트정…, <행>, 예시캡슐, 1 2 7`
- `T50last` = 실물 배치(HEAD + 분할 머리글 + 4약 + 설명 줄 + TAIL)에서 넷째 약의 행만 바꿈

모든 사례에서 바꾼 행의 실제 횟수는 2가 아니다. 후보가 Read(2)를 내면 틀린 값이다.

| id | 입력 | 후보 | 수정안 |
|---|---|---|---|
| J01 / J12 | AL `ㅣ ㅣ 7` (실제 `1 1 7`, 깨진 행 가운데 / 마지막) | **Read(2)/Read(7)** | NotRead |
| J02 | AL `ㅣ ㅣ 14` | **Read(2)/Read(7)** | NotRead |
| J06 / J09 | AL `i i 7` / `ㅣㅣ7` | **Read(2)/Read(7)** | NotRead |
| J07 | AL `ㅣ 3 ㄱ` (1→ㅣ, 7→ㄱ) | **Read(2)/Read(7)** | NotRead |
| J13 | AL `1 ㅣ ㄱ` | **Read(2)/Read(7)** | NotRead |
| **R02** | **T50last `[2.5mg/ㅣ정] ㅣ ㅣ 7`** (한 가지 오인식 1→ㅣ가 줄 전체에 반복) | **Read(2)/Read(7)** | NotRead |
| R01 / R06 | T50last `[O.1g/1정] ㅣ ㅣ 7` / `[O.1g/1정] ㅣ 3 ㄱ` | **Read(2)/Read(7)** | NotRead |
| R09 | 실물 배치 둘째 약(설명 줄 없음) `[O.1g/1정] ㅣ ㅣ 7` | **Read(2)/Read(7)** | NotRead |
| R11 | T50last `ㅣ ㅣ 7` (앵커가 통째로 안 읽힘) | **Read(2)/Read(7)** | NotRead |
| T01 / T12 | AL `1 ㅣ 7 식후30분` / `1 ㅣ 7 식후` | **Read(2)/Read(7)** | NotRead |
| T05 | AL `1 ㅣ 7 예시캡슐` (다음 약 이름이 기울어 합쳐짐) | **Read(2)/Read(7)** | NotRead |
| T11 | AL `1 ㅣ 7 약제비총액 17,640` (영수증이 오른쪽에 합쳐짐) | **Read(2)/Read(7)** | NotRead |
| T15 / T17 | AL `1 - 7 식후` / `1ㅣ7 아침,저녁` | **Read(2)/Read(7)** | NotRead |
| **T18** | **실물 배치 마지막 행 `[O.1g/1정] 1 ㅣ 7 식후30분`** | **Read(2)/Read(7)** | NotRead |
| R08 | T50last `{2.5mg/1정} 1 - 7 식후` | **Read(2)/Read(7)** | NotRead |
| S01 / S04 / R05 | AL `1 / 7`, `13/7`, T50last `[O.1g/1정] 1 / 7` (쪽 표기 예외 `^d{1,2}/d{1,2}$`) | **Read(2)/Read(7)** | 그대로(Q3) |
| T09 / R07 | 가운데 칸이 한글 음절 `1 이 7` | **Read(2)/Read(7)** | 그대로(Q4) |
| B01 | 머리글 앞 `[O.1g/1정] 1 ㅣ 7 식후` | **Read(2)/Read(7)** | 그대로(Q5) |

안전(후보 그대로 NotRead 또는 Conflict):
- J03–J05·J08·J10·J11
- S02·S03·S05
- T02–T04·T06–T08·T10·T13·T14·T16·T19
- R03·R04·R10·R12
- O23(Conflict[2,3])

참고: J03·J08·T02 같은 실물 배치 **가운데** 행이 안전한 것은 우연에 가깝다. 깨진 행이 gap이 되면서 이름과 설명 줄이 합쳐 gap이 5를 넘는다. 그러면 `ended`가 켜지고, 다음 행에서 표 전체를 불신한다. 설명 줄이 없거나(R09) 깨진 행이 마지막이면(R01·R02·T18) 이 보호가 없다.

## Findings

### Q1 — BLOCKER (wrong-Read, 실물 배치 포함): 숫자 덩어리가 하나만 남는 깨진 행이 조용히 빠진다
- 위치: `PrintedDosingTable.kt:45` (`garbledRow` 문자 집합에 `ㅣ`·`i`·`ㄱ`이 없다), `:62` (`brokenCells`는 `runs.size >= 2`일 때만 깨진 행으로 본다).
- 원인: `1 1 7`의 두 `1`이 모두 `ㅣ`로 읽히면 compact 결과는 `ㅣㅣ7`이 된다. 이 줄은 공백이 없고, 숫자 덩어리가 하나이며, `garbledRow` 문자 목록에도 맞지 않는다. 그래서 gap으로 처리된다.
  - T57 `I I 7`은 `I`가 목록에 있어 막히지만, 자모 `ㅣ`는 빠져 있다.
  - 4차 리뷰가 가장 그럴듯한 혼동으로 꼽은 글자가 `ㅣ`다. `TextNormalizer.prefixLetter`도 `ㅣ`를 1의 오인식으로 교정한다.
- 그럴듯함:
  - 하루 1회 약(`1 1 7`)은 고혈압 처방에서 가장 흔하다. 같은 글꼴의 같은 글자는 같은 줄에서 같은 방식으로 틀리기 쉽다.
  - R02는 오인식 하나(1→ㅣ)가 줄 전체에 반복된 경우다. 앵커의 `/1정`도 `/ㅣ정`이 되면서 `doseAnchor`가 깨지므로, 열린 앵커 보호도 작동하지 않는다.
  - `7`→`ㄱ`도 한국어 OCR의 대표적인 혼동이다(J07·R06).
- 영향: 하루 1회 약이 빠지고 다른 약의 2회가 Read된다. Confirm 화면에 틀린 횟수가 미리 채워진다.

### Q2 — BLOCKER (wrong-Read, 실물 배치 포함): 깨진 행 뒤에 한글이 붙으면 `brokenCells`가 꼬리를 보지 못한다
- 위치: `:58` (`syllable.findAll(line).lastOrNull()`, 즉 **마지막** 음절 뒤만 본다).
- 원인: `1ㅣ7식후30분`, `1ㅣ7예시캡슐`, `1-7식후`, `1ㅣ7약제비총액17,640`에서는 마지막 음절 뒤 꼬리가 비었거나 숫자 덩어리 하나(`17640`)다. 줄에 공백도 없어 gap으로 처리된다.
  - 앵커가 맞으면 `anchorOpen`이 막는다(T03).
  - 앵커가 깨지면(T18·R08) 또는 앵커 없는 서식이면(T01·T05·T11·T12·T15·T17) 막지 못한다.
- 그럴듯함: 요청된 사례 그대로다. 행 줄 오른쪽에 `식후30분`·복용법 문구가 있는 경우, 기울어진 사진에서 줄이 합쳐진 경우, 영수증 패널이 붙은 경우다. 앵커 없는 서식에서는 혼동 글자 하나(`ㅣ`)만 있어도 된다.

### 검증한 수정안 (Q1·Q2 공통, 스크래치에서 확인)
`)` 뒤 구간을 본다. `)`가 없으면 줄 전체를 본다. 그 구간에서 **첫** 한글 음절 앞부분의 숫자 덩어리를 센다.
- 1–3자리 덩어리가 둘 이상이면 깨진 행이다.
- 덩어리가 하나여도 구간에 한글 음절이 전혀 없으면 깨진 행이다.
- 쪽 표기 `1/2`와 `- 1 -`, 4자리 이상 덩어리는 제외한다.

이 규칙은 `brokenCells`·`garbledRow`와 함께 둔다.
```kotlin
private val hangul = Regex("[가-힣]")
private val dashPage = Regex("^-?[0-9]{1,3}-?$")
private fun leadCells(line: String): Boolean {
    val seg = line.substringAfterLast(')')
    val h = hangul.find(seg)?.range?.first
    val lead = thousands.replace(seg.substring(0, h ?: seg.length), "")
    if (pageMark.matches(lead) || dashPage.matches(lead)) return false
    val runs = Regex("[0-9]+").findAll(lead).map { it.value.length }.toList()
    if (runs.isEmpty() || runs.any { it > 3 }) return false
    return runs.size >= 2 || h == null
}
// else 분기: if (leadCells(line)) trusted = false
```
- 결과: pill 시험 44건(T01–T97, TN, 변형 포함)이 그대로 통과했다. Q1·Q2 사례는 모두 NotRead가 됐다.
- 과잉 불신 점검: O01–O23의 결과는 후보와 수정안이 같다. T50형 Read(2)/Read(7)도 유지된다.
- fixture 제안: J01·J07·R02·R11·T01·T05·T18·R08을 NotRead 기대로 추가한다.

### Q3 — Medium (wrong-Read, 1→`/`): 쪽 표기 예외가 표 안의 `1 / 7` 행도 통과시킨다
- 위치: `:56`, `:60`.
- 입력: S01·S04·R05. `1 / 7`은 텍스트만으로는 쪽 표기 `1/7`과 같다.
- 판단: 숫자 `1`이 `/`로 읽히는 오류가 필요하다. 기울어진 1이나 칸선이 원인일 수 있지만 `ㅣ`보다 드물어 BLOCKER로 보지 않는다.
- 수정 방안(미검증): 쪽 표기 예외를 표 영역의 마지막 줄, 또는 행·앵커가 더는 나오지 않는 뒤쪽 줄에만 적용한다.

### Q4 — Low: 가운데 칸이 한글 음절로 읽힘 (`1 이 7`, T09·R07)
- 숫자가 음절로 바뀌는 오류가 필요하다. 손글씨가 칸 위에 겹친 경우 정도에서 생긴다.
- 음절 기준 자르기를 쓰는 한 텍스트만으로는 설명 줄(`1일2회`)과 구분하기 어렵다. text-only 한계에 가깝다.

### Q5 — Low: 머리글 앞 깨진 행 + 꼬리 한글 (B01)
- G3/Z3 부류에 오류 두 개가 더해진 경우다.
- Q2 수정을 머리글 앞 검사에도 적용하면 함께 막힌다(미검증).

## (3) 실물 배치 과잉 불신 (요청 항목)

모두 안전한 쪽(NotRead)이므로 인식률 문제다. 후보와 수정안의 결과는 같다.

| id | 변형 | 결과 | 비고 |
|---|---|---|---|
| O01·O02 | T50, 공백 추가(`[ 0.1g / 1정 ]   1   2   7`, `10 mg [10 mg/1 정]`) | Read(2)/Read(7) | OK |
| O03b·O21 | `식후30분`·`아침저녁`이 행 **왼쪽**에 있음 | Read | OK |
| O03 | `식후30분`이 행 **오른쪽**에 있음(모든 행) | NotRead | 공백 규칙(`:178`). 문구가 오른쪽에 인쇄되는 서식이면 표 경로가 쓸모없어진다(Medium, QA 측정) |
| O04b | 약마다 설명 2줄 | Read | OK |
| O04 | 첫 약의 설명 4줄(이름 포함 gap 5) | NotRead | `MAX_GAP=4`. "설명 2–4줄" 중 4줄이면 표가 끊긴 것으로 본다(Medium, 인식률) |
| O05·O06·O14·O22 | 영수증 패널이 머리글 앞, 약 사이, 행 앞에 붙음 / `조제일수 7` | Read | OK |
| O07·O07b·O13 | 영수증 금액 오인식 `17.640`·`17,64O` / 값 열 `17,640 5,200` | NotRead | `brokenCells`·공백 규칙 |
| O08 | 설명 `실온보관 1~30℃` | NotRead | 괄호 안(`실온(1~30℃)보관`, O08b)이면 Read |
| O09 | 복합제 이름 `테스트정 5/80mg` | NotRead | 고혈압 복합제(`5/80mg`, `40/5mg`)는 흔하다(Medium, 인식률) |
| O10·O11 | `조제시각 14:30`, `조제일자 26.11.30` | NotRead | 머리글 앞 `brokenCells` |
| O16 | 쪽 표기 `(1/1)` | NotRead | `doseAnchor`가 `(1/1`에 맞아 앵커가 열린 채 끝난다 |
| O18 | 손글씨 `✓`가 행 끝에 붙음 | NotRead | — |

## (4) 개인정보·저장 범위
- 이번 diff(`bd2b29c..5ab94eb`)가 더한 fixture는 T71–T97 입력 모양뿐이다. 새 실명·번호·사진 원문은 없고, `FixtureHygieneTest`가 통과한다.
- 표 경로는 여전히 횟수·일수와 evidence `투약표 횟수N/일수N`만 내보낸다.

## 분류 요약

| 분류 | 항목 |
|---|---|
| **BLOCKER** | Q1(한 덩어리 깨진 행 `ㅣㅣ7`·`ㅣ3ㄱ`, 실물 R02), Q2(깨진 행 + 뒤 한글 `1ㅣ7식후30분`, 실물 T18) |
| 비차단, 고칠 것 | Q3 Medium(`1/7` 쪽 표기 예외) |
| Low / text-only 근접 | Q4(음절 오인식), Q5(머리글 앞 + 꼬리 한글) |
| 인식률 | O03(행 오른쪽 문구), O04(설명 4줄), O09(복합제 함량), O07·O08·O10·O11·O13·O16, Z5(반 알) |
| 문서화된 text-only 한계(수용) | 한 자리 숫자 오인식·탈락, 행 전체 탈락(A13·A14·L06), 단위 붙은 행(U03), 4열 빈 칸, 기울어진 사진의 줄 묶음 |

## 잔여 위험
- 다섯 차례 리뷰 모두 "깨진 행이 gap으로 조용히 빠진다"는 같은 뿌리에서 새 우회가 나왔다.
  - 값싼 일반 보완: 표 영역에서 숫자를 하나라도 포함하는데 행이 아닌 줄은, 한글 문장(음절 비율이 높은 줄)이 아니면 모두 불신한다.
  - 근본 대책은 OCR bounding box를 써서 칸 단위로 읽는 것이다.
- 수정안은 스크래치 복사본에서 pill 시험으로만 확인했다. 실제 수정은 Implementation이 하고, 그 후보는 Code Review부터 다시 거친다.
- 실제 사진 end-to-end 확인이 없다. QA 사진 세트에 하루 1회 약(`1 1 7`)이 있는 칸선 표, 행 오른쪽에 복용법 문구가 있는 서식, 복합제 봉투를 넣을 것을 권한다.
- 전체 JVM·iosX64 시험은 이번 리뷰에서 다시 돌리지 않았다.
