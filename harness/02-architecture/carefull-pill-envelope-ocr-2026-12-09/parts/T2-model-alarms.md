# carefull-pill-envelope-ocr-2026-12-09 — Architecture part T2: 다중 일정 모델·마이그레이션·삭제 순서·알람

```text
Task / Stage / Attempt: carefull-pill-envelope-ocr-2026-12-09 / Architecture / 1 / part T2 (model + alarms)
Scope reference: harness/01-planning/carefull-pill-envelope-ocr-2026-12-09/scope.md
  결정 D1–D15, AC-01–AC-25는 고정. 이 part가 맡는 AC: AC-10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20
  (+ AC-22·24·25의 앱 로컬 쪽). AC-01–09, 21, 23은 T3(파서)·T4(OCR adapter)·T5(UI) 소관이라 여기서 N/A.
Role: Claude Opus 5.5 sub-agent (삭제 순서·마이그레이션이 걸린 민감 설계, CLAUDE.md 기준 Opus).
  읽기 전용 설계. 제품 코드 변경 없음. 보조 agent 없음(부모 지시).
Base: arch-ocr-model @ 9beff85 (voice-qa-m0의 Planning 커밋, 0c731d7 android-support 포함).
Inputs read: scope.md; harness/02-architecture/SKILL.md; sections/review-sections.md; cloud-history design.md(형식);
  composeApp commonMain domain/alarm/AlarmCalculator.kt, domain/care/CareModel.kt, data/engine/CareEngine.kt·CareState.kt,
  data/CareRepository.kt, data/sql/SqlStateCodec.kt·SqlStoreBootstrap.kt, feature/medication/MedicationFlowViewModel.kt·
  MedicationFlowScreen.kt, feature/medication/alarm/MedicationNotifications.kt·MedicationAlarmCoordinator.kt·PlanSchedule.kt,
  checkin/CheckinModel.kt; androidMain platform/AndroidMedicationNotifier.kt·NotificationReceivers.kt; iosMain
  platform/IosMedicationNotifier.kt; relay/src/sync.ts(applyEvent); product/MVP-요구사항.md 102·236행;
  harness/UI_degin/design-draft.md 66·74행.
```

이 문서에서 **[사실]**은 base 커밋 코드에서 확인한 내용(파일:행), **[가정]**은 다른 part나 플랫폼에 기대는 내용,
**[설계]**는 이 part가 정하는 내용이다. 경로는 `composeApp/src/` 아래 상대 경로로 줄여 쓴다
(`cm/` = `commonMain/kotlin/carefull/`, `am/` = `androidMain/kotlin/carefull/`, `im/` = `iosMain/kotlin/carefull/`).

---

## 0. 현재 구조 (사실)

| 항목 | 현재 | 근거 |
|---|---|---|
| 저장의 단위 | 레코드(`RecordCurrent`)와 내부 `logicalKey`. 일정은 `"period"`, `"meal:<slot>"`, `"alarm:<type>:<slot>"`/`"alarm:fixed_time:HH:mm"`, 회차는 `"occ:<alarmKey>:<mealDate>"` | `cm/data/engine/CareEngine.kt:53, 570, 583, 593-596`, `CareState.kt:15-22` |
| 일정 수 | 사실상 1개. `scheduleOf`가 period·meal·alarm을 각각 하나의 맵으로 합친다 | `CareEngine.kt:286-302` |
| UI 모델 | `CareSnapshot(generation, meals, alarms, occurrences, period?)` | `cm/domain/care/CareModel.kt:153-163` |
| 저장 명령 | `SaveScheduleCommand`가 일정을 통째로 대체. period 경로에서는 desired에 없는 `period`/`meal:`/`alarm:` 레코드와 미래·미응답 회차를 tombstone | `CareModel.kt:50-68`, `CareEngine.kt:63-125` |
| 회차 재계산 | 미래이면서 `scheduled`/`notification_failed`인 회차만 다시 계산, 응답했거나 지난 회차는 그대로 | `CareEngine.kt:104-109, 636-637` |
| 삭제 | `DeleteAllCommand` 하나. 모든 레코드 tombstone, history 삭제, **outbox의 미전송 upsert를 버리고** tombstone만 남김 | `CareEngine.kt:143-168` (outbox 필터 160행) |
| 알람 계산 | `Relative` offset 1..1440, offset 0 금지. 슬롯은 breakfast/lunch/dinner | `cm/domain/alarm/AlarmCalculator.kt:25-34`, `cm/contract/SyncEvent.kt:17-18, 142` |
| 자정 처리 | Instant 연산이라 식전 00:10 → 전날 23:40처럼 날짜가 넘어간다. `occurrencesOn`이 ±1일 식사일을 본다 | `AlarmCalculator.kt:48-61, 79-91` |
| 알림 계획 | `NotificationPlanner.plan`: 알람마다 Daily 1개(기간이 길거나 무기한) 또는 날짜별 one-shot(남은 일수×알람 ≤ 48), 미응답 회차마다 10분 간격 재알림 5개(3일 앞까지, 예산 안에서), 종료 전날 19:00 안내 1개. 합계 ≤ 60 | `cm/feature/medication/alarm/MedicationNotifications.kt:116-170, 194-229` |
| 알림 문구 | 제목 `복약 알림`, 본문 `약 드실 시간이에요` / `아직 약 먹음을 누르지 않으셨어요` / `복약 기간이 내일 끝나요` | `MedicationNotifications.kt:120-123` |
| 알림 id·키 | `carefull.alarm.<alarmKey>[.<date>][.f<k>]`, 요청마다 `alarmKey` 1개 | `MedicationNotifications.kt:117-119, 154, 223, 249, 267-271` |
| 코디네이터 | 저장소가 진실. 앱 시작·포그라운드·저장 후·알림 응답 후 `refreshOccurrences` → plan 재생성 → `replaceAll` → 응답된 회차의 전달된 알림 제거. 체크인 plan(≤2개)을 합쳐 한 번에 교체 | `cm/feature/medication/alarm/MedicationAlarmCoordinator.kt:64-86`, `cm/checkin/CheckinModel.kt:87-96` |
| iOS adapter | `UNCalendarNotificationTrigger`(Daily는 `repeats=true`), `userInfo["alarmKey"]`, 카테고리 1개에 버튼 3개 | `im/platform/IosMedicationNotifier.kt:67, 75-84, 157-185` |
| Android adapter | 계획을 SharedPreferences에 `PlanCodec` JSON으로 저장, 요청마다 `setAlarmClock`(거부 시 `setAndAllowWhileIdle`), Daily는 울릴 때 다음 날 재무장, 재부팅·업데이트 시 저장 계획으로 재무장. 디코드 실패 시 계획 없음 | `am/platform/AndroidMedicationNotifier.kt:105-180`, `cm/feature/medication/alarm/PlanSchedule.kt:70-83` |
| Android 버튼 | 요청에 `alarmKey`가 있으면 버튼 3개, 응답은 `DoseActionReceiver` → 같은 암호화 저장소 | `AndroidMedicationNotifier.kt:223-244`, `am/platform/NotificationReceivers.kt:52-90` |
| 로컬 DB | SQLCipher, 스키마 v6, 마이그레이션은 정확한 이전 버전만 한 단계씩, 한 트랜잭션, 실패 시 rollback 후 `DatabaseReadFailed` | `cm/data/sql/SqlStateCodec.kt:36, 94-105, 157-235`, `SqlStoreBootstrap.kt:42-47` |
| 서버 tombstone 규칙 | tombstone도 upsert와 같은 revision 규칙: `revision ≥ n+2`면 `rejected_gap` | `relay/src/sync.ts:336-347` |
| 체크인 날짜 경계 | 밤 체크인은 다음날 04:00까지 전날로 친다 | `cm/checkin/CheckinModel.kt:109, 120` |

**기존 결함 후보(이 part 밖, 보고만):** `deleteAll`이 미전송 upsert를 버리고 `local revision + 1` tombstone만 보내므로,
서버가 그보다 낮은 revision을 가진 레코드에서는 `rejected_gap`으로 거부되고(`sync.ts:347`), 앱은 그 이벤트를 drop한다
(`cm/sync/CloudSync.kt:310`). 결과: 서버 사본이 남는다. 약봉투별 삭제도 같은 구조를 쓰므로 §4.4에서 T1에 규칙 변경을
요청한다. 이 변경은 `전체 삭제`의 앱 동작을 바꾸지 않고 서버 쪽 구멍을 함께 막는다.

