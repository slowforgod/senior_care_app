# 가족에게 하루 소식 전하기 — Architecture

> **2026-12-14 현 결정 (Code Review 반영, 이 절이 아래 본문보다 우선):** Q&A 질문 주제 줄은 없앤다. 가족 소식에는 체크인 요약과 응급 알림만 들어가고, 건강 질문 기록은 가족에게 보내지 않는다. 아래의 주제 줄·`family_question_topics` 서술은 폐기됐다. 체크인 요약은 판단어 gate 없이 그대로 보낸다(F8). 감지기 예외로 생긴 fail-safe 응급도 가족에게 보낸다(F6). `POST /v1/family/alerts`는 가족 공유 동의만 확인한다(F7). 근거: `harness/04-code-review/family-sharing-2026-12-11/review.md`.

```text
Task / Scope reference: family-sharing-2026-12-11 / harness/01-planning/family-sharing-2026-12-11/scope.md (728b08d, 현 승인 2026-12-11)
Base: voice-qa-m0 7573950 (cloud-history·checkin 병합 상태)
Platform: iOS(연구) — 서버 relay(Cloudflare Workers + D1), KMP 앱. Android는 빌드·자동 테스트만, 원격 푸시 N/A
Status: READY_FOR_IMPLEMENTATION (조건: T0 APNs probe 결과에 따라 §9-D1 결정)
Review: 계약·개인정보 감사(별도 agent, Opus 5.5, 읽기 전용) 2026-12-11 — F1~F10·P3 전부 이 문서에 반영
```

이 문서는 Planning의 [현]·[제안] 결정을 다시 열지 않는다. [빌더]로 남긴 항목은 여기서 정하고 **(설계 결정)**으로 표시한다.

## 1. 설계 대상

| 구분 | 이번 작업 | 기존 재사용 |
|---|---|---|
| 서버 | 계정 역할(member/family), 공유·초대·연결, 질문 주제·응급 기록 저장, 가족 소식 조회, 응급 보고, APNs 발송, 21:30 cron | `auth.ts` 로그인·세션·탈퇴, `crypto.ts` 봉투 암호화·AAD·MAC, `history.ts` 삭제·purge, `data.ts` 라우트 패턴·삭제 cutoff, `checkin_summaries` |
| 앱(공통) | 역할별 첫 화면, 가족 화면(코드 입력·소식), 사용자 "가족에게 알리기" 화면, 응급 보고 대기열과 화면 한 줄 | `AuthViewModel`·`SessionStore`·`Consent.kt`, `QaViewModel.finish(... QaPhase.Emergency ...)`, `CloudSync` 재시도 방식 |
| 앱(iOS) | 원격 푸시 권한·토큰 등록 bridge, `aps-environment` entitlement | `iOSApp.swift`의 알림 bridge 방식(`MedicationNotificationBridge`) |

전체 MVP 중 이번에 하지 않는 것: 복약 기록 전달, 가족 쪽 호칭·시각 설정, Android FCM, 가족→사용자 메시지(scope §9).

## 2. 복잡도 검토 (더 작은 대안)

- **질문 주제 줄 생성 (설계 결정): LLM을 새로 부르지 않는다.** `ask.ts`가 턴을 저장할 때 그 답에 쓴 첫 출처 chunk(`chunk_id` → `rag-data.json` `chunks[*].field`, 예: "약물 치료")로 만든다(저장용 `shown`은 section을 버리므로 저장 전의 retrieved chunks를 쓴다 — ask.ts 527행).
  - **질환명은 질문 글에 그 질환의 키워드(`topics.topics[*].keywords`, 예: 고혈압 ← "고혈압"·"혈압")가 있을 때만 붙인다**: "고혈압 · 약물 치료". 키워드가 없으면 항목명만: "약물 치료에 관한 질문". 검색은 사용자 질환과 무관하게 전체 문서를 보므로(ask.ts 224행) 첫 출처의 질환을 그대로 쓰면 묻지 않은 병명이 가족에게 진단처럼 보일 수 있기 때문이다(감사 F10). 키워드 둘 이상이 맞으면 질환명 없이 항목명만.
  - 출처 없는 일반 지식 답변은 "그 밖의 건강 질문", 거절은 거절 유형별 고정 문구(예: "약 용량·처방에 관한 질문"), 응급 stop은 주제를 만들지 않는다(응급 기록이 대신함).
  - 근거: 사용자 말이 한 글자도 들어가지 않아 판단·원문 노출 위험이 없고, 새 외부 전송(OpenAI 추가 호출)·비용·실패 경로가 없다. 
  - 대가: scope 예시("혈압약과 자몽")보다 거칠다. 더 자연스러운 주제가 필요하면 후속으로 LLM 방식(비식별 질문 → 명사구)을 검토한다 — 외부 AI 동의 문구는 이미 질문 전송을 덮지만 출력 검사(판단어 금지)가 새로 필요하다.
- **소식은 미리 만들어 두지 않는다 (설계 결정).** 가족이 열 때마다 그날의 체크인 요약·주제·응급 기록을 읽어 조립한다. 21:30 푸시는 "열어 보세요" 신호일 뿐이다. 그래서 21:30 이후 대화도 자동으로 반영되고(scope 5.2), 별도 digest 테이블·재생성 경로가 없다.
- **체크인 요약은 복사하지 않는다.** `checkin_summaries`를 그대로 읽고, `created_at >= 연결 시각`과 `>= 공유 시작 시각`으로 거른다(scope 5.4: 연결 전 소식 비공개).
- 새 의존성: APNs 발송 코드(직접 구현: ES256 JWT는 WebCrypto, 요청은 `fetch`). 외부 npm 라이브러리는 T0 probe에서 직접 구현이 안 될 때만 검토한다.

## 3. 경계와 데이터 흐름

