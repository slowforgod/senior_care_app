# Code Review (재검토) — 인쇄된 투약표 파서 수정 라운드 1

Task / Stage: carefull-pill-envelope-ocr-2026-12-09 / Code Review (투약표, 수정 라운드 1 재검토)
후보: branch `impl-ocr-table` commit `b58f4e9` (위 `33b10a2`, 비교 기준 `d8e6b6f`), worktree `carefull-impl-table` — 깨끗함(untracked·unstaged 없음).
리뷰어: Claude Opus 5.5, 새 컨텍스트, 읽기 전용. 구현·이전 리뷰에 참여하지 않음. 같은 제공자 계열 검토라는 한계가 있다.
읽은 것: `review-table.md`(F1–F5, P01–P24), `table-report.md` 수정 라운드 1, `git diff 33b10a2..b58f4e9`, `PrintedDosingTable.kt` 전체, `PillEnvelopeParser.kt`(합류·aggregate), `TextNormalizer.kt`(compact 규칙), `TableFixtures.kt`.

## 판정: NEEDS_CHANGES

F2–F5는 코드로 실제 고쳐졌다. F1은 **깨진 행이 표의 마지막 행일 때만** 고쳐졌다. 깨진 행 뒤에 정상 앵커 행이 오면 정상 행이 열린 앵커를 닫아 버려서, 깨진 행은 조용히 빠지고 나머지 행 값이 Read가 된다. 이 경로는 사용자 실물 봉투 배치(`[함량/1정] n n n` 앵커 행)에서 그대로 재현되므로, 의료 안전 gate(wrong-Read 0)에 걸린다. 수정은 두 줄 정도이고, 스크래치 복사본에서 시험해 보니 기존 fixture와 실물 배치 사례가 모두 그대로 통과했다(아래 N1·N2).

## 검증 방법

- 후보 worktree에서 `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:testDebugUnitTest --tests '*pill*'`를 머신 잠금(`/private/tmp/carefull-sim.lock`, trap으로 해제) 안에서 한 번 실행했다. 결과: **44건 통과, 실패 0, 건너뜀 0**. 내역은 EnvelopeFixture 14, PrintedDosingTable 7, TextNormalizer 7, SlotSuggester 7, FixtureHygiene 4, PillAlarmMapping 3, DrugNameRedaction 2이고 2026-12-10 16:47 KST에 실행했다. 실행 후에도 후보 worktree는 깨끗했다.
- 프로브는 scratchpad의 복사본 `scratchpad/rr`(`.git`·build 제외)에서만 돌렸다. 그 안의 `androidUnitTest/.../PillRereviewProbeTest.kt`가 `PillEnvelopeParser.parse` 결과를 덤프한다. 결과 파일:
  - 후보 그대로: `/private/tmp/claude-501/s/808950803237/scratchpad/probe-out.txt`
  - 아래 수정안 A+B+C를 실험으로 넣은 결과: `/private/tmp/claude-501/s/808950803237/scratchpad/probe-out2.txt`. 이때 pill 테스트 45건 중 실패는 1건(T32 처방전, 수정안 C 때문)뿐이었다.
- 전체 `testDebugUnitTest`·`iosX64Test`는 다시 돌리지 않았다(구현 보고에는 665/784 통과로 적혀 있다).

## (a) F1–F5 수정 확인