---

## 1. Architecture (경계와 데이터 흐름)

```
T5 화면 event ─► MedicationFlowViewModel ─► CareRepository (+ CareMaintenance)
                                             │  saveSchedule(scheduleId?) / saveMealTimes / deleteSchedule / deleteAll / recordResult
                                             ▼
                                   CareEngine (순수, 한 transition = 한 트랜잭션)
                                     ├─ EnvelopeMigration (순수, 멱등)   ← SQL v6→v7, restore/merge 뒤에도 적용
                                     └─ AlarmCalculator (순수)
                                             ▼
                          SqlCareStore (SQLCipher v7) / InMemoryCareStore    ──► outbox ──► CloudSync(T1 계약)
                                             │ snapshot(commit 후에만 발행)
                                             ▼
                     MedicationAlarmCoordinator ─► NotificationPlanner v2 (순수: DoseGroups → budget → requests)
                                             ▼
                     MedicationNotifier: IosMedicationNotifier / AndroidMedicationNotifier(+NotificationScheduler)
```

- 계산·시간은 순수 함수와 주입된 `AppClock`(기존 `MedicationAlarmCoordinator.kt:29`)만 쓴다. commonMain은 플랫폼 타입을 쓰지
  않는다. 플랫폼 adapter는 "알림 요청 목록을 그대로 예약/표시하고 응답 키를 돌려준다"만 한다.
- **저장소가 진실**이라는 기존 원칙(`MedicationAlarmCoordinator.kt:19-23`)을 유지한다. 알림 요청은 매번 snapshot에서 다시
  만든다. 그래서 삭제·마이그레이션·식사 시각 변경 모두 "커밋 → 코디네이터 재계획" 한 경로로 알림에 반영된다.
- 사진·OCR·약품명·시럽·보관은 이 part의 어떤 타입에도 없다(D1, D9, AC-22). 초안(T5 상태)은 저장 명령이 커밋되기 전에는
  저장소에 닿지 않으므로 알림도 없다(AC-13).

---

## 2. Contracts / State

### 2.1 약봉투(envelope) 식별

- **[설계] 약봉투 id = 그 약봉투의 `medication_period` 레코드의 `record_id`.** 새 약봉투는 기존 규칙대로
  `derivedUuid(operationId, "record:env:new:period")`로 만든다. 기존 사용자의 일정 1개는 지금 가진 period 레코드의 id가 곧
  `약봉투 1`의 id가 된다. 서버 마이그레이션(T1)도 같은 규칙을 쓰면 기기와 서버가 협의 없이 같은 id에 도달한다.
- 내부 logical key는 약봉투 범위로 바꾼다(와이어 아님, 로컬 전용):

| 레코드 | v6 key | v7 key |
|---|---|---|
| 기간 | `period` | `env:<sid>:period` |
| 알람 | `alarm:after_meal:breakfast` | `env:<sid>:alarm:after_meal:breakfast` |
| 회차 | `occ:alarm:after_meal:breakfast:2026-12-09` | `occ:env:<sid>:alarm:after_meal:breakfast:2026-12-09` |
| 회차 meta.alarmKey | `alarm:…` | `env:<sid>:alarm:…` |
| 식사·취침 | `meal:breakfast` | `meal:breakfast`, `meal:bedtime` (사람 단위, 변경 없음, D7) |

  `CareEngine.alarmKey(setting)`는 `alarmKey(sid, setting) = "env:$sid:" + 기존키`가 된다. 같은 설정을 가진 두 약봉투도 키가
  다르므로 회차 기록이 섞이지 않는다(AC-14 "기록은 회차 단위 그대로").

### 2.2 Interface assumption — T1 와이어 계약 (T1이 다르게 정하면 T2는 codec·engine 매핑만 바꾼다)

```text
SyncEvent.SCHEMA_VERSION = "1.1"   (서버·앱은 "1.0" 이벤트도 계속 받는다: AC-25)
MealSlot += Bedtime("bedtime")
SyncPayload.MedicationPeriod(startDate, endDate?, timeZone, labelNumber: Int)        // wire "label_number" ≥ 1; 1.0에는 없음 → 1로 해석
SyncPayload.AlarmRelative(alarmType, mealSlot, offsetMinutes: Long, timeZone, scheduleId: String)   // offset 0 허용(after_meal), wire "schedule_id"
SyncPayload.AlarmFixed(localTime, timeZone, scheduleId: String)
SyncPayload.MedicationResult(scheduledAt, systemStatus, userResult?, scheduleId: String?)          // null = 약봉투 연결 없음(옛 기록)
  scheduleId == 그 약봉투 medication_period 레코드의 record_id
1.0 이벤트(scheduleId 없음)는 "그 사용자의 유일한 period 레코드 id"로 해석한다. period가 둘 이상이면 1.0 alarm/result upsert는 invalid.
약봉투별 tombstone = 그 약봉투의 레코드마다 기존 `delete_tombstone` 이벤트 1개 (새 이벤트 종류 없음).
[요청] delete_tombstone은 revision > max(n, fence 없음) 이면 gap이어도 적용 (§4.4, 결정 T2-Q7).
[요청] GET /v1/sync/records 응답에 "next_label_number": Int (사용자별, 약봉투 삭제로 줄지 않음, 전체 삭제 시 1로 초기화).
취침 알람: AlarmRelative(alarm_type = before_meal, meal_slot = bedtime, offset 30). 새 alarm_type 없음.
```

T1이 `alarm_type: before_bedtime` 같은 별도 값을 고르면 도메인 `AlarmSetting.Relative(direction, slot, offset)`는 그대로 두고
codec에서만 변환한다.

### 2.3 도메인 타입 (commonMain, [설계])

```kotlin
// domain/alarm
const val MIN_ALARM_OFFSET_MINUTES = 0
sealed interface AlarmSetting {
    data class Relative(val alarmType: AlarmType, val mealSlot: MealSlot, val offsetMinutes: Int = DEFAULT_ALARM_OFFSET_MINUTES)
    // init: FixedTime 거부(기존), offset 범위 0..1440, offset 0은 AfterMeal만(“식후 즉시”), BeforeMeal 0은 offset_out_of_range
    data class Fixed(val localTime: LocalTime)
}

// domain/care
data class EnvelopeEntry(
    val scheduleId: String,          // == period record id
    val labelNumber: Int,            // 다시 쓰지 않는 번호 (AC-17)
    val period: MedicationPeriod,
    val zone: TimeZone,
    val alarms: List<AlarmEntry>,
    val periodRevision: Long,
) {
    fun status(today: LocalDate): EnvelopeStatus   // Upcoming(start > today) / Active / Ended(end < today)
}
enum class EnvelopeStatus { Upcoming, Active, Ended }

data class OccurrenceEntry(/* 기존 필드 */ ..., val scheduleId: String?)   // null = 연결 없는 옛 기록

data class CareSnapshot(
    val generation: Long,
    val meals: List<MealEntry>,                 // 사람 단위 (Bedtime 포함)
    val envelopes: List<EnvelopeEntry>,         // labelNumber 오름차순
    val occurrences: List<OccurrenceEntry>,
    val nextLabelNumber: Int,
)
```

- `CareSnapshot.alarms`/`period`는 **지운다**(컴파일러가 남은 호출부를 찾게 한다). 현재 호출부:
  `cm/app/App.kt:325`, `cm/feature/medication/MedicationFlowScreen.kt:191, 217`, `MedicationFlowViewModel.kt:221, 246, 280`,
  `MedicationNotifications.kt:140-209`. UI 호출부 갱신은 T5, 알림 쪽은 이 part.
- 라벨 문자열은 저장하지 않고 만든다: `EnvelopeLabels.full(e) = "약봉투 N · M월 D일부터 K일"` / `"약봉투 N · M월 D일부터 (종료일 없음)"`,
  `EnvelopeLabels.short(e) = "약봉투 N"`(알림용). K = `start.daysUntil(end) + 1`. (D4, AC-17)

### 2.4 명령 (CareRepository 표면)

