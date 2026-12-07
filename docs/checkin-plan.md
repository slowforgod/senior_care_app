# 아침·저녁 몸 상태 체크인 — 계획 (코드 전 단계)

브랜치 `checkin` (기준 `voice-qa-m0` c57a848). 2026-12-07. 구현·마이그레이션·배포는 아직 없음. 개인정보·의료 안전이 걸리므로 구현은 Opus 5.5, 리뷰도 Opus 5.5(CLAUDE.md 모델 기준).

요구(현): 매일 아침·밤에 "몸은 어떤지" 팝업과 잠금화면 알림으로 묻는다. 대화는 건강 질문에 남기고 DB에는 요약으로 저장한다. 답에 질문이 섞여 있지 않으면 의학적 답변 없이 일상적인 말로 응답한다.

## 0. 현재 코드에서 확인한 것 (재사용 지점)

| 영역 | 위치 | 이번에 쓰는 방식 |
|---|---|---|
| 로컬 알림 | `NotificationPlanner`, `MedicationAlarmCoordinator.run`, `IosMedicationNotifier.replaceAll` | 알림 id 접두어 `carefull.`는 `replaceAll`이 통째로 지우고 다시 만든다. 체크인 요청도 **같은 plan 목록에 합쳐서** 넘겨야 지워지지 않는다. |
| 알림 탭 | `iOSApp.swift` → `MedicationNotificationBridge` → `MedicationSignals.openMedication` | `openCheckin(slot)` 신호를 같은 방식으로 추가 |
| 건강 질문 저장 | 기기 `QaTurn`(7일), 서버 `conversation_turns`(AES-GCM, 7일), `SyncingQaHistoryStore` | 체크인 대화도 `QaTurn`/`conversation_turns` 한 건으로 저장해 복원·삭제·7일 보관을 그대로 탄다 |
| 질문 처리 | `/v1/ask` (`ask.ts`: 응급·거절·범위·RAG·출력검사, 규칙 8 증상 안내) | "질문이 있는 답"은 그대로 여기로 보낸다 |
| 암호화·삭제 | `crypto.ts`(HEALTH_DATA_KEY), `USER_DATA_TABLES`(탈퇴), `purgeExpiredTurns`(일일 cron) | 요약 테이블도 같은 규칙으로 |
| 동의 | `Consent.kt`(`CONSENT_VERSION=2026-12-06-draft`), `auth.ts ACCEPTED_CONSENT_VERSIONS` | 문구 추가 + 버전 올림 |

다른 스레드와 겹치는 곳(병합 위험): `qa-chat`(메시지 모델·`QaScreen`), `med-alarm-rework`(`NotificationPlanner`·`Coordinator`·`IosMedicationNotifier`), `qa-scope`(`ScopeChecker`·`ask.ts`).

## 1. 알림 일정

- 매일 반복 알림 2개: 아침 **08:00**, 저녁 **21:00** 기본값. 설정에서 시간 변경·각각 끄기. (iOS `UNCalendarNotificationTrigger(repeats: true)` — 복약 알람과 같은 방식, 앱을 안 열어도 매일 울림)
- id `carefull.checkin.morning` / `carefull.checkin.night`. 문구는 병명·약 없이 일반적으로: "좋은 아침이에요. 오늘 몸은 어떠세요?" / "오늘 하루 몸은 어떠셨어요?"
- 새 `CheckinPlanner.plan(settings): List<PlannedNotification>`을 만들고, `MedicationAlarmCoordinator.run`에서 `NotificationPlanner.plan(...) + CheckinPlanner.plan(...)`을 `replaceAll`에 한 번에 넘긴다. `PlannedNotification`에 `category: String? = null`만 추가(기본값이라 기존 호출은 그대로). `replaceAll`의 `alarmKey != null` 분기는 category 기준으로 일반화.
- 알림 권한은 복약 알람과 같은 권한. 체크인을 처음 켤 때(설정 토글) 아직 안 물어봤으면 그때 요청. 거부 상태면 앱 안 팝업만 동작하고 설정 화면에 안내.
- 설정은 **기기에만** 저장(암호화 DB의 새 테이블, 서버 동기화 없음 — 아래 Q3). 탈퇴·"모든 데이터 삭제" 때 같이 지우고 알림도 `replaceAll(empty)`+`removeDelivered`로 제거(기존 경로).
- 잠금화면 "위젯 유지"는 복약 알람 스레드의 몫. 체크인은 일반 알림으로 두고, 안 읽은 알림은 알림 센터에 남는다. 답하기 전까지 계속 재알림하지는 않는다(Q5).
- Android: `NoopMedicationNotifier`라 시스템 알림 없음 → 앱 안 팝업만.

