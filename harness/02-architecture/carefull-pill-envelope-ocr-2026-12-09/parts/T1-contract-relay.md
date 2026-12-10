# carefull-pill-envelope-ocr-2026-12-09 — Architecture T1: sync-event 계약·relay

```text
Task / Stage / Attempt: carefull-pill-envelope-ocr-2026-12-09 / Architecture / 1 / part T1 (계약·relay)
Role: Claude Opus 5.5 (스레드 세션). 서버 기록·동기화·삭제 계약이라 CLAUDE.md 기준 Opus 5.5.
  보조 agent(계약·개인정보 감사자) 생략: 범위가 계약 한 축이고 부모가 코드와 직접 대조했다. 독립 검토는 Code Review 단계가 맡는다.
Base: arch-ocr-contract @ 9beff85 (voice-qa-m0에서 분기). 문서만 작성, 제품 코드·원격 D1 변경 없음.
Owns (Implementation): composeApp/.../contract/SyncEvent.kt, contracts/mvp-v1/sync-event.schema.json, contracts/mvp-v1/fixtures/**,
  scripts/verify-contracts.py(개수 상수만), composeApp/.../fixtures/GeneratedContractFixtures.kt(생성물),
  relay/src/sync.ts, relay/src/data.ts(sync_records 한 곳), relay/test/cloud-history.test.ts(sync 부분), relay/migrations(아래 §6: 새 파일 없음).
Integrator: "Split pill envelope OCR architecture into tasks" 스레드가 T1~Tn을 합친다.
```

## 1. Scope reference

입력: `harness/01-planning/carefull-pill-envelope-ocr-2026-12-09/scope.md` (D1–D15, AC-01–25, 고정).

T1이 직접 책임지는 AC와 결정:

| 항목 | T1이 정하는 것 |
|---|---|
| D3, AC-24 | 약봉투(일정) 차원 `schedule_id`를 wire에 추가, 빈 기기 복원 규칙 |
| D5, AC-11 | `after_meal` offset 0(식후 즉시) 허용, 취침 슬롯 `bedtime` |
| D7 | 식사·취침 시각은 사람 단위: `meal_time`에는 `schedule_id`가 없다 |
| D4, AC-17 | 라벨 번호 `envelope_no` 동기화, 번호 재사용 방지용 `envelope_counter` |
| D13, AC-19 | 약봉투별 삭제 = 그 일정 레코드들의 tombstone, 순서, 진행 중 이벤트와의 관계 |
| AC-20, AC-25 | 기존(1.0) 데이터 → `약봉투 1`, 기존 앱 버전 정책 |
| D9, AC-22 | 계약에 약품명·시럽 ml·보관·라벨 텍스트 필드가 없음 + 계약 테스트 |
| 연구 기록 | 결과가 일정별로 구분돼 남는 것(삭제 전까지) |

T1 범위 밖: OCR·파서(AC-03–08), 화면(AC-01, 02, 06, 09), 알림 합치기·iOS 상한(AC-14–16), 로컬 저장 모델·CareEngine 다중 일정 로직(T2 쪽), 사진 폐기(AC-21, 23).
이 문서는 그 경계를 "Interface assumption"으로만 적는다.

## 2. 확인한 사실 (코드 근거)

- 계약 기준은 세 곳이 같은 규칙을 반복한다: JSON Schema `contracts/mvp-v1/sync-event.schema.json`, Kotlin `SyncEventCodec`
  (`composeApp/src/commonMain/kotlin/carefull/contract/SyncEvent.kt`), relay `validateEvent` (`relay/src/sync.ts:180`).
  `scripts/verify-contracts.py:113`은 외부 schema가 이 파일 하나뿐이어야 한다고 강제한다(D-10).
- `schema_version`은 `"1.0"` 고정이다: `SyncEvent.kt:187`, `sync.ts:185`, canonical body `SyncEvent.kt:360`·`sync.ts:270`.
- 슬롯은 `breakfast/lunch/dinner` 셋(`SyncEvent.kt:17`, `sync.ts:52`, schema `mealSlot`), 상대 알람 offset은 1 이상
  (`SyncEvent.kt:142`, `sync.ts:149`), 상한 1440은 apply 단계(`sync.ts:324`, `CareEngine.kt:325`).
- payload는 키를 정확히 검사한다(`requireExactKeys`, `exactKeys`): 모르는 필드는 거부된다. 약품명 등이 들어올 자리가 지금도 없다.
- 일정 식별자는 wire에 없다. 일정은 계정당 1개라는 전제로 로컬 logical key(`period`, `meal:<slot>`, `alarm:<type>:<slot>`,
  `occ:<alarmKey>:<date>`)가 앱 안에서만 쓰인다(`CareEngine.kt:53, 570–586, 593`). 복원 시 결과→알람 연결은 시각 일치로 다시
  계산한다(`CareEngine.kt:495–518`). 두 약봉투가 같은 시각을 가지면(D11) 이 방식은 결과가 어느 약봉투 것인지 구별하지 못한다.