| 명령 | 내용 | 비고 |
|---|---|---|
| `SaveScheduleCommand` (확장) | `+ scheduleId: String?` (null = 새 약봉투), `period` 필수(새 경로), `meals`는 **이번 약봉투가 쓰는 슬롯만** upsert | `canonicalBody`에 `scheduleId` 추가. 다른 약봉투·안 쓰는 식사 레코드는 지우지 않는다 |
| `SaveMealTimesCommand` (신규) | `meals: Map<MealSlot, LocalTime>`만 바꾼다 | AC-09·10의 "식사·취침 시각만 바꾸기" 진입점 |
| `DeleteScheduleCommand` (신규) | `scheduleId` | AC-19 |
| `DeleteAllCommand` | 변경 없음 + `nextLabelNumber = 1` | 결정 T2-Q5 |
| `RecordResultCommand` | 변경 없음(회차 레코드 단위 → 약봉투별 응답) | AC-14 |
| `RecordAlarmResultCommand` | `alarmKey: String` → `alarmKeys: List<String>` (같은 약봉투의 같은 시각 키들) | 알림 버튼 경로 |
| `RefreshOccurrencesCommand` | 변경 없음(엔진이 약봉투마다 돈다) | |

`CareRepository`에 `saveMealTimes`, `deleteSchedule`을 추가한다. 모든 새 명령은 기존 `precheck`(재시도 = 같은 receipt,
generation fence)를 탄다(`CareEngine.kt:616-623`).

### 2.5 CareState·SQL 스키마 v7

- `CareState += nextLabelNumber: Int = 1`.
- SQL v7 (`migrateV6ToV7`, 한 트랜잭션):
  - `ALTER TABLE record_current|record_history|outbox ADD COLUMN schedule_id TEXT` 와 `ADD COLUMN label_number INTEGER`
    (v4 `start_date/end_date`와 같은 방식, `SqlStateCodec.kt:62-65`). 새 DB도 같은 ALTER 순서로 만들어 열 순서를 같게 한다.
  - `ALTER TABLE store_meta ADD COLUMN next_label_number INTEGER NOT NULL DEFAULT 1`.
  - `meal_slot = 'bedtime'`, `offset_minutes = 0`은 열 제약이 없어 스키마 변경 불필요. decode는 `MealSlot.fromWire`(T1),
    `validate`는 offset 0..1440(`SqlStateCodec.kt:337` 하한 추가).
  - 데이터 재작성(§3). 그 뒤 `schema_version = 7`, `PRAGMA user_version = 7`.
- 약품명·ml·보관 열은 **없다**. 계약 테스트가 v7 열 목록을 고정값과 비교한다(AC-22 로컬 쪽).

---

## 3. 마이그레이션: 기존 일정 1개 → `약봉투 1` (AC-20, AC-25 로컬)

### 3.1 순수 규칙 `EnvelopeMigration.migrate(state: CareState): CareState` (멱등)

1. 범위 없는 key(`period`, `alarm:*`, `occ:alarm:*`)가 없으면 그대로 반환(같은 객체). → 멱등, 두 번 적용해도 변화 없음.
2. period 레코드가 **정확히 1개**면 `sid = 그 record_id`:
   - period 레코드: key `env:<sid>:period`, payload `labelNumber = 1`.
   - 모든 alarm 레코드: key `env:<sid>:<기존>`, payload `scheduleId = sid`.
   - 모든 medication_result 레코드(연결 meta 유무와 무관): payload `scheduleId = sid`, meta가 있으면 key·meta.alarmKey를
     `env:<sid>:` 범위로. 이유: 지금까지 사용자당 일정은 하나뿐이었으므로 모든 기록은 그 일정의 것이다.
   - 같은 record의 `history` 행에도 같은 payload 필드를 넣는다(revision은 그대로, 새 이벤트 없음).
   - `nextLabelNumber = 2`.
3. period 레코드가 **없으면**(2026-12-02 이전 단일일 저장만 있는 스토어): alarm·result는 `scheduleId = null`로 둔다. 이 알람은
   지금도 알림을 만들지 않는다(`MedicationNotifications.kt:140`). snapshot에는 연결 없는 옛 기록으로만 보인다. `nextLabelNumber = 1`.
   (결정 T2-Q9)
4. period가 2개 이상인 v6 스토어는 엔진이 만들 수 없는 상태 → `corrupt("migration_multiple_periods")`, 마이그레이션 실패.
5. **outbox는 고치지 않는다.** 이미 큐에 든 1.0 이벤트는 원래 바이트 그대로 보낸다. receipt fingerprint(`CareEngine.kt:607`)와
   어긋나지 않게 하기 위해서다. 서버는 1.0 이벤트를 §2.2 규칙으로 해석한다(AC-25, T1 가정).
6. receipt·fence·command receipt는 그대로.

payload를 revision 증가 없이 바꾸는 이유: 서버 마이그레이션(T1)이 같은 결정적 규칙을 적용하므로 양쪽의 "현재 내용"이 같다.
새 revision 이벤트를 만들면 사용자 수만큼 불필요한 sync 이벤트와, 서버 마이그레이션 전 1.1 이벤트 거부 위험이 생긴다.

### 3.2 SQL 실행 순서 (`SqlStateCodec.migrateV6ToV7`)

```
verifyExistingSchema(v6) → BEGIN → ALTER(§2.5) → state = decode(session) (v6 의미로)
  → next = EnvelopeMigration.migrate(state) → validate(next) → 변경 행만 UPDATE (record_current, record_history, store_meta)
  → schema_version/user_version = 7 → hooks.beforeCommit() → COMMIT
실패: ROLLBACK → SqlStoreException(DatabaseReadFailed, "migrate_v7"); 스토어는 v6 그대로, 다음 실행에서 다시 시도.
```

- `SqlStoreBootstrap.kt:47` 다음 줄에 `if (userVersion == 6L) migrateV6ToV7(...)` 추가. 이 마이그레이션은 데이터 재작성이 있는
  첫 마이그레이션이므로 실패 주입 테스트(`hooks.beforeCommit` throw, ALTER 이후·UPDATE 중간 throw)를 둔다.
- 다운그레이드: v7 스토어를 옛 빌드가 열면 `user_version` 불일치로 `UnsupportedSchema`(`SqlStateCodec.kt:130`) → 저장소 사용 불가
  화면. 스토어 배포에서는 다운그레이드가 없고 TestFlight·개발 빌드만 해당. 데이터는 손대지 않는다.

### 3.3 업데이트 직후 ~ 첫 실행 사이의 알림 (AC-20 "알람이 그대로 이어진다")

- iOS: OS에 남은 v6 요청(`carefull.alarm.<옛 key>`)이 계속 울린다. 버튼 응답은 `userInfo["alarmKey"] = "alarm:after_meal:breakfast"`.
  → **[설계] 옛 키 해석**: `CareEngine.resolveAlarmKey(state, key)` = 정확히 일치하는 키, 없고 `env:`로 시작하지 않으면
  `env:<sid>:` + key가 **정확히 하나**의 약봉투에 있을 때 그것. 둘 이상이거나 없으면 `alarm_not_found`(지금과 같은 거부).
- Android: 업데이트 후 `RescheduleReceiver`가 SharedPreferences의 옛 계획으로 재무장(`AndroidMedicationNotifier.kt:118-123`).
  **`PlanCodec` v2는 v1 JSON(`alarmKey` 문자열)을 반드시 읽어야 한다.** 못 읽으면 `decode`가 null → 계획 없음 → 앱을 열 때까지
  알람이 조용히 멈춘다(`PlanSchedule.kt:70-71`). v1 항목은 `alarmKeys = [alarmKey]`, `answerable = true`로 읽는다.
  이미 표시된 옛 알림 버튼의 `EXTRA_ALARM_KEY`(단수)도 계속 받는다.
- 첫 `coordinator.sync()`가 `carefull.` 요청 전체를 v2 계획으로 바꾼다(기존 `replaceAll` 계약).

### 3.4 restore·merge와의 관계 (AC-24, 25 로컬)

- `restoreSnapshot`(`CareEngine.kt:385-406`) 결과에 `EnvelopeMigration.migrate`를 적용한다. 원격 D1 마이그레이션은 이번 범위 밖이라
  서버가 아직 1.0 레코드를 돌려줄 수 있기 때문이다. 1.1 레코드면 규칙 1에 의해 아무 일도 하지 않는다.
