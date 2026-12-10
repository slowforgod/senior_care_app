# Code Review — 인쇄된 투약표 파서 (impl-ocr-table)

Task / Stage: carefull-pill-envelope-ocr-2026-12-09 / Code Review (투약표 추가분)
후보: branch `impl-ocr-table` commit `33b10a2`, worktree `carefull-impl-table`, 비교 기준 `d8e6b6f` (`git diff d8e6b6f 33b10a2`, 9 files, +404/−1). 후보 worktree는 깨끗함(untracked·unstaged 없음).
리뷰어: Claude Opus 5.5, 새 컨텍스트, 읽기 전용(구현에 참여하지 않음). 같은 제공자 계열 검토라는 한계가 있다.
참조: `harness/04-code-review/SKILL.md`, 설계 `parts/T3-parser-safety.md` §6.1-b, 구현 보고 `harness/03-implementation/.../table-report.md`.

## 판정: NEEDS_CHANGES

인쇄된 표에서 횟수·일수를 읽는 방향과 Read/NotRead/Conflict 합류 방식은 맞다. 머리글이 없는 영수증·금액·날짜·사업자번호는 막힌다. 그러나 **표 안의 행이 깨졌을 때 표를 '믿을 수 없음'으로 처리하지 않고 그 행만 조용히 버리는 경로**가 여러 개 있어, 실제 OCR에서 흔한 입력(반 알 `0.5`/`1/2`, 숫자 `1`이 `l`로 읽힘·빠짐, 약 설명 줄이 3줄 이상)에서 **wrong-Read가 난다**. 의료 안전 gate(wrong-Read 0)에 걸리므로 수정이 필요하다.

## 검증 방법

- 후보를 scratchpad의 임시 복사본으로 옮겨(`.git` 제거) 프로브 테스트를 추가해 실행했다. 후보 worktree는 건드리지 않았다.
- `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:testDebugUnitTest --tests '*pill*'`, 머신 잠금 `/private/tmp/carefull-sim.lock` 사용·해제 확인.
  - 후보 그대로: pill 테스트 44건 전부 통과(EnvelopeFixtureTest 14, PrintedDosingTableTest 7, FixtureHygieneTest 4, 나머지 기존 19). 프로브 1건은 의도적으로 결과를 덤프.
  - 변경 제거 뮤테이션(`PrintedDosingTable.read` 호출을 null로): 7건 실패 — `printedDosingTable`, `safetyGates`, `PrintedDosingTableTest`의 양성 5건. 새 시험이 변경을 실제로 검출한다. 음성 사례(TN*, `headerAlone…`, `rowAfterGap…`)는 변경 전에도 통과(가드 성격, 정상).
- 전체 `testDebugUnitTest`(665건)와 `iosX64Test`는 다시 돌리지 않았다(구현 보고만 있음).

프로브 결과(머리글 `H = "1회 투약량   일투여횟수   총투약일수"`):