## 2. 앱 안 팝업

- 앱이 켜지거나 전면으로 올 때(`MedicationSignals.foreground`), 지금이 슬롯 창 안이고 그 슬롯에 오늘 답/건너뜀이 없으면 팝업. 창: 아침은 아침 시각~저녁 시각, 저녁은 저녁 시각~다음날 04:00(자정 넘겨도 "어제 저녁"으로 센다). 날짜 기준은 `Asia/Seoul`.
- 팝업(시니어 UX: 큰 글자·버튼 2개 이상 금지에 가깝게): 질문 문구 + 입력칸(글/음성은 건강 질문 입력 재사용) + `나중에`(오늘 창 안에서 다음에 앱 켤 때 다시) + `오늘은 건너뛰기`(그 슬롯 오늘 끝).
- 슬롯별 오늘 상태(`none | answered | skipped`)는 기기 DB에. 같은 슬롯은 하루 한 번만 기록.
- 알림 탭 → `openCheckin(slot)` → 같은 팝업(슬롯 지정). 이미 답한 슬롯이면 건강 질문 화면만 연다.

## 3. 답 처리: 질문 vs 비질문 (서버)

새 엔드포인트 `POST /v1/checkin/reply`. 본문 `{request_id, turn_id, slot: "morning"|"night", local_date, prompt, reply}` (엄격 파싱, 알 수 없는 키 거부 — `parseAskRequest`와 동일). 세션·동의 버전 필요.

순서:
1. **응급 확인 먼저**(`EmergencyDetector` 재사용). 걸리면 `/v1/ask`와 같은 `stop/emergency` 줄을 돌려준다. 질문 형태가 아니어도 "가슴이 쥐어짜요" 같은 답은 안전 문구가 우선.
2. **질문 판정**. 규칙 우선(물음표, "~까요/나요/인가요", "어떻게·왜·뭐·언제·해도 되나·알려줘·괜찮을까" 등 의문 표지)으로 `question`이면 바로 `{"t":"route","to":"ask"}` 한 줄만 응답 → 앱이 같은 문장을 `/v1/ask`로 보낸다(범위·거절·출처·규칙 8 그대로, 의학 답변은 이 경로로만 나간다). 규칙으로 확정이 안 되면 LLM(temperature 0)이 한 번에 `{"intent","reply","summary"}` JSON을 낸다.
3. **비질문 → 일상 응답**. 전용 시스템 프롬프트(`checkin-reply.ko.txt`, 새 파일): 공감·인사·"기록해 둘게요" 수준 1~2문장, **병명·원인·약·용량·치료·"병원 가세요" 조언 금지**, 되묻기 금지. 출력은 `OutputChecker` 계열 금칙 검사를 통과해야 하고, 실패·LLM 오류 시 고정 문구("말씀해 주셔서 고마워요. 기록해 둘게요.")로 대체. 응답 줄은 `{"t":"general","text":…}`+`{"t":"end"}`(기존 줄 형식 재사용 → 앱 파서 그대로).
4. 판정이 모호하면 **비질문(의학 답변 없음) 쪽으로 실패**하고, 일상 응답 끝에 고정 안내 "궁금한 점은 건강 질문에서 물어보세요"를 붙인다. (반대로 실패하면 묻지 않은 의학 답이 나가므로 이쪽이 안전.)
5. 질문이 섞인 답("어제부터 머리가 아픈데 약 먹어도 되나요?")은 규칙 2에서 `route:ask`. 이때 요약은 만들지 않거나, 증상 부분만 요약(Q6).

LLM 입력은 기존과 같이 비식별(`Deidentifier`) 처리 후에만 OpenAI로. 조건 코드·사용자 id·토큰은 보내지 않는다. 로그는 상태·지연·분류 코드(`intent`, `slot`)만.

## 4. 건강 질문(대화창)에 남기기