- 서버는 레코드 내용을 AES-GCM으로 암호화해 저장한다(`sync.ts:377`, AAD = `care_record:<user>:<record_id>:<revision>`). 평문은
  `record_id`, `revision`, `kind`, 수신일뿐이다(`0002_cloud_history.sql`). 따라서 기존 레코드를 SQL 마이그레이션으로 고칠 수 없다.
- `kind` 컬럼에 CHECK 제약이 없다(`0002_cloud_history.sql`): 새 kind를 넣는 데 스키마 변경이 필요 없다.
- 전체 삭제는 보낼 예정이던 upsert를 outbox에서 버리고 tombstone을 `로컬 revision + 1`로 만든다(`CareEngine.kt:143–168`, 특히 160행).
  서버는 tombstone에도 revision gap 규칙을 적용한다(`sync.ts:346–347`). **기존 결함**: 서버가 rev 1, 로컬이 오프라인 수정으로 rev 3인
  레코드를 지우면 tombstone rev 4가 `rejected_gap`으로 거부되고, 송신기는 그것을 최종 상태로 보고 버린다(`CloudSync.kt:307–311`).
  서버에 내용이 남고 새 기기 복원 때 되살아난다. 약봉투별 삭제도 같은 경로라 AC-24("복원되지 않는다")를 깨므로 이번에 고친다(§4.4).
- 기존 앱의 복원은 레코드 하나라도 디코드에 실패하면 전체가 실패한다(`AuthApi.kt:205–209`가 모든 레코드를 `fromJson`으로 매핑).
  복원이 끝나기 전에는 기록을 보내지 않는다(`CloudSync.kt:157–166`). 새 계약 레코드를 그대로 내려주면 구버전 앱은 새 기기에서 멈춘다.
- 송신은 outbox 순서대로 최대 50개씩이고, 응답 상태는 모두 최종으로 처리된다(`CloudSync.kt:284–313`). 서버는 한 요청 안의 이벤트를
  순서대로 각각 한 batch로 적용한다(`data.ts:127–140`).
- 로컬 SQL 저장은 payload를 컬럼으로 나눠 저장한다(`SqlStateCodec.kt:30`, schema_version 6까지 마이그레이션 있음). 새 필드는 로컬 DB
  마이그레이션이 필요하다(T2 소유, §9).

## 3. Architecture

```
앱(새 버전)                                                    relay(Worker)                       D1
CareEngine(T2) ─ SyncEvent v1.1 ─> outbox ─ POST /v1/sync/events ─> validateEvent(1.0|1.1)          care_records(enc)
   ^                                                            applyEvent(규칙 §4.4)  ──────────>  care_record_history
   │ restoreSnapshot/mergeSnapshot                              snapshot(maxSchema)    <──────────  care_tombstones
   └─ decode 1.0|1.1 <─ GET /v1/sync/records?schema=1.1 ───────┘                                   care_event_receipts
앱(구버전) ─ v1.0만 보냄 ──────────────────────────────> 그대로 수락(레거시 약봉투)
           <─ GET /v1/sync/records (파라미터 없음) ── 1.0 레코드만 + 모든 fence
```

원칙:
- **서버는 약봉투를 모른다.** `schedule_id`는 암호화된 payload 안에만 있다. 약봉투별 삭제는 앱이 그 일정의 레코드마다 기존 tombstone을
  보내는 것으로 끝난다. 서버에 일정 단위 연산·평문 컬럼을 추가하지 않는다(더 작은 대안. 거부한 대안은 §10).
- **레거시는 읽을 때 해석한다.** 서버 데이터를 다시 쓰지 않는다. `schema_version: "1.0"` 레코드는 항상 레거시 약봉투(`약봉투 1`)에 속한다.
- **버전별로 내려준다.** 복원 응답은 클라이언트가 읽을 수 있는 버전의 레코드만 담는다.

## 4. Contracts

### 4.1 Envelope

`schema_version`: `"1.0"` | `"1.1"`. 그 밖의 값은 `invalid`. 새 앱은 **항상 `"1.1"`로 쓴다**(upsert·tombstone 모두). 1.0은 읽기 전용(복원·서버 수락).
Envelope 키·`event_id`·`record_id`·`revision`·`operation`·`occurred_at` 규칙은 변경 없음.
Canonical body와 fingerprint는 이벤트 자신의 `schema_version`을 넣는다(지금 `"1.0"` 하드코딩 두 곳을 바꾼다). 같은 내용이라도 1.0과 1.1은
다른 body다(재전송 판정은 같은 event_id끼리만 비교하므로 문제없음).

### 4.2 Payload (1.1)

키 순서는 encode 순서. canonical은 지금처럼 키 정렬.

| type | 1.1 필드 (모두 필수, `?`만 선택) | 1.0과 차이 |
|---|---|---|
| `meal_time` | `type, meal_slot, local_time, time_zone` | `meal_slot`에 `bedtime` 추가. **`schedule_id` 없음**(D7 사람 단위) |
| `alarm_setting` 상대 | `type, schedule_id, alarm_type, meal_slot, offset_minutes, time_zone` | `schedule_id` 추가. offset 규칙 아래 |
| `alarm_setting` 고정 | `type, schedule_id, alarm_type:"fixed_time", local_time, time_zone` | `schedule_id` 추가 |
| `medication_period` | `type, schedule_id, envelope_no, start_date, end_date?, time_zone` | `schedule_id`, `envelope_no` 추가 |
| `medication_result` | `type, schedule_id, scheduled_at, system_status, user_result?` | `schedule_id` 추가. `user_result` 규칙 동일 |
| `envelope_counter` (신규) | `type, last_number` | 1.1 전용 |