```
[사용자 앱]                                  [relay]                                       [가족 앱]
내 정보 → 가족에게 알리기 ─ PUT /v1/family/share ─▶ family_shares, consents(family_sharing)
          초대 코드 받기 ─ POST /v1/family/invites ─▶ family_invites(code MAC, 24h)
                                                   ◀─ POST /v1/family/link {code} ─────────── 코드 입력(role=family 세션)
                                                   family_links(link_id)                    
건강 질문 ─ POST /v1/ask ─▶ storeTurn + (공유 중이면) family_question_topics
체크인   ─ POST /v1/checkin/reply ─▶ checkin_summaries (기존)
응급(기기 감지) ─ FamilyAlertOutbox ─ POST /v1/family/alerts ─▶ family_alerts ─▶ APNs ─────▶ 잠금화면 알림
                                                   cron 21:30 KST ─▶ APNs "오늘 소식" ─────▶ 알림 → 앱
                                                   ◀─ GET /v1/family/feed?link=&date= ─────── 소식 화면
```

앱 쪽 경계:

| 층 | 사용자(member) | 가족(family) |
|---|---|---|
| 화면 | `FamilyShareScreen`(켜기·코드·목록·끊기·끄기), 응급 말풍선 아래 한 줄 | `FamilyConsentScreen`, `FamilyLinkScreen`(코드), `FamilyFeedScreen`(날짜별) |
| ViewModel | `FamilyShareViewModel`, `QaViewModel`(응급 시 보고 요청) | `FamilyViewModel` |
| domain/저장 | `FamilyAlertOutbox`(SQL 한 테이블, 재시도), `FamilyShareCache`(공유 중 여부·가족 닉네임) | 없음(서버 조회만, 기기 캐시 없음) |
| adapter | `FamilyApi`(Ktor, `auth/` 네트워크 허용 목록에 추가) | `FamilyApi`, `PushRegistrar`(expect/actual: iOS APNs 토큰, Android no-op) |

시간: 앱은 기존 `Clock` 주입을 쓰고, 서버는 `deps.now()`. 날짜는 Asia/Seoul 고정(+09:00, 서머타임 없음)으로 서버가 계산한다 — `/v1/ask`에는 local_date가 없으므로 주제 줄의 날짜는 서버 시각 기준이다.

## 4. 계약

### 4.1 스키마 — `relay/migrations/0004_family_sharing.sql`

```sql
ALTER TABLE users ADD COLUMN role TEXT NOT NULL DEFAULT 'member';   -- member | family (가입 때 정해지고 바뀌지 않음)

CREATE TABLE family_shares (            -- 공유 켜짐 = 행 있음. 끄면 행 삭제(= 동의 철회, scope 5.4)
  user_id         TEXT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
  started_at      INTEGER NOT NULL,     -- 서버 ms. 이 시각 이전 데이터는 가족에게 보이지 않음
  consent_version TEXT NOT NULL,
  checkin_enabled INTEGER NOT NULL DEFAULT 1,  -- 앱이 알려 줌: 꺼져 있으면 "대답 없음" 대신 "안부 묻기를 꺼 두셨어요"
  last_daily_push TEXT                         -- 매일 소식을 보낸 마지막 local_date (cron 중복 실행 시 1회 보장)
);

CREATE TABLE family_invites (           -- 사용자당 유효 코드 최대 1개(새로 만들면 이전 것 삭제)
  code_mac   TEXT PRIMARY KEY,          -- mac(key, "invite:"+code) (crypto.ts fingerprint key)
  user_id    TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  created_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL           -- +24h
);
CREATE INDEX family_invites_user ON family_invites(user_id);

CREATE TABLE family_links (
  link_id    TEXT PRIMARY KEY,          -- 무작위 UUID. 가족 앱이 사용자를 가리키는 유일한 값(사용자 id는 밖으로 안 나감)
  user_id    TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,   -- 보내는 사람
  family_id  TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,   -- 받는 사람(role=family)
  linked_at  INTEGER NOT NULL,
  UNIQUE (user_id, family_id)
);
CREATE INDEX family_links_user ON family_links(user_id);
CREATE INDEX family_links_family ON family_links(family_id);

CREATE TABLE family_question_topics (   -- 공유 중일 때만 씀. 90일
  user_id     TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  turn_id     TEXT NOT NULL,
  local_date  TEXT NOT NULL,            -- 서버가 계산한 Asia/Seoul 날짜
  created_at  INTEGER NOT NULL,
  key_version INTEGER NOT NULL,
  enc         BLOB NOT NULL,            -- {"topic":"고혈압 · 약물 치료"}, AAD purpose "family_question_topics", row turn_id
  PRIMARY KEY (user_id, turn_id)
);
CREATE INDEX family_question_topics_created ON family_question_topics(created_at);

CREATE TABLE family_alerts (            -- 공유 중일 때만 씀. 90일. 내용 없음(종류 코드와 시각뿐)
  user_id     TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  alert_id    TEXT NOT NULL,            -- 앱의 turn_id(UUID). 첫 쓰기 우선
  kind        TEXT NOT NULL,            -- body | mind
  source      TEXT NOT NULL,            -- checkin_morning | checkin_night | ask (소식의 체크인 칸 표시용, 감사 F9)
  detected_at INTEGER NOT NULL,         -- 서버 시각으로 옮긴 감지 시각(§4.4)
  received_at INTEGER NOT NULL,
  push        TEXT NOT NULL,            -- sending | sent | late_sent | rate_limited | too_late | no_token | failed
  attempts    INTEGER NOT NULL DEFAULT 0,
  notified    INTEGER NOT NULL DEFAULT 0,   -- 처음 결과: APNs가 받은 가족 수(duplicate 응답에 그대로 씀, 감사 F7)
  local_date  TEXT NOT NULL,
  PRIMARY KEY (user_id, alert_id)
);
CREATE INDEX family_alerts_kind ON family_alerts(user_id, kind, detected_at);
CREATE INDEX family_alerts_detected ON family_alerts(detected_at);

CREATE TABLE push_tokens (              -- 가족 기기만
  user_id    TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  token      TEXT NOT NULL,             -- APNs device token(hex). 건강정보 아님, 평문
  apns_env   TEXT NOT NULL,             -- sandbox | production
  updated_at INTEGER NOT NULL,
  PRIMARY KEY (user_id, token)
);

CREATE TABLE family_code_attempts (     -- 코드 추측 방지: 가족 계정당 하루 실패 횟수
  family_id  TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  day        TEXT NOT NULL,             -- UTC YYYY-MM-DD
  failures   INTEGER NOT NULL,
  PRIMARY KEY (family_id, day)
);

CREATE TABLE family_code_global (        -- 전체 실패 상한(여러 카카오 계정으로 우회 방지). 사용자 데이터 아님
  day      TEXT PRIMARY KEY,
  failures INTEGER NOT NULL
);
```