| finding | 결과 | 근거 |
|---|---|---|
| F1 깨진 행을 gap으로 버림 | **PARTIAL** | 줄 끝 숫자 토큰이 2개 이상인데 정수 셋이 아니면 불신(`:139`), 열린 앵커가 끝까지 남으면 불신(`:153`). 그러나 `triple` 분기(`:116-118`)가 `anchorOpen=false`로 **이전에 열린 앵커를 닫는다**. 그래서 깨진 행이 앞에 오고 정상 행이 뒤에 오면 깨진 행은 사라진다(N1). fixture T14–T18·T26은 모두 깨진 행을 두 번째(마지막)에 두어 이 경로를 시험하지 않는다 |
| F2 표가 gap·행 10개에서 끊김 | DONE | 표 영역을 다음 머리글이나 문서 끝까지 넓혔다. `ended` 뒤에 행 모양 줄이 오면 불신, `rows.size > MAX_ROWS`면 불신. 프로브: W24(설명 4줄) Conflict, W25·W26(5줄) NotRead, C7(4약) Read |
| F3 불신 표 숫자가 FivePlusPerDay를 켬 | DONE | 불신이면 값 후보를 넣지 않고 범위 밖 표시만 넣는다(`:156-164`). W34 `1 8 3`은 NotRead/Reject, manual 없음 |
| F4 열 단위 OCR 순서 | DONE | `assembled && rows.size >= 2`면 불신. 한 줄에 숫자 셋이 있는 열 순서(W28 `1 1 1`/`3 3 3`/`3 3 3`)는 Conflict다. 하나의 틀린 Read가 나오려면 둘째·셋째 약이 각각 (k,k,k)·(m,m,m)이어야 하므로 무시해도 될 수준이다 |
| F5 라벨형 값 줄이 머리글로 잡힘 | DONE | `labelledValue`(`:[0-9]`)가 머리글 누적 문자열에 있으면 머리글이 아니다. T34. 처방전(P13)은 의도대로 그대로 읽는다(아래 (d)) |

## (b) 새 프로브 결과(후보 그대로)

`H = 1회 투약량 일투여횟수 총투약일수`, `ROW = [0.1g/1정] 1 2 7`, `ROW2 = 10mg [10mg/1정] 1 2 7`

