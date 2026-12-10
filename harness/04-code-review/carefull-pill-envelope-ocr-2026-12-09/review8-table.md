# Code Review (8차): 인쇄된 투약표 파서, 수정 라운드 7 후보

Task / Stage: carefull-pill-envelope-ocr-2026-12-09 / Code Review (투약표, 수정 라운드 7)
- 후보: branch `impl-ocr-table`, commit `a38ef1c`, worktree `carefull-impl-table`
- 비교 기준: `d8e6b6f`
- worktree 상태: 리뷰 전후 모두 깨끗했다(`git status --short` 0줄).

리뷰어: Claude Opus 5.5. 새 컨텍스트에서 읽기 전용으로 검토했다. 구현과 이전 리뷰에는 참여하지 않았다. 같은 제공자 계열의 검토라는 한계가 있다.

읽은 것: `review7-table.md`, `table-report.md`(라운드 7·Text-only limits), `PrintedDosingTable.kt` 전체, `TextNormalizer.kt`, `PillEnvelopeParser.kt`(logicalLines·UNIT_STARTS), `ReadingOrder.kt`(adapter가 상자를 공백 하나로 잇는다), `TableFixtures.kt`(T50, T140–T158), `FixtureHygieneTest.kt`, `git diff 23fcdd9 a38ef1c`.

## 판정: PASS (BLOCKER 없음)

7차 U·MG·R 수정은 코드에 들어가 있고 프로브로도 막힌다. 새 wrong-Read는 모두 OCR 오류 둘 이상(그중 하나는 흔하지 않은 것)이나 세 가지 이상의 우연이 겹쳐야 한다. 가장 가까운 것은 A(High, 경계 사례)다. 수정이 작고 스크래치에서 검증됐으므로 다음 라운드에 같이 고치기를 권한다.

## 검증

### 후보 worktree 시험
- 명령: `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:testDebugUnitTest --tests '*pill*'`
- 잠금: `/private/tmp/carefull-sim.lock`을 잡고 같은 명령의 `trap`으로 해제했다.
- 결과: **44건 통과, 실패 0**(BUILD SUCCESSFUL, 2026-12-10 22:54 KST). 결과 XML 7개의 timestamp가 13:54Z(22:54 KST)라 새로 실행된 것이다.
- 로그: `/private/tmp/claude-501/s/808950803237/scratchpad/cand8-test.log`
- 실행 뒤 잠금 해제와 worktree 0줄을 확인했다.

### 7차 수정 확인 (코드)
| finding | 위치 | 확인 |
|---|---|---|
| U | `PrintedDosingTable.kt:103–104` | (c) 단위 허용은 덩어리 바로 왼쪽이 줄 처음·공백·`(`·`/`·`-`·`.`·`,`일 때만. `ㅣㅣ7매식후`·`ㅣㅣ7정제`(C04)·`ㅣㅣ7%`(C10)는 NotRead |
| MG | `:204` | triple 분기의 꼬리 앞 접두부에 `strayNumber` 적용. 실물 접두 `10mg`은 단위로 설명되어 T50 유지 |
| R | `:112`, `:132` | 머리글 앞 검사에 `jamoDigit` `[ㄱ-ㆎIl|!½][0-9]` 추가 |
| fixture | `TableFixtures.kt` T140–T158 | U02·U03·U08·U12·U20·U21·U23·J01·MG01·MG04·R01–R03 NotRead, V05–V08·V13·V14 Read. `EnvelopeFixtureTest`·`FixtureHygieneTest`에 등록(T14..158) |

### T50과 fixture 개인정보
- T50(실물 4약 배치)은 후보 시험과 프로브 V00 모두 **Read(2)/Read(7)**.
- fixture 개인정보: 새 줄은 약국 `○○약국 ☎ 00)000-0000`, 환자 `홍○○`, 약품명 `테스트정·예시캡슐·가상현탁액·샘플서방정`(합성), 사업자번호 `123-45-67890`(합성). 실명·실전화 없음. `FixtureHygieneTest`(전화 마스킹·기관명 ○·합성 약품명) 통과.