| id | 입력 줄 | 결과 | 기대(안전) |
|---|---|---|---|
| P01 | H, `[0.1g/1정] 1 2 7`, `[10mg/1정] 0.5 3 7` | **Read(2) / Read(7)** | 횟수 Conflict 또는 NotRead |
| P02 | H, `[0.1g/1정] 1 2 7`, `[10mg/1정] 1/2 3 7` | **Read(2) / Read(7)** | 같음 |
| P03 | H, `[0.1g/1정] 1 2 7`, `[10mg/1정] l 3 7` (1→l) | **Read(2) / Read(7)** | 같음 |
| P04 | H, `[0.1g/1정] 1 2 7`, `[10mg/1정] 3 7` (투약량 누락) | **Read(2) / Read(7)** | 같음 |
| P05 | H, `[0.1g/1정] 1 2 7`, `[10mg/1정] 1정 3회 7일` | **Read(2) / Read(7)** | 같음 |
| P06 | H, 약1, `[0.1g/1정] 1 2 7`, `예시캡슐`, `고혈압 약`, `어지러울 수 있음`, `[10mg/1정] 1 3 7` | **Read(2) / Read(7)** | Conflict(2,3) |
| P07 | H + `1 2 7` 행 10개 + `1 3 7` | **Read(2) / Read(7)** | Conflict 또는 NotRead |
| P08a | H, `2`,`3`,`1`,`1`,`3`,`3` (A=2·1·3, B=3·1·3을 열 순서로 읽음) | **Read(3)** / Conflict | 횟수 실제 1 |
| P08b | H, `1`,`3`,`2`,`1`,`3`,`2` (A=1·2·3, B=3·1·2 열 순서) | **Read(3) / Read(2)** | Conflict |
| P11 | H, `[0.1g/1정] 12 7`, `[10mg/1정] 1 3 7` | **Read(3) / Read(7)** | NotRead |
| P12 | H, `[0.1g/1정] 0.5 2 7`, `○○약국`, `○○시 ○○로 12 3 4` | **Read(3) / Read(4)** | NotRead |
| P14 | H, `[0.1g/1정] 1 2 7`, `[10mg/1정] 1 3 7 \|` | **Read(2) / Read(7)** | Conflict |
| P21 | H, `[0.1g/1정] 1 2 7`, `[10mg/1정] 0.5 2 5`, `1일 2회 7일분` | Read(2) / **Read(7)** | 일수 Conflict |
| P24 | H, `조제 26 12 9` | NotRead/NotRead, **outcome=Confirm, manual=[FivePlusPerDay]** | Reject, manual 없음 |
| P16 | H, `테스트정 5 1 2` (함량 숫자 + 일수 칸 누락) | Read(1) / Read(2) | 조사 항목(잔여 위험) |
| P09a/b | 4번째 열(총량) `… 1 2 7 14` 글자 줄 / 숫자 줄 | NotRead / NotRead | OK |
| P10 | 머리글 순서 `투약량 일수 횟수` + `1 7 2` | NotRead / NotRead | OK |
| P15 | H, `1 2 7 14`, `1일 2회 7일분` | NotRead / NotRead | OK(설계 의도: 불신 표가 문구도 지움) |
| P13 | 처방전 머리글 `처방 의약품의 명칭 1회 투약량 1일 투여횟수 총 투약일수 용법`, `테스트정 1 3 5` ×2 | Read(3)/Read(5), Confirm | 제품 결정 필요(아래 질문) |
| P17 | `1회 투약량: 1정`, `1일 투여횟수: 3`, `총 투약일수: 7`, `식후 30분`, `1 2 7` | Conflict[3,2] / Read(7) | 안전(Conflict) — 라벨형 줄도 머리글로 인식됨 |
| P19, P22, P23 | 전각 숫자, 두 번째 머리글, 첫 행 전 일반 줄 3개 | 예상대로 | OK |

## Findings

### F1 — High (wrong-Read): 표 안에서 깨진 행이 '믿을 수 없음'이 아니라 일반 줄(gap)로 버려진다
- 위치: `composeApp/src/commonMain/kotlin/carefull/domain/pill/PrintedDosingTable.kt:118` (`rowTail`), `:187-193` (`else` 분기: `pending`이 비었으면 `gap++`만 함).
- 원인: `rowTail`은 줄 끝 정수 셋만 행으로 인정하고, 앞 글자가 `.`,`/`,숫자이면 거부한다. 거부된 줄은 숫자 개수와 상관없이 일반 줄로 세어진다. 그래서 한 약의 행이 깨지면 그 약은 빠지고 나머지 행 값이 Read가 된다. 설계 §6.1-b의 "열 위치를 믿을 수 없는 표(행 숫자 개수 불일치)는 횟수·일수 모두 NotRead"가 숫자만 있는 줄(`pending`)에만 적용되고 글자가 섞인 행 줄에는 적용되지 않는다.
- 재현: P01, P02, P03, P04, P05, P11, P14, P21(위 표). 특히 **반 알 투약량(`0.5`, `1/2`)은 고령 환자 처방에서 흔하고**, 숫자 `1`의 누락·`l` 오인식은 OCR에서 가장 흔한 오류다. P12는 유일한 실제 행이 깨진 뒤 주소 줄의 `12 3 4`가 행으로 읽혀 Read(3)/Read(4)가 된다.
- 영향: 두 약 중 하나가 하루 3회인데 2회로 Read → Confirm 화면에 2회가 미리 채워짐(Conflict 경고 없음). 복약 누락 위험.
- 최소 수정안: 표 영역 안에서 (a) 줄 끝에 숫자 토큰(`[0-9]+([./,][0-9]+)?|½`)이 공백으로 구분되어 2개 이상 있는데 유효한 정수 셋 행이 아니면 `trusted = false`, (b) 행 앵커(`^\(` 괄호로 시작하는 용량 줄 — 표 서식의 `[0.1g/1정]`) 줄이 유효한 행을 만들지 못하면 `trusted = false`. TAIL의 `17,640`·`5,200`·`123-45-67890`은 숫자 토큰 하나라 (a)에 걸리지 않는다. P01–P05, P11, P12, P14, P21을 fixture(음성 또는 NotRead/Conflict 기대)로 추가.