필드 규칙:
- `schedule_id`: UUID 형식(대소문자 무관, 비교·canonical은 소문자). 앱이 약봉투를 만들 때 정한다(T2: `derivedUuid(operationId, "schedule")`).
  예약값 `LEGACY_SCHEDULE_ID = "00000000-0000-4000-8000-000000000001"`은 레거시 약봉투(§4.6) 전용이다.
- `envelope_no`: 정수 1..9999. 라벨 `약봉투 N`의 N. 라벨 문자열 자체는 전송하지 않는다(D4: 화면에서 `envelope_no`·`start_date`·`end_date`로 만든다).
- `last_number`: 정수 1..9999. 지금까지 쓴 가장 큰 `envelope_no`.
- `meal_slot`: `breakfast | lunch | dinner | bedtime`.
- 상대 알람 조합(1.1):

| alarm_type | 허용 slot | offset_minutes | 의미 |
|---|---|---|---|
| `before_meal` | breakfast, lunch, dinner, bedtime | 1..1440 | 식전 / 취침전(`bedtime`) |
| `after_meal` | breakfast, lunch, dinner | **0**..1440 | 식후, 0 = 식후 즉시 |

  `before_meal` + offset 0은 `after_meal` + 0과 같은 시각이라 하나로만 쓰게 거부한다. `after_meal` + `bedtime`("취침 후")은 D5에 없는
  의미라 거부한다. 상한 1440은 지금처럼 schema가 아니라 apply 단계에서 `invalid`(`sync.ts:324`, `CareEngine.applyRemote`)로 둔다.
- 1.0 규칙은 지금 그대로다(`bedtime` 거부, offset ≥ 1, `schedule_id`·`envelope_no`·`envelope_counter`는 모르는 필드/타입으로 거부).

Kotlin 타입(Interface — T2가 이 이름을 쓴다):

```kotlin
enum class SchemaVersion(val wire: String) { V1_0("1.0"), V1_1("1.1") }
const val LEGACY_SCHEDULE_ID = "00000000-0000-4000-8000-000000000001"
const val MAX_ENVELOPE_NO = 9999

enum class MealSlot(val wire: String) { Breakfast("breakfast"), Lunch("lunch"), Dinner("dinner"), Bedtime("bedtime") }

data class SyncEvent(
    val eventId: String, val recordId: String, val revision: Long, val operation: Operation,
    val occurredAt: WireTimestamp, val payload: SyncPayload?,
    val schemaVersion: SchemaVersion = SchemaVersion.V1_1,   // 새 이벤트 기본값. decode는 wire 값을 그대로 담는다
)
sealed interface SyncPayload {
    data class MedicationPeriod(val startDate: String, val endDate: String?, val timeZone: String,
                                val scheduleId: String? = null, val envelopeNo: Int? = null)
    data class MealTime(val mealSlot: MealSlot, val localTime: String, val timeZone: String)
    data class AlarmRelative(val alarmType: AlarmType, val mealSlot: MealSlot, val offsetMinutes: Long, val timeZone: String,
                             val scheduleId: String? = null)
    data class AlarmFixed(val localTime: String, val timeZone: String, val scheduleId: String? = null)
    data class MedicationResult(val scheduledAt: WireTimestamp, val systemStatus: SystemStatus, val userResult: UserResult?,
                                val scheduleId: String? = null)
    data class EnvelopeCounter(val lastNumber: Int)
}
/** 1.0 payload(scheduleId == null)는 레거시 약봉투. meal_time·envelope_counter는 null(사람 단위). */
val SyncPayload.effectiveScheduleId: String?
```

버전·필드 일관성은 `SyncEvent.init`에서 한 번에 검사한다(지금 구조 그대로: decode든 직접 생성이든 같은 불변식):
1.1이면 일정 payload 4종은 `scheduleId != null`, period는 `envelopeNo != null`, 상대 알람 조합표 적용. 1.0이면 `scheduleId == null`,
`envelopeNo == null`, `EnvelopeCounter` 금지, `Bedtime` 금지, offset ≥ 1. 위반은 `ContractException`.

### 4.3 레코드 정체성과 revision

- `record_id`·`revision`·kind 불변 규칙은 그대로다. 추가 불변식: **한 레코드의 `schedule_id`는 바뀌지 않는다.** 앱(T2)이 보장한다.
  서버는 payload를 복호화하지 않고 적용하므로 검사하지 않는다(현재 kind 검사 외에 내용 비교가 없는 것과 같음). 복원 단계에서 앱이
  같은 레코드의 schedule이 바뀐 것을 볼 일은 없다(서버는 현재 revision 하나만 준다).
