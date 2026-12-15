# 가족에게 하루 소식 전하기 — Implementation (서버 T1–T4)

```text
Task / Approved plan / Architecture: family-sharing-2026-12-11 / harness/01-planning/family-sharing-2026-12-11/scope.md (728b08d) / harness/02-architecture/family-sharing-2026-12-11/design.md (4a93f29)
Review base: 4a93f29 (claude/loving-hopper-38528b)
Candidate: 이 문서를 담은 커밋 (relay/ 서버만)
Implementer: Claude Opus 5.5 (CLAUDE.md: 개인정보·삭제·의료 안전이 걸린 첫 구현)
Status: READY_FOR_REVIEW (T1–T4 범위). T0 APNs probe·T5 이후는 이번 범위 밖
```

## 1. 범위

| 포함 (설계 §8) | 제외 |
|---|---|
| T1 마이그레이션 `0004`, 역할(member/family) 로그인·`findSession`/`authenticate()` 역할 검사, `USER_DATA_TABLES`, 스키마 대조 테스트(`PRAGMA foreign_key_list`) | T0 Workers→APNs probe (현의 Apple 푸시 키 필요) |
| T2 공유·초대·연결 API (`src/family.ts`) | T5 `push.ts`(APNs)·`family-messages.ts`·`/v1/push/token`·21:30 cron·wrangler `crons` |
| T3 주제 줄·응급 기록(`recordAlert`, 조건부 INSERT)·삭제 연동·90일 purge·5분 재시도 함수 골격 | T6–T8 앱·동의 문구·문서 |
| T4 가족 소식 조회 | 원격 D1 마이그레이션·배포 (현의 결정) |

발송은 `FamilyPush` 인터페이스(`sendAlert`)와 테스트용 fake만 있다. 운영 Worker는 `deps.push`가 없으므로 `NO_PUSH`(→ `no_config`)로 동작해 응급은 기록만 되고 앱 응답은 `recorded`다(거짓 "알렸어요" 없음).

## 2. Task 분해와 결과

| # | AC | 파일 | 결과 |
|---|---|---|---|
| T1 | AC-03, AC-10(스키마) | `migrations/0004_family_sharing.sql`, `src/auth.ts`, `src/worker.ts`, `src/{ask,checkin,speech,transcribe}.ts`, `src/data.ts`, `test/cloud-history.test.ts`, `test/auth.test.ts` | DONE |
| T2 | AC-01, 02, 09, 13 | `src/family.ts`, `src/worker.ts`(라우팅) | DONE |
| T3 | AC-06(발송은 fake), 07, 10, 11 | `src/ask.ts`, `src/checkin.ts`, `src/history.ts`, `src/data.ts`, `src/family.ts` | DONE |
| T4 | AC-05 | `src/family.ts` | DONE |

## 3. 변경 파일과 의도

