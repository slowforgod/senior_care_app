# Code Review — 가족에게 하루 소식·응급 알림 서버 T1–T4

```text
Task / Base / Reviewed candidate: family-sharing-2026-12-11 / 4a93f29 / claude/loving-hopper-38528b @ 301bd5a (clean)
Date: 2026-12-14
Reviewers: Claude Opus 5.5 새 컨텍스트 2명, 읽기 전용 병렬
  - 요구사항·AC 검토자
  - 안전·경계 검토자
  - 담당(부모)이 finding 병합·중요도 판정, 핵심 finding을 코드에서 직접 재확인
Limit: 구현과 같은 제공자·모델 계열의 검토다.
Status: NEEDS_CHANGES
```

## Scope

- 17개 파일 전부 읽음(+2633/−65). 범위 밖 변경 없음.
- T0(APNs probe)·T5(발송·cron)·T6–T8(앱)이 빠진 것은 계획된 범위 밖이다.

## Acceptance

| AC | 판정 | 비고 |
|---|---|---|
| 01 | PARTIAL | 서버 DONE. 동의 UI는 T6 |
| 02 | PARTIAL | 서버 DONE. UI는 T6·T7 |
| 03 | DONE (서버) | 앱 화면은 T7 |
| 04 | 범위 밖 | T5 |
| 05 | PARTIAL | 요약 판단어 금칙 테스트 없음 (F8) |
| 06 | PARTIAL | fake 발송만 있음. T0·T5 |
| 07 | PARTIAL | 서버 DONE. 앱 대기열은 T6 |
| 08 | PARTIAL | `families` 의미 결함 (F4) |
| 09 | DONE (서버) | |
| 10 | DONE (서버) | 앱 outbox는 T6 |
| 11 | DONE | |
| 12 | DONE | push 로그는 T5 |
| 13 | DONE (서버) | |

스키마 0004, 라우트, 역할, 오류 코드는 설계 §4.1–4.3과 일치한다.

## Findings

### 다음 단계 전에 수정

**F1 — P1** `relay/src/family.ts:884-889` readFeed

- **재현 조건:** 공유 동의 버전이 허용 목록에서 빠진다(`needs_reconsent`). 이 상태에서 사용자가 체크인에 응답하고 가족이 feed를 조회한다.
- **결함:** 링크 조회에 `consent_version` 조건이 없다.
- **영향:** 유효하지 않은 동의로 건강 요약이 가족에게 계속 보인다.
- **Fix:** 조회 조건에 `s.consent_version IN (허용 목록)`를 넣는다. 조건에 걸리면 빈 소식을 돌려준다. 회귀 테스트를 추가한다.

**F2 — P2** `family.ts:794-820` 초대 코드 실패 상한

- **결함:** 실패 횟수를 읽고 판정한 뒤 실패 후에 올리는 구조라 원자적이지 않다.
- **영향:** 동시 요청을 보내면 하루 10회·전체 200회 상한을 넘을 수 있다. 설계 §4.2의 추측 성공 확률 상한이 깨진다.
- **Fix:** `INSERT … ON CONFLICT DO UPDATE SET failures=failures+1 RETURNING failures`로 먼저 센 다음 판정한다.

**F3 — P2** `family.ts:252-256` topicLine

- **재현 조건:** 사용자가 "저혈압", "혈당이 낮을 때"처럼 묻는다.
- **결함:** 키워드를 부분 문자열로 맞춘다.
- **영향:** 가족에게 "고혈압 · …", "당뇨병 · …"으로 보인다. 실제 RAG 데이터로 재현했다. 사용자가 묻지 않은 병명이 표시되는 것으로, 의료 표현 반목표에 해당한다.
- **Fix 후보:** 가족 주제 줄 전용 제외어(저혈압·저혈당 등)를 둔다. 또는 질문에 질환 label이 그대로 있을 때만 병명을 붙인다. → **현 결정**

**F4 — P2** `family.ts:316-321, 375-386` recordAlert `families`

- **결함:** 실제로 받은 가족이 아니라 연결된 가족 전원을 돌려준다. 중복 응답은 현재 목록을 돌려준다.
- **영향:** 받지 못한 가족까지 앱에 "알렸어요"로 표시된다. AC-08 위반이다.
- **Fix:** `FamilyPushResult`가 받은 가족 목록을 돌려주게 한다. 중복 응답은 저장된 첫 결과를 쓴다.