| id | 입력 줄 | 후보 결과 | 안전 기대 | A+B+C 적용 시 |
|---|---|---|---|---|
| W01 | H, `[10mg/1정] 1 3 7 \|`, ROW | **Read(2)/Read(7)** | NotRead | NotRead |
| W02 | H, `[10mg/1정] 1 3 7 식후30분`, ROW | **Read(2)/Read(7)** | NotRead·Conflict | NotRead |
| W03 | H, `[10mg/1정]`(숫자 전부 누락), ROW | **Read(2)/Read(7)** | NotRead | NotRead |
| W04 | H, `[10mg/1정] 1 l 7`(횟수 1→l), ROW | **Read(2)/Read(7)** | NotRead | NotRead |
| W05 | H, `[10mg/1정] 1 3 7'`, ROW | **Read(2)/Read(7)** | NotRead | NotRead |
| W06 | 실물 두 줄 배치, 첫 약 `10mg [10mg/1정] 1 3 7 \|`, 둘째 약 ROW | **Read(2)/Read(7)** | NotRead | NotRead |
| W33 | 머리글 2줄, `10mg [10mg/1정] 1 3 7 ]`, ROW2 | **Read(2)/Read(7)** | NotRead | NotRead |
| W07 | H, `테스트정 1 3 7 식후`, `예시캡슐 1 2 7`(앵커 없는 서식) | **Read(2)/Read(7)** | NotRead | NotRead |
| W31 | 처방전 머리글, `641900040 테스트정 1 3 5 식후30분`, `641900041 예시캡슐 1 2 5` | **Read(2)/Read(5)** | NotRead·Conflict | NotRead |
| W08 | H, `테스트정 1 l 7`, `예시캡슐 1 2 7` | **Read(2)/Read(7)** | NotRead | NotRead (C) |
| W09 | H, `테스트정 5 1 2` (P16) | **Read(1)/Read(2)** | NotRead | NotRead (C) |
| W10 | H, `테스트정10 1 7` (횟수 칸 누락) | **Read(1)/Read(7)** | NotRead | NotRead (C) |
| W11 | H, ROW, `테스트정5 1 2` | Conflict/Conflict | 안전 | NotRead |
| W16 | H, `[0.1g/1정] 1 2 1` (일수 14의 4 누락) | Read(2)/**Read(1)** | — | 그대로(텍스트로 못 막음) |
| W12–W15, W17 | 숫자 둘(`12 7`, `1 27`), `1 21 4`, 함량 괄호 뒤 칸 누락 | NotRead | OK | — |
| W18–W21 | 4열 표(넷째 열 숫자/`14정`/앞쪽 함량 열) | NotRead | OK | — |
| W22 | H, ROW, `약품비 4 200 1 260 2 940` (영수증 금액, 쉼표가 공백으로) | NotRead | OK | — |
| W23 | 영수증 문서 중간에 머리글 줄 + `본인부담 1 2 7` | Read(2)/Read(7) | (만든 입력, 가능성 낮음) | NotRead (B·C) |
| W27 | 설명 줄에 머리글 단어(`투여량 투여횟수 투여일수를 지키세요`) | Conflict[2,3] | OK(표가 둘로 나뉘어도 합류) | — |
| W29 | 열 순서 + 앵커 두 개 연속 | NotRead | OK | — |
| W30 | 처방전 P13 | Read(3)/Read(5) | 제품 결정 | NotRead (C) |
| W34–W37 | 표 횟수 8/6/5, 문구 7회 | 8→NotRead·Reject, 6·5→Read+FivePlusPerDay, 문구 7→NotRead+FivePlusPerDay·Confirm | (d) 참조 | — |

`1 2 7`과 `12 7`의 구분은 튼튼하다. 공백이 하나 빠지면 숫자 토큰이 둘이 되고, 공백 위치가 바뀌면 횟수가 11 이상이 되어 둘 다 불신으로 간다(W13–W15, W17). 남는 것은 한 자리 숫자가 통째로 빠지는 경우(W16)뿐이다.

## (c) 과잉 불신 — 실물 깨끗한 봉투

| id | 입력 | 결과 |
|---|---|---|
| C1 | HEAD, `1회 일투여총투약`/`투약량 횟수 일수`, `테스트정10밀리그램`, ROW, `예시캡슐`, ROW2, TAIL | Read(2)/Read(7) ✔ |
| C2·C3 | 약마다 설명 줄 2–3개 | Read(2)/Read(7) ✔ |
| C6 | 영수증 `투약일수 7`, `본인부담금 5,200` | Read ✔ |
| C7 | 4개 약 | Read ✔ |
| C4 | 표 뒤 영수증 칸이 따로 읽힌 숫자만 있는 줄 `7` | **NotRead/Reject** |
| C5 | 문서 끝 쪽 번호 `1` | **NotRead/Reject** |
| C8 | 행이 줄바꿈됨 `[0.1g/1정] 1 2` / `7` | **NotRead/Reject** |

실물 배치는 그대로 읽히고, 수정안 A+B+C를 넣어도 C1–C7 결과는 같았다. 다만 표 뒤 **문서 끝까지 어디든** 1–3자리 숫자만 있는 줄이 하나라도 있으면 표 전체를 믿지 않는다(N4). 안전 쪽이지만 인식률이 떨어지는 쪽이다.

## Findings

### N1 — High (wrong-Read, 실물 배치에서 재현): 정상 앵커 행이 앞서 열린 깨진 앵커 행을 닫아, 깨진 행이 조용히 빠진다
- 위치: `PrintedDosingTable.kt:116-120` (`triple` 분기의 `anchorOpen = false`). `:140-143`의 `if (anchorOpen) trusted = false`는 `else` 분기에만 있다.
- 입력: W01–W06, W33. 깨진 행이 첫 행(또는 중간 행)이고 그 뒤에 정상 행이 오는 경우다. 원인은 행 끝의 `|`·`'`·`]`·`식후30분` 같은 잡음, 횟수 `1`→`l`, 숫자 전체 누락 등이다.
- 영향: 두 약 중 하나가 하루 3회인데 표가 Read(2)를 확정해 Confirm 화면에 2회가 미리 채워진다. 이는 리뷰 F1과 같은 위험이고, 행 순서만 바꾸면 다시 열린다.
- 최소 수정: 앵커 줄을 만났을 때 이전 앵커가 아직 열려 있으면 불신한다. 어느 분기든 같다.
  ```kotlin
  if (anchor && anchorOpen) trusted = false   // when 앞에
  ```
  fixture는 T14–T18·T26의 순서를 뒤집은 사례(깨진 행 → ROW)와 W03·W06을 추가한다.

### N2 — High (wrong-Read): 숫자 뒤에 글자가 붙은 행, 앵커 없는 서식의 깨진 행이 gap으로 버려진다
- 위치: `:110`·`:139`. `tailTokens`는 줄 **끝**의 숫자만 본다. `1 3 7식후30분`·`1 3 7'`은 숫자 꼬리가 없어 일반 줄로 세어진다.
- 입력: W07(약 이름 + 숫자 + 용법), W31(처방전의 용법 열), W02·W05(앵커가 있으면 N1으로도 잡힘).
- 최소 수정: compact 형에서는 **숫자–숫자 사이 공백만 남는다**(`TextNormalizer.compact`). 그래서 표 영역 안에서 공백을 가진 줄이 정상 행(triple)도 숫자만 있는 줄도 아니면 깨진 행이다. 규칙이 텍스트만으로 판단하고 비용이 거의 없다.
  ```kotlin
  if (!triple && !numericOnly.matches(line) && ' ' in line) trusted = false
  ```
  이 규칙은 기존 `tokens.size >= 2` 검사도 포함한다. 실험 결과 기존 fixture(TAIL의 `17,640`·`5,200`·사업자번호 포함)는 모두 그대로 통과했다.

### N3 — Medium (잔여 위험 P16, 결정 필요): 약 이름 끝 함량 숫자 + 칸 누락 → 틀린 Read
- 입력: W09 `테스트정 5 1 2` → Read(1)/Read(2), W10 `테스트정10 1 7` → Read(1)/Read(7), W08 `테스트정 1 l 7`(앵커 없음, 공백 없음)은 N1·N2로도 안 잡힌다.
- 실제 가능성: 사용자의 실물 서식은 행마다 `[함량/1정]` 괄호가 숫자 바로 앞에 있어 숫자 꼬리가 항상 `)` 뒤에서 시작한다. 이 서식에서는 칸이 빠져도 토큰이 둘이 되어 이미 불신된다(W12). 따라서 이 위험은 **괄호 없이 약 이름 바로 뒤에 숫자가 오는 다른 약국 서식과 처방전**에 한정된다. 그런 서식에서는 이름이 숫자로 끝나는 경우(`…정5`, `…정10`)가 흔하고, 한 자리 칸 누락은 가장 흔한 OCR 오류라 낮다고 보기 어렵다.
- 텍스트만으로 막는 값싼 가드: 정수 셋 꼬리는 **줄 처음이나 `)` 바로 뒤에서 시작할 때만** 행으로 인정하고, 그 밖(한글·영문 바로 뒤)이면 불신한다.
  ```kotlin
  if (triple) { val k = line.length - tokens.joinToString(" ").length - 1; if (k >= 0 && line[k] != ')') trusted = false }
  ```
  실험 결과 사용자 실물 배치(C1–C7), T01–T13, T14–T37은 모두 그대로 통과했고 **T32(처방전)만 NotRead**가 됐다. 비용은 괄호 없는 서식과 처방전이 직접 입력으로 가는 것이다. MVP 범위(약봉투)와 wrong-Read 0 기준에 비추어 **채택을 권한다**. 채택하면 P13 결정도 같이 정해진다(T32 기대값을 NotRead/Reject로 변경).

### N4 — Low (과잉 불신, 인식률): 표 뒤 문서 끝까지 숫자만 있는 짧은 줄 하나가 표 전체를 무효로 만든다
- 입력: C4(영수증 칸 `7`), C5(쪽 번호 `1`), C8(행 줄바꿈 `[0.1g/1정] 1 2` / `7`).
- 안전 방향이라 차단 사유는 아니다. Basic QA의 실물 사진 측정에서 이 사례 때문에 표 읽기가 실패하는 비율을 따로 세도록 권한다. 줄이려면 `ended` 뒤에 오는 숫자 1개짜리 줄은 무시하고 행 모양(triple·앵커·2개 이상)만 불신하는 방법이 있지만, 열 순서 OCR을 고려하면 지금 쪽이 더 보수적이다. 측정 뒤에 결정하면 된다.

### N5 — Low (시험 품질): 깨진 행 fixture가 모두 마지막 행이다
- T14–T18·T26은 정상 행 → 깨진 행 순서만 가져서 N1을 놓쳤다. 순서를 뒤집은 변형과 W01–W08·W31을 fixture로 추가하면, N1·N2 수정이 빠졌을 때 시험이 실패한다.

## (d) 하루 6회 초과 표 → Reject 팝업에 대한 의견

- 현재 동작: 표의 횟수가 7 이상이면 표를 불신해 값을 넣지 않고, 다른 필수 신호가 없으면 Reject("읽지 못함" 팝업)로 간다(W34, T11). 손글씨 `1일 7회`는 NotRead에 FivePlusPerDay를 붙여 Confirm의 고정 시각 직접 입력 경로로 간다(W37).
- 판단: **유지하는 것이 맞다.** 표의 7은 열 어긋남(일수 7이 횟수 칸으로 밀림)과 구별할 수 없다. 실제로 이번 프로브의 어긋남 사례 대부분이 7·12·21 같은 값을 횟수 자리에 만들었다. 문구의 `7회`는 단위가 붙은 사실이므로 둘을 다르게 다루는 데 근거가 있다. 먹는 약에서 하루 7회 이상은 드물고(안약 1일 8회 같은 예외는 있음), 그런 사용자는 직접 입력으로 가면 된다.
- 담당자 확인 사항: Reject 팝업 문구가 "약봉투가 아닌 것 같다"는 뜻이라면 이 경우에는 맞지 않다. 직접 입력 버튼이 함께 보이는지, 문구가 "자동으로 읽지 못했어요"처럼 중립적인지 확인할 것. 화면 문구 문제이며 파서 변경은 필요 없다.

## 처방전(P13) 위험 판단

처방전의 1회 투약량·1일 투여횟수·총 투약일수는 보통 조제 내용과 같아서, 값 자체가 틀릴 위험은 봉투와 비슷하다. 그러나 처방전에는 약품 코드 열, 용법 열(W31처럼 숫자 뒤에 글자가 붙음), 반 알·소수 투약량, 주사제 구역이 있다. 게다가 대부분 괄호 앵커가 없어 N2·N3 위험에 그대로 노출된다. 또 MVP 범위는 약봉투다. N2만 넣으면 W31은 막히지만 W09·W10 유형이 남는다. **N3을 채택해 처방전은 NotRead(직접 입력)로 두는 것을 권한다.** 처방전 지원은 별도 범위로 판단한다.

## 잔여 위험

- `OcrLine`에 좌표가 없다. 한 자리 숫자가 통째로 빠지는 경우(W16 `1 2 14`→`1 2 1`)는 텍스트로 막을 수 없다. 근본 대책은 adapter에서 bounding box를 넘겨 열 정렬을 확인하는 것이다.
- 실제 OCR 사진으로 한 end-to-end 확인이 없고 합성 줄만 썼다. QA 사진 세트에는 반 알 행, 행 끝 잡음, 다약제, 설명이 긴 봉투, 영수증이 붙은 봉투를 넣어야 한다.
- 수정안 A+B+C는 스크래치 복사본에서 pill 테스트로만 확인했다. 실제 수정 후보는 Implementation이 만들고, Code Review부터 다시 통과시켜야 한다.
- 전체 JVM·iosX64 테스트는 이번 재검토에서 다시 돌리지 않았다.