- `relay/migrations/0004_family_sharing.sql` (신규): 설계 §4.1 그대로. `users.role` 기본값 `member`.
- `relay/src/family.ts` (신규): 라우트 8개, `recordAlert`·`deliverAlert`(1시간 제한·즉시 1회 재시도), `runAlertRetry`(5분 cron 골격, 미연결), `topicLine`·`storeFamilyTopic`, `readFeed`, 삭제·purge 헬퍼, `linkRemovalStatements`(마지막 가족 끊김 조건부 삭제 + 받는 사람 없는 가족의 토큰 삭제).
- `relay/src/auth.ts`: 로그인 본문 선택 키 `role`, 역할별 필수 동의(`family_account`)와 버전 목록(`FAMILY_CONSENT_VERSIONS = family-2026-12-11-draft`), 역할 충돌 409(배치의 모든 문장을 `role = ?`로 가드 → 아무것도 바뀌지 않음), `findSession`이 `role` 반환(알 수 없는 값은 null), `/v1/me`·로그인 응답에 `role`, `USER_DATA_TABLES`에 8항목(`family_links`는 두 열), `deleteUserData(db, userId, now)`가 가족 탈퇴 시 연결된 사용자의 '마지막 가족' 정리를 같은 batch에 넣음.
- `relay/src/worker.ts`: `authenticate()`가 family 세션에 `"wrong_role"` 반환(member 전용 검사 한 곳), `AuthResult.role`, `LogEntry` outcome·`family_write`·`family_alert`, `Deps.push`, `/v1/family/*` 라우팅.
- `relay/src/{ask,checkin,speech,transcribe}.ts`: `wrong_role` → 403. `ask.ts`는 턴이 `stored`일 때 주제 줄을 쓰고, 서버 응급 stop이면 `recordAlert(source=ask)`. `checkin.ts`는 응급 stop이면 `recordAlert(source=checkin_<slot>)`.
- `relay/src/data.ts`: family 세션 403, 단건 삭제가 턴 없이도 주제·응급을 지움(F5), 전체 삭제 cutoff에 주제(created_at)·응급(detected_at).
- `relay/src/history.ts`: 일일 purge에 `purgeFamilyData`.
- `relay/src/rag/retrieval.ts`: `Topics` 타입에 `label?`(이미 데이터에 있는 값을 타입에 드러냄. 동작 변화 없음).

## 4. 구현 중 정한 것 (설계가 열어 둔 세부, 리뷰 확인 요청)

1. **주제 줄 거절 문구**: 설계 예시는 `dose_change`만 있어 나머지를 정했다 — `doctor_judgment` "진료·처방에 관한 질문", `diagnosis` "증상·검사 수치에 관한 질문", `personal_deficiency` "영양 섭취에 관한 질문", 그 밖은 "그 밖의 건강 질문". 현 확인 대상.
2. **주제를 만들지 않는 경우**: emergency(설계), `empty`·`out_of_scope`(건강 질문이 아닐 수 있어 "그 밖의 건강 질문"도 부정확). 출처 chunk의 field가 없으면 질환명이 있을 때 "○○에 관한 질문", 없으면 "그 밖의 건강 질문".
3. **`no_config`(푸시 미설정)**: 저장값을 `no_token`으로 둔다 → 응답 `recorded`, 재시도 cron 대상 아님. T5에서 실제 발송이 붙으면 이 분기는 설정 누락 때만 탄다.
4. **재시도 횟수**: 요청 안 2회(첫 시도 + 즉시 1회) + cron 1회씩 → `attempts < 6`이면 최대 6회, 약 20분. 설계 §4.6 "약 30분 안에 6번"과 같은 상한이다.
5. **같은 가족이 같은 사용자 코드를 다시 입력**: 기존 링크를 돌려주고 코드는 소진(UNIQUE 쌍).
6. **철회 기록**: `consents(item=family_sharing_withdrawn, version=공유 동의 버전)`. PK가 (user,item,version)이라 같은 버전으로 두 번째 철회하면 `agreed_at`을 최신 시각으로 갱신한다(이력 1행).
7. **링크 제거 시 토큰**: 설계 §5.2 "특정 가족 끊기"의 규칙(받는 사람이 하나도 없으면 그 가족의 push_tokens 삭제)을 공유 끄기·마지막 가족 끊김·사용자 탈퇴에도 같은 헬퍼로 적용했다. T5 앱 쪽은 연결 후 토큰을 다시 등록해야 한다(T7 인계).
8. **소식 응답**: `GET /v1/family/members`는 설계대로 최상위 배열. `before_link`는 범위 밖일 때만 넣는다. 닉네임은 없으면 `null`(앱이 "가족분" 등으로 표시).
9. **질환 키워드**: 설계의 `topics.keywords`를 그대로 써서 "저혈압" 질문은 "혈압" 키워드로 고혈압이 붙을 수 있다(한 질환만 맞으면 붙임). 키워드 데이터 쪽 문제로 남긴다.

## 5. 테스트