- 알림 종류 코드 (설계 결정): 앱의 응급 notice 코드 `emergency`·`emergency_blood_overdose` → `body`, `emergency_self_harm` → `mind`. 그 밖의 코드는 400(부분 저장 없음).
- `USER_DATA_TABLES`에 추가(순서: 자식 → 부모): `family_code_attempts(family_id)`, `push_tokens(user_id)`, `family_alerts(user_id)`, `family_question_topics(user_id)`, `family_links(user_id)`, **`family_links(family_id)`**, `family_invites(user_id)`, `family_shares(user_id)`. 한 테이블이 두 열로 두 번 들어간다 — 스키마 대조 테스트(`relay/test/cloud-history.test.ts` 591행, 지금은 `user_id` 열 이름만 보고 deepEqual)를 **`PRAGMA foreign_key_list`로 `users`를 참조하는 모든 (table, column) 쌍**과 대조하도록 고친다(감사 P3).
- 계약 기준: 서버는 `relay/src/family.ts`의 TypeScript 파서(엄격 JSON, 알 수 없는 키 거부 — `strict-json.ts`)가 기준이고, 앱 Kotlin 타입은 거기에 맞춘다(기존 relay 계약과 같은 방향).

### 4.2 인증·역할

- `POST /v1/auth/kakao` 본문에 선택 키 `role: "member" | "family"`(없으면 member — 기존 앱 그대로 동작).
  - member: 필수 동의 기존 3개 그대로.
  - family: 필수 동의 `family_account` 1개(계정·푸시 토큰·받은 정보의 목적 외 사용 금지 안내), 버전은 `FAMILY_CONSENT_VERSIONS`.
  - 이미 있는 카카오 계정이 다른 역할이면 **409 `role_conflict`**, 아무것도 바꾸지 않는다(설계 결정: 한 계정이 사용자이면서 가족일 수 없음 — scope 5.1이 허용한 단순화). 앱은 "이 카카오 계정은 이미 ○○(으)로 쓰고 있어요"를 보여 준다.
- `findSession`이 `role`도 돌려주고, `authenticate()`의 `AuthResult`에도 `role`을 넣는다. `/v1/chat`·`/v1/ask`·`/v1/checkin/reply`·`/v1/speech`·`/v1/transcribe`는 `findSession`이 아니라 `authenticate()`를 쓰므로(worker.ts 304행, ask.ts 378, checkin.ts 490, speech.ts 90, transcribe.ts 108) **member 전용 검사를 `authenticate()` 한 곳**에 두고, data·family 라우트는 `findSession` 결과로 검사한다(감사 F2).
- 가족 로그인도 `users.consent_version`에 자기 동의 버전을 쓴다. `FAMILY_CONSENT_VERSIONS`는 `ACCEPTED_CONSENT_VERSIONS`(env 덮어쓰기 포함)와 겹치지 않게 접두어를 다르게 둔다(`family-2026-12-11-draft`). member 라우트는 역할 검사가 먼저라 가족 버전이 통과할 일이 없고, family 라우트는 `FAMILY_CONSENT_VERSIONS`만 본다.
  - member 전용: `/v1/chat`·`/v1/ask`·`/v1/checkin/reply`·`/v1/speech`·`/v1/transcribe`·data 라우트·`/v1/family/share|invites|links|alerts`. family 세션이면 **403 `wrong_role`**(AC-03).
  - family 전용: `/v1/family/link`(POST·DELETE)·`/v1/family/members`·`/v1/family/feed`·`/v1/push/token`.
  - 공통: `/v1/me`(GET은 `role` 포함), `/v1/auth/logout`.
- 호출 제한: 새 라우트는 기존 `DATA_RATE_LIMITER`(사용자당 60/분)를 같이 쓴다. 코드 입력만 추가로 `family_code_attempts`(가족 계정당 하루 실패 10회)와 `family_code_global`(전체 하루 실패 200회)을 넘으면 429. 전체 상한 덕분에 카카오 계정을 여러 개 만들어도 하루 추측 성공 확률은 ≈ 200×유효코드수/10⁶ 이하(유효 코드 10개면 0.2%). 전체 상한에 걸리면 정상 가족도 그날 연결이 막히는 대가가 있다 — 연구 규모에서는 받아들인다(설계 결정).

### 4.3 API

모든 본문은 엄격 JSON, 응답 `cache-control: no-store`, 로그는 `LogEntry`(route·status·counts)만.