- 체크인 한 번 = 대화 기록 한 건 `QaTurn`: `question` = 사용자의 답, `segments` = 일상 응답(또는 `/v1/ask` 결과), 새 필드 `origin: "checkin_morning"|"checkin_night"|null`과 `prompt`(그날 물은 문구). 채팅 화면에서는 [시스템 질문 말풍선 → 내 답 → 응답] 순으로 그리면 된다. 새 필드는 `qa-chat` 스레드의 메시지 모델과 맞춰야 하므로 **그 스레드에 "턴에 origin/prompt 두 필드를 허용하고 렌더만 해 달라"고 요청**하고, 이 스레드는 모델 정의를 건드리지 않고 저장·전달 쪽만 맡는다(병합 순서: `qa-chat` 먼저).
- 서버: `StoredTurn`에 `checkin?: {slot, prompt}` 추가(암호문 안쪽 JSON이라 D1 스키마 변경 없음, 구버전 앱·행도 그대로 읽힘). `outcome`에 `checkin` 코드 추가.
- 동기화·복원·7일 삭제·"모두 삭제"는 기존 `SyncingQaHistoryStore`와 `/v1/conversations`가 처리. `turn_id`는 앱이 만들어 `/v1/checkin/reply`에 보내고 서버가 같은 규칙(첫 쓰기 우선)으로 저장 → 오프라인 재시도에도 중복 없음.
- 질문 경로(`route:ask`)로 간 경우의 저장은 `/v1/ask`가 하므로, 앱이 `origin`·`prompt`를 같은 `turn_id`로 로컬에 붙이고 서버 쪽은 Q7(요약만 별도 호출) 참고.

## 5. DB 요약 (서버)

마이그레이션 `relay/migrations/0003_checkin_summaries.sql` (**현이 D1 마이그레이션 실행**):

```sql
CREATE TABLE checkin_summaries (
  user_id     TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  local_date  TEXT NOT NULL,        -- YYYY-MM-DD (Asia/Seoul, 앱이 보냄·형식 검사)
  slot        TEXT NOT NULL,        -- morning | night
  turn_id     TEXT NOT NULL,        -- 대응하는 conversation_turns (대화가 지워져도 요약은 별도)
  created_at  INTEGER NOT NULL,     -- 서버 시각 epoch ms (보관 기한 기준)
  state       TEXT NOT NULL,        -- good | so_so | bad | unknown  (분류 코드만 평문)
  key_version INTEGER NOT NULL,
  enc         BLOB NOT NULL,        -- AES-GCM {"summary":"한두 문장","symptoms":["두통"],"flags":[...]}
  PRIMARY KEY (user_id, local_date, slot)
);
CREATE INDEX checkin_summaries_created ON checkin_summaries(created_at);
```

- 요약 내용(`summary`, `symptoms`)은 `HEALTH_DATA_KEY`로 `seal(aad("checkin_summaries", userId, date|slot))`. `state`만 평문(분류 코드, `outcome`과 같은 취급).
- 요약은 비식별 처리된 답에서 LLM이 만든 한두 문장과 증상 단어 목록(최대 5개). 원문 전체는 저장하지 않는다(원문은 대화 기록 7일 쪽).
- 같은 날·슬롯 재전송은 첫 쓰기 우선(`ON CONFLICT DO NOTHING`).
- **보관**: 기본 **90일**(Q2). `purgeExpiredTurns`와 같은 일일 cron에서 `created_at` 기준 삭제 추가. 읽기도 기한 지난 행은 반환하지 않음.
- **삭제**: `USER_DATA_TABLES`에 추가(탈퇴 시 삭제, `auth.test.ts`가 스키마 대조). "대화 기록 모두 삭제"(`DELETE /v1/conversations`)는 요약도 같은 cutoff까지 지운다(Q4). 백업 30일 내 완전 삭제는 동의문에 이미 있는 문구가 그대로 적용.
- 앱에서 요약을 다시 읽는 API(`GET /v1/me/checkins`)는 이번 범위에서 **만들지 않는다**(저장 목적이 정해지기 전에 읽는 경로부터 만들지 않음, Q1).

## 6. 동의 문구·버전

`HEALTH_DATA` 항목에 추가(초안): "아침·저녁 몸 상태 대답은 한두 문장 요약으로 줄여 90일 동안 서버에 저장해요. 질문과 답변 기록은 7일 뒤 지워지고…" 외부 AI 항목은 "몸 상태 대답도 이름·전화번호를 지운 뒤 OpenAI로 보내 일상 응답과 요약을 만들어요"를 한 줄 추가.