| AC | 사례 | 위치 |
|---|---|---|
| AC-01 | 공유 없이 초대 409, 버전 오류·형식 오류·기본 동의 만료 409/400 후 행 0, 동의 → share+consent, 코드 MAC만 저장·1개 유지, 재동의 | `test/family.test.ts` |
| AC-02 | 정상 연결·닉네임 양쪽 표시, 사용됨·만료·틀림 동일 404, 형식 오류 400(미집계), 2명 후 초대·연결 403, 계정 10회·전체 200회 429, 다음 날 해제 | `test/family.test.ts` |
| AC-03 | family 세션으로 member 라우트 18개(chat·ask·checkin·speech·transcribe 포함) 403, member로 family 라우트 4개 403, 쓰기 0; 역할 충돌 409 무변경; 가족 버전 ≠ member 버전; ask·checkin 403 시 상류 호출 0 | `family.test.ts`, `auth.test.ts`, `ask.test.ts`, `checkin.test.ts` |
| AC-05 | 소식 형식, 연결 전 데이터 숨김, symptoms·state 미포함, alert_only, 체크인 꺼짐, 빈 날 200, before_link, 복호화 실패 count, 남의 링크 404, 파라미터 400, 나중 연결 가족의 범위 | `family.test.ts` |
| AC-06 (fake) | 같은 kind 1h rate_limited·다른 kind 발송·1h 후 재발송·늦게 온 보고도 감지 시각 기준, 동시 보고(sending 선행 행) 1건만, duplicate 첫 결과, 즉시 재시도·cron 6회 상한·멈춘 sending 재시도·재시도 시 1h 재판정·24h 지나면 중단, 서버 감지(ask·checkin) 기록과 push에 원문 없음 | `family.test.ts`, `ask.test.ts`, `checkin.test.ts` |
| AC-07 | 기기 시계 +2h에서 오프셋 보정, 30분 sent·5시간 late_sent(late=true)·25시간 too_late(푸시 없음), 잘못된 보고 8종 400·행 0 | `family.test.ts` |
| AC-09 | 끄기 후 공유 행 0·토큰 0·철회 기록·feed 404·재시도 없음·다시 켜도 과거 안 보임, 마지막 가족 끊김(양쪽) = 끄기, 2명 중 1명 끊김, 남의 링크 404, 끄기와 쓰기·연결 순서를 바꾼 경쟁 | `family.test.ts` |
| AC-10 | 단건 삭제(턴 없음·대문자 id)·전체 삭제 cutoff(늦게 도착한 응급 포함)·cutoff 없음, 사용자 탈퇴 후 행 0 + feed 404, `PRAGMA foreign_key_list` 대조(두 열 테이블)·user_id 열 FK 누락 검사 | `family.test.ts`, `cloud-history.test.ts` |
| AC-11 | 89일 보임·90일 안 보임·전일 범위 밖, purge 개수(주제·응급·만료 초대·카운터), 최근 행 유지 | `family.test.ts` |
| AC-12 | 새 라우트 전부와 cron(alert_retry·purge) 로그에 코드·link_id·turn id·토큰·요약·주제·닉네임·user id 없음, 키는 정해진 필드만 | `family.test.ts`, `ask.test.ts` |
| AC-13 | 가족 탈퇴 → 링크·토큰·시도 기록·users 삭제, 그 가족뿐이던 사용자는 끄기, 다른 가족이 있는 사용자는 유지·목록에서 사라짐 | `family.test.ts` |

기존 테스트 수정은 가산 필드(`role`, 로그 counts의 family 항목)와 `deleteUserData`의 `now` 인자 반영뿐이다.

자동 테스트로 확인하지 못한 것: 실제 D1에서의 새 쿼리(`INSERT … SELECT … ON CONFLICT` 등) 실행(FakeD1 = node:sqlite로만 확인. 마이그레이션 적용 자체는 로컬 D1에서 확인, §6), APNs 발송 전체(T0·T5), 체크인 요약 프롬프트의 판단어 금칙(AC-05 문장 품질 — 기존 `checkin.test.ts` 범위, 새 사례 추가 안 함).