### F2 — High (wrong-Read): 표 영역이 일반 줄 2개 또는 행 10개에서 끝나, 뒤 약의 행이 조용히 빠진다
- 위치: `PrintedDosingTable.kt:109-111` (`MAX_ROWS=10`, `MAX_GAP=2`), `:166` (루프 조건), `:193` (gap 초과 시 break).
- 재현: P06(두 행 사이에 약 이름·효능·주의 3줄 → 둘째 행 `1 3 7` 무시 → Read(2)), P07(11번째 행 `1 3 7` 무시 → Read(2)). 실제 조제약&복약안내에는 약마다 이름·효능·주의 문구가 여러 줄 있고, 다약제 고령자는 10종 이상도 흔하다.
- 최소 수정안: `rows.size == MAX_ROWS`로 끝나면 `trusted = false`. gap 초과로 끝난 뒤에는 다음 머리글 전까지 남은 줄에 행 모양(`rowTail` 일치 또는 F1의 행 모양) 줄이 있으면 `trusted = false`. (또는 표 끝을 gap 대신 "다음 머리글/문서 끝"으로 두고 F1의 엄격한 행 판정에 맡긴다.) P06·P07 fixture 추가.

### F3 — Medium: 믿을 수 없는 표의 숫자가 `FivePlusPerDay`를 켜서 거부 대상 문서를 Confirm으로 바꾸고 "하루 5회 이상" 수동 경로로 보낸다
- 위치: `PrintedDosingTable.kt:199-203` (불신 표여도 행 값을 후보로 넣음) + `PillEnvelopeParser.kt:50` (`doses.any { it.value >= 5 }`) + `PillEnvelopeModel.kt:65-73` (`FivePlusPerDay`는 필수 신호).
- 재현: P24 `H, "조제 26 12 9"` → 행 (26,12,9) → 횟수 12 → 표 불신 → 횟수·일수 NotRead이지만 `manual=[FivePlusPerDay]`, `outcome=Confirm`(원래는 Reject). T11(표 횟수 7)도 같은 동작을 기대값으로 고정했다.
- 영향: 열이 어긋났다고 스스로 판정한 숫자로 "5회 이상 드시는 약" 안내를 보여 준다. 값 Read는 아니지만 사실이 아닌 횟수 신호다.
- 최소 수정안: 표가 불신이면 행 값을 후보로 넣지 않고 독성 후보만 넣는다(=`FivePlusPerDay` 없음). 신뢰 표에서 5·6만 `FivePlusPerDay`. T11 기대값을 `NotRead/NotRead`, manual 없음, `Reject`(다른 신호 없을 때)로 바꾼다 — 설계 담당 확인 필요.

### F4 — Medium (wrong-Read, OCR 읽기 순서 의존): 숫자 한 개짜리 줄을 셋씩 묶을 때 행 우선 순서를 가정한다
- 위치: `PrintedDosingTable.kt:174-186` (`pending` 누적).
- 재현: 열 간격이 넓은 표는 OCR이 열 단위 블록(투약량들 → 횟수들 → 일수들)으로 내보낼 수 있다. P08a `2,3,1,1,3,3` → 행 (2,3,1),(1,3,3) → 횟수 Read(3) (실제 둘 다 1). P08b → Read(3)/Read(2) (실제 Conflict).
- 최소 수정안: 여러 줄을 묶어 만든 행이 하나라도 있고 표의 행이 2개 이상이면 `trusted = false`(약 하나 표에서만 줄 분할 묶음을 허용 — T04·T05는 그대로 통과). P08a/b fixture 추가.