- `restoredKey`(`CareEngine.kt:486-492`)와 `occurrenceLinker`(`495-518`)는 시각만으로 알람을 찾지 않고 `scheduleId`로 범위를 좁힌다.
  두 약봉투가 같은 시각이면 시각 매칭은 모호하기 때문이다. `scheduleId == null`인 결과만 기존 시각 매칭을 쓴다.
- `nextLabelNumber = max(서버 next_label_number, 살아 있는 최대 라벨 + 1)` (T1 가정). 서버 값이 없으면 뒤쪽만 → 마지막 번호의
  약봉투가 지워진 계정에서는 번호가 다시 쓰일 수 있다(잔여 위험, T2-Q5).
- `mergeSnapshot`(`425-480`)의 "계정당 일정 1개, 기기 일정이 이긴다"(430-438행) 규칙은 다중 일정과 맞지 않는다.
  **[설계, 결정 T2-Q6]** 서버 약봉투와 기기 전용 약봉투를 **둘 다 남기고**, 기기 전용 약봉투(한 번도 전송 안 됨이 전제)의
  라벨을 서버 다음 번호로 다시 매긴다(period 레코드 새 revision upsert → outbox). 서버의 미래·미응답 회차 처리 규칙은 그대로.

---

## 4. 삭제

### 4.1 약봉투별 삭제 `CareEngine.deleteSchedule(state, DeleteScheduleCommand)` (AC-19)

한 transition = SQL 한 트랜잭션. 순서:

1. `precheck`(재시도·generation).
2. 대상 수집: `sid`의 period 레코드, `env:<sid>:alarm:*` 레코드, `scheduleId == sid`이거나 `meta.alarmKey`가 `env:<sid>:`로 시작하는
   **모든** medication_result(응답·과거 포함 — AC-19 "기록만 지워지고"). `meal:*`은 대상이 아니다.
   대상에 period가 없으면 `RecordNotFound("schedule_not_found")`.
3. 하나라도 `revision ≥ MAX_REVISION`이면 전체 거부(`revision_exhausted`). 일부만 지우지 않는다(`deleteAll`과 같은 원칙, `CareEngine.kt:147-148`).
4. tombstone 이벤트 생성 순서: **회차 → 알람 → 기간(period) 마지막.** 이벤트 id는 `derivedUuid(operationId, "event:i")`.
   서버가 중간까지만 받아도 "라벨 있는 약봉투에 회차 일부가 없음"이라는 일관된 상태만 생긴다(부모 없는 자식이 없다).
5. 상태 변경: 대상 레코드·history 행 제거, 각 tombstone의 receipt 추가, fence(`record_id → revision+1`) 추가,
   outbox에서 대상 레코드의 **미전송 upsert 제거** 후 tombstone을 순서대로 추가(§4.4 전제), `nextLabelNumber`는 그대로(번호 재사용 금지).
   command receipt는 비우지 않는다(다른 약봉투의 명령은 유효). generation +1.
6. 커밋 후(SqlCareStore가 snapshot 발행) ViewModel이 `coordinator.afterDelete()` 호출:
   `refreshOccurrences` → plan 재생성 → `replaceAll`(그 약봉투가 든 대기 요청이 빠지거나 라벨이 줄어든 요청으로 바뀜)
   → `removeDeliveredForSchedule(sid)`(이미 전달된 알림 중 키가 전부 그 약봉투인 것 제거; 섞인 것은 남기고 다음 재알림부터
   라벨이 빠짐) → `SyncSender` 트리거(기존 "로컬 변경 후" 트리거).

**왜 저장소 먼저, 알림 나중인가.** 알림 요청은 항상 저장소에서 다시 만들어지므로, 커밋 후 알림 교체 전에 앱이 죽어도 다음 시작의
`sync()`가 정리한다. 그 사이 옛 요청이 울리고 사용자가 버튼을 누르면 `recordAlarmResult`가 키를 못 찾아(`alarm_not_found`) 거부하고,
fence가 있으므로 회차를 새로 만들지도 않는다(`CareEngine.kt:238-240, 274`). 반대 순서(알림 먼저)는 커밋 실패 시 알림만 사라져
복약 알람이 조용히 멈춘다 — 더 위험하다.

**삭제 뒤 같은 sid로 저장**(예: 재시도 화면): 레코드가 fence에 있어 `RecordTerminated`(`CareEngine.kt:101`). 이전 명령 재시도는
command receipt로 같은 결과(아무것도 다시 만들지 않음).

### 4.2 전체 삭제 (변경 없음 + 1줄)

`deleteAll`의 동작은 그대로다(`CareEngine.kt:143-168`). 추가: `nextLabelNumber = 1` (T2-Q5). 식사·취침 시각도 지금처럼 지운다.

### 4.3 데이터 생명주기

| 데이터 | 위치 | 삭제 경로 |
|---|---|---|
| 약봉투 기간·라벨 번호·알람 | record_current/history, outbox, 서버 care_records | 약봉투 삭제, 전체 삭제, 탈퇴 |
| 회차 기록 | 같음 | 같음 (기간 종료로는 지우지 않음, D13) |
| 식사·취침 시각 | 같음 | 전체 삭제, 탈퇴 (약봉투 삭제로는 남음) |
| 다음 라벨 번호 | store_meta, (서버 사용자별 값: T1) | 전체 삭제 시 1 |
| 알림 문구 속 `약봉투 N` | iOS 대기 요청, Android SharedPreferences 계획 | 매 재계획마다 덮어씀, 탈퇴 시 기존 `removeDelivered` + `replaceAll(empty)` |
| tombstone fence·receipt | tombstone, event_receipt | 탈퇴(로컬 스토어 삭제) |

### 4.4 서버 쪽 전제 (T1 요청, 결정 T2-Q7)

약봉투 삭제는 미전송 upsert를 버리므로 tombstone revision이 서버의 `n+1`보다 클 수 있다. 지금 relay는 이를 `rejected_gap`으로
거부한다(`relay/src/sync.ts:347`). **요청: `delete_tombstone`은 `revision > n`(현재 레코드 없음이면 아무 revision)이면 적용.**
tombstone은 내용을 지우기만 하므로 gap을 허용해도 덮어쓰기 위험이 없다. 받아들여지지 않으면 대안: 약봉투 삭제 시 미전송
upsert를 outbox에 남겨 순서대로 보낸 뒤 tombstone을 보낸다(로컬 outbox에 지운 약봉투 내용이 전송 전까지 남는다는 단점).
권고는 서버 규칙 변경(전체 삭제의 기존 구멍도 같이 막힌다).

---

## 5. AlarmCalculator 변경 (AC-11, AC-12)

| 변경 | 내용 |
|---|---|
| offset 0 | `Relative` 하한 0. `AfterMeal` + 0 = "식후 즉시" = 식사 시각. `BeforeMeal` + 0은 거부(같은 시각의 표현이 둘이 되면 키가 갈리므로) — T2-Q4 |
| 분 값 덮어쓰기 | 별도 타입 없음. 파서(T3)가 읽은 분 값이 `offsetMinutes`가 된다(예: `식후 1시간` → AfterMeal 60). 범위 1..1440 밖이면 T3/T5가 확인 화면에서 막는다 |
| 취침 슬롯 | `MealSlot.Bedtime`. 취침전 = `Relative(BeforeMeal, Bedtime, 30)` |
| 취침 자정 넘김 | **[설계, T2-Q3]** 취침 시각이 00:00–03:59이면 "그 날짜의 밤"으로 본다: `anchorDate(slot, time, mealDate) = mealDate + 1일` (Bedtime이고 time < 04:00일 때). 체크인의 `NIGHT_END = 04:00` 규칙과 같다(`CheckinModel.kt:109, 120`). 예: 12월 9일 취침 00:20, 취침전 30분 → 12월 9일 23:50. 이 규칙이 없으면 기간 첫날 밤 알람이 "이미 지남"으로 빠지고 마지막 날 밤 알람이 없어진다 |
| 식사 자정 넘김 | 기존 그대로(식전 00:10 → 전날 23:40, 식후 23:50+30 → 다음날 00:20) |
| `timeOfDay` 통합 | `NotificationPlanner.timeOfDay`(`MedicationNotifications.kt:256-264`)의 중복 계산을 `AlarmCalculator.timeOfDay(setting, meals)`로 옮겨 한 곳에서 판정 |