## 6. Self-Check

```text
환경: macOS (Darwin 25.6.0), Node v23.11.0, relay/node_modules = 메인 checkout의 node_modules 심볼릭 링크(커밋 안 됨)
cd relay && npx tsc --noEmit                  → exit 0
cd relay && npm test                          → exit 0, tests 211 / pass 203 / fail 0 / skipped 8
  skipped 8 = rag golden 검사(build/app-assets 없음, git-ignored 빌드 산출물) — 변경 전과 같은 skip
git diff --check                              → 출력 없음
CI=1 npx wrangler d1 migrations apply carefull --local --persist-to <scratchpad>/d1
                                              → 0001–0004 ✅ (로컬 임시 DB, 원격 아님)
```

Lint 스크립트는 relay에 없다(`package.json`: test, typecheck만).

## 7. Handoff

```text
Acceptance (서버 쪽): AC-01 DONE, AC-02 DONE, AC-03 DONE, AC-05 DONE(요약 문장 품질은 기존 프롬프트 범위), AC-06 PARTIAL(기록·제한·재시도는 fake로 DONE, 실제 APNs·1분 측정은 T0/T5), AC-07 DONE(서버), AC-09 DONE, AC-10 DONE, AC-11 DONE, AC-12 DONE(새 라우트·cron), AC-13 DONE. AC-04·08은 T5·T6.
Contract changes: 로그인 본문 `role`(선택), 로그인·/v1/me 응답 `role` 추가, /v1/family/* 신설, DELETE /v1/conversations/{id}가 턴 없이 가족 기록만 지워도 204. 앱 Kotlin 타입은 family.ts 파서에 맞춘다(T6·T7).
Remaining risks: §4의 1·3·7·9, 실제 D1에서 새 쿼리 미실행, 재시도 cron·21:30 cron 미연결(T5), APNs probe 결과에 따라 §9-D1.
Review focus: auth.ts 역할 가드와 role_conflict 무변경, linkRemovalStatements의 NOT EXISTS 조건과 batch 순서, recordAlert 조건부 INSERT·1h 판정(rowid), 소식 범위 필터, 로그 내용.
Basic QA targets: wrangler dev --local(로컬 D1)에서 공유 켜기→초대→연결→소식→끊기/끄기→탈퇴 흐름(푸시 제외).
```

## 수정 라운드 1 (2026-12-14)

대상: Code Review(`harness/04-code-review/family-sharing-2026-12-11/review.md`, 후보 301bd5a) F1·F2·F4·F5·F8. 범위 밖(F3·F6·F7, P3)은 건드리지 않았다. 미커밋 변경이며 HEAD는 301bd5a.

