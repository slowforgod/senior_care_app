# dose-ledger-2026-12-13 — Planning (scope)

```text
Task / Stage / Attempt: dose-ledger-2026-12-13 / Planning / 1
Role: Claude Opus 5.5 (부모 세션 직접 작성). 보조 agent를 생략했다. 제품 결정은 현과 질문 5개로 직접 정했다(2026-12-13 아키텍처 점검의 grilling).
  기준 문서 대조도 부모가 했다.
Request (현, 2026-12-13): 아키텍처 점검의 1순위 후보 "Dose ledger"로 간다. 상태는 "복용함" 하나만 둔다.
Mode: EXPAND_SCOPE. 현이 요청한 동작 변경이다(3가지 기록 → 복용함/미복용, 알림 버튼 3개 → 1개).
  구조 정리(Dose ledger)는 이 동작을 한 곳에서 판정하기 위한 수단이다.
Base: multi-schedule 24d6925 (복용함 체크·체크 풀기 확인·일정 ID 묶음, 리뷰 PASS). voice-qa-m0에는 아직 합치지 않았다.
Inputs read:
  - product/MVP-요구사항.md §6.2·§6.3
  - docs/ux/시니어-UX-UI-지침.md 31행
  - research/연구윤리-및-동의-절차.md 16·68행
  - CONTEXT.md
  - 화면: feature/medication/MedicationFlowScreen.kt (todayGroups, doseTaken, doseStatusText)
  - 알림 계획: alarm/MedicationNotifications.kt (answeredDoses, followUps, FOLLOW_UP_*, slotKey→CareEngine.alarmKey)
  - 엔진: data/engine/CareEngine.kt (recordAlarmResult, isRecalculable, NO_RESPONSE_AFTER 3h, MATCH_WINDOW 2h)
  - 알림 adapter: iosMain IosMedicationNotifier.kt (category·3 action, handleResponse, ANSWERED_MATCH_MS 3h)
    androidMain AndroidMedicationNotifier.kt (ACTION_* 3개, ANSWERED_MATCH_MS 3h)
  - contracts/mvp-v1 fixtures 08·09
  - harness/02-architecture/family-sharing-2026-12-11/design.md 21행 (복약 기록 전달은 범위 밖)
```

## 현재 상태 (사실)

- **앱 화면** (24d6925)
  - 시간마다 `복용함` 체크 하나를 둔다. 체크하면 `taken`이 기록된다.
  - 체크를 풀면 한 번 묻는다. 확인하면 `skipped`가 기록된다.
  - `taken`이 아닌 것은 모두 "미복용"으로 보인다. 이유가 있으면 붙인다("시간이 지났어요", "알림 실패").
- **알림 버튼**은 아직 3개(`약 먹음 / 약 안 먹음 / 기억이 안남`)다. iOS category 하나에 action 3개, Android action 3개다.
- **후속 알림**: 그 시간대에 "답하지 않은"(`Responded`가 아닌) 일정이 있으면 10분 간격으로 최대 5번 더 울린다(`FOLLOW_UP_COUNT=5`, `FOLLOW_UP_MINUTES=10`).
  문구는 "아직 약 먹음을 누르지 않으셨어요"다. 그래서 `skipped`·`unsure`를 기록해도 후속 알림이 멈춘다.
  - 화면의 체크 풀기 확인 문구도 이 동작에 맞춰 "이 시간의 다시 알림도 멈춰요"로 되어 있다.
- **엔진의 알림 버튼 기록**: 그 시간대 일정 중 "아직 답하지 않은" 복용분에만 기록한다. multi-schedule Architecture Q2 결정이다.
  - 결과: 앱에서 체크를 풀어 `skipped`가 된 복용분은 알림의 `약 먹음`을 눌러도 기록되지 않는다.
- **복용분 판정 규칙이 흩어진 곳**: 화면, NotificationPlanner, iOS·Android adapter(각자 3h 상수), 엔진이다. 곳마다 기준 키가 다르다(scheduleId / scheduleId+시각 / alarmKey / 3h 창).
- **저장 값·동기화**: `user_result ∈ taken|skipped|unsure`, `system_status ∈ scheduled|responded|no_response|notification_failed`다(contracts/mvp-v1).

## Goal / User

