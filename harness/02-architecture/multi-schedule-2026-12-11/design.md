# multi-schedule-2026-12-11 — Architecture (design)

```text
Task / Stage / Attempt: multi-schedule-2026-12-11 / Architecture / 1
Scope reference: harness/01-planning/multi-schedule-2026-12-11/scope.md (dc6aac0), D1–D7, AC-01..16
Role: Claude Opus 5.5 (부모 세션). 계약·개인정보 감사자는 초안 고정 뒤 별도 agent(Opus 5.5, 읽기 전용)로 돌린다(§11).
Base: voice-qa-m0 dc6aac0. 같은 저장소의 가족 공유 서버 작업(claude/loving-hopper-38528b 301bd5a)과 겹치는 파일 없음(§10.3).
Inputs read: contracts/mvp-v1/sync-event.schema.json; contract/SyncEvent.kt; domain/care/CareModel.kt;
  data/engine/{CareEngine,CareState}.kt; data/sql/SqlStateCodec.kt(컬럼·v6 마이그레이션); feature/medication/
  {MedicationFlowViewModel,MedicationFlowScreen}.kt; feature/medication/alarm/{MedicationNotifications,
  MedicationAlarmCoordinator,PlanSchedule}.kt; iosMain IosMedicationNotifier.kt·androidMain NotificationReceivers.kt
  (알림 버튼 → alarmKey 경로); checkin/CheckinModel.kt(체크인 Daily 최대 2개); relay/src/sync.ts;
  relay/migrations/0002_cloud_history.sql.
```

## 1. 설계 대상

| 구분 | 내용 |
|---|---|
| 바뀌는 계약 | sync-event payload(일정 차원 추가), 로컬 저장 v6 → v7, CareSnapshot·명령, 알림 요청 구성 |
| 그대로인 것 | relay D1 스키마(내용은 암호화 blob, `kind`만 평문), 식사 시각 record(사람 단위), 결과 enum, 체크인·가족 공유 |
| 검증 플랫폼 | commonTest(JVM·iosX64), relay `node --test`, iOS Simulator UI 시험, Android 에뮬레이터 알림 시험, 현 iPhone 17 실기기 |

전체 MVP와의 구분: 이번 작업은 복약 일정의 개수와 알림 묶음만 바꾼다. 식사 기준 알람 UI, 약 이름, 가족에게 복약 전달은 하지 않는다.

## 2. 더 작은 대안 검토

| 대안 | 판단 |
|---|---|
| A. wire는 그대로, 서버에서 record들을 시간·기간으로 묶어 일정 추정 | 거부. 같은 시각 두 일정의 결과를 구분할 수 없고 복원이 추측이 된다(fail-closed 위반) |
| B. 새 record kind `schedule`을 만들고 알람·결과가 그 record_id를 가리킴 | 거부. relay `kind` 평문 값·D1 history·복원 순서가 늘고, 기간 record와 역할이 겹친다 |
| **C. 기존 payload에 선택 필드 `schedule_id`(기간·알람·결과)와 `schedule_no`(기간) 추가** | **채택.** 2026-12-02 `medication_period`를 v1.0에 additive로 넣은 선례와 같은 방식. D1 마이그레이션은 없다. 단 relay는 payload를 필드별로 다시 만들어 그대로 암호화 저장하므로(`payloadOf` sync.ts:126-175 → `encodeEvent`) `Payload` 타입·`exactKeys` 허용 목록·`payloadOf` 반환 객체·`canonicalBody`를 함께 바꿔야 한다. 하나라도 빠지면 schedule_id가 조용히 떨어져 복원 때 기존 일정으로 섞인다(감사 F2). 필드가 없는 record = 기존 일정(`일정 1`) |

## 3. 계약 (sync-event v1.0, additive)

### 3.1 payload 변경

| payload | 추가 필드 | 규칙 |
|---|---|---|
| `medication_period` | `schedule_id`(소문자 uuid), `schedule_no`(1..999 정수) | 둘 다 있거나 둘 다 없다. 없으면 기존 일정 |
| `alarm_setting`(fixed·relative) | `schedule_id`(uuid, 선택) | 없으면 기존 일정 |
| `medication_result`(4형) | `schedule_id`(uuid, 선택) | 없으면 기존 일정 |
| `meal_time` | 없음 | 사람 단위 그대로 |