- `CONSENT_VERSION` → `2026-12-08-draft`(날짜는 구현 시점에 맞춤). 서버 `ACCEPTED_CONSENT_VERSIONS`에 추가.
- **체크인 경로(`/v1/checkin/reply`)와 앱의 체크인 켜기는 새 버전 동의 계정만 허용**(예전 버전 동의 계정은 기존 기능만, 체크인은 재동의 후). 이전 버전을 계속 받아도 새 보관 항목이 동의 없이 저장되는 일을 막기 위함.
- 문구는 기관 승인 전 초안(`research/연구윤리-및-동의-절차.md` 승인 필요 — HANDOFF의 N1 항목). 90일·요약 보관은 연구윤리 쪽 확인 필요.

## 7. 테스트

- 릴레이(`relay/test`): ① 질문/비질문 판정표(질문 20·비질문 20·혼합 10, 응급 표현 포함) ② 비질문 응답이 금칙(병명·약·용량·진단·"병원")을 못 낸다, LLM 실패 시 고정 문구 ③ 응급 답은 형태와 무관하게 stop/emergency ④ 요약 암호화(AAD 불일치 시 못 연다)·첫 쓰기 우선·90일 삭제·탈퇴 삭제(`USER_DATA_TABLES`)·delete-all cutoff ⑤ 구버전 동의 계정 409 ⑥ 로그에 답/요약 없음.
- 앱 공통: `CheckinPlanner`(두 요청 id·시각·설정 끔), plan 합치기로 복약 알람이 안 지워짐, 슬롯 창·"어제 저녁" 날짜 계산, 하루 한 번 규칙, 오프라인 폴백, `QaTurn.origin` 저장·복원.
- iOS: 알림 탭 → 팝업 UI 테스트, 권한 거부 시 팝업만 동작(시뮬레이터 QA, Sonnet 5.5).
- 안전·정책 사례 QA: "머리가 아파요"(비질문) → 일상 응답, 진단·약 언급 없음 / "머리가 아픈데 약 먹어도 되나요" → ask 경로 / "가슴이 아파요" → 응급.

## 8. 위험

1. 질문 오판: 질문을 비질문으로 → 답을 못 받음(안내 문구로 완화). 비질문을 질문으로 → 묻지 않은 의학 답변. 모호하면 비질문 쪽으로 실패시키는 이유.
2. 일상 응답 LLM이 의학 조언을 섞음 → 금칙 검사 + 고정 문구 폴백 + 프롬프트 금지. 응답 길이 2문장 이내 강제.
3. 증상을 말했는데 아무 조치 안내가 없는 것처럼 보임 → 응급은 항상 우선, 그 외는 "궁금하면 건강 질문에서"만. 지속·악화 안내는 의학 답변이라 하지 않음(Q8).
4. 요약이 쌓이는 건강정보: 보관 기한·목적·삭제가 동의문과 어긋나면 안 됨.
5. 알림 피로·잠금화면 노출: 문구는 일반적("몸은 어떠세요")이라 병명 노출 없음.
6. 병합: `Coordinator.run`, `IosMedicationNotifier.request`, `QaTurn`이 다른 스레드와 겹침. 이 스레드의 변경은 `CheckinPlanner`/새 파일 위주로 최소화.
7. 비용: 체크인당 LLM 호출 1회(2회/일). 하루 상한(슬롯당 1회 저장, 재시도는 같은 `turn_id`로 중복 호출 방지).

## 9. 열린 질문과 권장 답

| # | 질문 | 권장 |
|---|---|---|
| Q1 | 요약을 무엇에 쓰나(보관 목적)? | 이번엔 "저장만, 앱에서 안 보여줌"은 목적 없는 수집이라 어색함. **내 정보에 '최근 몸 상태' 목록으로 보여주고, 병원 갈 때 참고하게** 하는 것으로 정하고 읽기 API는 다음 단계에서 |
| Q2 | 요약 보관 기간 | 90일(대화 7일보다 길지만 연구윤리 승인 대상으로 명시) |
| Q3 | 체크인 시간 설정을 서버 동기화? | 기기에만. 재설치하면 기본값(08:00/21:00)으로 돌아감 — 알림은 기기별이라 |
| Q4 | "대화 모두 삭제"가 요약도 지우나 | 지운다(사용자가 대화 삭제로 이해) |
| Q5 | 답할 때까지 재알림 | 하지 않음(하루 1회). 복약 알람 스레드의 잠금화면 유지는 약에만 적용 |
| Q6 | 질문이 섞인 답의 요약 | 만들지 않음(질문 경로가 기록). 단순하고 오분류 시 이중 저장도 없음 |
| Q7 | `route:ask` 경로의 서버 저장 | `/v1/ask`가 대화 저장, 요약은 건너뜀(Q6) → 서버 호출 순서 단순 |
| Q8 | 증상(비질문)에 병원 안내를 넣나 | 넣지 않음(의학 조언 금지 요구). 응급만 예외 |
| Q9 | 기본 시간 | 08:00 / 21:00, 현이 바꾸면 반영 |
| Q10 | 구현 모델·작업 순서 | `qa-chat` 병합 후 시작. ① 릴레이(판정·응답·요약·마이그레이션·동의) ② 앱 계획기·팝업·저장. 현이 마이그레이션·배포 |