알림이나 앱에서 "복용함" 하나만 누르면 되는 어르신이 대상이다. 약을 먹고 복용함을 누르면 앱·알림·다시 알림이 모두 같은 상태를 본다. 누르지 않았으면 미복용으로 남고, 정해진 횟수만큼 다시 알려 준다. 화면과 알림이 서로 다른 판단을 하지 않는다.

## Decisions (현 승인, 2026-12-13)

| # | 결정 | 영향 |
|---|---|---|
| D1 | 복용분 상태는 **복용함 / 미복용** 둘뿐이다. 복용함은 `taken`이 기록된 것이다. 아무 기록 없음, `skipped`, `unsure`는 모두 미복용이다. | 화면·알림·후속 알림의 판정 기준 |
| D2 | **저장 값과 동기화 형식은 바꾸지 않는다.** `taken/skipped/unsure`, `system_status`, sync-event v1.0을 그대로 쓰고, 이미 있는 `skipped/unsure` 기록도 그대로 둔다(화면에는 미복용). | 계약·relay 변경 없음 |
| D3 | **후속 알림은 복용함이 기록될 때만 멈춘다.** 미복용이면 기존 규칙(10분×최대 5번)대로 울린다. | NotificationPlanner, 알림 취소 |
| D4 | 잠금화면 알림 버튼은 **`복용함` 하나**로 줄인다(iOS·Android). | category/action 변경 |
| D5 | 1단계 범위는 Dose ledger에 (a) 화면, (b) NotificationPlanner, (c) 알림 adapter의 매칭 기준을 모으는 것이다. 엔진은 **알림 버튼 기록 대상 판정 하나만** 바꾼다. "아직 답 안 함" → "아직 복용함 아님"(Q2를 좁힘). 엔진의 복용분 생성, 2h 매칭, event 조립은 그대로 둔다. | 엔진 1곳 변경. 나머지는 2단계 |
| D6 | Dose ledger는 `domain/care/DoseLedger.kt`에 둔다. `CareSnapshot`·현재 시각·시간대만 받는 순수 module이다. | Architecture가 interface를 정한다 |
| D7 | 파이프라인: Architecture(Opus) → Implementation → Code Review(Opus) → QA. QA에 **현 iPhone 실기기 알림 확인**을 반드시 넣는다. | |
| D8 | (2026-12-13, 24d6925) 앱에서 체크를 풀면 한 번 묻고 `skipped`를 기록한다. D1에 따라 이제 미복용과 같다. | 확인 문구 수정 필요(Q2) |

### 예전 결정·기준 문서와의 충돌

| 기존 | 바뀜 | 근거 |
|---|---|---|
| MVP §6.2 107행: 알림에 `약 먹음 / 약 안 먹음 / 기억이 안남` 버튼 | `복용함` 버튼 하나 | D4 |
| MVP §6.3 112행: 알람 건마다 셋 중 하나를 기록 | 복용함만 기록. 저장 값은 그대로 | D1·D2 |
| MVP §6.3 113행: 화면 표시 예정 / 선택값 / 아직 기록 안 함 / 알림 실패 | 복용함 / 미복용(+이유) | 12-12·12-13 현 결정, 24d6925 |
| MVP §5 74행 흐름 8 | 복용함 하나 | D4 |
| 시니어 UX 지침 31행: 확정 문구 "약 먹음 / 약 안 먹음 / 기억이 안남"(화면·알림 버튼) | `복용함` / `미복용` | D1·D4 |
| multi-schedule Architecture Q2: 알림 버튼은 답하지 않은 일정만 기록 | 복용함이 아닌 일정만 기록 | D5 |
| multi-schedule scope AC-08·AC-09: 일정별 3가지 기록, 미응답 일정이 남을 때 재알림 | 복용함 체크, 미복용 일정이 남을 때 재알림 | D1·D3 |

연구 동의(연구윤리 16·68행)의 수집 항목은 "복약 순응도 기록"이다. 범주가 줄어들 뿐 새로 수집하는 것은 없으므로 동의 변경은 필요 없다고 본다. 확정은 현이 한다(Q4).

## In scope