- `schema_version`은 `"1.0"` 유지. JSON Schema는 각 `$defs`의 `properties`에 필드를 더하고 `required`는 바꾸지 않는다. period의 "둘 다/둘 다 없음"은 `dependentRequired`(양방향)로 표현한다.
- 정본(Kotlin `SyncEventCodec`·`SyncEventCanonical`, relay `validateEvent`·`canonicalBody`)은 필드가 있을 때만 정해진 위치에 직렬화한다. 필드 없는 기존 이벤트의 정본·fingerprint는 바이트 단위로 바뀌지 않아야 한다(기존 receipt 유지 — 계약 테스트 C3).
- `schedule_id`는 소문자 uuid 패턴만 허용한다(대문자를 받으면 같은 일정의 키·fingerprint가 갈림, 감사 F11).
- 한 record의 `schedule_id`는 바뀌지 않는다. 결과를 갱신하는 엔진 경로 4곳(`recordResult`, `refreshOccurrences` 상태 전환, `recordAlarmResult` 갱신·생성)은 payload를 새로 만들므로 기존 값을 반드시 옮긴다. 로컬 불변식: `withUpsert`가 현재 record와 다른 schedule_id면 예외, `SqlStateCodec.validate`가 current·history의 schedule_id 일치와 논리 키 접두 = payload schedule_id를 검사한다(감사 F3). 앱 `applyRemote`는 현재 record와 `schedule_id`가 다르면 `ContractError("record_schedule_change")`. relay는 내용을 복호화하지 않고 쓰므로 이 검사를 하지 않는다(앱이 유일한 작성자, 거부는 앱 쪽).
- 기존 앱 빌드는 새 필드를 모르는 필드로 거부한다. 배포 대상이 현 기기 1대뿐이라 수용한다(§12-R3).

### 3.2 일정 식별과 번호

- 새 일정 id: `derivedUuid(operationId, "schedule")` — 같은 명령 재시도는 같은 id.
- 기존 일정(필드 없음)의 로컬 id는 상수 `LEGACY`, 표시 번호는 항상 1.
- 표시 순서는 (번호, schedule_id) 순이다. 병합 뒤 번호가 겹칠 수 있으므로(감사 F5) 번호는 표시용일 뿐 어떤 id에도 쓰지 않는다.
- 새 번호 = (현재 남아 있는 모든 기간 record의 번호, 기존 일정이 있으면 1 포함) 중 최댓값 + 1. **지운 일정의 번호는 서버에서 내용이 지워져 알 수 없으므로 다시 쓰일 수 있다.** Planning에 적은 "번호는 다시 쓰지 않는다"를 이렇게 조정한다(§12-Q1). 혼동 방지: 지운 일정의 남은 결과는 번호 대신 "지운 일정"으로 표시한다.
- 999를 넘으면 `ValidationFailed("schedule_no_exhausted")`. 현실적으로 닿지 않는 상한이며 wire 정수 크기를 제한하려는 것이다.

## 4. 앱 저장과 도메인

### 4.1 논리 키 (로컬 전용, wire 아님)

| record | 기존 일정 | 새 일정 `s` |
|---|---|---|
| 기간 | `period` | `s:<id>:period` |
| 알람 | `alarm:fixed_time:08:00` | `s:<id>:alarm:fixed_time:08:00` |
| 회차 | `occ:<alarmKey>:<date>` | `occ:s:<id>:alarm:…:<date>` |
| 식사 | `meal:<slot>` | (공유) |

기존 일정의 키를 그대로 두므로 v7 마이그레이션에서 데이터 재작성이 없다.

### 4.2 로컬 DB v7

- `record_current`·`record_history`·`outbox`에 `schedule_id TEXT`, `schedule_no INTEGER`(nullable) `ALTER TABLE ADD COLUMN` (v4 날짜 컬럼과 같은 방식, 새 store도 같은 순서).
- `migrateV6ToV7`: 컬럼 추가 + `schema_version = 7`, 한 transaction, 실패 시 rollback·`migrate_v7` 오류(기존 패턴).
- `validate`: `schedule_no`는 기간에만, 기간에서는 `schedule_id`와 함께만. 위반 시 store 전체 거부(기존 strict load 규칙).