- 레거시 레코드를 새 앱이 고치면(예: 기간 수정) 같은 `record_id`, `revision + 1`, `schema_version "1.1"`, `schedule_id = LEGACY_SCHEDULE_ID`로
  보낸다. 서버에서 그 레코드는 1.1로 바뀐다. kind가 같으니 허용된다.
- `envelope_counter`는 계정당 live 1개가 정상이다. 두 기기가 따로 만들면 2개가 될 수 있다: 읽는 쪽은 `last_number` 최댓값을 쓴다.

### 4.4 Apply 규칙 변경 (서버 `applyEvent`·앱 `CareEngine.applyRemote` 동일)

기존 순서(`sync.ts:321–347`) 유지, **tombstone의 revision gap만 바꾼다**:

| 경우 | 지금 | 변경 후 |
|---|---|---|
| upsert, revision ≥ n+2 | `rejected_gap` | 그대로 |
| tombstone, fence 없음, revision ≥ n+2 (n = 현재 revision, 없으면 0) | `rejected_gap` | **`applied`**: 내용·이력 삭제, fence = 이벤트 revision |
| tombstone, revision ≤ n | `rejected_stale` | 그대로 |
| tombstone, fence 있음 | stale / tombstone / gap | 그대로 |

근거: tombstone은 끝 상태라 중간 revision을 건너뛰어도 되살릴 내용이 없다. fence가 이벤트 revision이므로 그 이하의 늦은 upsert는 계속 거부된다.
보내지 않은 upsert를 버린 뒤의 tombstone(§2 기존 결함)이 이제 적용된다. 1.0 이벤트에도 같이 적용된다(구버전 전체 삭제도 고쳐짐).
서버에 없는 레코드의 tombstone도 fence를 남긴다(다른 경로로 rev 1이 늦게 와도 거부).

동시성: 기존 `stillAtN` 가드(`sync.ts:354–374`)를 그대로 쓴다. `current === null` 분기의 fence INSERT는 primary key 충돌로 동시 쓰기를 막는다.

### 4.5 약봉투별 삭제의 wire 순서 (AC-19, AC-24)

앱(T2 `DeleteScheduleCommand`)이 한 트랜잭션에서:
1. 대상 = live 레코드 중 `effectiveScheduleId == X`인 것. `meal_time`·`envelope_counter`·다른 약봉투는 제외.
2. 그 레코드들의 아직 안 보낸 upsert를 outbox에서 버린다(삭제된 내용을 보내지 않음, `deleteAll`과 같은 이유).
3. tombstone을 `revision + 1`로 만들어 outbox 끝에 붙인다. 순서: `medication_result` → `alarm_setting` → `medication_period`(마지막),
   같은 kind 안에서는 `record_id` 순. 로컬 fence를 기록한다.
4. 하나라도 `revision == MAX_REVISION`이면 전체를 거부한다(부분 삭제 금지, `deleteAll`과 같음).

생성 순서는 반대다: `saveSchedule`은 period를 먼저 낸다(`CareEngine.kt:560`). 그래서 송신이 중간에 끊겨도 서버에는 "기간이 있는데 레코드가
덜 있는" 상태만 생기고, "기간 없는 고아 레코드"는 정상 경로로는 생기지 않는다. outbox는 앱 DB에 남으므로 같은 기기가 다시 열리면 이어서 보낸다.

진행 중 이벤트와의 관계:

| 상황 | 결과 |
|---|---|
| upsert rev k가 요청 중(응답 전)에 삭제 → tombstone k+1 | 요청이 서버에 닿았으면 k 적용 후 k+1 적용. 안 닿았으면 서버 n<k라도 §4.4로 적용. 응답의 `acknowledge`는 이미 빠진 id라 무시됨 |
| 삭제 후 서버에 그 레코드의 upsert가 늦게 도착(재전송·다른 기기) | fence로 `rejected_tombstone`/`rejected_stale` |
| 삭제 후 그 약봉투 알림에 응답(취소가 늦은 알림) | T2: 일정이 없으므로 결과 기록 거부(`record_terminated`/새 occurrence 생성 안 함). wire에는 아무것도 나가지 않는다 |
| 삭제 후 `refreshOccurrences` | T2: 없는 일정은 occurrence를 만들지 않는다 |
| 전체 삭제 | 지금 그대로. `envelope_counter`·`meal_time` 포함 전부 tombstone. 이후 번호는 1부터 다시 쓴다 |

### 4.6 레거시 데이터 → `약봉투 1` (AC-20, AC-25)

서버 이전 없음(§2: 내용이 암호화돼 있고, 다시 쓰면 receipt fingerprint·AAD가 바뀐다). 해석 규칙(앱·연구 분석 공통):