`calculate`, `nextOccurrence`(±1..2일 창), `occurrencesOn`(±1일 식사일)은 anchor 하루 이동을 포함해도 창 안에 든다
(취침 00:40−30 = 다음날 00:10 → `occurrencesOn(D+1)`이 식사일 D를 본다). 단위 테스트로 고정한다.

AC-12: 시작일 기본 오늘, 종료 = 시작 + N − 1은 T5 초안이 만든다. "오늘 이미 지난 슬롯은 알람 없음"은 기존 `planSchedule`의
`occurrence.scheduledAt > cmd.occurredAt` 필터(`CareEngine.kt:580`)와 planner의 과거 제외가 그대로 보장한다.

---

## 6. 공유 식사·취침 시각 재계산 (AC-10)

- 식사·취침 레코드는 사람 단위 하나(`meal:<slot>`). `SaveScheduleCommand`(약봉투 저장 중 시각 입력)와 `SaveMealTimesCommand`(시각만
  변경) 둘 다 바뀐 슬롯 집합 `S`를 계산한다.
- 엔진은 **모든 약봉투**에 대해, `S`의 슬롯을 쓰는 알람의 오늘·내일 회차를 새 시각으로 다시 만든다. 대상은 `isRecalculable`
  (미래이면서 `scheduled`/`notification_failed`, `CareEngine.kt:636-637`)인 회차뿐이다. 응답했거나 시각이 지난 회차는 바뀌지
  않는다. 같은 logical key의 레코드를 revision+1로 upsert(`scheduled_at` 변경).
- 새 시각이 이미 지났으면 그 회차는 tombstone(오늘 그 회차 알람 없음). 지금 `saveSchedule`의 동작과 같다(`CareEngine.kt:76-93`).
  예: 08:00에 아침을 09:00→07:00으로 바꾸면 오늘 07:30 식후 회차는 없다. (T2-Q11 확인)
- 내일 이후 회차는 레코드가 없어도(refresh가 오늘·내일만 만든다) 다음 refresh가 새 시각으로 만든다. 알림은 커밋 후 재계획으로
  모든 약봉투에 반영된다.

---

## 7. 알림: 같은 시각 합치기·약봉투별 응답·재알림 (AC-14, AC-15, AC-18)

### 7.1 그룹 만들기 (순수 `DoseGroups`)

```kotlin
data class DoseMember(val scheduleId: String, val labelNumber: Int, val alarmKey: String, val answered: Boolean, val known: Boolean)
data class DoseGroup(val at: LocalDateTime, val instant: Instant, val members: List<DoseMember>)   // 같은 분(minute)
```

- 활성·예정 약봉투마다 `AlarmCalculator`로 날짜별 회차를 만들고, 같은 로컬 날짜·시·분끼리 묶는다. 서로 다른 약봉투, 혹은 한 약봉투의
  두 알람이 같은 분이면 한 그룹. 기간 밖 날짜(`mealDate !in period`)는 넣지 않는다.
- `answered`: 그 약봉투 키의 회차가 `Responded`. `known`: 회차 레코드가 저장돼 있음(과거 회차의 재알림 조건, 기존 F1 규칙
  `MedicationNotifications.kt:206-209` 유지).

### 7.2 요청 형식

```kotlin
data class PlannedNotification(
    val id: String, val trigger: NotificationTrigger, val title: String, val body: String,
    val alarmKeys: List<String>,      // 빈 목록 = 복약 요청 아님 (기존 alarmKey: String? 대체)
    val answerable: Boolean,          // 버튼 3개를 붙일지
    val category: String? = null,
)
```

| 종류 | id | 본문 | 버튼 |
|---|---|---|---|
| 복약(Daily) | `carefull.dose.<HH:mm>` | `약 드실 시간이에요 · 약봉투 1, 약봉투 2` | 멤버가 한 약봉투뿐이면 있음 |
| 복약(날짜별) | `carefull.dose.<HH:mm>.<yyyy-MM-dd>` | 그 날의 멤버 라벨 | 같음 |
| 재알림 | `carefull.dose.<HH:mm>.<date>.f<k>` (k=1..5, +10분 간격) | `아직 기록하지 않으셨어요 · 약봉투 2` (**미응답 멤버만**) | 미응답 멤버가 한 약봉투뿐이면 있음 |
| 종료 전날 | `carefull.period.ending.<eveDate>` | `약봉투 1 복약 기간이 내일 끝나요` (같은 날이 전날인 약봉투들 합침) | 없음 |
| 체크인 | 기존 | 기존 | 기존 |

- 제목은 지금처럼 `복약 알림`. 본문에 들어가는 것은 `약봉투 N`뿐이다. 약품명·질병명은 저장되지 않으므로 넣을 수도 없다(D9, AC-15,
  MVP 102·236행). 라벨이 4개 이상이면 `약봉투 1, 약봉투 2, 약봉투 3 외 N개`로 줄인다(큰 글씨에서 잘림 방지, design-draft 74행).
  정확한 문구는 T5(시니어 UX 문구 담당)가 바꿀 수 있고, 형식 테스트는 "제목 고정, 본문에 `약봉투 \d+` 외의 가변 텍스트 없음"으로 고정한다.
- **[설계, 결정 T2-Q1] 버튼 규칙:** D11 "응답은 앱에서 약봉투별"에 따라, 둘 이상의 약봉투가 합쳐진 알림에는 버튼을 달지 않는다.
  알림을 누르면 기존 `MedicationSignals.requestOpenMedication`으로 "오늘 드실 약"이 열리고 거기서 약봉투별로 기록한다. 한 약봉투뿐인
  알림은 지금처럼 버튼 3개를 유지하고, 버튼은 그 알림의 `alarmKeys` 전부(같은 약봉투)에 같은 결과를 기록한다
  (`RecordAlarmResultCommand.alarmKeys`, 한 transition). 다른 약봉투 기록을 대신 찍는 경로가 없다.
- 재알림은 미응답 멤버가 하나라도 있는 그룹에만 생기고, 모두 응답하면 다음 재계획에서 빠진다(기존: 응답 후 `run()` 재계획,
  `MedicationAlarmCoordinator.kt:57-62, 80-83`). 앱에서 한 약봉투만 기록하면 재계획으로 남은 재알림의 라벨이 줄어든다(AC-15).
- 전달된 알림 정리 `removeDeliveredFor(answered)`: 알림의 `alarmKeys`(userInfo/extras의 목록, 옛 알림은 단수 키) **전부**가 그 시각
  근처(기존 3시간 창, `AndroidMedicationNotifier.kt:93`)에 응답됐을 때만 지운다. 일부만 응답된 합친 알림은 화면에 남고, 다음 재알림이
  남은 라벨만 보여 준다(전달된 알림의 문구는 iOS·Android 모두 고칠 수 없음 — 다시 게시하면 소리가 또 난다).

### 7.3 iOS 64개 상한 계산 (AC-16)

iOS는 앱당 대기 로컬 알림을 64개까지 유지한다(기존 코드 주석의 전제, `MedicationNotifications.kt:108, 135`; 이번 단계에서
공식 문서 재확인은 하지 않음 → Basic QA에서 Simulator probe로 65개 추가 후 `pendingNotificationRequests` 개수 확인 권고).

| 몫 | 상한 | 근거 |
|---|---|---|
| 체크인 | 2 | `CheckinPlanner.plan`은 슬롯 2개 Daily(`CheckinModel.kt:87-96`) |
| 여유 | 2 | 기존 `PENDING_BUDGET = 60`의 여유 |
| 복약 본 요청 B | ≤ `ONCE_BUDGET = 48` | 아래 배정 |
| 종료 전날 안내 E | ≤ `EVE_BUDGET = 3` (가까운 전날 날짜 3개) | 같은 날짜는 1개로 합침 |
| 재알림 F | ≤ 60 − B − E | 이른 것부터 |
| **합계** | **B + E + F ≤ 60, + 체크인 2 = 62 ≤ 64** | |

복약 본 요청 배정(시각 그룹 = 하루 중 같은 시:분, 개수 T):