### 프로브
- 위치: 스크래치 복사본 `/private/tmp/claude-501/s/808950803237/scratchpad/rr8`(`.git`·build 제외)
- 시험 파일: `rr8/composeApp/src/androidUnitTest/kotlin/carefull/domain/pill/PillReview8ProbeTest.kt`
- 사례: 새로 만든 72건(A 4자리 허용, B 한글 왼쪽, C 경계+단위, D 머리글 앞, E 머리글 흡수, F 줄 결합, G 숫자 줄 조립, H triple 경로, K 기타, V 과잉 불신)
- 후보 결과: `/private/tmp/claude-501/s/808950803237/scratchpad/probe8-cand.txt`
- 수정안 결과: `/private/tmp/claude-501/s/808950803237/scratchpad/probe8-fix.txt`

배치 표기: last = 실물 T50 배치의 넷째 행만 바꿈, nd2 = 설명 줄 없는 2약 배치의 둘째 행, AL = 앵커 없는 배치 `H, 이름, <행>, 이름, 1 2 7`, pre = 행이 분할 머리글 위로 올라감. 바꾼 행의 실제 횟수는 1이다(일수는 사례대로). 따라서 Read(2)/Read(7)은 틀린 값이다.

| id | 입력 | 후보 | 수정안 |
|---|---|---|---|
| **A01** | last `[O.1g/1정] 1130`(`1 1 30`, 칸 공백 탈락) | **Read(2)/Read(7)** | NotRead |
| A02 / A05 | last `[O.1g/1정] 1114` / `1190` | Read(2)/Read(7) | NotRead |
| A06 | nd2 `[O.1g/1정] 1128` | Read(2)/Read(7) | NotRead |
| A09 | last `[O.1g/1정] 1130 매식후30분` | Read(2)/Read(7) | NotRead |
| F01 | last `[O.1g/1정] 1114` 다음 줄 `분쇄하지 마세요` | Read(2)/Read(7) | NotRead |
| A07 | AL `1130` | Read(2)/Read(7) | Read(2)/Read(7) |
| A12 | pre `[O.1g/1정] 1130` | Read(2)/Read(7) | Read(2)/Read(7) |
| D01 / D04 / D06 | pre `[O.1g/1정] i i 7 매식후` / `¡ ¡ 7` / `j j 7` | Read(2)/Read(7) | NotRead |
| D05 | pre `i i 7 식후30분` | Read(2)/Read(7) | NotRead |
| D02 | pre `[O.1g/1정] ㅣ / 7 매식후` | Read(2)/Read(7) | Read(2)/Read(7) |
| B01 | last `[O.1g/1정] ㅣ 이 7` | Read(2)/Read(7) | 같음 |
| B02 | last `[O.1g/1정 7`(`]`와 두 칸 탈락) | Read(2)/Read(7) | 같음 |
| C01 / C02 / C03 / C05 / C09 | last `[O.1g/1정] ㅣ X 7 매식후`, X = `/` `-` `.` `,` `(` | Read(2)/Read(7) | 같음 |
| C06 / C07 / C08 | AL `1/1/7 매식후`, `1.1.7 매식후`, `1 / 7` | Read(2)/Read(7) | 같음 |
| C12 / G02 | 앵커 깨진 행이 두 줄로 나뉨(`[O.1g/1정]` / `1/1/7 매식후`, `[O.1g/1정] ㅣ ㅣ` / `7 매식후`) | Read(2)/Read(7) | 같음 |
| E01 | 설명 줄 `1회 투약량을 지키고` / 깨진 행 / `횟수와 일수를 지키세요`가 머리글 창을 만듦 | Read(2)/Read(7) | 같음 |
| E02 | 분할 머리글 사이 `[O.1g/1정] i i 7`(R05 변형) | Read(2)/Read(7) | 같음 |
| K04 | last `[O.1g/1정] ㅣ ㅣ 7-2026` | Read(2)/Read(7) | 같음 |

**막힌 사례(후보 그대로 NotRead 또는 정상 Conflict)**: A03(가운데 행, MAX_GAP), A04(앵커 정상 → anchorOpen), A08, A10, A11, A13–A15, B03–B05, C04, C10, C11, C13(앵커 정상 분리), D03, D07, D08, F02, F03, G01, H01–H04, K01–K03, K05–K07. H05·H06(`[O.1g/1정] 1 1 7` 정상 숫자)은 Conflict[2,1]로 맞다. G03(숫자 줄 셋, 약 하나)은 Read(1)로 맞다.