### 4.3 CareSnapshot

```kotlin
data class ScheduleView(val id: ScheduleId, val no: Int, val period: MedicationPeriod,
                        val alarms: List<AlarmEntry>, val ended: Boolean)   // ended = endDate < today(zone)
sealed interface ScheduleId { object Legacy : ScheduleId; data class Id(val uuid: String) : ScheduleId }
```

- `CareSnapshot.schedules: List<ScheduleView>`(번호순)를 추가하고 `period`·`alarms` 단일 필드는 제거한다. 소비자(ViewModel·Planner·coordinator) 모두 이번 작업에서 바뀐다.
- `OccurrenceEntry`에 `scheduleId: ScheduleId?`(결과 payload의 값. 지운 일정이면 `schedules`에 없음 → "지운 일정")를 더한다.
- `ended` 계산에는 today가 필요하므로 `snapshot(state, today)`로 바꾸고 repository가 Clock에서 넘긴다. 상태가 바뀌지 않아도 foreground와 날짜 변경 때 다시 계산한다(감사 F14).
- 기간 record가 없는 schedule_id의 알람·회차(복원·병합 뒤 생길 수 있는 고아)는 `schedules`에 넣지 않고 planner도 무시한다. 응답 회차는 "지운 일정"으로 표시한다(감사 F10).

### 4.4 명령과 엔진 규칙

| 명령 | 규칙 |
|---|---|
| `SaveScheduleCommand` + `scheduleId: ScheduleId?` | null = 새 일정(id 생성, 번호 부여). 지정 = 그 일정 고치기. **삭제·재계산 대상은 그 일정의 키 접두로 한정**(지금의 `period`/`meal:`/`alarm:` 전역 제거를 대체). 식사 record는 일정 저장에서 만들지도 지우지도 않는다(현재 UI는 정한 시각만 저장). 진행 중 일정이 이미 5개인데 새 일정이면 `ValidationFailed("schedule_limit")`. 고치기로 끝난 일정을 다시 진행 중으로 만들 때도 같은 검사 |
| `DeleteScheduleCommand(scheduleId)` (신규) | 그 일정의 기간·알람 record와 **아직 울리지 않은 미응답 회차**(`isRecalculable`)에 tombstone. 응답했거나 지난 회차는 그대로(D2). 없는 일정이면 `RecordNotFound`. generation fence·command receipt는 다른 명령과 같다 |
| `DeleteAllCommand` | 변경 없음(AC-15) |
| `RefreshOccurrencesCommand` | 일정마다 오늘·내일 회차 생성(기존 규칙을 일정 단위로 반복) |
| `RecordAlarmResultCommand(slotKey, firedAt)` | §5.3 |
| `RecordResultCommand` | 변경 없음(회차 단위) |

진행 중 = `endDate == null || endDate >= scheduleDate`. 5개 검사는 엔진에서 한다(UI 검사는 표시용일 뿐, 두 기기·재시도에도 같은 결과).

### 4.5 복원·병합

- `restoreSnapshot`: `restoredKey`가 payload의 `schedule_id`로 키를 만든다. `occurrenceLinker`는 **같은 schedule_id의 알람만** 후보로 본다(같은 시각 두 일정의 결과가 서로 엮이지 않게).
- `mergeSnapshot`(첫 동기화 전 기기에서 일정을 만든 경우): **현 결정 2026-12-11(§12-Q3): 기기 일정 남기기.** 지금 규칙을 일정 전체로 넓힌다. 기기에 자기 일정이 하나라도 있으면 서버의 일정 record와 미래 미응답 회차에 tombstone을 보내고, 응답·지난 결과는 복원해 "지운 일정"(또는 같은 schedule_id가 남아 있으면 그 일정)으로 둔다. 새 일정은 항상 새 id라 legacy만 비교하면 이 규칙이 사실상 걸리지 않고, 같은 약을 다시 입력한 경우 같은 시각에 "일정 1·일정 2"가 떠 두 번 먹으라는 뜻으로 읽힐 수 있다(감사 F4).

## 5. 알림

### 5.1 묶음 단위: 시각 슬롯

