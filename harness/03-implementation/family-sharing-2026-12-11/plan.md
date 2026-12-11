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