1. 그룹마다 앞으로 `HORIZON = 7`일의 날짜별 멤버 집합을 구한다.
2. **Daily 가능**: 오늘(또는 내일)부터 7일 내내 멤버 집합이 같은 그룹 → 비용 1.
3. **나머지(집합이 바뀜: 시작 예정·곧 종료 약봉투 포함)** → 날짜별 one-shot, 7일 창 안의 날짜 수만큼(≤ 7).
4. **업그레이드**: 멤버 전부가 종료일이 있는 그룹은, 종료까지 남은 one-shot 수를 더해도 B ≤ 48이면 종료일까지 날짜별 one-shot으로 바꾼다
   (종료일이 이른 그룹부터). 이 그룹은 앱을 열지 않아도 종료 뒤에 울리지 않고 문구도 날마다 정확하다 — 지금의 "기간이 예산에 맞으면
   날짜별" 규칙(`MedicationNotifications.kt:110-112, 152`)의 그룹 단위 일반화.
5. 3번 비용 합이 커서 B > 48이면 3번 그룹의 창을 오늘·내일(2일)까지 줄인다. 최악 B = 2T.
6. **저장 시 상한 `MAX_DOSE_TIMES = 24`**: 활성·예정 약봉투 전체의 서로 다른 하루 시각 수가 24를 넘는 저장은 엔진이
   `ValidationFailed("too_many_alarm_times")`로 거부한다(결정 T2-Q2). 그러면 2T ≤ 48이 항상 성립한다. 서버 복원 등으로 이미 24를
   넘은 상태면 planner는 시각 순 앞 24개만 계획하고 `MED_ALARM over_cap` 로그(개수만)를 남긴다.

Daily 요청의 잔여 위험(지금과 같은 성격): 앱을 7일 넘게 열지 않으면, 창 이후에 종료되는 약봉투가 Daily 문구에 남거나 Daily가 종료 뒤에도
울린다. 다음 앱 시작·포그라운드에서 정리된다(`MedicationNotifications.kt:108-110`과 같은 수용). 결정 T2-Q8.

### 7.4 Android (AlarmManager 대응)

- 같은 planner 결과(≤ 62개)를 그대로 쓴다. 요청마다 `PendingIntent` 1개(`AndroidMedicationNotifier.kt:172-179`)이므로 상한 문제 없음
  (Android의 앱당 알람 개수 상한 500은 공식 근거 미확인 [가정], 62개라 무관).
- `PlanCodec` v2: 항목에 `alarmKeys`(배열)·`answerable`(bool) 추가, v1 항목(`alarmKey` 문자열 또는 null) 읽기 지원(§3.3). 쓰기는 v2만.
- `NotificationDelivery.show`: `answerable`일 때만 `addAction` 3개(`AndroidMedicationNotifier.kt:223-227` 조건 변경),
  extras에 `EXTRA_ALARM_KEYS`(String 배열). `DoseActionReceiver`는 `EXTRA_ALARM_KEYS` 우선, 없으면 `EXTRA_ALARM_KEY`/id에서 옛 키.
- Daily는 울릴 때 저장소를 읽지 않고 다음 날로 재무장(`fired`, 130-138행) — iOS와 같은 동작을 유지한다(수신기에서 암호화 DB를 여는
  경로를 늘리지 않음). 시간·시간대 변경·재부팅 재무장은 그대로.
- `removeDeliveredForSchedule`/`removeDeliveredFor`는 `activeNotifications`의 extras 키 목록으로 판정.

### 7.5 iOS adapter

- `userInfo["alarmKeys"]`(NSArray) 추가, 옛 `userInfo["alarmKey"]`도 읽음(`IosMedicationNotifier.kt:67, 126, 164, 229`).
- 카테고리: 기존 `CATEGORY`(버튼 3개)는 `answerable` 요청, 새 `carefull.dose.merged`(버튼 없음, 체크인 카테고리와 같은 방식,
  `IosMedicationNotifier.kt:81-83`)는 합친 요청. `registerCategories`에 추가.
- `handleResponse`: 키 목록으로 `onNotificationAction(alarmKeys, firedAt, result)`. 버튼 없는 알림은 응답 경로가 없고 탭만 앱을 연다.

> **구현 후 정정(수정 라운드 B, F2):** 종료된 약봉투도 종료일 다음날까지는 계획·회차 카드 갱신에 남긴다(`mayRingOn`). 마지막 날 밤 자정 넘은 복약을 위한 것이며, 실제 울릴 회차는 '식사 날짜가 기간 안'인 것만이다. 아래 서술의 "종료되면 계획에서 뺀다"는 이 정정이 우선한다.

### 7.6 종료 전날 안내·지난 약봉투 (AC-18)

- 약봉투마다 `end`가 있고 `end − 1일 ≥ start`이며 그날 19:00(`ENDING_REMINDER_TIME`)이 미래면 후보. 같은 전날 날짜끼리 한 요청.
  가까운 날짜 3개만 대기시키고 나머지는 이후 재계획에서 채운다. 각 약봉투는 자기 전날에 한 번만 들어간다.
- `status(today) == Ended`인 약봉투는 planner·`refreshOccurrences` 대상에서 빠진다(알람 정지). 레코드는 그대로라 "지난 약봉투"
  목록과 기록이 남는다(자동 삭제 없음, D13). `refreshOccurrences`의 `no_response` 전환은 약봉투 상태와 무관하게 기존대로 돈다.

---

## 8. Failure handling

| 실패 | 처리 |
|---|---|
| v7 마이그레이션 중 예외·전원 차단 | 한 트랜잭션 rollback, 스토어 v6 유지, 기존 저장소 오류 화면(`StorageOpenResult`). 다음 실행 재시도. 알림은 OS에 남은 v6 요청으로 계속(§3.3) |
| v6 스토어에 period 2개 이상 | `migration_multiple_periods` → 위와 같음(데이터 수정 없음). 엔진이 만들 수 없는 상태라 실제로는 손상 신호 |
| 약봉투 삭제 중 revision 소진 | 전체 거부, 아무것도 지우지 않음, UI `DeleteFailed` |
| 약봉투 삭제 커밋 후 알림 교체 실패/앱 종료 | 다음 `sync()`가 재계획. 그 사이 옛 알림 버튼 → `alarm_not_found` 거부, 회차 재생성 없음 |
| 삭제된 약봉투의 지연된 서버 upsert(다른 기기·재전송) | 로컬 fence로 `RejectedByTombstone`(`CareEngine.kt:328`), 서버 fence로 `rejected_tombstone` |
| 저장 시 하루 시각 25개 이상 | `too_many_alarm_times` 거부, 초안 유지(T5가 안내) |
| offset 범위 밖·BeforeMeal 0·식사 시각 없음 | `DomainValidationException` → `ValidationFailed`, 부분 저장 없음 |
| unknown `meal_slot`/1.1 필드가 깨진 원격 이벤트 | 기존처럼 `ContractError`, 부분 적용 없음 |
| Android 계획 디코드 실패 | v1·v2 모두 테스트로 고정. 그래도 실패하면 기존대로 "계획 없음" → 앱 시작 시 재계획(기존 위험, 로그 `plan_decode_failed` 추가) |
| 알림 권한 거부 | 기존 그대로(오늘 회차 `notification_failed`, 설정 열기 안내) |

---

## 9. Dependencies

- 신규 라이브러리 없음. kotlinx-datetime·기존 저장소·플랫폼 API만.
- **T1(계약·relay):** §2.2 전부 — `MealSlot.Bedtime`, offset 0, `schedule_id`/`label_number`, 1.0 호환 해석, tombstone gap 허용,
  `next_label_number`. `cm/contract/SyncEvent.kt`와 fixtures는 T1 소유. T2의 engine·codec 작업은 T1의 Kotlin 계약 타입이 먼저
  들어온 뒤 시작한다(같은 파일 동시 수정 금지).
- **T3(파서):** Interface assumption — `ParsedEnvelope`에서 T2가 쓰는 값은 T5가 만든 초안을 통해서만 받는다:
  `dailyCount: Int?`, `days: Int?`, `timings: List<DoseTiming>`(`BeforeMeal|AfterMeal|AfterMealImmediately|Bedtime`), `offsetMinutes: Int?`.
  T2는 파서 타입을 직접 import하지 않는다.
