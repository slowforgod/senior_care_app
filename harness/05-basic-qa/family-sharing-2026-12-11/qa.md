# Basic QA — 가족 공유 서버 T1–T4 (자동·정책 시나리오)

Task: family-sharing-2026-12-11 / Mode: Task, REPORT_ONLY / Candidate: a715ff4 (HEAD d90aab2 = 리뷰 기록만 추가, 시작 시 git status 깨끗)
Environment: macOS, node 23.11.0, wrangler 4.168.0 (`wrangler dev --local`, 포트 8799), 새 로컬 D1 persist 디렉터리 /private/tmp/claude-501/s/119259715813/scratchpad/state, 마이그레이션 0001–0004 적용. 임의 HEALTH_DATA_KEY(.dev.vars, 종료 후 삭제). 푸시 없음(NO_PUSH 경로), 업스트림·Kakao 호출 없음.
Fixture: Kakao 로그인 대신 users/sessions 행을 직접 삽입(세션 토큰 sha256, auth.ts와 동일). 체크인 요약은 relay/src/crypto.ts의 seal로 암호화해 삽입(LLM 불필요). 실시간 기록: .../scratchpad/qa-live/events.jsonl

| # | 사례 | 판정 | 원인 분류 | 요약 |
|---|---|---|---|---|
| 1 | 0004 적용·스키마 | PASS | N/A | 4개 마이그레이션 적용, family_* 6개 테이블+users.role, notified_links 있음, question/topic 테이블 0 |
| 2 | 공유→초대→연결→소식 | PASS | N/A | 공유 전 invite 409 sharing_off; 연결 200, 코드 재사용 404; member share에 가족 표시; 오늘 소식에 요약 answered, 응답 키에 questions 없음; 연결 전 날짜(어제·30일 전) before_link:true; 다른 가족 계정은 404 link_gone |
| 3 | 틀린 코드 10회→429 | PASS | N/A | 실패 10회째까지 404 code_invalid, 11번째 429(retry-after). 9회 실패 뒤 정답 200, 카운터 9 유지(정답 미집계), 10번째 오답 404, 11번째 429 |
| 4 | needs_reconsent | PASS | N/A | 버전 변경 전 요약·알림 표시, 변경 후 no_answer×2·alerts [] , share GET needs_reconsent:true |
| 5 | 기본 동의 낡음 + 공유 동의 유효 | PASS | N/A | share GET 409 consent_version_outdated(대조), POST alerts 200 recorded, 행 기록 |
| 6 | 응급 알림 | PASS | N/A | 기록 200, 같은 alert_id duplicate:true 같은 status, 행 1개; 잘못된 code 400; NO_PUSH는 토큰 유무와 무관하게 push=no_token, families [] ; 같은 kind 1시간 이내 rate_limited→status notified, 토큰 보유 가족 닉네임 반환(재전송도 동일); 다른 kind·2시간 전 감지는 제한 없음; 공유/연결 없는 member sharing_off, 행 0 |
| 7 | 역할 가드 | PASS | N/A | family 세션 member 경로 7종·/v1/ask 403 wrong_role, member 세션 family 경로 4종 403 |
| 8 | 끊기·끄기·삭제·탈퇴 | PASS | N/A | 한 명 끊기(공유 유지, 알림 유지), 마지막 끊기=공유 꺼짐(alerts/links/invites/shares 0, family_sharing_withdrawn 동의 기록), 공유 끄기 0행·소식 link_gone, 가족이 나가면 member 공유 꺼짐+가족 푸시 토큰 삭제, 대화 단건 삭제 204→재삭제 404, cutoff 삭제는 오래된 것만, 전체 삭제는 알림·요약 0(공유 유지), member 탈퇴 전 테이블 0+가족 feed link_gone, family 탈퇴 전 테이블 0+member 공유 꺼짐+세션 401 |
| 9 | 로그 | PASS | N/A | wrangler 출력 307줄: 앱 로그는 route/status/counts만. 요약·닉네임·응급 코드·세션 토큰·user id·HEALTH_DATA_KEY·6자리 코드 0건 |

## 시험 중 기록한 시험 결함(TEST_DEFECT, 제품 결함 아님)
- 사례 3 첫 줄 FAIL 1건: F2가 사례 2에서 이미 오답 1회를 써서 10번째 시도부터 429. 설계(실패 10회 후 429)와 일치.
- 사례 8 첫 실행: F2·F3이 사례 3에서 한도에 걸려 연결 불가 → 두 번째 가족을 F4로 바꿔 재실행, [8b]는 F4로 보강. [8d] cutoff는 알림 나이 계산 오류로 판별력이 없어 M4로 재시험(2시간 전 삭제, 1분 전 유지) PASS.

## 관찰(결함 아님, 후속 참고)
- N1(리뷰의 P3) 재현 방향 확인: rate_limited 행의 notified_links에 토큰 보유 링크 전원이 들어감(원인 행은 notified_links [] 픽스처). 실제 sent 행이 같은 가족에 도달했다면 일치하나 설계상 원인 행 복사가 정확. T5 전 수정 권고 유지.
- 1시간 제한 시험은 실제 푸시가 없어 sent 행을 SQL로 삽입(픽스처). 실제 APNs·waitUntil 지연 경로(`sending` 잔류)는 미시험.
- wrangler dev 자체 접근 줄에 링크 id UUID 경로가 찍힘(로컬 한정; 배포는 invocation_logs=false).

## 미시험 / NOT_RUN
- 실제 푸시·APNs(T5), 앱 UI(T6–T8), cron 재시도 실제 실행, 실제 Workers 환경의 D1(UPSERT…RETURNING 등은 로컬 miniflare D1에서 정상 동작 확인), checkin/ask가 서버 응급 감지로 만드는 알림(업스트림 필요: 체크인 요약은 직접 삽입), Kakao 로그인.

Status: PASS
Participant release: NOT_IN_SCOPE