| finding | 변경 파일 | 테스트 | 결과 |
|---|---|---|---|
| F1 (P1) readFeed 동의 버전 | `relay/src/family.ts` readFeed: 링크 조회에서 `consent_version`을 읽고 `FAMILY_SHARING_CONSENT_VERSIONS`(sharingActive·needs_reconsent와 같은 목록)에 없으면 요약·주제·알림 없는 빈 소식을 돌려준다. 없는 링크는 그대로 `link_gone`. | `family.test.ts` "AC-05/review F1: …" | 수정 전 RED(요약·주제·알림 노출) → GREEN. 재동의하면 다시 보인다. |
| F2 (P2) 초대 코드 실패 상한 | `family.ts` linkWithCode: 시도를 먼저 `INSERT … ON CONFLICT DO UPDATE … RETURNING failures`로 센 뒤 상한(가족 10, 전체 200) 초과면 429. 전체 상한에 걸리면 가족 카운트를 되돌린다. 성공·이미 연결·`family_full`이면 batch로 되돌리고 0 이하 행은 지운다(purge 카운트 유지). 틀린 코드는 그대로 센다. | `family.test.ts` "AC-02/review F2: concurrent wrong codes …" (Promise.all 30건 → 404 정확히 10, 429 20 / 전체 상한 195에서 12건 → 404 5) | 수정 전 RED → GREEN. 성공은 실패로 세지 않음을 확인. |
| F4 (P2) `families` | `FamilyPushResult.reachedFamilies:number` → `reachedFamilyIds:readonly string[]`. `deliverAlert`는 `{push, reached}`를 돌려주고 `notified` 열에는 도달한 가족 수를 쓴다. `recordAlert` 응답 `families`는 도달한 가족만(발송 실패·토큰 없음·too_late는 `[]`, rate_limited는 토큰 보유 가족). fake 3곳 갱신. | `family.test.ts` "AC-08/review F4: families lists only …", 기존 AC-07·AC-06/08 기대값 갱신(토큰 없는 가족·too_late는 `[]`) | 수정 전 RED → GREEN. **부분 수정(아래 편차).** |
| F5 (P2) 119 안내 지연 | `worker.ts` Deps에 `waitUntil?` 추가, `index.ts` fetch가 `ctx.waitUntil`을 연결. `recordAlert`에 `deferDelivery` 옵션: 행은 동기로 기록(같은 turn id는 이후 중복)하고 발송은 `waitUntil`로 돌린다. `checkin.ts`가 이 옵션을 쓴다. `waitUntil`이 없으면 이전처럼 기다린다. | `checkin.test.ts` "checkin family alert (review F5): …" (게이트에 걸린 fake push에서 응답이 먼저 끝나고, 해제 뒤 `sent`, 재전송은 중복) | 수정 전 RED(500ms 초과) → GREEN. |
| F8 (P2) 판단어 테스트 | `checkin.test.ts` "review F8: …" 추가, `{skip}`. | 요약 `혈압이 높아 위험해 보이고 당뇨가 의심돼요`가 체크인 → 저장 → `readFeed`로 그대로 나온다. skip을 풀고 실행하면 `judgment word reached the family: 위험`으로 실패(확인함). | **결함 확인, 필터 미구현.** 요약의 유일한 방어는 프롬프트 규칙("판단·추측·조언을 쓰지 않는다")이고 서버 필터가 없다. gate 문구(단어 목록·정규식·요약 폐기 등)는 현이 결정. |

### 편차·남은 결정

- **F4 중복 응답의 "첫 결과 영속"은 못 했다.** 스키마에 도달한 가족을 담을 열이 없다(`notified`는 개수). 마이그레이션 0005가 필요해 지시대로 멈췄다. 임시 동작: 중복은 `sent`·`late_sent`·`rate_limited`일 때 지금 토큰을 가진 연결 가족을, 그 밖의 상태는 `[]`를 돌려준다. 첫 발송 뒤 다른 가족이 토큰을 등록하면 중복 응답에 그 가족이 나온다. 이 경우를 `family.test.ts`에 skip 테스트로 남겼다. 결정 필요: 열 추가(예: `notified_links TEXT`)로 첫 결과를 저장할지.
- F5: ask.ts의 서버 응급 기록도 `done` 전에 await하지만(정지 줄은 이미 스트림됨) 이번 finding 범위(checkin.ts) 밖이라 바꾸지 않았다. T5에서 같은 `deferDelivery`를 쓸 수 있다.
- F5: 연기된 발송 중 Worker가 멈추면 행이 `sending`으로 남아 5분 재시도 job(T5 cron 연결 후)이 집는다. 로그의 `family_alert`는 연기된 경우 `sending`이다.
- Deps에 `waitUntil`을 추가했다(설계에 없던 가산 필드).

### Self-Check