- **T4(OCR):** 의존 없음.
- **T5(UI):** Interface assumption — T5가 만드는 초안 → `SaveScheduleCommand(scheduleId = null, period = MedicationPeriod(start, start+N−1),
  meals = 고른 슬롯의 시각, alarms = [Relative(...)|Fixed(...)])`. 슬롯 매핑: 식전 → `Relative(BeforeMeal, slot, offset ?: 30)`, 식후 →
  `Relative(AfterMeal, slot, offset ?: 30)`, 식후 즉시 → `Relative(AfterMeal, slot, 0)`, 취침전 → `Relative(BeforeMeal, Bedtime, offset ?: 30)`.
  "오늘 드실 약"은 `TodayDoses.of(snapshot, today, zone): List<TodayGroup(time, items: List<TodayItem(scheduleId, label, occurrenceRecordId, status)>)>`
  (T2 제공 순수 함수, §7.1 그룹과 같은 묶음 규칙). 약봉투 목록·지난 약봉투는 `snapshot.envelopes` + `status(today)`.
  `이 약봉투 지우기` 확인 → `repository.deleteSchedule` → `coordinator.afterDelete()`.

---

## 10. Test matrix

명령: 공통 `./gradlew :composeApp:testDebugUnitTest` (JVM) 와 `./gradlew :composeApp:iosX64Test` (iOS Simulator, SQLCipher 포함),
Android 기기 `./gradlew :composeApp:connectedDebugAndroidTest`, relay 계약은 T1.

| AC | 테스트 | 종류·플랫폼 |
|---|---|---|
| AC-10 | `CareEngineEnvelopeTest.mealChangeRecalculatesOnlyFutureUnanswered`: 약봉투 2개가 아침 공유, 하나는 오늘 회차 응답, 아침 시각 변경 → 응답·과거 회차 revision·scheduled_at 불변, 미래 미응답만 새 시각, 다른 슬롯 회차 불변. `…pastAfterChangeIsTombstoned` | unit, JVM+iOS |
| AC-11 | `AlarmCalculatorTest`: 식전−30/식후+30/식후 즉시 0/취침−30, 분 덮어쓰기 60, BeforeMeal 0 거부, 1441 거부, 식전 00:10→전날, 식후 23:50→다음날, 취침 00:20(−30→같은 날짜 밤 23:50), 취침 03:59/04:00 경계, `occurrencesOn` 창 | unit |
| AC-12 | `CareEngineEnvelopeTest.savedTodayNoPastOccurrence` (12:00 저장 → 오늘 아침 회차 없음, 저녁 있음), `NotificationPlannerV2Test.noPastRequest` | unit |
| AC-13 | `MedicationAlarmCoordinatorTest.draftDoesNotSchedule`: 저장 명령 전 `FakeNotifier.replaceAll` 호출 기록에 dose 요청 0개 | unit |
| AC-14 | `NotificationPlannerV2Test.sameMinuteMerged` (요청 1개, 본문 `약봉투 1, 약봉투 2`, `answerable=false`), `singleEnvelopeAnswerable`; `CareEngineEnvelopeTest.recordResultPerEnvelope` (한 약봉투 기록이 다른 약봉투 회차를 안 바꿈) | unit |
| AC-15 | `followUpsOnlyUnansweredLabels`, `noFollowUpWhenAllAnswered`, `removeDeliveredOnlyWhenAllKeysAnswered`(fake), 문구 형식 테스트: 모든 요청 제목 `복약 알림`|체크인, 본문 가변부는 `약봉투 \d+`만 | unit; 잠금화면 표시는 native QA 스크린샷 |
| AC-16 | `NotificationBudgetTest`: 조합 생성(약봉투 1–12, 하루 시각 1–24, 시작 예정·종료 임박·무기한 섞기, 응답 상태 섞기, 체크인 on) → `plan + checkin ≤ 62`, id 중복 없음, 날짜별 그룹은 멤버 종료일 뒤 요청 없음; `tooManyTimesRejected` (25번째 시각 저장 거부). iOS probe: Simulator에서 62개 예약 후 `pendingNotificationRequests().count == 62` | unit + iOS Simulator |
| AC-17 | `labelsNeverReused`: 1·2·3 생성 → 3 삭제 → 새 약봉투 = 4; 재시작(SQL) 후에도 4; `deleteAllResetsLabel`; 라벨 문자열 형식(`약봉투 2 · 12월 9일부터 7일`, 종료일 없음) | unit + SQL(iOS, Android instrumented) |
| AC-18 | `endedEnvelopeStopsAlarmsKeepsRecords`, `eveNoticePerEnvelopeOnce`(같은 전날 둘 → 요청 1개 라벨 2개, 1일 기간은 없음), `eveBudgetThree` | unit |
| AC-19 | `deleteScheduleOrderAndScope`: 대상 레코드 전부 fence, 이벤트 순서 회차→알람→기간, 식사·다른 약봉투 불변, outbox에 대상 upsert 없음, generation+1; `deleteScheduleRevisionExhaustedRejectsAll`; `deletedEnvelopeNotificationActionRejected`; `coordinatorAfterDeleteReplacesAndRemovesDelivered`(fake notifier 호출 순서); `deleteAll` 기존 테스트 회귀 | unit + SQL contract |
| AC-20 | `EnvelopeMigrationTest`: v6 형태 상태 → key·payload·label 1·next 2, revision·history 수·receipt·outbox 바이트 불변, 멱등, period 없음 케이스, period 2개 거부; `SqlMigrationV7Suite`: 실제 v6 DB fixture(SQLCipher) → 열기 → snapshot `약봉투 1`, 같은 회차·기록, 실패 주입 3지점 후 v6 그대로; `legacyAlarmKeyResolves`; `PlanCodecTest.decodesV1`; 업그레이드 전후 planner 시각 동일 | unit + iOS Simulator SQL + Android instrumented SQL |
| AC-22 (로컬) | `SqlSchemaV7ColumnsTest`: 열 목록 고정, 약품명·ml·보관 열 없음 | iOS·Android SQL |
| AC-24·25 (로컬) | `restoreLegacyRecordsMigrated`(1.0 레코드 복원 → 약봉투 1), `restoreScopesLinkByScheduleId`(같은 시각 두 약봉투 결과가 섞이지 않음), `mergeKeepsBothRelabelsDevice`, 삭제 tombstone이 restore 후 되살아나지 않음 | unit (서버 왕복은 T1) |
| native | iPhone·Android 기기: 약봉투 2개 같은 시각 → 알림 1번·버튼 없음·탭으로 오늘 드실 약; 하나 기록 후 재알림 라벨 1개; 잠금화면 문구; 업데이트 설치(v6 빌드 → v7 빌드) 후 첫 실행 전 알람 울림 + 실행 후 `약봉투 1` | Basic QA native 실행자 |

---

## 11. Implementation tasks (의존 순서)