| 메서드·경로 | 역할 | 요청 | 응답·규칙 |
|---|---|---|---|
| `GET /v1/family/share` | member | – | `{active, needs_reconsent, checkin_enabled, families:[{link_id, nickname, linked_at}], invite:{expires_at}\|null}`. 공유의 동의 버전이 더 이상 허용 목록에 없으면 `needs_reconsent: true`이고, 그동안 새 주제·응급 기록은 쓰지 않는다(재동의하면 이어짐) |
| `PUT /v1/family/share` | member | `{consent_version, checkin_enabled}` | 처음이면 `family_shares` + `consents(item="family_sharing")` 한 batch. 이미 켜져 있으면 `checkin_enabled`만 갱신. 버전이 `FAMILY_SHARING_CONSENT_VERSIONS` 밖이면 409 `consent_version_outdated`. 사용자 기본 동의가 유효하지 않으면 409(기존 `consentAccepted`) |
| `DELETE /v1/family/share` | member | – | **한 batch**: alerts → topics → links → invites → share 삭제(§5.2) + `consents(item="family_sharing_withdrawn", version=그 동의 버전, agreed_at=지금)` 기록(철회 시각, 감사 P3). 항상 200 |
| `POST /v1/family/invites` | member | – | 공유 꺼짐 409 `sharing_off`, 연결 2명 403 `family_full`. 기존 코드 삭제 후 새 6자리(`crypto.getRandomValues`, 유효 코드와 MAC 충돌 시 재생성) → `{code, expires_at}`. 코드는 이 응답에서만 보인다 |
| `DELETE /v1/family/links/{link_id}` | member | – | 자기 것만(아니면 404). 그 가족 연결 삭제. 남은 가족이 0명이면 **공유 끄기와 같은 batch**(scope 5.4 "마지막 가족이 끊기면 원본 삭제") |
| `POST /v1/family/alerts` | member | `{alert_id, code, source, detected_at, sent_at}` (앱 시계 ms, `sent_at`은 보낼 때마다 새로 찍음) | §4.4. 응답 `{status: "notified"\|"pending"\|"recorded"\|"sharing_off", duplicate: bool, families:[nickname]}` — `notified`는 APNs가 1명 이상에게 200을 준 경우만, `pending`은 첫 발송이 실패해 서버가 재시도 중 |
| `POST /v1/family/link` | family | `{code}` | 맞는 유효 코드 → 한 batch: 링크 생성(사용자 2명 미만·같은 쌍 없음 확인) + 초대 삭제(한 번만 사용) → `{link_id, nickname}`. 틀림·만료 404 `code_invalid`(구분하지 않음), 꽉 참 403 `family_full`, 실패 누적 429 |
| `DELETE /v1/family/link/{link_id}` | family | – | 자기 링크만. 삭제 후 사용자 쪽 남은 가족 0명이면 공유 끄기 batch(위와 같음) |
| `GET /v1/family/members` | family | – | `[{link_id, nickname, linked_at}]` |
| `GET /v1/family/feed?link_id=&date=YYYY-MM-DD` | family | – | 링크 없거나 남의 것 → 404 `link_gone`(앱: "연결이 끝났어요"). 응답 §4.5 |
| `POST /v1/push/token` / `DELETE /v1/push/token` | family | `{token, apns_env}` / `{token}` | upsert / 삭제. 로그아웃 때 앱이 DELETE 후 세션 종료 |

### 4.4 응급 보고 처리 (`POST /v1/family/alerts`, `recordAlert`)

1. 공유 꺼짐·재동의 필요·연결된 가족 0명 → `sharing_off`(아무것도 저장 안 함). 앱은 대기열에서 지운다.
2. 감지 시각을 서버 시각으로 옮긴다: `detected = now − (sent_at − detected_at)`(앱 시계 오프셋 제거, `DELETE /v1/conversations?before=&sent_at=`와 같은 방식). `sent_at < detected_at`이거나 차이가 30일을 넘으면 400.
3. **조건부 INSERT 한 문장**(감사 F3·F4): `INSERT INTO family_alerts (…, push='sending') SELECT … WHERE EXISTS(SELECT 1 FROM family_shares WHERE user_id=? AND 허용 버전) AND EXISTS(SELECT 1 FROM family_links WHERE user_id=?) ON CONFLICT(user_id, alert_id) DO NOTHING`. 
   - 바뀐 행 0이고 같은 alert_id 행이 있으면 → **duplicate**: 저장된 `push`·`notified`로 응답(`duplicate: true`). 앱 보고와 서버 감지가 같은 turn_id로 겹쳐도 한 번만 보낸다.
   - 바뀐 행 0이고 행도 없으면 → 그 사이 공유가 꺼진 것 → `sharing_off`.
4. 늦음 판정(현 결정): `now − detected > 24h` → `push='too_late'`(푸시 없음, 소식에만) → `recorded`. `> 1h` → 늦음 문구.
5. 1시간 제한(감지 시각 기준, 현 결정): 같은 사용자·같은 `kind`의 **다른** 행 중 `push in (sending, sent, late_sent)`이고 `|detected − detected_at| < 1h`인 것이 있으면 `push='rate_limited'` → 응답 `notified`(그 가족은 이미 받았거나 받는 중). `sending`을 세므로 동시에 온 두 보고 중 하나만 보낸다(감사 F6). 두 보고가 정확히 동시에 INSERT되는 경쟁은 D1 단일 writer라 순서가 정해지고, 판정은 INSERT 뒤에 `rowid`가 더 작은 행을 우선한다.
6. 연결된 가족 전원의 토큰으로 APNs 발송(요청 안에서 실패 시 1회 즉시 재시도). 결과로 `push`(sent | late_sent | no_token | failed), `attempts`, `notified`를 갱신한다.
7. 응답 `status`: `notified>0` 또는 rate_limited → `notified`. `failed`(서버가 재시도함, §4.6) → `pending`. `no_token`·`too_late` → `recorded`.

서버 쪽 감지(규칙 버전 불일치로 `/v1/ask`·`/v1/checkin/reply`가 stop한 경우)도 같은 `recordAlert`를 `turn_id`·`source`로 부른다.

푸시 문구(scope 5.3, ○○ = 사용자 카카오 닉네임, 없으면 "가족분"):