**F8 — P2** 테스트 누락 (설계 §7 AC-05)

- **결함:** 체크인 요약에 판단어가 섞였을 때 가족 소식에 그대로 노출되는지 보는 사례가 없다.
- **영향:** AC-05 "건강 상태 판정 문구 없음"을 뒷받침할 근거가 없다.
- **Fix:** 사례를 추가하고, 노출되면 출력 gate를 둔다.

### T5 전에 수정 (현재는 `NO_PUSH`라 잠재 결함)

**F5 — P2** `relay/src/checkin.ts:604-620`

- **결함:** 서버 응급 기록(`recordAlert` → 발송)을 await한 뒤에 SSE를 끝낸다.
- **영향:** APNs가 느리면 사용자에게 가는 119 안내가 늦어진다.
- **Fix:** 응답을 먼저 보내고 발송은 `ctx.waitUntil` 또는 재시도 job에 맡긴다.

### 현 결정 필요

**F6 — P2** `qa/normalizer.ts:89-90`, `checkin.ts:362-367`, ask.ts `recordServerAlert`

- **결함:** 감지기 예외로 생긴 fail-safe "emergency"가 가족에게 실제 응급처럼 전송된다.
- **결정할 것:** fail-safe를 가족 알림에서 뺄지.

**F7 — P2** `family.ts:608-611`

- **재현 조건:** 기본 동의 버전이 갱신됐고 사용자가 아직 재동의하지 않았다.
- **결함:** `POST /v1/family/alerts`가 409를 돌려주고, 설계 §5.3에 따라 앱은 그 항목을 대기열에서 지운다.
- **영향:** 공유 동의가 유효한데도 응급 알림이 가족에게 가지 않는다.
- **결정할 것:** alerts 라우트는 공유 동의만 볼지, 409를 앱이 보존하는 상태로 바꿀지.

### P3

- `family.ts:640`: 공유를 끈 뒤 다시 켜면 같은 버전 동의 행의 `agreed_at`이 갱신되지 않는다. 감사 기록상 마지막 상태가 "철회"로 남는다. 구현자 §4-6의 철회 이력 1행 문제와 함께 정리한다.
- `family.ts:130`, `auth.ts:301`: push_tokens 정리 대상을 batch 밖에서 먼저 읽는다. 그 사이에 연결된 가족은 정리에서 빠진다.
- `data.ts:135`: 설계 §5.2는 "200"이지만 코드는 204다. 설계 문구만 고친다.

### 조사 항목 (T5·T6 리뷰에서 확인)

- `family.ts:487-500`: 멈춘 `sending`을 `received_at` 기준으로 판정한다. cron이 겹쳐 실행되면 중복 발송할 수 있다.
- 대화 단건 삭제 뒤 앱 대기열이 같은 alert_id를 다시 보내면 기록이 되살아난다. 서버에 tombstone이 없다.
- `no_config`는 `no_token`으로 저장되고 재시도하지 않는다. T5에서 설정이 빠지면 알림이 조용히 사라진다.
- 구현자 §4-7: 연결 후 토큰을 다시 등록해야 한다. T7 계약에 명시한다.
- D1 문법(`INSERT…SELECT…ON CONFLICT`, rowid, batch `meta.changes`)은 FakeD1(node:sqlite)로만 확인했다.

## 구현자 §4 결정 중 현 확인 대상

1. 거절 유형별 주제 문구
2. empty·out_of_scope 질문은 주제 줄을 만들지 않음
3. 철회 이력을 1행만 남김
4. 질환 키워드 오탐 (= F3)

나머지(no_config, 재시도 6회, 같은 코드 재입력, members 배열)는 설계와 맞는다.

## Checks

- 2026-12-14 08:51 KST, Darwin 25.6.0, Node v23.
- `cd relay && npm test` → exit 0. 211건 중 pass 203, fail 0, skip 8. skip 8건은 `build/app-assets` 없음으로 인한 기존 RAG golden이다. 두 리뷰어가 각각 실행했다.
- `npx tsc --noEmit` → exit 0.
- 원격 D1과 배포는 건드리지 않았다.