- `schema_version "1.0"`의 `medication_period / alarm_setting / medication_result` = `schedule_id LEGACY_SCHEDULE_ID`, `envelope_no 1`.
- 1.0 `meal_time` = 사람 단위 식사 시각(1.1과 같음).
- 레거시 약봉투가 live 레코드를 하나라도 가지면 `envelope_counter`가 없을 때 `last_number`는 최소 1로 본다.
- 로컬(T2): 업데이트 후 첫 실행에서 기존 일정 1개를 `LEGACY_SCHEDULE_ID`, 번호 1로 옮긴다. 기존 레코드는 다시 보내지 않는다(서버도 같은 규칙으로
  해석하므로). 새로 생기는 occurrence는 1.1 + `LEGACY_SCHEDULE_ID`. `envelope_counter(last_number = 1)`을 하나 만든다(레거시가 있을 때만).

### 4.7 복원 (AC-24)

- 요청: `GET /v1/sync/records?schema=1.1`. `schema` 없음 또는 모르는 값 = `1.0`(구버전 앱). `schema` 외의 쿼리 키는 400(지금은 쿼리를 보지 않는다).
- 응답 모양은 그대로(`records`, `tombstones`, `conditions`). `records`에는 저장된 이벤트의 `schema_version` ≤ 요청 버전인 것만 담는다.
  `tombstones`는 버전과 무관하게 전부(id와 revision뿐).
- 새 앱 복원(T2 `restoreSnapshot`/`mergeSnapshot`): 1.0·1.1 모두 decode. 일정 레코드를 `effectiveScheduleId`로 묶는다.
  - 약봉투 = live `medication_period` 하나. 라벨 = `envelope_no`(1.0이면 1), `start_date`, `end_date`.
  - 결과→알람 연결은 **같은 schedule 안에서만** 시각 일치로 찾는다(D11 같은 시각 두 약봉투 구별). 못 찾으면 지금처럼 연결 없이 그 약봉투 기록으로 보인다.
  - period가 없는 schedule의 레코드(비정상, §4.5에서 정상 경로로는 안 생김): 로컬에 저장하되(전체 삭제가 서버까지 지우도록) 화면·알람에는 쓰지 않고 개수만 로그.
  - 다음 번호 = max(live `envelope_counter.last_number`, live period의 `envelope_no`) + 1.

### 4.8 기존 앱 버전 정책 (AC-25 명시)

| 구버전(1.0) 앱이 하는 일 | 서버 동작 | 결과 |
|---|---|---|
| 1.0 이벤트 전송 | 계속 수락(거부하지 않음). 저장된 1.0은 레거시 약봉투로 해석 | 기록 유실 없음 |
| 이미 1.1로 바뀐 레코드에 1.0 upsert | 일반 revision 규칙(stale/gap/applied). 적용되면 그 레코드는 다시 1.0으로 저장 | 같은 레코드를 두 기기가 고친 경우의 기존 규칙과 같음 |
| 빈 기기에서 복원 | 1.0 레코드와 모든 fence만 받음 | 레거시 약봉투만 복원되고 멈추지 않는다. 2번 이후 약봉투는 구버전에서 보이지 않는다 |
| 구버전 기기에서 "다시 저장"(단일 일정 교체) | 구버전 규칙대로 레거시 레코드 tombstone + 새 1.0 레코드 | 새 앱 복원 때 그것이 레거시 약봉투가 된다 |

참여자 배포에서는 모든 기기를 새 버전으로 올리는 것을 운영 절차로 둔다(최소 버전 강제 기능은 만들지 않음, 결정 T1-D2).

### 4.9 AC-22: 계약에 없는 것

1.1 schema와 두 codec의 허용 키 전체 집합(allowlist):
`type, meal_slot, local_time, time_zone, alarm_type, offset_minutes, schedule_id, envelope_no, start_date, end_date, scheduled_at,
system_status, user_result, last_number`. 자유 텍스트 필드는 없다(모든 문자열이 enum·UUID·날짜·시각·IANA zone 패턴). 약품명·용량·ml·보관·라벨
문자열·사진 관련 키는 모르는 필드로 `invalid`. 계약 테스트(§7)가 schema의 property 이름 집합이 이 allowlist와 같음을 검사한다.

## 5. Failure handling / Data lifecycle

| 실패 | 처리 |
|---|---|
| 1.1 이벤트 검증 실패(모르는 enum·필드·버전, 조합 위반) | 서버 `invalid`, 아무것도 쓰지 않음. 앱은 생성 시 `ContractException` → 명령 거부(`ValidationFailed`), 부분 저장 없음 |
| 복원 중 레코드 decode 실패(새 앱) | 지금처럼 복원 전체 실패, 기기 변경 없음, 다음 실행에서 재시도. 서버가 `schema` 필터로 모르는 버전을 보내지 않으므로 정상 경로에서는 생기지 않는다 |
| 약봉투 삭제 tombstone 일부만 서버 도달(기기 분실) | period가 마지막이라 서버에는 "줄어든 약봉투"가 남는다. 새 기기에서 보이므로 다시 지울 수 있다 |
| 삭제 batch 중 D1 실패(503) | 적용된 이벤트는 receipt가 있어 재전송 시 `duplicate`. 기존 규칙 |
| 복호화 안 되는 행 | 지금처럼 건너뛰고 `unreadable` 집계 |
| 서버 보관 | 종료된 약봉투도 그대로 보관(D13, 자동 삭제 없음). 지우는 경로: 약봉투별 삭제, 전체 삭제, 탈퇴(`USER_DATA_TABLES`, 변경 없음) |