| kind | 1시간 안 | 1~24시간 |
|---|---|---|
| body | "○○님이 몸이 많이 안 좋다는 말씀을 하셨어요(14:05). 바로 연락해 보세요." | "오늘 오전 9:05에 ○○님이 몸이 많이 안 좋다는 말씀을 하셨어요. 늦게 전해졌어요. 연락해 보세요." |
| mind | "○○님이 마음이 많이 힘들다는 말씀을 하셨어요(14:05). 연락해서 이야기를 들어 주세요." | "오늘 오전 9:05에 ○○님이 마음이 많이 힘들다는 말씀을 하셨어요. 늦게 전해졌어요. 연락해서 이야기를 들어 주세요." |

("오늘/어제" + 시각은 Asia/Seoul로 서버가 만든다.) 매일 소식: "오늘 ○○님 소식이 도착했어요." 문구는 `relay/src/family-messages.ts` 한 곳.

### 4.5 소식 응답 (`GET /v1/family/feed`)

```json
{"date":"2026-12-11","nickname":"○○",
 "checkins":[{"slot":"morning","state":"answered","summary":"머리가 조금 아프다고 하셨어요"},
             {"slot":"night","state":"no_answer"}],
 "checkin_enabled":true,
 "questions":["고혈압 · 약물 치료","그 밖의 건강 질문"],
 "alerts":[{"kind":"body","at":1765429500000}],
 "unreadable":0}
```

- 보이는 범위: `max(share.started_at, link.linked_at)` 이후, 최근 90일. 기준 열은 체크인 `created_at`, 주제 `created_at`, 응급 `detected_at`. `date`가 범위 밖이면 빈 소식 + `before_link: true`.
- 체크인 `summary`는 `checkin_summaries.enc`의 `summary` 그대로(체크인 요약 프롬프트가 이미 "사용자가 한 말" 요약이고 판단 금지 — AC-05 테스트로 확인). `symptoms`·`state` 코드는 보내지 않는다(설계 결정: 단어 목록은 판단처럼 읽힐 수 있음). 응급으로 끝난 체크인은 요약이 없으므로, 그 날짜에 `source=checkin_morning|night`인 응급 기록이 있으면 그 칸을 `no_answer`가 아니라 `alert_only`로 둔다(감사 F9).
- 복호화 실패 행은 건너뛰고 `unreadable` 수만 센다(기존 `listTurns`와 같음).

### 4.6 APNs 발송 (`relay/src/push.ts`)

