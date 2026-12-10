# Code Review (3차) — 인쇄된 투약표 파서, 수정 라운드 2 후보

Task / Stage: carefull-pill-envelope-ocr-2026-12-09 / Code Review (투약표, 수정 라운드 2)
후보: branch `impl-ocr-table` commit `eab5ada`, worktree `carefull-impl-table`, 비교 기준 `d8e6b6f`. 리뷰 전후 worktree 깨끗함.
리뷰어: Claude Opus 5.5, 새 컨텍스트, 읽기 전용. 구현과 이전 리뷰에 참여하지 않았다. 같은 제공자 계열이 검토했다는 한계가 있다.
읽은 것: `review-table.md`(F1–F5), `rereview-table.md`(N1–N5), `table-report.md`, `PrintedDosingTable.kt` 전체, `PillEnvelopeParser.kt`(6줄 hook, logicalLines, aggregate), `TextNormalizer.kt`, `ReadingOrder.kt`(adapter 줄 조립), `TableFixtures.kt`, `PrintedDosingTableTest.kt`.

## 판정: NEEDS_CHANGES

N1–N3는 코드에서 고쳐졌다. 확인한 입력은 첫 번째 깨진 행, 숫자 뒤 글자, 이름에 붙은 함량 숫자, 처방전 용법 열이다. T50 실물 배치는 Read(2)/Read(7)이다. 그런데 새 적대 입력 네 묶음에서 wrong-Read가 아직 나온다.
- 두 행이 한 줄로 합쳐짐(G1)
- 숫자만 있는 행이 글자·테두리로 붙어 공백이 사라짐(G2)
- 머리글 앞에 행이 옴(G3)
- 머리글 창이 행을 삼킴(G3)

wrong-Read 0 기준에 걸린다. 수정은 줄 네 개 정도다. 스크래치 복사본에서 넣어 보니 기존 pill 시험 44건과 T01–T50이 모두 통과했고 위 사례는 모두 NotRead 또는 Conflict로 바뀌었다.

## 검증 방법

- 후보 worktree: `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:testDebugUnitTest --tests '*pill*'`을 머신 잠금(`/private/tmp/carefull-sim.lock`, 같은 명령의 trap으로 해제) 안에서 1회 실행했다(2026-12-10 18:43 KST). 결과는 **44건 통과, 실패 0, 건너뜀 0**이다. 내역: EnvelopeFixture 14, PrintedDosingTable 7, TextNormalizer 7, SlotSuggester 7, FixtureHygiene 4, PillAlarmMapping 3, DrugNameRedaction 2. 로그는 `scratchpad/cand3-test.log`.
- 프로브는 스크래치 복사본 `scratchpad/rr3`(`.git` 제외)에서만 실행했다. `androidUnitTest/.../PillReview3ProbeTest.kt`가 `PillEnvelopeParser.parse` 결과를 덤프한다.
  - 후보 그대로: `/private/tmp/claude-501/s/808950803237/scratchpad/probe3-out.txt`
  - 아래 수정안 A–D(`// PROBE-*`)를 적용: `/private/tmp/claude-501/s/808950803237/scratchpad/probe3-out2.txt`. 같은 실행에서 pill 시험 44건과 프로브 1건이 통과했다.
- 전체 `testDebugUnitTest`와 `iosX64Test`는 다시 돌리지 않았다.

참고: adapter(`ReadingOrder.kt`)는 OCR 상자를 centerY 허용오차(중앙 높이의 0.5) 안에서 한 줄로 합치고, 왼쪽부터 공백으로 이어 붙인다. 그래서 표 칸은 한 줄의 공백 구분 토큰으로 들어온다. `TextNormalizer.compact`는 숫자와 숫자 사이가 아닌 공백을 지운다. 따라서 칸 사이에 글자 하나(`l`, `|`)가 끼면 공백이 모두 사라진다.

## 프로브 결과 (H = `1회 투약량 일투여횟수 총투약일수`, ROW = `[0.1g/1정] 1 2 7`, ROW2 = `10mg [10mg/1정] 1 2 7`, H2 = `1회 일투여총투약`/`투약량 횟수 일수`)

### wrong-Read (후보 그대로)