- 슬롯 키 = 그 시각을 고정 시각 알람으로 표현한 기존 키 형식 `alarm:fixed_time:HH:mm`(relative 알람은 `timeOfDay`로 환산). 요청 id 형식(`carefull.alarm.<slotKey>[.<date>][.f<k>]`)과 `alarmKeyOf`가 그대로 유효하다 → **업데이트 전에 이미 떠 있던 알림의 버튼도 같은 경로로 처리된다.**
- 한 슬롯 = 그 시각에 알람이 있는 진행 중 일정들의 집합.

### 5.2 요청 구성 (`NotificationPlanner.plan`)

1. 슬롯마다 구성원(그 시각에 알람이 있는 일정)이 날짜에 따라 바뀌는지 본다. 구성원의 시작일·종료일이 예약 범위 안에 있으면 **그 경계 날짜까지는 날짜별 one-shot**으로 두어 날마다 그날 실제 구성원만 적는다. 경계가 없으면(모두 진행 중, 끝 없음 또는 먼 끝) `Daily` 1개. 끝난 일정이 잠금화면에 계속 뜨거나 시작 전 일정이 미리 안내되는 것을 막기 위함이다(감사 F6, 의료 안전).
2. one-shot 예산이 모자라 경계가 있는 슬롯도 `Daily`로 둘 수밖에 없으면, 그 Daily 본문은 번호 없이 `약 드실 시간이에요`만 쓴다(틀린 번호보다 일반 문구가 안전). 앱을 열면 다시 계산한다.
3. 본문: `약 드실 시간이에요 (일정 1·일정 2)`. 라벨은 일정 번호뿐(약·질병 이름 없음 — MVP §6.2).
4. 종료 전날 안내: 일정마다 `carefull.period.ending.<schedule_id>` "일정 N 복약 기간이 내일 끝나요"(번호가 겹쳐도 id가 겹치지 않게, 감사 F5). 기존 일정은 지금 id `carefull.period.ending` 그대로.
5. 재알림: 슬롯·날짜마다 미응답 일정이 있으면 10분 간격 5개, 본문 `아직 약 먹음을 누르지 않으셨어요 (일정 2)`처럼 미응답 일정만. 이른 것부터 남은 예산만큼.

예산(iOS 대기 64, 코드 기준으로 고침 — 감사 F7): 복약 요청은 `PENDING_BUDGET` 60 안에 들고, 체크인 Daily ≤ 2는 coordinator가 그 밖에서 더한다(합계 ≤ 62). 복약 60의 순서는 ① 종료 안내(일정당 1, 최대 5) ② 슬롯 요청(Daily 최대 30, one-shot은 `ONCE_BUDGET` 48 − 종료 안내 수 안에서) ③ 재알림 = 60 − ① − ②. 최악(30 Daily + 종료 5)에도 재알림 25개가 남는다. **D7(5개)은 성립한다.** one-shot이 모자라면 경계 슬롯은 2번 규칙대로 일반 문구 Daily로 내린다.

### 5.3 알림 버튼 (AC-08)

`recordAlarmResult(slotKey, firedAt, result)`:
- 대상 = firedAt ±`MATCH_WINDOW` 안에서 그 슬롯 시각에 회차가 있는 일정 모두. 진행 중 일정은 없는 회차를 지금처럼 만들고 기록한다. 지운 일정이라도 이미 저장된 미응답 회차가 있으면 거기에 기록한다(삭제 전에 떠 있던 알림의 버튼, 감사 F9). 일정 삭제 때는 그 일정만 있는 슬롯의 떠 있는 알림을 지운다.
- **아직 응답하지 않은 회차에만** 같은 결과를 기록한다. 앱에서 이미 따로 답한 일정은 덮어쓰지 않는다(사용자가 일정별로 다르게 답한 것을 알림 버튼 하나로 지우지 않기 위함 — Planning AC-08 문구 "모든 일정에 같은 결과"를 이 범위로 좁힘, §12-Q2).
- 결과는 한 transition(원자적), 일정마다 별도 이벤트이며 이벤트 id는 `event:<i>`로 일정마다 다르다(지금 `event:0` 고정, 감사 F8).
- 응답 판정은 `scheduledAt` 집합이 아니라 (scheduleId, scheduledAt) 단위다. `answeredDoses`·`followUps`도 같다. 슬롯의 모든 회차가 응답됐을 때만 그 슬롯의 전달된 알림을 지우고, 재알림 본문에는 미응답 일정만 적는다.