```text
cd relay && npx tsc --noEmit  → exit 0
cd relay && npm test          → exit 0, tests 217 / pass 207 / fail 0 / skipped 10
  skipped 10 = 기존 rag golden 8 + F8 gate 1 + F4 첫 결과 영속 1
git diff --check              → 출력 없음
```

다음: Code Review부터 다시(F3·F6·F7 결정과 F4·F8 gate 결정 후).

## 수정 라운드 2 (2026-12-14)

현의 결정: F3 질문 주제 줄 기능 전체 제거, F7 alerts는 공유 동의만 확인, F4 첫 결과 영속(0004 직접 수정), F6 변경 없음(fail-safe 응급도 가족에게 전달), F8은 gate 결정 전까지 skip 유지. 미커밋, HEAD 301bd5a.

| 항목 | 변경 | 테스트 | 결과 |
|---|---|---|---|
| F3 제거 | `family.ts`: `topicLine`·`storeFamilyTopic`·`REFUSAL_TOPICS`·`GENERAL_TOPIC`·`TOPIC_PURPOSE`, 피드의 `questions`, 공유 끄기·링크 제거·대화 삭제·90일 purge의 토픽 삭제, purge 카운트 `family_topics_deleted` 삭제. `ask.ts`: 토픽 기록과 `family_write` 로그 삭제(서버 응급 알림은 유지). `worker.ts` LogEntry `family_write` 삭제. `auth.ts` USER_DATA_TABLES에서 `family_question_topics` 삭제. `rag/retrieval.ts` `label?` 타입 삭제(topicLine 전용이었고 데이터 파일은 그대로). `migrations/0004`: 테이블·인덱스 삭제. | `ask.test.ts` "ask family: an answered or refused question … leaves nothing", `family.test.ts` 피드 shape(`questions` 키 없음)·삭제·purge·로그 사례 갱신, topicLine 단위 테스트 삭제. 대화 단건/전체 삭제가 가족 알림을 지우는 사례 유지. | GREEN |
| F7 | `family.ts` 라우트 가드: `family_alerts`는 기본 동의 검사를 건너뛴다(공유 동의는 `recordAlert`의 조건부 INSERT가 확인). 다른 member 라우트는 그대로 409. | `family.test.ts` "review F7": 기본 동의 낡음 + 공유 동의 유효 → 기록·알림, 다른 라우트 409, 공유 동의가 낡으면 `sharing_off` | 가드 되돌리면 RED → GREEN |
| F4 나머지 | `migrations/0004`: `family_alerts.notified_links TEXT NOT NULL DEFAULT '[]'`(도달한 link_id JSON). `deliverAlert`가 link id를 돌려주고 저장(rate_limited는 토큰 보유 링크). `families`는 저장된 link id로 닉네임을 만든다(그 뒤 끊어진 링크는 제외). 중복은 저장된 첫 결과. | 건너뛰었던 "duplicate keeps the first result …"를 활성화하고 `notified_links` 확인 | GREEN |
| F6·F8 | 변경 없음 | F8 skip 유지 | — |

### 알림
- **로컬 개발 D1은 다시 만들어야 한다.** 0004를 제자리에서 고쳤으므로(원격 미배포) 이미 0004를 적용한 로컬 DB는 `family_question_topics`가 남고 `notified_links`가 없다. 지우고 `wrangler d1 migrations apply carefull --local`을 다시 실행한다.
- `design.md`(§2·§4.5·§5.1·§5.2 등)에는 주제 줄 설명이 남아 있다. Architecture 담당이 갱신해야 한다. 앱(T6·T7)은 피드 응답에 `questions`가 없다고 가정한다.
- `ask.ts`의 `streamed` 배열은 서버 응급 정지 알림용으로 남겼다.

### Self-Check
```text
cd relay && npx tsc --noEmit  → exit 0
cd relay && npm test          → exit 0, tests 216 / pass 207 / fail 0 / skipped 9 (기존 rag golden 8 + F8 gate 1)
git diff --check              → 출력 없음
```
다음: Code Review부터 다시.