| id | 입력 줄 | 후보 | 실제 | A–D 적용 |
|---|---|---|---|---|
| X01 | H, `[10mg/1정] 1 3 7 [0.1g/1정] 1 2 7` (두 행이 한 줄로) | **Read(2)/Read(7)** | 3·2 | NotRead |
| X01b | H2, `10mg [10mg/1정] 1 3 7 테스트정 [0.1g/1정] 1 2 7` | **Read(2)/Read(7)** | 3·2 | NotRead |
| X01c | X01 + `[5mg/1정] 1 2 7` | **Read(2)/Read(7)** | | NotRead |
| X03 | H, `테스트정10밀리그램`, `1 l 7`, `예시캡슐`, `1 2 7` (앵커 없음, 숫자 줄 분리, 횟수 1→l) | **Read(2)/Read(7)** | 1·2 | NotRead |
| X03b | 같은 배치, `1 \| 3 \| 7` (칸 테두리) | **Read(2)/Read(7)** | 3·2 | NotRead |
| X03c/d/g | `1,3,7` / `I I 7` / `1.3.7` | **Read(2)/Read(7)** | | NotRead |
| X03f | 깨진 행 `1 l 7`이 **마지막** 행 | **Read(2)/Read(7)** | | NotRead |
| X03i | H, `[10mg/1정]`, `1 l 7`, `1 2 7` | **Read(2)/Read(7)** | | NotRead |
| X19 | H, `[O.1g/l정] 1 l 7` (앵커도 깨짐), ROW2 | **Read(2)/Read(7)** | 1·2 | NotRead |
| X06 | `[10mg/1정] 1 3 7`, H, ROW (머리글 앞에 행) | **Read(2)/Read(7)** | 3·2 | NotRead |
| X06b | `10mg [10mg/1정] 1 3 7`, H2, ROW | **Read(2)/Read(7)** | | NotRead |
| X07 | H2[0], `[10mg/1정] 1 3 7`, H2[1], ROW (머리글 줄 사이에 행) | **Read(2)/Read(7)** | | NotRead |
| X08 | `1회 투약량 일투여횟수 총투약일수 [10mg/1정] 1 3 7`, ROW (머리글과 첫 행이 한 줄) | **Read(2)/Read(7)** | | NotRead |
| X08b/c | 분할 머리글 둘째 줄에 행이 합쳐짐 / 3줄 머리글 가운데에 행 | **Read(2)/Read(7)** | | NotRead |
| X10 | H, ROW, `1회 투약량을 지키세요`, `[10mg/1정] 1 3 7`, `복용 횟수와 일수를 지키세요` | **Read(2)/Read(7)** | | Conflict[2,3] |

### 안전 (후보 그대로)

| id | 입력 | 결과 |
|---|---|---|
| X03h | 앵커 배치 `[10mg/1정] 1 \| 3 \| 7`, ROW | NotRead (앵커가 열린 채 남아 잡힘) |
| X09b | `1 3 7 1` (4 토큰) | NotRead |
| X11/X11b | 열 단위 순서 `1 1`/`2 3`/`7 7`, `1 1 1`/`2 2 2`/`7 7 7` | NotRead |
| X11c/d | 열 단위 3약 | Conflict |
| X12/X12b | 앵커 묶음과 숫자 묶음이 따로 | NotRead |
| X13/b/c/d | 4열 표(총량이 앞 또는 뒤, 용법 열, 가운데 열) | NotRead |
| X14/X14b | 머리글 한 줄만 있음 / `횡수` 오인식 | NotRead |
| X15c | 처방전 칸 누락 | NotRead |
| X16/X16b | 행 사이의 숫자 한 개 줄, pending 상태에서 이름 줄 | NotRead |
| X17 | 표 둘 중 하나를 믿을 수 없음 | NotRead |
| X18 | 행 뒤 줄 `분할 가능`이 앞 행에 붙음(logicalLines 결합) | NotRead |
| X20 | 표가 끝난 뒤 문구 `1일 3회` | Conflict |

### 과잉 불신 (실물 배치)

| id | 입력 | 결과 |
|---|---|---|
| R1 | 실물 2약 + 설명 줄 | Read(2)/Read(7) ✔ |
| R3 | 쪽 표기 `- 1 -` | Read ✔ |
| R5 | 3줄 머리글 | Read ✔ |
| R6 | 설명 `1일 최대 2정` | Read ✔ |
| R2 | 문서 끝 쪽 번호 `1` | NotRead (N4와 같고 수용 가능) |
| R7 | 표 뒤 영수증 `급여 1 2` | NotRead (수용 가능) |
| R4 | 쪽 표기 `1/2` | 후보 Read. 수정안 D를 넣으면 NotRead. D의 문자 집합에서 `/`를 빼면 Read로 유지된다(아래 G2 참고) |