## 10. 확정된 결정 (현, 2026-12-07)

- 기본 시각 08:00 / 21:00 확정 (Q9).
- 체크인 시간 설정은 기기에만 저장, 서버 동기화 없음 (Q3).
- 재알림 없이 하루 1회 (Q5).
- 나머지 질문은 "권장대로"로 확정 (2026-12-07): Q1 요약은 내 정보의 '최근 몸 상태'로 보여주는 방향(읽기 API는 다음 단계), Q2 90일 보관, Q4 대화 모두 삭제 시 요약도 삭제, Q6 질문이 섞인 답은 요약 안 만듦, Q7 `route:ask` 경로는 `/v1/ask`가 저장하고 요약은 건너뜀, Q8 증상 답변에 병원 안내 없음(응급만 예외), Q10 `qa-chat` 병합 후 ① 릴레이 ② 앱 순서로 구현.
- 90일 보관과 동의 문구는 기관 승인 전 초안으로 유지.

## 11. 앱 구현 메모 (2026-12-07, 앱 쪽 구현)

계획이 정하지 않은 부분에서 구현이 고른 것. 시뮬레이터 QA 전에는 확인되지 않은 항목은 "미확인"으로 적는다.

- 저장: 스키마 v6(`SQL_SCHEMA_VERSION=6`) — `checkin_setting`(슬롯당 켜짐·분 단위 시각), `checkin_day`(날짜·슬롯당 `answered|skipped`, 30일 지난 행은 다음 기록 때 삭제), `qa_turn.origin/prompt`(널 허용). "모든 데이터 삭제"(`deleteAll`)와 탈퇴가 함께 지운다. 동기화·sync-event 변경 없음.
- 기본값(08:00/21:00 켜짐)은 **동의 버전 계정이 로그인한 뒤 첫 시작에서 한 번 저장**한다. 저장된 값이 없으면 알림도 팝업도 없다(백그라운드에서 약 답변 후 알림을 다시 만들 때 체크인이 저절로 켜지지 않게). "모든 데이터 삭제"(와 탈퇴·다른 계정 지우기)는 설정 행을 지우지 않고 **기본 시각에 두 슬롯 꺼짐**으로 되돌려 쓴다(같은 트랜잭션). 그래서 삭제 뒤 다음 시작이 "첫 동의 시작"으로 보여 체크인이 저절로 다시 켜지는 일이 없고, 끈 사람은 계속 꺼져 있다. 다른 계정이 이어서 로그인해도 꺼진 채 시작하며 내 정보에서 직접 켠다(알려진 절충).
- 아침 시각은 04:00 이상이고 저녁 시각보다 빨라야 한다(밤 창이 04:00에 끝나므로 두 창이 겹치지 않게). 화면의 시각 조절은 시 ±1, 분 ±5, 자정을 넘지 않는다.
- 팝업은 글 입력만(건강 질문의 음성 입력은 재사용하지 않음). 보내면 건강 질문 탭으로 가서 [질문 말풍선 → 내 답 → 응답]이 보인다. 팝업은 건강 질문 화면이 있는 빌드에서만 뜬다(Android는 아직 없음).
- 알림 탭은 Kotlin 쪽 `MedicationNotificationBridge`가 요청 id 접두어 `carefull.checkin.`로 가려 `CheckinSignals.openCheckin`을 보낸다(Swift 변경 없음). 열려 있는 창이면 팝업, 이미 답했거나 창이 끝났으면 건강 질문 탭.
- 응급 단어는 서버 호출 전에 기기에서도 먼저 확인한다(`/v1/ask`와 같은 탐지기·고정 문구), 오프라인에서도 안내가 나온다.
- 위기 표현(현 2026-12-08 확정, spec §5.2): 자해·자살 표현("죽고 싶어요", "살고 싶지 않아요" 등)은 `emergency_self_harm`(자살예방상담전화 109, 24시간), 피를 토함("피를 토했어요", "토에 피가 섞여", 각혈)·약 과다 복용("약을 한 통 다 먹었어요", "한꺼번에 많이 먹었어요", "수면제를 한 움큼")은 `emergency_blood_overdose`(119) 문구로 멈춘다. 글 안내만, 버튼·딥링크 없음. 체크인에서도 응급 확인이 맨 앞이라 이런 답은 질문 판정·일상 응답·요약 저장 없이 `stop/emergency` 줄 하나만 받고, 턴은 `emergency` 결과로만 남는다(요약 없음). 기기(`RelayCheckinPort`)도 같은 규칙·문구로 먼저 멈춘다. 코피 단독·피 없는 "토했어요"·"배고파 죽겠어요" 같은 관용 표현은 일상 응답으로 간다.
- 배포 순서(위기 표현): 앱을 먼저 내보낸다. 새 릴레이가 옛 앱에 `/v1/ask` 정지 줄을 `emergency_self_harm`·`emergency_blood_overdose` 코드로 보내면 옛 앱은 모르는 코드라 `check_failed`("잠시 뒤에 다시 말씀해 주세요")로 바꿔 보인다. 체크인 경로는 옛 앱도 릴레이 문구를 그대로 보여서 문제없다. 규칙 파일이 바뀌어 릴레이 RAG 번들의 `rules_version`도 함께 갱신했다(예문 불변, 벡터 그대로).
- 질문이 섞인 답(`route:ask`)은 같은 `turn_id`로 `/v1/ask` 경로를 타고, 그 턴에 `origin/prompt`가 기기에서 붙는다. 서버 쪽 그 턴에는 `checkin` 정보가 없어 다른 기기에서 복원하면 질문 말풍선 없이 보인다.
- 일상 응답·응급 정지(`checkin`·`emergency` 결과)는 다음 `/v1/ask` 맥락에 넣지 않는다. 질문으로 보내진 교환은 보통 질문처럼 맥락에 들어간다.
- 서버 호출이 안 되면(오프라인·401·409·429·400·503·시간 초과·알 수 없는 응답) 고정 문구로 답하고 입력은 기기에만 저장한다. 요약 재전송 큐 없음.
- UI 테스트용 가짜 세션 실행(`fakeSession`)에서는 체크인을 끈다(화면을 덮는 질문이 흐름 테스트를 깨므로).