## 6. 화면 (D5·D6)

```
복약 화면
 ├ 오늘 드실 약 (회차 카드: 시각 · "일정 N" 또는 "지운 일정" · 결과 버튼)   ← 기존, 라벨만 추가
 ├ 내 복약 일정
 │   ├ 일정 카드: "일정 N · M월 D일부터 K일" / 알림 시각들 / [고치기] [이 일정 알람 지우기]
 │   ├ 일정 없음: "아직 복약 일정이 없어요"
 │   └ [새 복약 일정 추가]  또는 상한 안내(진행 중 5개)
 ├ 끝난 일정 (접힘, 카드에 [이 일정 지우기]만)
 └ [모든 기록 지우기]
```

- `고치기`/`추가`는 기존 3단계 편집기를 재사용한다. ViewModel의 편집 초안에 `editing: ScheduleId?`를 둔다(null = 새 일정). 저장 성공 시 목록으로 돌아간다.
- 지우기 확인 문구: "이 일정의 알람이 더 이상 울리지 않아요. 지금까지 남긴 복용 기록은 남아요." [지우기] [취소].
- 상한 안내: "일정은 5개까지 만들 수 있어요. 끝난 일정이나 안 쓰는 일정을 지워 주세요."
- 로딩·저장 실패·저장소 사용 불가·알림 거부 상태는 기존 `UiMessage`를 그대로 쓰고, 새 메시지는 `ScheduleLimit`, `DeleteScheduleSucceeded/Failed` 3개.
- 시니어 지침: 카드 버튼은 세로로 쌓고(XXXL에서 잘리지 않게), 위험 버튼은 기존 `DangerButton`.

## 7. 실패 처리

| 상황 | 결과 |
|---|---|
| 저장·삭제 중 generation 불일치(다른 경로가 먼저 씀) | 기존 `Stale` 메시지, 초안 유지 후 다시 시도 |
| 같은 명령 재시도 | command receipt로 같은 결과(새 일정 id·번호도 같음) |
| 5개 초과 | 엔진 `schedule_limit` → `ScheduleLimit` 메시지, 아무것도 쓰지 않음 |
| 삭제할 일정이 이미 없음(다른 기기에서 지움) | `RecordNotFound` → 목록 새로 고침, 성공처럼 보이지 않음 |
| revision 한도 | 기존 `revision_exhausted`, 일부만 지우지 않음 |
| 오프라인 | 로컬 commit 후 outbox. 서버 ack 전에도 로컬 삭제는 완료로 표시(기존 계약). 지연 이벤트는 fence로 막힘 |
| 서버가 새 필드를 거부(구버전 relay) | **유실된다.** `CloudSync`는 `invalid`를 포함한 모든 상태를 최종으로 보고 outbox에서 지운다(CloudSync.kt:308-311, 부모가 확인). 서버에는 그 record가 영구히 없고 다음 revision은 `rejected_gap`이 된다. 그래서 relay 먼저 배포는 필수 전제다(§10.2). 회귀 시험으로 이 동작을 고정한다(감사 F1) |
| 알림 예약 실패·권한 거부 | 기존 경로(`notification_failed`, 설정 열기) |

## 8. 데이터 수명

- 일정 삭제: 기기에서 기간·알람·미래 미응답 회차가 tombstone(fence) → outbox → 서버 `care_tombstones`. 응답·지난 회차는 기기·서버에 남고 연구 기록으로 유지(D2). 복원 시 fence로 되살아나지 않는다(AC-14).
- 전체 삭제·탈퇴: 변경 없음.
- 새 개인정보 없음: `schedule_id`는 무작위 uuid, `schedule_no`는 순번. 로그에 일정 번호·id를 쓰지 않는다(기존 MED_ALARM 로그는 개수·결과 코드만).

## 9. 테스트 배치