- `DoseLedger` 순수 module: 오늘 일정별 복용분 목록, 복용함 판정, 시간대별 미복용 일정, 치울 알림, 시간대 key, 알림 매칭 기준.
- 화면(`todayGroups`, `doseTaken`, `doseStatusText`), NotificationPlanner(`answeredDoses`, `followUps`, `slotKey`), iOS·Android adapter의 매칭이 ledger를 쓰도록 바꾼다.
- 후속 알림 판정을 "답함"에서 "복용함"으로 바꾼다. 후속 알림 문구와 체크 풀기 확인 문구를 고친다(Q1·Q2).
- 알림 category/action을 `복용함` 하나로 바꾼다(iOS·Android). 옛 action id(`skipped`/`unsure`)가 들어와도 안전하게 처리한다.
- 엔진의 알림 버튼 기록 대상 판정을 "복용함 아님"으로 바꾼다.
- 화면과 알림이 같은 snapshot에서 같은 답을 내는지 확인하는 합의 테스트.
- MVP §5·§6.2·§6.3과 시니어 UX 지침 31행 개정 초안. 확정은 현(Q3).

## Out of scope

- 엔진의 복용분 생성 경로 정리(refresh / 알림 응답 / restore·merge), 2h `MATCH_WINDOW`, event 조립. 아키텍처 점검 후보 4(2단계).
- 기록 interface를 한 번 호출로 줄이는 `recordDose`(후보 2), 알림 동기화 snapshot 통일(후보 3). 별도 작업.
- 체크를 풀 때 "기록 없음"으로 되돌리는 새 엔진 명령. 계속 `skipped`를 기록한다.
- 저장 값·sync-event·relay·서버 데이터 변경, 기존 `skipped/unsure` 기록 이전.
- 가족에게 복약 기록 전달(가족 공유 범위 밖).
- 배포, voice-qa-m0 병합(현 결정 대기).

## Acceptance criteria

판정
- **AC-01** 같은 `CareSnapshot`·시각·시간대에서, 화면이 복용함으로 보이는 복용분 집합과 알림 쪽이 "멈춤·치움" 대상으로 보는 복용분 집합이 같다. 표 기반 합의 테스트로 확인하며, 사례는 다음과 같다.
  - `taken`, `skipped`, `unsure`, 기록 없음(`scheduled`), `no_response`, `notification_failed`
  - 지운 일정의 남은 기록
  - 번호가 같은 두 일정
- **AC-02** `skipped`나 `unsure`가 기록된 복용분은 화면에 미복용(빈 체크)으로 보인다. 저장 값은 바뀌지 않는다.

알림
- **AC-03** 알림(첫 알림과 후속 알림)에는 버튼이 `복용함` 하나만 있다(iOS·Android). 잠금화면 문구에 약·질병 이름이 없다(기존 유지).
- **AC-04** 알림의 `복용함`을 누르면 그 시간대의 복용함이 아닌 일정 모두에 `taken`이 기록된다. 이미 `skipped`인 복용분도 포함한다. 이미 복용함인 복용분은 건드리지 않는다.
- **AC-05** 후속 알림은 그 시간대에 복용함이 아닌 일정이 하나라도 있으면 10분 간격으로 최대 5번 울린다. 모두 복용함이 되면 남은 후속 알림이 취소되고 이미 뜬 알림도 치워진다. 문구에는 복용함이 아닌 일정만 나온다.
- **AC-06** 앱에서 체크를 풀어 `skipped`가 되면 후속 알림 규칙상 미복용이다. 아직 오지 않은 후속 알림은 다시 예약되고 이미 지난 것은 다시 울리지 않는다. 확인 문구가 이 동작과 맞다(Q2).
- **AC-07** 업데이트 전에 떠 있던 3버튼 알림에서 `약 안 먹음`·`기억이 안남`을 눌러도 앱이 죽지 않는다. 그 값이 기록되면 미복용으로 보이고 후속 알림은 멈추지 않는다(Architecture가 처리 방식을 정하고 iOS에서 실제 표시를 확인).
- **AC-08** 알림 adapter(iOS·Android)는 이미 뜬 알림과 복용분을 맞출 때 ledger의 같은 기준을 쓴다. 3h 상수 중복이 없다.

화면
- **AC-09** 오늘 목록은 지금(24d6925)과 같게 보인다. 일정별 상자, 복용함 체크, 미복용 이유 글자, 지운 일정 숨김, 체크 풀기 확인이 유지된다. 바뀌는 것은 확인 문구(Q2)뿐이다.