T50 실물 4약 fixture는 후보에서 Read(2)/Read(7)이고 A–D를 넣어도 같다.

## Findings

### G1 — High (wrong-Read): 한 줄에 두 행이 합쳐지면 앞 행이 사라진다
- 위치: `PrintedDosingTable.kt:118-125` (`triple` 분기). 줄 끝의 정수 셋만 보고, 그 앞부분에 다른 행(숫자–공백–숫자, 둘째 앵커)이 있는지는 보지 않는다.
- 입력: X01, X01b, X01c. adapter가 centerY 허용오차로 줄을 묶으므로, 기울어진 사진이나 행 간격이 좁은 표에서 이웃한 두 행이 한 줄로 합쳐질 수 있다.
- 최소 수정(C):
  ```kotlin
  if (' ' in line.substring(0, start) || doseAnchor.findAll(line).count() > 1) trusted = false
  ```
  compact 줄에서는 숫자와 숫자 사이에만 공백이 남는다. 그래서 꼬리 앞에 공백이 있으면 다른 숫자 행이 있다는 뜻이다. 실물 `10mg(10mg/1정)1 2 7`은 꼬리 앞에 공백이 없다.

### G2 — High (wrong-Read): 숫자만 있는 행에서 칸 사이에 `l`·`|`·`,`가 끼면 공백이 모두 사라져 행이 일반 줄(gap)로 조용히 빠진다
- 위치: `:139-155` (`else` 분기). `' ' in line` 검사는 compact 뒤에 공백이 남아야 걸린다. `1 l 7`은 `1l7`, `1 | 3 | 7`은 `1|3|7`이 되어 공백이 없다. 앵커가 없으면 `anchorOpen`도 켜지지 않는다. 마지막 행이어도 남는 상태가 없어 잡히지 않는다(X03f).
- 입력: X03, X03b, X03c, X03d, X03f, X03g, X03i, X19. 숫자만 있는 줄은 줄 처음에서 시작하므로 N3 가드를 통과한다. 앵커가 없는 다른 약국 서식에서 이름과 숫자의 세로 위치가 달라 따로 묶이면 이 경로로 읽힌다. 횟수 `1`→`l` 오인식과 표 테두리 `|`는 OCR에서 가장 흔한 잡음이고, 하루 1회 약이 다른 약과 섞인 봉투도 흔하다.
- 최소 수정(D): 앵커 뒤 꼬리, 또는 앵커가 없으면 줄 전체가 숫자와 OCR 혼동 문자로만 되어 있으면 깨진 행으로 본다.
  ```kotlin
  if (Regex("^[0-9lI|!.,']*[0-9][0-9lI|!.,']*$").matches(line.substringAfterLast(')'))) trusted = false
  ```
  실험에서는 문자 집합에 `/`를 넣었다. `/`를 빼면 쪽 표기 `1/2`(R4)는 계속 Read된다. `1/2 3 7`처럼 공백이 있는 반 알 행은 이미 공백 규칙으로 잡힌다. `17,640`만 있는 줄도 불신하게 되지만 안전한 쪽이다.

### G3 — Medium (wrong-Read, 읽기 순서와 줄 묶음에 의존): 머리글 창이 행을 삼키고, 머리글 앞의 행은 표 밖으로 버려진다
- 위치: `headerEnd` `:63-74`는 최대 3줄을 이어 붙이지만, 그 안에 행 모양 줄이 있는지 보지 않는다. `read` `:46-61`은 첫 머리글 앞의 줄을 보지 않는다.
- 입력과 원인:
  - X08, X08b: 머리글 줄과 첫 행이 같은 줄로 묶임
  - X08c, X07: 머리글 줄 사이에 행이 끼어듦
  - X10: 설명 문구가 머리글 단어를 나눠 가짐
  - X06, X06b: 기울어진 사진에서 첫 행 상자의 centerY가 머리글보다 위에 놓임
- y 정렬 때문에 G1·G2보다 드물다. 그래도 수정 비용이 작고, 실패하면 Confirm 화면에 틀린 횟수가 미리 채워진다.
- 최소 수정:
  - (A) `headerEnd`에서 창 안의 줄에 공백(숫자–숫자)이나 `doseAnchor`가 있으면 `null`을 돌려준다.
  - (B) 첫 머리글 앞 줄 중에 `doseAnchor`가 있거나 `^N N N$` 모양인 줄이 있으면 표 전체를 믿지 않는다(범위 밖 후보 추가).

  실물 HEAD(`조제일자: 2026-11-30`, 전화번호)는 어느 조건에도 걸리지 않는다. X07은 A만으로는 남고, B가 있어야 막힌다.