## QA handoff (수정 후보가 Code Review를 다시 통과한 뒤)

- `wrangler dev --local`에서 확인할 흐름:
  - 0004 migration 적용
  - 공유 켜기 → 초대 → 연결 → 소식 조회
  - 한 명 끊기 / 마지막 가족 끊기
  - 탈퇴 (member·family 각각)
  - 역할 충돌 로그인
  - 연결 전 날짜의 before_link
  - needs_reconsent 상태의 소식 조회

## 현 결정 (2026-12-14)

- **F3:** 가족 소식에서 Q&A 주제 줄을 없앤다. 가족에게는 체크인 요약과 응급 알림만 간다. 건강 질문 기록은 가족에게 보내지 않는다. 같은 수정 라운드에서 처리한다.
- **F6:** 감지기 예외로 생긴 fail-safe 응급도 가족에게 보낸다. 현재 동작을 유지하며 코드는 바꾸지 않는다.
- **F7:** `POST /v1/family/alerts`는 가족 공유 동의만 확인한다. 기본 동의 버전이 갱신되어도 응급 알림을 버리지 않는다.
- **F8:** 체크인 요약은 판단어 gate 없이 그대로 보낸다. 건너뛴(skip) 실패 테스트는 지웠다.
- **수정 라운드 1·2:** 구현 agent(Sonnet 5.5)가 처리했다. 처리 내용은 `harness/03-implementation/family-sharing-2026-12-11/plan.md`에 있다. 수정된 후보는 새 컨텍스트에서 Code Review를 다시 받아야 하며, 이 리뷰의 판정을 새 후보에 쓰지 않는다.

## 재검토 (2026-12-14, 후보 a715ff4)

- **검토자:** Opus 5.5, 새 컨텍스트, 읽기 전용. 대상은 4a93f29..a715ff4 전체이고, 수정분은 301bd5a..a715ff4다.
- **Status: PASS.** 차단 결함은 없다.
- **finding별 결과:**
  - F1·F2·F4·F5(checkin)·F7은 고쳐졌다.
  - F3 주제 줄 제거는 완료됐다(grep 0건, 삭제 경로 테스트 통과).
  - F6·F8은 현 결정대로 바꾸지 않았다.
- **N1 (P3)** `family.ts:337-349`
  - **결함:** rate_limited 행의 `notified_links`를 지금 토큰을 가진 링크 전원으로 채운다. 제한의 원인이 된 행이 실제로 도달한 링크가 아니다.
  - **영향:** 받지 못한 가족이 "알렸어요"에 나올 수 있다(좁은 조건).
  - **Fix:** 원인 행의 `notified_links`를 복사한다. 그 행이 `sending`이면 `[]`로 둔다.
  - T5 전에 고치기를 권한다.
- **조사 항목 (T5·T6에서 확인):**
  - `waitUntil` 안에서 발송이 실패하면 행이 `sending`으로 남는다. 재시도 cron은 아직 연결되지 않았다.
  - 그렇게 남은 `sending` 행이 1시간 동안 같은 종류 알림을 막는다.
  - 발송이 미뤄지는 동안 앱이 같은 응급을 보고하면 `pending`, `families: []`를 받는다.
  - D1 문법(`UPSERT…RETURNING` 등)은 FakeD1(node:sqlite)에서만 검증했다.
- **Checks:**
  - `npm test` exit 0. 215건 중 pass 207, skip 8(RAG golden).
  - `tsc` exit 0.
- **Coverage gaps:**
  - design.md 본문은 상단 노트로만 무효화돼 있다. 본문 갱신은 Architecture 몫이다.
  - 실제 Workers의 `waitUntil`과 D1 동작은 검증하지 않았다.
- **다음 단계 Basic QA:** `wrangler dev --local`에서 로컬 D1을 새로 만들고 아래 흐름을 확인한다.
  - 공유 → 초대 → 연결 → 소식
  - needs_reconsent 상태에서 소식이 비어 있음
  - 기본 동의가 낡은 상태에서 alerts가 200
  - 틀린 코드 10회 뒤 429
  - 끊기·끄기·탈퇴와 대화 단건·전체 삭제 뒤 `family_alerts`가 0행
  - checkin 응급 응답이 바로 옴