| # | 작업 | 파일 | 완료 조건 |
|---|---|---|---|
| 0 | (선행) T1 계약 타입 병합: `MealSlot.Bedtime`, offset 0, `scheduleId`/`labelNumber`, 1.0/1.1 codec | `cm/contract/SyncEvent.kt`, contracts fixtures (T1) | T1 테스트 통과, T2 브랜치에 rebase |
| 1 | AlarmCalculator: offset 0(AfterMeal만), Bedtime anchor, `timeOfDay` 이동 | `cm/domain/alarm/AlarmCalculator.kt`, `commonTest/.../domain/AlarmCalculatorTest.kt` | AC-11 표 전부 |
| 2 | 도메인 타입: `EnvelopeEntry`, `EnvelopeStatus`, `CareSnapshot` 변경, 명령 3종, `EnvelopeLabels`, `CareState.nextLabelNumber` | `cm/domain/care/CareModel.kt`, `cm/data/engine/CareState.kt` | 컴파일 오류 목록 = §2.3 호출부 |
| 3 | 엔진: 약봉투 범위 key, `saveSchedule(scheduleId)`, `saveMealTimes`(AC-10), `deleteSchedule`(§4.1), `deleteAll` 라벨 초기화, `refreshOccurrences`·`recordAlarmResult(keys)` 약봉투 반복, `resolveAlarmKey`, `snapshot`, 시각 24개 상한 | `cm/data/engine/CareEngine.kt`, `cm/data/CareRepository.kt`, `cm/data/memory/InMemoryCareStore.kt` | `CareEngineEnvelopeTest`, 기존 `CareEngineRevisionTest`·`MedicationPeriodEngineTest` 갱신 후 통과 |
| 4 | `EnvelopeMigration` + restore/merge 적용(§3.4) | `cm/data/engine/EnvelopeMigration.kt`(신규), `CareEngine.kt` | `EnvelopeMigrationTest`, restore/merge 테스트 |
| 5 | SQL v7: 열, decode/encode, validate, `migrateV6ToV7`, bootstrap 체인 | `cm/data/sql/SqlStateCodec.kt`, `SqlStoreBootstrap.kt`, `SqlCareStore.kt`(새 명령 연결) | `SqlMigrationV7Suite`(iOS·Android), 기존 SQL suite 통과 |
| 6 | Planner v2: `DoseGroups`, 예산(§7.3), 문구, `PlannedNotification.alarmKeys/answerable`, `PlanCodec` v1 호환, `TodayDoses` | `cm/feature/medication/alarm/MedicationNotifications.kt`, `PlanSchedule.kt`, `cm/feature/medication/TodayDoses.kt`(신규) | `NotificationPlannerV2Test`, `NotificationBudgetTest`, `PlanCodecTest`, 기존 `MedicationAlarmTest`·`PlanScheduleTest` 갱신 |
| 7 | 코디네이터: `onNotificationAction(keys)`, `afterDelete`, `removeDeliveredFor` 의미 변경, `removeDeliveredForSchedule` | `MedicationAlarmCoordinator.kt`, `MedicationNotifications.kt`(인터페이스) | 코디네이터 테스트(fake notifier 순서) |
| 8 | iOS adapter: userInfo 목록, merged 카테고리, 응답 처리 옛 키 | `im/platform/IosMedicationNotifier.kt` | iosX64Test 통과, native QA 항목 |
| 9 | Android adapter: extras 목록, `answerable` 버튼, 수신기 옛 키, 계획 디코드 실패 로그 | `am/platform/AndroidMedicationNotifier.kt`, `am/platform/NotificationReceivers.kt` | `AndroidMedicationNotifierTest`·`NotificationDeliveryTest` 갱신 통과 |
| 10 | ViewModel 최소 연결(컴파일·삭제 경로) — 화면은 T5 | `cm/feature/medication/MedicationFlowViewModel.kt` | 기존 ViewModel 테스트 통과, `deleteSchedule` → `afterDelete` 순서 테스트 |

3–5는 한 담당자가 순서대로(같은 파일·같은 계약). 6–9는 5 이후. 8·9는 같은 planner 결과를 쓰므로 병렬 가능하나 Simulator·에뮬레이터는
직렬(CLAUDE.md 자원 규칙).

---

## 12. Review items

| 절 | 결과 |
|---|---|
| 1 범위와 구조 | **OK.** T2 AC만 다룸. 새 모듈은 `EnvelopeMigration`·`TodayDoses` 두 순수 파일(소비자: SQL 마이그레이션+restore, T5 화면). commonMain에 플랫폼 타입 없음. test-only API 없음 |
| 2 데이터 흐름과 상태 | **CHANGE→설계됨.** 명령·transition·커밋 후 snapshot. 계약 기준은 T1의 `SyncEvent.kt` 타입, 로컬은 v7 스키마. unknown enum 거부 유지. 저장/삭제 재시도 = command receipt |
| 3 시간과 알림 | **CHANGE→설계됨.** Clock 주입 유지, 자정·취침 anchor 정의(§5), 식사 변경의 기존 기록 영향 정의(§6), 예약/도착/응답 분리 유지, 64 상한 계산(§7.3). iOS 64 근거는 기존 전제 재사용 → **UNKNOWN(공식 재확인)**: Simulator probe로 확인 |
| 4 저장·삭제·동기화 | **CHANGE.** 약봉투별 tombstone 순서·원자성(§4.1), fence로 재생성 차단, 마이그레이션 한 트랜잭션·실패 주입(§3.2), outbox 불변. 서버 tombstone gap 규칙은 **T1 결정 필요(T2-Q7)**. 기존 `deleteAll` 서버 구멍 보고 |
| 5 보안·플랫폼 | **OK.** 새 외부 전송 없음, 새 민감 필드 없음(라벨 번호·기간만). SQLCipher·백업 제외 경로 변경 없음. 알림 문구에 `약봉투 N`만 |
| 6 콘텐츠·출처 | **N/A.** 질의응답·콘텐츠 경로 변경 없음 |
| 7 UX와 접근성 | **부분(화면은 T5).** 알림 문구 길이 제한(라벨 4개 이상 축약), 합친 알림 버튼 없음 + 탭으로 기록 화면, 권한 거부 경로 유지, 잠금화면 일반 문구. 시각 24개 초과·삭제 확인 문구는 T5 |
| 8 테스트와 운영 | **OK.** 모든 T2 AC에 unit/SQL/native 연결(§10). 같은 계약을 InMemory·SQL에 적용(`CareStoreContract`). 업데이트 설치 시나리오는 native QA. 비용: 예산 계산은 7일 × 24그룹 수준 반복 |

---

## 13. Decisions & blockers (필요한 결정, 각 권고 포함)

| # | 결정 | 권고 | 누가 |
|---|---|---|---|
| T2-Q1 | 합친 알림(약봉투 2개 이상)의 버튼 | **버튼 없음, 탭 → 오늘 드실 약.** 한 약봉투 알림은 버튼 유지. (D11 해석, 다른 약봉투를 함께 찍는 오기록 방지) | 현 확인 |
| T2-Q2 | 하루 서로 다른 알림 시각 상한 | **24개**, 넘으면 저장 거부·안내 (64 상한 보장 조건) | 현 확인 |
| T2-Q3 | 취침 시각이 자정 이후일 때 날짜 | **00:00–03:59 취침은 전날 밤**(체크인 04:00 규칙과 동일) | 현 확인 |
| T2-Q4 | offset 0 범위 | **식후만 0 허용**(식후 즉시), 식전 0 금지 | T1과 합의 |
| T2-Q5 | 라벨 번호 | 약봉투 삭제로는 줄지 않음, **전체 삭제 시 1로 초기화**, 서버가 `next_label_number` 보관(T1). 미채택 시 복원 기기에서 마지막 번호 재사용 가능 | 현 확인 + T1 |
| T2-Q6 | 첫 동기화 전 기기 약봉투 + 서버 약봉투 병합 | **둘 다 유지, 기기 쪽 라벨을 서버 다음 번호로** (기존 "기기 일정이 이김" 대체) | 현 확인 |
| T2-Q7 | 서버 `delete_tombstone` gap | **gap 허용**(revision > n이면 적용). 기존 전체 삭제 구멍도 해결 | T1 (Opus) |
| T2-Q8 | Daily 요청의 잔여 위험(앱 7일+ 미실행 시 종료된 약봉투 라벨/알림) | 기존 단일 일정과 같은 수준으로 **수용**, 종료일 있는 그룹은 예산 안에서 날짜별로 바꿔 최소화 | 현 확인 |
| T2-Q9 | period 없는 옛 단일일 알람 | 약봉투로 만들지 않고 연결 없는 옛 기록으로 둠(지금도 알림 없음) | 현 확인(영향 작음) |
| T2-Q10 | 종료 전날 안내 대기 개수 | 가까운 전날 날짜 **3개**, 나머지는 이후 재계획 | 권고대로 진행 가능 |
| T2-Q11 | 식사 시각 변경으로 오늘 회차가 과거가 되는 경우 | 기존대로 **그 회차 없음**(D12 "지난 슬롯 알람 없음"과 일관) | 권고대로 진행 가능 |

Blockers: T1 계약(§2.2)의 확정 — 특히 `schedule_id`/`label_number` 필드 위치, 1.0 해석 규칙, tombstone gap(T2-Q7),
`next_label_number`. T1이 다르게 정하면 §2.2·§3.4·§4.4만 갱신하면 된다.

## Status

`NEEDS_CONTEXT` — T1 interface assumption 확정과 T2-Q1·Q2·Q3·Q5·Q6·Q8 현 확인이 필요하다. 그 외 설계·테스트·작업 순서는 구현을
시작할 수 있는 수준이다(T2-Q10·Q11은 권고대로 진행 가능). 빌드·실기기 동작은 아직 증거 없음.