구조 메모: 앵커 `[0.1g/1정]`가 온전하면 행을 못 만든 앵커 줄은 `anchorOpen`(`:194`, `:244`)으로 **항상** 불신된다. 그래서 실물 배치의 모든 새 wrong-Read는 앵커가 먼저 깨져야 한다(대개 `0`→`O`). `strayNumber`는 그 다음 방어선이다.

## Findings

### A — High (경계 사례, 다음 라운드에 수정 권장): 4자리 허용 (a)가 칸 공백이 사라진 행을 설명함

**위치**: `PrintedDosingTable.kt:96` `if (digitRun.findAll(m.value).any { it.value.length >= 4 }) continue`

**원인**: 행 `1 1 30`의 칸 공백이 사라지면 `)1130`이 된다. 이 덩어리는 4자리라 금액·번호로 설명된다. 앵커가 `O`로 깨져 있으면 `anchorOpen`도 켜지지 않는다. 그래서 행이 gap으로 조용히 빠지고 나머지 행이 Read(2)/Read(7)을 만든다.

**그럴듯함**
- 필요한 것: `0`→`O`(매우 흔함) + 한 OCR 상자 안에서 세 칸 사이 공백이 모두 사라짐.
- 일수 두 자리(14·28·30·90)는 고령 만성질환 처방에서 기본값이라 추가 조건이 아니다.
- 공백 탈락은 흔하지 않다. adapter(`ReadingOrder.kt`)는 상자 사이를 공백으로 잇는다. 그래서 엔진이 세 칸을 한 상자로 묶고 그 안의 공백까지 버려야 한다.
- 7차 U20(`(O.1g/1정)117매식후30분`)과 같은 오류 부류이고, 이전 라운드는 그것을 NotRead fixture(T144)로 넣었다.
- 판단: 흔한 오류 하나 + 덜 흔한 오류 하나라 BLOCKER 기준(오류 하나, 또는 매우 흔한 오류 둘)에는 못 미친다. 그래서 High로 둔다.

**최소 수정안 (스크래치 검증)**: 구분자 없는 숫자만의 덩어리가 `)`·`}`·자모·`I l | ! i j ¡ ½` 바로 뒤에 붙어 있으면 (a)로 설명하지 않는다.
```kotlin
val lc0 = if (m.range.first == 0) null else line[m.range.first - 1]
val bareGlued = m.value.all { it in '0'..'9' } && lc0 != null &&
    (lc0 in ")}" || lc0 in 'ㄱ'..'ㆎ' || lc0 in "Il|!ij¡½")
if (!bareGlued && digitRun.findAll(m.value).any { it.value.length >= 4 }) continue
```
- 막히는 것: A01·A02·A05·A06·A09·F01.
- 비용: `(본인부담)5,200`(V21)이 표 뒤에 있으면 NotRead가 된다(안전 쪽 과잉 불신). V00·V05·V07·V13·V17–V20은 그대로 Read다.
- 남는 것: A07(앵커 없는 배치, 줄 처음)과 A12(머리글 위). 각각 우연이 하나 더 필요하므로 잔여로 둔다.

### R2 — Medium: 머리글 앞 `jamoDigit` 문자 집합에 `i`·`j`·`¡`가 없음

**위치**: `:112`

**원인**: 7차 R 수정은 혼동 문자를 열거했다. `1`→`i`(7차 U14에서 본문 쪽은 이미 다룸)·`j`·`¡`는 빠졌다. 그래서 R01–R02의 `i` 변형(D01·D05)이 다시 Read(2)/Read(7)이 된다.

**등급**: R과 같은 부류다(기울기로 행이 머리글 위로 올라감 + 깨진 행). 여기에 `ㅣ`보다 드문 `i`가 겹쳐야 하므로 Medium으로 둔다.

**수정안 (검증)**: `Regex("[\\u3131-\\u318EIl|!½ij¡][0-9]")`. V13·V20(약국 줄 `TEL 00)0000-0000`)은 계속 Read다.