### G4 — Low: N3 가드가 `)` 뒤 꼬리를 무조건 허용해 처방전 일부를 읽는다
- 입력: X15b `테스트정(5mg) 1 3 5` → Conflict, X15d `1) 1 3 5` → Read(3)/Read(5), X15 영수증 `(본인부담)1 2 7` → Read. N3에서 정한 "처방전은 NotRead"와 어긋난다.
- 처방전 값은 대체로 맞고, 칸이 빠지면 이미 불신된다. 그래서 이번 차단 사유는 아니다. 막으려면 `)` 앞이 `doseAnchor` 앵커(`/숫자…`)일 때만 허용한다. 결정은 담당자가 한다.

### G5 — Low (시험 품질): 사용하지 않는 `rowTail` 정규식(`:34`)
- 이제 쓰이지 않는다. 지우거나 시험에서 쓰도록 바꾼다.

### G6 — Low (시험 품질)
- 위 X01·X03·X03f·X06·X07·X08·X19를 fixture(NotRead/Reject 기대)로 추가한다. 그러면 수정안 A–D 중 하나라도 빠졌을 때 시험이 실패한다. 현재 TN·T fixture 중 숫자만 있는 분리 배치는 T04·T05(한 약)뿐이다.

## 확인 항목

| 항목 | 결과 | 근거 |
|---|---|---|
| (1) wrong-Read 탐색 | **FAIL** | G1·G2·G3 (위 표) |
| (2) 실물 배치 T50 Read(2)/Read(7) | DONE | fixture 통과, R1·R3·R5·R6 Read. 과잉 불신(R2·R7, 쪽 번호·영수증 숫자)은 안전 방향이라 수용 가능. Basic QA 실물 사진에서 실패율을 따로 센다(N4) |
| (3) 기존 fixture 회귀 | DONE | 후보 pill 44건 통과. A–D를 넣어도 44건 통과 |
| (4) 개인정보 | DONE | fixture는 `홍○○`, `000-0000-0000`, 모양만 같은 `123-45-67890`·`17,640`이고 약품명은 허용 목록이다(`FixtureHygieneTest` 통과). 표 경로는 `r[0]`(투약량)을 버리고 evidence `투약표 횟수N/일수N`만 남긴다. 약품명과 투약량을 저장하지 않는다. 행 줄은 `(…)`로 시작해 `drugName`에 걸리지 않는다 |
| PillEnvelopeParser hook | OK | 6줄, 후보만 더하고 aggregate가 판정한다. 불신 표는 `Candidate(0, inRange=false)`라 `FivePlusPerDay`(≥5)를 켜지 않는다 |

## 잔여 위험 (텍스트만으로는 막을 수 없음, bounding box가 필요)

- 한 자리 숫자의 오인식과 탈락: `1 2 14`→`1 2 1`(X09d Read(1)), 테두리 `|`가 `1`로 읽혀 일수에 붙음 `1 3 71`(X09 Read(71)), `3`→`5`(X09e Read(5), attention과 FivePlusPerDay가 붙음).
- 행 한 줄 전체가 OCR에서 빠지는 경우(빛 반사, 접힘): 나머지 행이 Read된다. 문구 경로에도 같은 한계가 있다. 표 행 수와 약품명 수를 비교하는 교차 확인을 고려할 수 있다.
- 단위가 붙은 행 서식 `1정 3회 7일`(X03e)은 숫자만 있는 분리 배치에서 여전히 gap으로 빠진다(Read(2)). 한글이 들어 있어 D에 걸리지 않는다. 해당 서식이 확인되면 다룬다.
- 4열 머리글에 숫자 열이 하나 더 있고 그 칸이 비어 있으면(X13e) 위치 읽기가 어긋날 수 있다. 머리글에 투약량 계열 단어가 둘 이상이면 불신하는 방법이 있다.
- 실제 사진으로 한 end-to-end 확인이 없다. QA 사진 세트에는 앵커가 없는 서식, 칸 테두리가 있는 표, 기울어진 사진을 넣는다.
- 수정안 A–D는 스크래치 복사본에서 pill 시험으로만 확인했다. 실제 수정은 Implementation이 하고, 그 후보는 Code Review부터 다시 거친다.