- 비밀값: `APNS_KEY_P8`(PKCS#8 PEM), `APNS_KEY_ID`, `APNS_TEAM_ID`; var: `APNS_TOPIC`(번들 ID). 하나라도 없으면 발송 함수가 `no_config`를 돌려주고 기록은 계속된다(푸시 없는 축소 동작, §9-D1).
- JWT(ES256)는 WebCrypto로 서명하고 isolate 메모리에 50분 캐시(Apple은 20~60분 재사용 권장).
- 요청: `POST https://api(.sandbox).push.apple.com/3/device/{token}`, 헤더 `apns-push-type: alert`, `apns-priority: 10`(응급)·`5`(매일), `apns-expiration`: 응급 = 감지+24h, 매일 = 다음 날 09:00. payload는 `aps.alert.body`와 `link_id`만(원문·병명 없음).
- 응답 410 / 400 `BadDeviceToken` → 그 토큰 삭제. 그 밖의 실패는 `push='failed'`로 남긴다. 앱이 같은 alert_id로 다시 보내도 duplicate라 재발송되지 않으므로, **재시도는 서버가 한다 (설계 결정, 감사 F6):** 요청 안에서 1회 즉시 재시도 → 그래도 실패하면 **5분마다 도는 재시도 cron**이 `push in (failed, sending)`(sending은 3분 넘게 멈춘 것 = Worker 중단)이고 감지 24h 이내, `attempts < 6`인 행을 다시 보낸다. 재시도 때도 §4.4-5의 1시간 제한을 다시 판정한다. 그래서 최악의 경우 약 30분 안에 6번 시도한다. 받아들인 위험: APNs가 받은 직후 Worker가 멈추면 같은 알림이 한 번 더 갈 수 있다(놓치는 것보다 낫다).
- 로그: `LogEntry`에 `route: "family_*" | "cron:daily" | "cron:alert_retry"`와 counts(pushed, failed, token_removed …)만. APNs 응답 본문·토큰·link_id·닉네임은 남기지 않는다. `outcome` 유니온에 `wrong_role`·`role_conflict`·`sharing_off`·`family_full`·`code_invalid`·`link_gone`을 추가한다(worker.ts 76행).
- **cron (wrangler `crons = ["0 18 * * *", "30 12 * * *", "*/5 * * * *"]`)**: `scheduled(controller)`가 `controller.cron`으로 나눈다. 18:00 UTC: 기존 purge + 새 90일 purge + 만료 초대·지난 code_attempts·code_global 삭제. 12:30 UTC(21:30 KST): 공유 중이고 가족이 있는 사용자마다 매일 소식 푸시 — `UPDATE family_shares SET last_daily_push=? WHERE user_id=? AND (last_daily_push IS NULL OR last_daily_push<>?)`로 먼저 표시하고 바뀐 행이 있을 때만 보낸다(중복 실행 시 1회, 감사 P3). 5분: 응급 재시도. 사용자 수가 연구 규모(수십 명)라 한 번에 돈다 — 100명을 넘으면 페이지 처리(지금은 불필요). 5분 cron은 대상 행이 없으면 D1 조회 한 번으로 끝난다.

## 5. 실패 처리와 데이터 수명

### 5.1 쓰기 시점
- 주제 줄: `ask.ts` `storeShownTurn`에서 턴 저장이 `stored`이면 **조건부 INSERT 한 문장**: `INSERT … SELECT … WHERE EXISTS(공유 행, 허용 버전) AND EXISTS(family_links) ON CONFLICT DO NOTHING`(감사 F3·F4: 확인과 쓰기 사이에 공유가 꺼져도 행이 남지 않고, 첫 가족이 연결되기 전에는 쓰지 않음 — scope 5.4). 실패해도 답변·턴 저장에 영향 없음(`LogEntry.family_write: stored|failed|off|no_key`). 키 없으면 쓰지 않는다(fail closed).
- 응급 기록도 같은 조건(§4.4-3).
- 공유 꺼진 동안·연결 전의 질문·체크인은 주제를 만들지 않고, 체크인 요약은 `max(started_at, linked_at)` 필터로 가려진다 → 다시 켜도 과거가 보이지 않는다(scope 5.4).
- 링크 생성도 `INSERT … SELECT … WHERE EXISTS(family_shares) AND (SELECT COUNT(*) FROM family_links WHERE user_id=?) < 2`와 초대 삭제를 한 batch로 한다.

### 5.2 삭제 경로

| 사건 | 삭제 | 비고 |
|---|---|---|
| 공유 끄기 | family_alerts, family_question_topics, family_links(user_id), family_invites, family_shares — 한 batch | checkin_summaries는 원래 규칙대로 남음. 가족 앱은 다음 조회에서 404 `link_gone`. 재시도 대기 응급도 행과 함께 지워져 더 가지 않음 |
| 마지막 가족 끊김(사용자가 끊기·가족이 끊기·가족 탈퇴) | 링크 삭제 + **같은 batch 안에서 조건부 삭제**: `DELETE FROM family_alerts/topics/invites/shares WHERE user_id=? AND NOT EXISTS(SELECT 1 FROM family_links WHERE user_id=?)`(감사 F3: 미리 세지 않으므로 그 사이 새 가족이 연결되면 지우지 않음) | 공유 끄기와 결과가 같음 |
| 특정 가족 끊기(남은 가족 있음) | 그 family_links 행. 그 가족에게 남은 연결이 하나도 없으면 그 가족의 push_tokens도 삭제(scope 5.4 "그 가족의 접근과 푸시 토큰") | 다른 사용자를 계속 보는 가족의 토큰은 유지 |
| 대화 하나 삭제 `DELETE /v1/conversations/{id}` | + 그 turn_id의 topic, alert — **턴이 없어도(7일 지남·기기 감지 응급) 실행**하고, 셋 중 하나라도 지워졌으면 200(감사 F5; 지금 data.ts 123행은 턴이 없으면 404로 끝남) | |
| 대화 모두 삭제(cutoff) | + topics `created_at ≤ cutoff`, alerts **`detected_at ≤ cutoff`**(늦게 도착한 기록도 포함, 감사 F5) | 앱은 같은 때 `FamilyAlertOutbox`에서 감지 시각 ≤ 삭제 시각인 항목을 지운다(다시 보내 기록이 되살아나지 않게) |
| 7일 purge | 영향 없음(주제는 90일) | |
| 90일 purge | topics(created_at), alerts(detected_at), 만료 invites, code_attempts·code_global(2일 지난 것) | |
| 사용자 탈퇴 | USER_DATA_TABLES 전부(§4.1 목록 포함) | 가족 앱 → `link_gone` |
| 가족 탈퇴 | family_links(family_id), push_tokens, code_attempts | 그 가족이 마지막 가족이던 사용자마다 위 '마지막 가족 끊김' 조건부 삭제를 같은 batch에 넣는다(대상 사용자 id는 먼저 읽지만 삭제 자체는 NOT EXISTS 조건이라 경쟁에 안전) |

모든 batch는 D1 한 트랜잭션. 부분 실패는 없고, 실패하면 503 → 앱은 기존 방식대로 재시도한다.

이미 가족 휴대폰에 도착한 알림은 회수할 수 없다(동의 문구에 적음, scope 5.4).

### 5.3 앱 응급 보고 대기열 (`FamilyAlertOutbox`)

- `QaViewModel.finish(..., QaPhase.Emergency, ...)` 한 곳에서, `FamilyShareCache.active`(가족 1명 이상)면 `{alert_id=turnId, code, source, detected_at=clock.now(), account_ref}`를 SQL 대기열에 넣고 바로 보내기를 시도한다. 체크인과 건강 질문 모두 이 함수로 끝난다(`QaViewModel.kt` 393·404행). `source`는 체크인 슬롯이면 `checkin_morning|checkin_night`, 아니면 `ask`.
- **계정 묶기(감사 F1):** 항목마다 저장 당시 `account_ref`를 넣고, 보낼 때 현재 세션의 `account_ref`와 다르면 보내지 않고 지운다. 로그아웃·탈퇴·다른 계정 데이터 지우기(`AuthViewModel.eraseDevice`·`logout`·`confirmWithdraw`)에서 대기열과 `FamilyShareCache`를 함께 비운다.
- 보내기: 앱 시작·포그라운드 복귀·네트워크 복귀·새 항목 때. `sent_at`은 매번 새로 찍는다. 
  - 삭제: 2xx 전부(`notified|pending|recorded|sharing_off`, duplicate 포함), 그리고 400·403·404·409(다시 보내도 결과가 같은 거절, 감사 F8). 
  - 남김: 네트워크 오류, 401(로그인 흐름 후 재시도), 429, 5xx. 
  - 감지 후 24시간이 지난 항목도 보낸다(서버가 `too_late`로 소식에만 남김). 30일이 지나면 보내지 않고 지운다(서버 400과 같은 기준).
- 화면 한 줄(AC-08), 응답(duplicate면 저장된 첫 결과)에 따라: 
  - `notified` → "가족(○○님, △△님)에게도 알렸어요"
  - `pending` → "가족에게 알리고 있어요"
  - 대기 중/네트워크 없음 → "인터넷이 연결되면 가족에게 알릴게요"
  - `recorded`(토큰 없음·24시간 지남)·`sharing_off`·공유 꺼짐(캐시) → 줄 없음(거짓 "알렸어요" 금지)
  - 자해 경로는 같은 문장에 말투만 맞춘다: "가족(○○님)께도 마음을 전해 두었어요"(문구 최종안은 구현 때 현 확인 — 의미는 같아야 함).
- 이 한 줄은 대화 기록(`QaTurn`)에 저장하지 않는다(설계 결정: 기록 계약을 바꾸지 않기 위해. 다시 열면 보이지 않음).

### 5.4 동의

- 사용자: 새 동의 항목 `family_sharing`, 버전 `2026-12-11-draft`(`FAMILY_SHARING_CONSENT_VERSIONS`). 문구에 들어갈 것: 받는 사람(연결한 가족 최대 2명), 항목(체크인 한두 문장 요약, 질문 주제 줄, 응급·마음 힘듦 알림의 종류와 시각), 90일, 끄면 바로 지움, **알림은 Apple 푸시 서버를 거쳐 전달됨(국외)**, 도착한 알림은 회수 불가, 응급 시 즉시 알리고 화면에 표시함.
- 가족: `family_account` 동의(카카오 회원번호·닉네임, 기기 알림 토큰, 받은 정보를 다른 목적으로 쓰지 않음, 탈퇴 시 삭제).
- 기본 동의 3개는 바뀌지 않으므로 `CONSENT_VERSION` 재동의는 필요 없다.

## 6. 설계 검토 항목

| 항목 | 결과 | 메모 |
|---|---|---|
| 1 범위와 구조 | OK | AC-01~13만. 새 모듈은 서버 `family.ts`·`push.ts`, 앱 `family/` 패키지. `commonMain`에 플랫폼 타입 없음(푸시는 expect/actual) |
| 2 데이터 흐름 | OK | 사용자 선택(공유 켜기·끊기)과 시스템 상태(push 결과)를 분리. unknown 코드 400, 부분 저장 없음 |
| 3 시간과 알림 | OK | 서버 `deps.now()`, 앱 `Clock`. 감지 시각 오프셋 보정. 가족 기기 알림은 원격 푸시라 로컬 예약 상한 무관 |
| 4 저장·삭제·동기화 | OK | 첫 쓰기 우선(turn_id/alert_id), 삭제 표 §5.2, 탈퇴 대조 테스트. sync-event 계약은 건드리지 않음 |
| 5 보안·플랫폼 | CHANGE→반영 | 역할 경계(403), 코드 MAC·실패 제한, APNs 키는 Worker 비밀값. **새 외부 전송: Apple 푸시 서버** — 동의 문구(§5.4)에 추가 |
| 6 콘텐츠·출처 | OK | 주제 줄은 공공 출처 메타데이터만, LLM 생성·원문 없음 |
| 7 UX | OK | 빈 소식·연결 끝남·오프라인·권한 거부(가족이 알림 거부 → 앱에 "알림을 켜야 바로 받을 수 있어요" 안내, 소식은 앱에서 봄). 잠금화면 문구는 원문·병명 없음 |
| 8 테스트와 운영 | UNKNOWN 1건 | Workers `fetch`가 APNs(HTTP/2 전용)에 닿는지 미확인 → T0 probe |

## 7. 테스트 매트릭스

| AC | 검증 | 위치·명령 |
|---|---|---|
| AC-01 동의 없으면 코드 없음 | contract: share 없이 invites 409, PUT 버전 오류 409 / UI: 동의 거부 시 코드 화면 없음 | `relay/test/family.test.ts`(`npm test`), `FamilyShareViewModelTest` |
| AC-02 연결·만료·사용됨·3번째 | contract: 정상·만료·재사용·틀림 404 동일·2명 후 403·계정 실패 10회·전체 200회 429 / VM: 연결 후 사용자 화면 목록에 가족 닉네임 | `family.test.ts`, `FamilyShareViewModelTest` |
| AC-03 가족 계정 접근 제한 | contract: family 세션으로 member 라우트 전부 403 — `authenticate()` 경로 5개(chat·ask·checkin·speech·transcribe)와 data·family member 라우트를 표로 돌림, member로 family 라우트 403, 역할 충돌 409, 가족 동의 버전이 member 허용 목록에 없음 | `family.test.ts`, `auth.test.ts` |
| AC-04 21:30 푸시 1회, 원문 없음 | unit: cron 분기, 가족 있는 사용자만 1회, payload에 요약·주제 문자열 없음(fake fetch 캡처) / native: 실기기 수신 | `push.test.ts` / iPhone QA |
| AC-05 소식 형식·판단 없음·빈 날 | contract: 소식 조립(체크인 있음·없음·꺼짐·응급), symptoms·state 미포함, 빈 날 200 / 체크인 요약 프롬프트 판단어 금칙 사례 | `family.test.ts`, `checkin.test.ts` |
| AC-06 즉시 알림·1시간 제한 | unit: 기기 보고 → APNs 1회(목표 1분은 실기기에서 측정해 기록), 같은 kind 1h 안 rate_limited(동시 두 보고 포함), 서버 감지 + 앱 보고 duplicate(첫 결과 반환), 실패 → 5분 cron 재시도·6회 상한·재시도 때 1h 재판정, 멈춘 sending 재시도 | `family.test.ts`, `push.test.ts`, iPhone QA |
| AC-07 오프라인·늦은 보고 | unit: 오프셋 보정, 30분·5시간·25시간 → sent·late_sent(문구)·too_late / app: 대기열 보관·재시도 | `family.test.ts`, `FamilyAlertOutboxTest` |
| AC-08 화면 한 줄 | VM 테스트: notified·pending·대기·recorded·sharing_off·duplicate(첫 결과)·공유 켜짐+가족 0명 / 대기열: 계정 바뀜 시 버림·로그아웃 시 비움·4xx 종료·5xx 유지 | `QaViewModelFamilyTest`, `FamilyAlertOutboxTest` |
| AC-09 끄기·끊기 직후 | contract: 끄기 후 feed 404 + 관련 행 0 + 재시도 대기 응급 없음, 마지막 가족 끊김 = 끄기, 끄기와 주제·응급 쓰기·링크 생성이 겹쳐도 행이 남지 않음(문장 순서를 바꿔 실행) | `family.test.ts` |
| AC-10 삭제·탈퇴 | contract: 단건 삭제(턴 없는 경우 포함)·전체 삭제 cutoff(늦게 온 응급 포함), 사용자·가족 탈퇴 후 행 0, 스키마 대조(`PRAGMA foreign_key_list` 기준, 두 열 테이블 포함) | `family.test.ts`, `cloud-history.test.ts` |
| AC-11 90일 | unit: purge·조회 필터 | `family.test.ts` |
| AC-12 로그 | 모든 새 라우트와 cron(daily·alert_retry) 로그에 본문·토큰·id·닉네임·APNs 응답 없음(로그 캡처 대조) | `family.test.ts`, `push.test.ts` |
| AC-13 가족 탈퇴 | contract | `family.test.ts` |

D1 테스트는 기존 `relay/test/fake-d1.ts`(SQLite) 위에서 돈다. `wrangler dev --local` + 시뮬레이터 QA는 푸시를 빼고 소식·연결·삭제 흐름만 확인할 수 있다(시뮬레이터는 APNs 토큰 실기 수신 불가 — 실기기 QA 필요).

## 8. 구현 순서 (Implementation 인계)

CLAUDE.md 기준: 민감 영역 첫 구현이므로 Opus 5.5. 한 명이 순서대로(도메인·계약 → adapter·UI).

| # | 작업 | 파일 | 완료 조건 |
|---|---|---|---|
| T0 | **APNs probe**: 배포된 임시 Worker(또는 `wrangler dev --remote`)에서 `fetch`로 sandbox APNs에 실기기 토큰 1건 발송 | `relay/scripts/apns-probe.ts`(커밋 후 삭제 가능) | 성공/실패와 응답 기록. 실패면 §9-D1을 현에게 올림. **현의 Apple 계정·키 필요** |
| T1 | 마이그레이션·역할·라우트 가드 | `migrations/0004_family_sharing.sql`, `auth.ts`, `worker.ts`(`authenticate`), `ask.ts`·`checkin.ts`·`speech.ts`·`transcribe.ts`(role 검사 호출), `data.ts`, `test/cloud-history.test.ts`(스키마 대조) | AC-03, 탈퇴 대조 테스트 통과, 기존 테스트 전부 통과 |
| T2 | 공유·초대·연결 API | `src/family.ts`, `worker.ts` | AC-01·02·09·13 |
| T3 | 주제 줄·응급 기록·삭제 연동·purge·5분 재시도 cron 골격 | `ask.ts`, `checkin.ts`(서버 감지 시 recordAlert), `history.ts`, `data.ts`, `family.ts` | AC-06(발송은 fake)·07·10·11 |
| T4 | 소식 조회 | `family.ts` | AC-05 |
| T5 | APNs 발송·토큰 API·cron 21:30·재시도 | `src/push.ts`, `src/family-messages.ts`, `index.ts`, `wrangler.toml` | AC-04·06, 로그 AC-12 |
| T6 | 앱 사용자 쪽: 공유 화면, 캐시, 응급 대기열·한 줄 | `composeApp/.../family/*`, `auth/AuthApi.kt`(허용 목록), `qa/ui/QaViewModel.kt`, `data/sql` 테이블 | AC-01·08, VM·대기열 테스트 |
| T7 | 앱 가족 쪽: 역할 로그인, 코드, 소식, 푸시 등록(iOS bridge·entitlement) | `auth/*`, `family/*`, `iosApp/iosApp/iOSApp.swift`, 새 `iosApp.entitlements`, Xcode 설정 | AC-02·03·05 UI, 실기기 푸시 |
| T8 | 동의 문구·버전, 문서 | `Consent.kt`, `auth.ts`, `docs/voice-qa-pipeline-spec.md` §5.2·§7.4, `product/MVP-요구사항.md` §7 데이터 목록 | 문구가 §5.4 항목을 모두 포함 |

통합(현의 결정 필요): 원격 D1 `0004` 적용, APNs 비밀값 등록, 배포, 앱 빌드 배포.

## 9. 결정과 남은 막힘

- **D1 (UNKNOWN, T0 후 현 결정):** Workers에서 APNs에 직접 닿지 않으면 대안은 (a) FCM HTTP v1 경유(구글이 새 외부 전송자로 추가, Firebase iOS SDK 의존성), (b) 아주 작은 중계 서버(새 운영 부담), (c) 푸시 없이 가족이 앱을 열 때만 소식 보기(응급 즉시 알림 불가 → 현 결정과 충돌). 그때 현에게 올린다.
- 막힘: 유료 Apple Developer 계정·Push 키(현), IRB(참여자 배포 전), 체크인 요약 프롬프트가 판단 없는 문장을 내는지 AC-05 사례로 확인(어긋나면 체크인 프롬프트 수정이 T4에 들어감).
- 이 설계가 정한 것(설계 결정): 주제 줄은 출처 메타데이터로, 소식은 조회 시 조립, 한 계정 한 역할, 증상 단어·상태 코드는 가족에게 안 보냄, 화면 한 줄은 기록에 저장 안 함, 체크인 꺼짐 표시.

참고: [Apple — Sending notification requests to APNs](https://developer.apple.com/documentation/usernotifications/sending-notification-requests-to-apns), [Establishing a connection to APNs](https://developer.apple.com/documentation/usernotifications/establishing-a-connection-to-apns) (HTTP/2·TLS 1.2 요구, 확인일 2026-12-11).