연구 기록: `medication_result`마다 `schedule_id`가 있어(레거시는 규칙으로) 분석 시 약봉투별로 나뉜다. 이력(`care_record_history`)도 같은 payload라
그대로 구분된다. 약봉투별 삭제는 그 약봉투의 결과·이력을 서버에서도 지운다(사용자 권리, AC-19). 연구 추출 도구는 아직 없고 이번 범위도 아니다.

## 6. D1 마이그레이션

**새 마이그레이션 파일이 필요 없다.** 확인한 이유:
- 새 kind `envelope_counter`: `care_records.kind`에 CHECK가 없다.
- `schedule_id`·`envelope_no`·`schema_version`: `enc` 안에 있다. 복원 필터는 이미 모든 행을 복호화하는 `snapshot()` 안에서 한다.
- 레거시 이전: 읽을 때 해석(§4.6). 데이터 재작성 없음.
- tombstone 규칙 변경: 코드만.

원격 적용할 것이 없으므로 배포 절차에 D1 단계가 추가되지 않는다. 나중에 연구 분석이나 운영 집계가 평문 `schedule_id`·버전 컬럼을 요구하면
그때 `0004_*.sql`로 추가한다(지금 소비자 없음).

## 7. Dependencies

신규 의존성 없음. 기존: `StrictJson`/`strict-json.ts`, `crypto.ts`, `jsonschema`(verify 스크립트), kotlinx-datetime.

### Interface assumptions (다른 파트가 맞춰야 하는 것)

| 대상 | 가정 |
|---|---|
| T2 모델·CareEngine | logical key에 일정 차원: `period:<sid>`, `alarm:<sid>:<alarm_type>:<slot>` / `alarm:<sid>:fixed_time:<HH:mm>`, `occ:<alarmKey>:<mealDate>`, `meal:<slot>`(변경 없음), `envelope_counter`. `<sid>`는 소문자 UUID |
| T2 | `DeleteScheduleCommand(operationId: String, expectedGeneration: Long, occurredAt: Instant, scheduleId: String)`가 §4.5 순서로 tombstone을 만든다 |
| T2 | `CareEngine.applyRemote`의 tombstone gap 분기(§4.4)를 서버와 같게 바꾼다. 파일은 T2 소유라 T2 task에 넣는다. T1은 공유 vector(§8)를 제공 |
| T2 | `restoreSnapshot`/`mergeSnapshot`의 `occurrenceLinker`를 schedule별로 나누고, `mergeSnapshot`의 "계정당 일정 1개" 규칙(`CareEngine.kt:414–416`)을 "기기에만 있는 약봉투는 유지, 서버 약봉투도 유지"로 바꾼다(다중 일정에서 교체 의미가 없어짐) |
| T2 | 로컬 SQL 스키마 v7: `schedule_id`, `envelope_no`, `last_number`, `schema_version` 컬럼(레코드·이력·outbox). 기존 행은 `schema_version='1.0'`, 나머지 NULL |
| T2 | `CloudBackend.records()`가 `?schema=1.1`을 붙인다(`AuthApi.kt:206`) |
| 알림 파트 | 알림 식별자는 `alarmKey`(일정 포함)에서 만든다. 삭제된 약봉투 알림은 취소하고, 늦은 응답은 T2가 거부한다 |
| 화면 파트 | 라벨 문자열은 `envelope_no`·`start_date`·`end_date`로 화면에서 만든다. 어떤 텍스트도 동기화 필드로 넘기지 않는다 |

## 8. Test matrix

명령: 계약 `python3 scripts/verify-contracts.py` (fixture 추가 후 `--write`로 `GeneratedContractFixtures.kt` 갱신),
relay `cd relay && npm test`, 앱 `./gradlew :composeApp:iosX64Test --tests 'carefull.contract.*' --tests 'carefull.data.*'`
(Android 확인 `./gradlew :composeApp:testDebugUnitTest`). 모두 로컬·네트워크 없음. 원격 D1 없음.

Fixture 추가(기존 1.0 fixture 16/50개는 그대로, 번호 이어 붙임):

| valid | invalid |
|---|---|
| 17 v11 meal_time bedtime | 51 v10 meal_slot bedtime |
| 18 v11 before_meal bedtime 30 | 52 v10 payload에 schedule_id |
| 19 v11 after_meal offset 0 | 53 v10 type envelope_counter |
| 20 v11 after_meal 60 | 54 schema_version "1.2" |
| 21 v11 fixed_time | 55 v11 alarm schedule_id 없음 |
| 22 v11 period envelope_no 2 | 56 v11 result schedule_id 없음 |
| 23 v11 period 종료일 없음 | 57 v11 period envelope_no 없음 |
| 24 v11 result scheduled | 58 v11 period envelope_no 0 |
| 25 v11 result responded taken | 59 v11 period envelope_no 10000 |
| 26 v11 envelope_counter 3 | 60 v11 before_meal offset 0 |
| 27 v11 tombstone | 61 v11 after_meal bedtime |
| 28 v11 result LEGACY_SCHEDULE_ID | 62 v11 schedule_id UUID 아님 |
| 29 v11 schedule_id 대문자 | 63 v11 meal_time에 schedule_id |
| | 64 v11 counter last_number 0 |
| | 65 v11 period에 `drug_name` |
| | 66 v11 period에 `syrup_ml` |
| | 67 v11 period에 `storage` |
| | 68 v11 period에 `label` 문자열 |
| | 69 v11 alarm meal_slot "snack"(모르는 enum) |
| | 70 v11 envelope_no 문자열 "2" |