### 잔여 / text-only (Text-only limits에 추가 권장, BLOCKER 아님)
- **B01** `ㅣ 이 7`: 음절 오인식. L02·Q4와 같은 부류다.
- **B02** `[O.1g/1정 7`: `]`와 두 칸이 함께 탈락한 경우다. 칸 탈락 부류이며 오류 셋이 필요하다.
- **C01–C05·C09**: `1`이 `/`·`-`·`.`·`,`·`(`로 읽혀야 한다. 여기에 `O`·`ㅣ`·단위 음절로 시작하는 문구가 겹쳐 우연이 넷이다.
  - 선택 보완(미검증): (c)의 `/ - . ,` 경계는 그 앞 글자가 라틴 문자나 숫자일 때만 인정한다. `O.1g`, `g/1정`은 유지되고 `ㅣ/7`은 막힌다.
- **C06–C08, A07**: 앵커 없는 배치 + 줄 처음. C08은 5차 Q3과 같다(쪽 표기 `1/7`).
- **C12·G02**: 앵커가 깨진 행이 두 줄로 나뉜다. 둘째 줄이 `7매식후`처럼 줄 처음에서 시작하므로 7차의 "`7매식후` 줄 처음" 잔여와 같은 부류다. 우연이 넷이다.
- **E01**: 설명 문구 세 줄이 우연히 `투약량→횟수→일수` 머리글 창을 만들고 그 사이에 깨진 행이 끼는 경우다. 머리글 창 안의 줄은 검사되지 않는다. R05(E02)와 같은 부류다.
  - 선택 보완: 머리글 창 줄에 숫자가 있으면(`1회` 같은 머리글 고정 토큰 제외) 머리글로 보지 않는다.
- **K04** `ㅣㅣ7-2026`: 그럴듯하지 않다.
- **A12**: 머리글 위 + `O` + 공백 탈락. 우연이 셋이다.

### 과잉 불신 (인식률, 안전 쪽)
- 7차와 같다: `TEL 02)123-4567`(표 뒤, V01)은 NotRead다. A 수정을 넣으면 `(본인부담)5,200`도 NotRead가 된다.
- Basic QA 실물 사진에서 비율을 세어 볼 것을 권한다.

## 분류 요약
| 분류 | 항목 |
|---|---|
| BLOCKER | 없음 |
| High | A(4자리 허용이 공백 탈락 행 `)1130`을 설명. 경계 사례) |
| Medium | R2(머리글 앞 `i`·`j`·`¡`) |
| 잔여 / text-only | B01, B02, C01–C09, C12, G02, E01, E02(R05), K04, A07, A12 |
| 인식률 | V01, V21(수정 시) |

## 권고
1. PASS. 다음 단계로 진행할 수 있다.
2. 다음 수정 기회(또는 Basic QA 전 작은 라운드)에 A·R2 수정안을 넣는다. 그때 fixture를 추가한다.
   - NotRead 기대: A01·A02·A06·A09·F01·D01·D05
   - Read 기대: V17·V19·V20
   - 수정 후보는 규칙대로 Code Review부터 다시 거친다.
3. Text-only limits에 위 잔여를 추가한다. 근본 해결은 여전히 bounding box로 칸 단위로 읽는 것이다.

## 수정안 스크래치 검증
- 적용: A·R2 두 수정(`/private/tmp/claude-501/s/808950803237/scratchpad/pdt8.diff`, 전문 `pdt8-patched.kt`)
- pill 시험: **45건 통과**(pill 44 + 프로브 1, 실패 0). T01–T158은 모두 그대로이고 T50은 Read(2)/Read(7)이다.
- 로그: `/private/tmp/claude-501/s/808950803237/scratchpad/probe8-fix.log`

## 잔여 위험
- 화이트리스트 각 항목((a) 4자리, (b) 한글 왼쪽, (c) 단위, (d) 쪽 표기)이 행 하나를 설명할 수 있는 통로다. 이번 라운드도 (a) 통로가 열려 있었다. 문맥 조건을 붙일수록 남는 경로는 줄지만 0이 되지는 않는다.
- 실제 사진 end-to-end 확인이 없다. 앵커 `0`→`O` 빈도와 칸 공백 탈락 빈도는 QA 사진에서 측정해야 A의 실제 등급이 정해진다.
- 전체 JVM·iosX64 시험은 이번 리뷰에서 다시 돌리지 않았다.