| AC | 검증 | 위치 |
|---|---|---|
| AC-01·02·05·06 | ViewModel 단위 + iOS UI 시험(추가·상한·끝난 일정) | commonTest `MedicationFlowViewModelTest`, iosAppUITests |
| AC-03 | 엔진: 고치기는 그 일정 키만 바꾸고 기록 회차·다른 일정 불변 | commonTest `CareEngineScheduleTest`(신규) |
| AC-04·14 | 엔진: 삭제 tombstone 범위, 응답 회차 유지, 지연 upsert 거부 | 같은 파일 + `applyRemote` 테스트 |
| AC-07 | XXXL 스크린샷 시험(SE3) | iosAppUITests |
| AC-08·09 | Planner: 슬롯 묶음·본문·재알림 대상, `recordAlarmResult` 일괄(미응답만) | commonTest `NotificationPlannerTest`, `CareEngineScheduleTest` |
| AC-10 | 5×6 + 체크인 2 + 종료 5에서 요청 ≤ 60, 64 미만 | `NotificationPlannerTest` |
| AC-11 | 일정별 종료 안내 id·문구 | `NotificationPlannerTest` |
| AC-12 | v6 store fixture → v7 마이그레이션 → snapshot에 `일정 1`, 알람 이어짐 | commonTest `SqlStateCodec` 마이그레이션 테스트(iosX64 실제 SQLCipher 포함) |
| AC-13 | restore: 일정 2개 + 결과 → 빈 store 복원 동일, 같은 시각 결과가 자기 일정에 연결 | commonTest restore 테스트 + relay 왕복 |
| AC-15 | 기존 `deleteAll` 테스트 유지 | commonTest |
| AC-16 | 계약 fixture: 필드 없는 v1.0 이벤트 valid·정본 불변, `schedule_no`만 있는 period invalid, 잘못된 uuid invalid | `contracts/mvp-v1/fixtures`, `scripts/verify-contracts.py`, Kotlin·relay 계약 테스트 |
| 실기기 | 두 일정 같은 시각 → 알림 1번, 잠금화면 버튼 기록, 일정 삭제 후 안 울림 | 현 iPhone 17(Basic QA native), Android 에뮬레이터 |

C1–C4 계약 테스트: (C1) Kotlin·relay·JSON Schema가 같은 fixture에 같은 판정, (C2) 새 필드 정본 벡터 3종(period·alarm·result) 고정, (C3) 필드 없는 기존 fixture의 fingerprint 불변, (C4) relay 왕복: `encodeEvent(validateEvent(x))`를 Kotlin이 decode하면 x와 같음(schedule_id 보존). invalid fixture: 대문자 schedule_id, `schedule_no` 0·1000, `schedule_no`만 있는 period, meal_time에 schedule_id.

감사에서 더한 시험:
- 구버전 relay가 `invalid`를 돌려줄 때 outbox에서 빠지는 현재 동작 고정(F1).
- `recordResult`·refresh 상태 전환·`recordAlarmResult` 뒤에도 schedule_id 유지, 로컬에서 schedule_id를 바꾸는 upsert 거부(F3).
- 같은 시각 일정 3개 중 1개는 앱에서 답한 상태로 알림 버튼: 이벤트 2개, id 서로 다름, 한 transaction, 재알림·떠 있는 알림 제거가 일정 단위(F8).
- 지운 일정의 저장된 미응답 회차에 알림 버튼 기록(F9).
- 종료일이 다른 두 일정이 한 슬롯: 경계 다음 날 본문에 끝난 일정 없음, 시작 전 일정 없음(F6).
- 예산 최악(30 슬롯 + 종료 5 + 체크인 2) 합계 ≤ 62, 종료 안내 모두 포함(F7).
- 병합 뒤 번호 겹침에서 종료 안내 id 고유, 고아 알람이 울리지 않음(F5·F10).
- v7 strict load 거부: 기간에 schedule_no만, meal 행에 schedule_id, 논리 키 접두와 payload 불일치. v6→v7 실패 rollback.

## 10. Implementation 인계

### 10.1 작업 순서 (직렬, 한 worktree)