| AC | 테스트 | 위치·플랫폼 |
|---|---|---|
| AC-11(wire 부분) | fixture 18–20, 60–61: offset 0·bedtime 허용/거부가 schema·Kotlin·relay에서 같다 | verify 스크립트, `ContractFixtureTest`, `cloud-history.test.ts` |
| AC-17 | relay: `envelope_counter` 적용·복원. Kotlin: 다음 번호 계산 vector(카운터 3 + live period 2 → 4, 삭제된 최댓값 후에도 증가) | relay test, T2 복원 테스트에 vector 제공 |
| AC-19, AC-24 삭제 | relay: (a) 약봉투 A·B 레코드 적용 → A의 result/alarm/period tombstone 순서 적용 → `GET`에 A 없음, B·meal 유지, A fence 존재 (b) 서버 rev1 + tombstone rev4 → `applied`, fence 4, 이후 rev2 upsert `rejected_stale` (c) 없는 레코드 tombstone rev3 → `applied` (d) upsert gap은 여전히 `rejected_gap`. 같은 입력·기대값을 공유 vector로 Kotlin `applyRemote` 테스트에도 | relay test + Kotlin(T2 소유 파일, vector는 T1) |
| AC-24 복원 | relay: `?schema=1.1`은 1.0+1.1 모두, 파라미터 없음은 1.0만, 모르는 값은 1.0, fence는 둘 다 전부, 다른 쿼리 키 400. 앱(T2): 같은 시각 두 약봉투 결과가 각자 약봉투로 연결 | relay test, `iosX64Test` |
| AC-20, AC-25 | relay: 기존 1.0 fixture 전부 계속 `applied`; 1.0 레코드 위 1.1 upsert(rev+1) `applied` 후 1.0 요청에서 빠짐; 1.1 위 1.0 upsert도 revision 규칙대로. 앱(T2): 1.0 스냅샷 복원 → `LEGACY_SCHEDULE_ID`, 번호 1, 기록 연결 유지 | relay test, `iosX64Test` |
| AC-22 | (1) schema property 이름 집합 == §4.9 allowlist (verify 스크립트에 검사 추가) (2) fixture 65–68 거부 (3) Kotlin: `SyncPayload` 각 타입 encode 결과의 키 ⊆ allowlist (4) relay 로그 캡처 테스트(기존)에 1.1 fixture 추가해 본문 미기록 확인 | verify 스크립트, `ContractFixtureTest`, relay test |
| canonical parity | 1.1 fixture 각각 Kotlin `SyncEventCanonical.body` == relay `canonicalBody`(기대 문자열 고정 2개 이상, 1.0 기대 문자열은 그대로) | 양쪽 |

## 9. Implementation tasks (순서)

1. **Schema·fixture** — `sync-event.schema.json`에 `schema_version` enum `["1.0","1.1"]`과 버전별 `if/then` payload 정의, `mealSlotV11`,
   `envelopeCounter`, `scheduleId` def. fixture 17–29 / 51–70 작성. `verify-contracts.py`: 개수 검사 없음 확인, allowlist 검사 추가, `--write`.
   완료: 스크립트 `failures=0`, valid 29 / invalid 70.
2. **Kotlin codec** — `SyncEvent.kt`: `SchemaVersion`, `LEGACY_SCHEDULE_ID`, `MealSlot.Bedtime`, payload 필드, `EnvelopeCounter`,
   버전별 decode·encode·canonical, `init` 불변식, `effectiveScheduleId`. `ContractFixtureTest` 개수 갱신, canonical parity 테스트.
   완료: `iosX64Test --tests 'carefull.contract.*'` 통과. **T2가 이 타입 위에서 시작하므로 가장 먼저 병합한다.**
   주의: `MealSlot`에 값이 늘면 빠짐없는 `when`이 있는 곳이 컴파일 오류를 낸다. 확인한 곳은 `MedicationFlowScreen.kt:127–129`(슬롯 이름) 하나다.
   T1 커밋에는 그 분기에 `MealSlot.Bedtime -> "취침"` 한 줄만 넣고(빌드 유지용), 화면 동작은 UX·T2 파트가 정한다.
   `MealSlot.entries`를 도는 화면 코드는 없어서 기존 편집기에 취침이 저절로 나타나지는 않는다.
3. **relay 검증·canonical** — `sync.ts`: 버전, 1.1 payload, `Kind`에 `envelope_counter`, `encodeEvent`·`canonicalBody`가 이벤트 버전 사용.
   완료: relay fixture 테스트 29/70, canonical 기대 문자열.