### F5 — Low / 조사: 머리글 검출이 라벨형 값 줄과 처방전에도 걸린다
- P17: 기존 F11 형식(`1회 투약량: 1정` / `1일 투여횟수: 3` / `총 투약일수: 7`)도 3줄 머리글로 인식되어 그 뒤 일반 줄 3개 안의 숫자 셋을 행으로 읽는다(현재 결과는 Conflict라 안전). 머리글 줄에 숫자 값(`:N`)이 있으면 표 머리글로 보지 않는 편이 의도에 맞다.
- P13: 처방전 서식(같은 머리글)이 Confirm·Read가 된다. 값 자체는 처방과 같지만 "약봉투" 범위 밖 문서다 — 제품 결정 항목.

## 질문 (3) "불신 표가 좋은 문구 값도 지움"에 대한 판단

안전하고 적절하다. 같은 봉투에 서로 맞지 않을 수 있는 출처가 있을 때 한쪽을 골라 Read로 두지 않는 것은 기존 P5(범위 밖 후보 하나면 그 필드 NotRead)와 같은 원칙이고, 손글씨 문구는 실제로 거의 읽히지 않으므로 잃는 인식률도 작다(사용자는 직접 입력으로 간다). 다만 현재 구현은 **이 보수 규칙이 숫자만 있는 줄과 범위 밖 값에만 적용되고, 실제로 더 흔한 깨진 행(F1)·잘린 표(F2)에는 적용되지 않아** 일관성이 없다. 규칙은 유지하고 F1·F2로 적용 범위를 넓히는 것을 권한다.

## AC·회귀

| 항목 | 결과 | 근거 |
|---|---|---|
| 기존 fixture(ENVELOPE/NON/AMBIGUOUS/EDGE) 회귀 | DONE | pill 테스트 44건 통과(후보 그대로) |
| gate G1 wrong-Read 0 (fixture 기준) | DONE(fixture) / **FAIL(프로브)** | `safetyGates` 통과, 그러나 F1·F2·F4 입력에서 wrong-Read |
| 표 양성 T01–T13, 음성 TN01–TN09 | DONE | `printedDosingTable`, `printedDosingTableNegatives` 통과 |
| 투약량·약품명 저장 안 함 | DONE | 행의 `r[0]`은 버림, evidence는 `투약표 횟수N/일수N`만. 행 줄(`(…)` 시작)은 `drugName`에 걸리지 않음 |
| fixture 개인정보 | DONE | `홍○○`, `000-0000-0000`, `123-45-67890`(모양만), 약품명은 허용 목록; `FixtureHygieneTest` id 검사 추가 |
| 새 시험이 변경 없이 실패하는가 | DONE | 뮤테이션 시 7건 실패 |
| 범위 밖 변경 | 없음 | UI·동기화·캡처 미변경, 문서 §6.1-b·보고서만 추가 |

## 시험 품질

양성 시험은 변경을 검출한다. 빠진 사례: 깨진 글자 행(반 알, `l`, 누락 셀), 행 사이 일반 줄 3개 이상, 11개 이상 행, 열 순서 OCR, 불신 표의 `FivePlusPerDay`. F1–F4 수정과 함께 위 프로브 입력을 fixture로 넣을 것.

## 잔여 위험

- `OcrLine`에 좌표가 없어 열 정렬을 확인할 수 없다. 텍스트 휴리스틱만으로는 셀 하나가 빠진 행(P16: 함량 숫자 `5` + 일수 칸 누락 → (5,1,2)로 읽힘)을 완전히 막을 수 없다. 좌표(bounding box)를 adapter에서 넘기는 것이 근본 대책.
- 실제 OCR 사진으로 한 end-to-end 확인 없음(합성 줄만). Basic QA의 인쇄 사진 측정에 반 알 행·다약제·설명 줄이 긴 봉투를 넣어야 한다.
- 전체 `testDebugUnitTest`·`iosX64Test`는 이 리뷰에서 재실행하지 않았다.