### 리뷰 반영 (2026-12-08, 앱 쪽)

- 팝업은 `Dialog`(별도 창 층)이고 질문 문장이 `paneTitle`·제목·첫 포커스다. 뒤 화면은 스크린리더가 닿지 않는다. VoiceOver/TalkBack 실제 동작은 미확인.
- 복약 알림을 눌러 들어온 경우 팝업은 복약 화면 위에 뜨지 않고 보류된다. 다른 탭·설정으로 나가거나 오늘 복용 결과를 하나 기록하면 풀린다.
- 로그아웃(로그인 상태에서 벗어남): 열린 질문을 닫고, 다시 재생되는 알림 탭 신호를 지우고, 대기·표시된 `carefull.checkin.*` 알림을 지운다(`replaceAll`은 복약만 남김). 로그인 상태가 아닌 동안 앱 안의 알림 재계획은 체크인을 빼며, 앱이 꺼진 채 일어나는 iOS 백그라운드 복약 응답 경로는 이 확인을 하지 못한다(남은 위험).
- 보낸 답이 끝나기 전에는 그 날·슬롯을 "보내는 중"으로 두어 백그라운드 후 복귀에도 질문이 다시 뜨지 않는다. 보내는 중 취소하면 글은 일반 질문 입력칸으로 가지 않고(`/v1/ask`로 새지 않음) 체크인이 그 슬롯의 초안으로 들고 있다가 질문이 다시 열리면 채워 준다.
- iOS 알림 시각은 체크인 요청에 한해 Asia/Seoul 기준으로 해석한다(`NSDateComponents.timeZone`). 복약 알림은 기기 시간대 그대로. 시뮬레이터 확인 전.
- 1000자를 넘는 입력은 글을 그대로 두고 "1000자까지 쓸 수 있어요" 안내를 보인다.