회귀·기기
- **AC-10** 기존 단위 테스트와 iOS UI 테스트 중 복약 흐름이 통과한다. 알림 계획 테스트는 "복용함 기준"으로 기대값을 바꾼다.
- **AC-11** 현 iPhone 실기기에서 다음을 확인한다(QA).
  - 알림에 버튼이 하나만 있다.
  - 복용함을 누르면 앱에 초록 체크가 되고 후속 알림이 멈춘다.
  - 누르지 않으면 10분 뒤 다시 알린다.
  - 앱에서 체크를 풀면 남은 후속 알림이 다시 울린다.

## Constraints / Dependencies

- 알림이 멈추는 조건이 바뀌므로 의료 안전에 걸린다. CLAUDE.md 기준 Architecture와 Code Review는 Opus 5.5다. 엔진 판정 변경도 Opus로 리뷰한다.
- 동기화 계약·relay를 바꾸지 않으므로 relay 선배포 같은 순서 제약은 없다.
- 실기기 확인에는 현 iPhone이 Mac에 연결돼 있어야 한다(12-13 현재 unavailable).
- 가족 공유 작업(voice-qa-m0, 별도 worktree)과 파일이 겹치는지는 Architecture가 확인한다. 알림 bridge `iOSApp.swift`를 같이 건드릴 수 있다.
- multi-schedule이 아직 voice-qa-m0에 병합되지 않았다. 이 작업은 multi-schedule 위에 쌓인다.

## Open questions (현에게, 각 추천안)

- **Q1 후속 알림 문구.** 지금은 "아직 약 먹음을 누르지 않으셨어요"이다.
  - 추천: **"아직 복용함을 누르지 않으셨어요"**. 버튼 이름과 같게 맞춘다.
- **Q2 체크 풀기 확인 문구.** 지금은 "체크를 풀면 '약 안 먹음'으로 기록되고, 이 시간의 다시 알림도 멈춰요. 체크를 풀까요?"인데, D3에 따라 틀린 말이 된다.
  - 추천: **"체크를 풀면 미복용으로 바뀌어요. 체크를 풀까요?"**
  - 다시 알림 얘기는 뺀다. 체크를 푸는 시점에 이미 후속 알림 시간이 지났을 수도 있어서, 울린다고 약속하지 않는다.
- **Q3 기준 문서 개정.** MVP §5 흐름 8, §6.2 107행, §6.3 112·113행과 시니어 UX 지침 31행을 D1·D4에 맞게 고친다.
  - 추천: **이 Planning과 함께 개정 초안을 쓰고 현이 확정한다.** 문서와 코드가 다르면 리뷰가 매번 걸린다.
- **Q4 연구 동의.** 수집 범주가 줄어드는 변경이라 동의서 수정은 필요 없다고 본다.
  - 추천: **변경 없음으로 확정.** 연구 분석에서 `skipped`/`unsure` 구분을 쓰기로 한 계획이 있다면 알려 달라.

## Answers (현, 2026-12-13)

- **Q1 그대로.** 후속 알림 문구는 "아직 약 먹음을 누르지 않으셨어요"를 유지한다.
- **Q2 그대로.** 체크 풀기 확인 문구를 유지한다. 다만 "이 시간의 다시 알림도 멈춰요"는 D3과 맞지 않는다(AC-06). Architecture 시작 전에 현에게 다시 확인한다.
- **Q3 진행.** MVP §5 흐름 8, §6.2, §6.3, §6.8(동기화 문장)과 시니어 UX 지침 지침 4를 D1·D4에 맞게 개정했다(이 커밋).
- **Q4 변경 없음.** 연구 동의서는 바꾸지 않는다.

## Next

Q1–Q4 답을 받은 뒤 Architecture(Opus 5.5)로 간다. 단계가 바뀌므로 새 세션에서 이 파일과 `CONTEXT.md`를 입력으로 시작한다.

Architecture가 정할 것:
- ledger interface
- 옛 action id 처리(AC-07)
- iOS가 이미 뜬 알림의 action을 새 category로 다시 그리는지(probe)
- 엔진 판정 변경의 테스트
- 가족 공유와 파일 겹침