| Task | 내용 | 파일 | 완료 조건 |
|---|---|---|---|
| T1 계약 | schema·fixture·Kotlin codec·canonical·relay(`Payload` 타입, `exactKeys`, `payloadOf`, `canonicalBody`) | `contracts/mvp-v1/sync-event.schema.json`, `fixtures/{valid,invalid}`, `contract/SyncEvent.kt`, `relay/src/sync.ts`, `relay/test/*sync*` | C1–C4, verify-contracts 0 failure, relay 테스트 통과 |
| T2 도메인·저장 | ScheduleId·ScheduleView·명령·엔진 규칙·v7 | `domain/care/CareModel.kt`, `data/engine/{CareEngine,CareState}.kt`, `data/sql/{SqlStateCodec,SqlStoreBootstrap}.kt`, repository·in-memory store | AC-03·04·12·13·14·15 단위 테스트, 기존 테스트 통과 |
| T3 알림 | 슬롯 묶음 planner, coordinator, 일괄 기록 | `feature/medication/alarm/*`, iOS·Android notifier는 본문·id 변경 확인만 | AC-08–11 테스트 |
| T4 화면 | 목록·카드·고치기·삭제·상한, ViewModel | `feature/medication/MedicationFlow{Screen,ViewModel}.kt`, 문구 | AC-01·02·05·06·07, UI 시험 |
| T5 문서 | MVP §6.2 개정 초안, README 복약 절 | `product/MVP-요구사항.md`, `README.md` | 현 확인 대상으로 표시 |

T1은 relay와 앱이 같은 판정을 하도록 먼저 고정한다. T2가 공유 인터페이스(ScheduleView·명령)를 확정한 뒤 T3·T4를 한다(같은 ViewModel·snapshot을 쓰므로 병렬 금지).

### 10.2 배포 순서 (현 결정 필요)

relay(새 필드 허용) → 앱. **필수.** 반대로 하면 새 앱의 일정 이벤트가 서버에서 `invalid`로 거부되고 앱은 그것을 버리므로 서버 사본이 유실된다(§7). Basic QA 전 relay 테스트 배포 확인을 통합 체크리스트에 넣는다.

### 10.3 다른 작업과의 관계

- 가족 공유 서버(`claude/loving-hopper-38528b`): relay `family.ts`·`auth.ts`·`worker.ts`·migration 0004. 이 작업은 `sync.ts`와 그 테스트만 바꾼다. 앱 쪽 가족 공유 코드는 아직 없다. 병합 순서 무관, 둘 다 `voice-qa-m0`로.
- 이 작업 worktree: `../carefull-multi-schedule`, 브랜치 `multi-schedule`(base `voice-qa-m0`). Simulator·빌드 산출물은 다른 worktree와 직렬(`/private/tmp/carefull-sim.lock`).

## 11. 설계 검토 항목

| 항목 | 결과 | 근거 |
|---|---|---|
| 1 범위와 구조 | OK | 새 모듈 없음. 엔진·planner·store 확장만. commonMain에 플랫폼 타입 없음 |
| 2 데이터 흐름과 상태 | OK | 명령 → 엔진(순수) → store transaction → snapshot. 계약 기준은 JSON Schema(§3), Kotlin·relay가 같은 fixture 통과 |
| 3 시간과 알림 | OK | Clock 주입 유지, 슬롯 계산은 기존 `timeOfDay`. iOS 64 예산 §5.2 계산. 백그라운드 가정 없음(앱 시작 재구성) |
| 4 저장·삭제·동기화 | OK | tombstone·fence 기존 규칙 재사용, 삭제 범위 §4.4, v7 마이그레이션·실패 rollback, 복원 연결 §4.5 |
| 5 보안·플랫폼 | OK | 새 외부 전송 없음, 새 필드는 기존 암호화 blob 안. 잠금화면 라벨은 번호뿐 |
| 6 콘텐츠·출처 | N/A | 건강 정보 콘텐츠를 건드리지 않음 |
| 7 UX·접근성 | OK | 빈 상태·상한·삭제 확인·XXXL §6, 기존 오류 메시지 재사용 |
| 8 테스트와 운영 | OK | §9, 실기기는 Basic QA native |

계약·개인정보 감사(Opus 5.5, 읽기 전용 agent): 결과와 반영은 §13.

## 12. 결정과 남은 사항