4. **relay apply** — tombstone gap 규칙(§4.4). 기존 테스트 `cloud-history.test.ts:277`(`rejected_gap` 기대)는 fence 있는 경우라 그대로,
   fence 없는 gap tombstone 기대값을 바꾸는 테스트 추가. 공유 vector 파일 `contracts/mvp-v1/apply-vectors.json`(입력 이벤트 목록 → 상태 목록)을
   만들어 relay와 Kotlin이 같이 읽는다(schema 파일이 아니므로 D-10 위반 아님). 완료: relay test 통과.
5. **relay 복원 필터** — `snapshot(db, key, userId, maxSchema)`, `data.ts` `sync_records`에서 `schema` 쿼리 파싱(허용 키 `schema`만).
   완료: §8 AC-24 relay 사례 통과, 로그에 쿼리 값·본문 없음.
6. **T2 인계** — apply vector, Interface assumptions(§7)를 T2 구현자에게 전달. T2 완료 후 앱 복원·삭제 테스트가 vector를 쓰는지 확인.

## 10. Review items

| 항목 | 결과 |
|---|---|
| 1 범위와 구조 | OK. 서버 일정 연산·평문 컬럼·새 테이블 없이 기존 tombstone·암호화 경로 재사용. 거부한 대안: (a) 일정 단위 tombstone 연산 — 서버가 복호화하거나 평문 schedule_id가 필요하고, 레코드 fence 모델과 겹친다 (b) 1.0에 필드만 추가(버전 유지) — 구버전 앱 복원을 걸러낼 수단이 없다 (c) 서버에서 레거시를 1.1로 다시 쓰기 — 암호문·fingerprint 재작성, 실패 복구가 비싸다 |
| 2 데이터 흐름·상태 | OK. 계약 기준 = schema + 두 codec(같은 fixture). unknown enum·필드·버전 거부, 기본값 채우기 없음. `responded` enum 변경 없음 |
| 3 시간·알림 | 부분 적용. offset 0·bedtime 의미만 계약에 정의. 계산·자정 넘김·재알림은 T2/알림 파트 |
| 4 저장·삭제·동기화 | CHANGE: tombstone gap 결함 수정(§4.4). event_id 멱등·revision·fence 유지, 삭제 순서(§4.5), 레거시 해석(§4.6), 서버 마이그레이션 불필요(§6). 로컬 DB v7은 T2 |
| 5 보안·플랫폼 | OK. 새 외부 전송 없음, 새 필드는 UUID·정수뿐이고 암호화된 `enc` 안. 로그 변경 없음(쿼리 값 미기록). 탈퇴 테이블 목록 변경 없음 |
| 6 콘텐츠·출처 | N/A: 콘텐츠·질의응답 경로를 바꾸지 않는다 |
| 7 UX·접근성 | N/A(T1): 라벨 표시 규칙만 정의(§4.2). 화면은 UX 파트 |
| 8 테스트·운영 | OK. 모든 T1 AC에 자동 테스트. 공유 vector로 Kotlin·TS 규칙 일치 확인. 원격 배포 단계 없음. 비용: 복원 시 행 복호화 수는 지금과 같음 |

## 11. Decisions & blockers

필요한 결정(추천안으로 진행, 현의 확인 필요):

- **T1-D1 번호 재사용 방지 방법** — 추천: `envelope_counter` 레코드(§4.2). 대안: 카운터 없이 복원 때 live 번호 최댓값 + 1(가장 큰 번호를 지운 뒤
  새 기기로 옮기면 그 번호를 다시 씀, AC-17 "번호는 다시 쓰지 않는다"를 엄밀히는 못 지킴). 추천 이유: 레코드 하나, 서버 변경 없음.
- **T1-D2 구버전 앱 정책** — 추천: 1.0 계속 수락 + 복원은 버전별 필터(§4.8), 최소 버전 강제는 만들지 않고 참여자 기기를 새 버전으로 올리는
  운영 절차로 둔다. 대안: 서버가 1.1 데이터가 있는 계정의 1.0 이벤트를 거부 — 구버전 기기의 복용 기록이 조용히 버려지므로 비추천.
- **T1-D3 tombstone gap 규칙 변경** — 기존 전체 삭제에도 영향(좋은 쪽). 서버·앱 동시 배포가 필요하다: 서버만 먼저 바뀌어도 안전(더 관대함),
  앱만 먼저 바뀌면 서버가 여전히 gap 거부(지금과 같음). 따라서 배포 순서 제약 없음. 결정 불필요, 기록만.

Blockers: 없음. T2와의 경계(§7)는 가정으로 고정했다. T2가 다른 logical key 형식을 택하면 §4.5·§4.7의 앱 쪽 서술만 바뀌고 wire 계약은 그대로다.

## Status

READY_FOR_IMPLEMENTATION (T1 범위). T1-D1·D2는 추천안으로 구현을 시작할 수 있고, 현이 대안을 고르면 §4.2 `envelope_counter` 또는 §4.8 표만 바뀐다.
빌드·테스트 실행 증거는 아직 없다(설계 단계).