- **Q1 (현 결정 2026-12-11: 다시 써도 됨)** 지운 일정의 번호는 다시 쓰일 수 있다(§3.2). 막으려면 번호 카운터를 서버에 남기는 새 record kind가 필요해 계약이 커진다. 지운 일정의 남은 기록은 "지운 일정"으로 표시해 혼동을 막는다.
- **Q2 (현 결정 2026-12-11: 미응답 일정에만)** 알림 버튼은 그 시각의 **아직 답하지 않은** 일정에만 같은 결과를 기록한다(§5.3).
- **Q3 (현 결정 2026-12-11: 기기 일정 남기기, 감사 F4)** 첫 동기화 전 기기에서 만든 일정과 서버 일정이 만나면 기기 쪽 일정을 남기고 서버 일정은 정리한다. 서버의 응답·지난 결과는 "지운 일정"으로 복원한다(§4.5).
- **R3** 새 필드를 모르는 기존 앱 빌드는 새 기록을 복원하지 못한다. 배포 기기가 현 iPhone 1대라 수용.
- **R4** 로컬 DB v7 이후 이전 빌드로 되돌리면 저장소를 열지 못한다(`UnsupportedSchema`, 감사 F13). 되돌릴 때는 앱 삭제 후 서버 복원.
- **R5** relative 알람으로 이미 떠 있던 알림의 버튼은 슬롯 키와 형식이 달라 기록되지 않는다(감사 F12). 지금 UI는 fixed만 만들고 실기기 데이터는 초기화돼 있어 영향 없음.
- **R6** 2대 이상 기기 동시 사용은 검토하지 않았다(배포 기기 1대 전제).
- 배포 순서(relay 먼저)와 원격 적용은 현이 정한다. D1 마이그레이션은 없다.

## 13. 계약·개인정보 감사 반영

감사자: 별도 agent, Claude Opus 5.5, 읽기 전용, 2026-12-11. 같은 제공자·모델 계열의 검토라는 한계가 있다. 확인된 사실: 필드 없는 기존 이벤트의 정본(Kotlin `SyncEventCanonical`, relay `canonicalBody`)은 키 정렬·선택 필드 생략이라 바이트 단위로 같고, v6 outbox fingerprint도 그대로다.

| id | 중요도 | 반영 |
|---|---|---|
| F1 invalid 응답 시 outbox에서 삭제 → 유실 | 필수 | §7·§10.2 정정, relay 먼저 배포를 필수 전제로, 회귀 시험 |
| F2 relay가 payload를 다시 만들어 저장 | 필수 | §2-C, T1 범위, C4 왕복 시험 |
| F3 엔진 갱신 경로에서 schedule_id 누락 위험 | 필수 | §3.1 로컬 불변식, strict load 검사 |
| F4 병합 규칙이 합집합으로 바뀜 | 필수 | §4.5, 현 결정 Q3 |
| F5 번호 겹침 → 종료 안내 id 충돌 | 권장 | 종료 안내 id = schedule_id, 표시 순서 규칙 |
| F6 Daily 본문에 끝난·시작 전 일정 | 필수 | §5.2-1·2 경계까지 날짜별 one-shot, 모자라면 일반 문구 |
| F7 예산 계산이 코드와 다름 | 권장 | §5.2 예산 정정(복약 60 + 체크인 ≤ 2) |
| F8 이벤트 id 고정·응답 판정이 시각 단위 | 권장 | §5.3 일정별 id, (scheduleId, scheduledAt) 판정 |
| F9 지운 일정의 떠 있던 알림 버튼 | 권장 | §5.3 저장된 회차에 기록, 삭제 때 단독 슬롯 알림 제거 |
| F10 고아 알람 | 권장 | §4.3 무시 규칙과 시험 |
| F11 대문자 uuid | 권장 | 소문자 패턴 |
| F12·F13·F14 | 참고 | R5·R4, §4.3 날짜 변경 재계산 |

로그·잠금화면에 새로 새는 정보 없음(로그는 개수·결과 코드, 알림 본문은 "일정 N"뿐).

Status: READY_FOR_IMPLEMENTATION — Q1(번호 재사용 허용), Q2(알림 버튼은 미응답 일정에만), Q3(병합 시 기기 일정 남기기)는 2026-12-11 현이 정했다. 배포 순서(relay 먼저, 필수)와 원격 적용은 통합 때 현이 진행한다.
