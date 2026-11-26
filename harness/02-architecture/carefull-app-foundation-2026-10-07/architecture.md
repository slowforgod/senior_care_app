# Architecture — carefull-app-foundation-2026-10-07

작성일: 2026-10-07 · 복구 검증일: 2026-10-08 · Architecture lead: Codex **GPT-6.1 Sol / high** · Orca task `task_34f4a6403cf5`, 현재 dispatch `ctx_30c53b3bb5e6`(이전 초안 dispatch `ctx_3140a985b792`).

## 출력 / Task / Scope reference

```text
Task / Scope reference: carefull-app-foundation-2026-10-07; 승인 Planning scope.md S1~S8, D-01~D-12
Architecture: §2; 공통 화면 → ViewModel → domain → 원자 repository → memory / encrypted SQL → 플랫폼 adapter
Contracts / State transitions: §3~4
Failure handling / Data lifecycle: §5~6
Dependencies: §7; Intel compatibility G1/G2는 실행 전 UNKNOWN
Test matrix: §9; AC-01~AC-14 모두 APPROVED / 구현 결과 UNVERIFIED
Implementation tasks: §8; 계약·소유권 선고정 → domain 동결 → adapter/UI 병렬 가능 → 담당자 통합
Review items: §10; 기본 전 항목 및 조건부 적용/N/A
Decisions / Remaining blockers: §11
Status: READY_FOR_IMPLEMENTATION
```

READY는 **승인 범위의 설계와 검증 계획이 준비되어 G0/G1부터 구현을 시작할 수 있음**을 뜻한다. G1/G2를 통과한 라이브러리 조합, 앱 실행, AC PASS, 전체 파이프라인 완료 또는 배포 승인을 뜻하지 않는다. 필수 gate 실패 시 관련 후속 작업을 중단하고 증거를 조정자에게 반환한다.

## 1. 고정 입력과 후보

- [승인 Planning](../../01-planning/carefull-app-foundation-2026-10-07/scope.md): Q-01~Q-05 승인, S1~S8 HOLD_SCOPE, AC-01~AC-14 APPROVED.
- [Architecture SKILL](../SKILL.md), [review-sections](../sections/review-sections.md), [AGENTS.md](../../../AGENTS.md).
- [계약·개인정보 감사](contract-privacy-audit.md), [플랫폼·보안 검토](platform-security-review.md): 양쪽 산출물을 전부 확인했다. 초안의 NEEDS_CHANGES를 아래 계약으로 해결하고 실행 미확인은 명시 gate로 이동했다(§11).
- [MVP 요구사항](../../../product/MVP-요구사항.md), [데이터·구현 순서](../../../research/데이터-모델-RAG-실험-구현-순서.md) §3·8·9, [연구윤리](../../../research/연구윤리-및-동의-절차.md) §1·3.1·5. 연구 승인·동의·실제 콘텐츠는 이번 합성 개발의 완료 판단 대상이 아니다.
- `orca_plan/2026-10-02-carefull-app-foundation-design.md`와 `...implementation-plan.md`는 **검토 초안**이다. 그 안의 ContentItem/DeliveryEvent 외부 schema, task별 commit, ARM Simulator 명령, 다섯 agent 조직도를 채택하지 않는다.
- 기준 HEAD: `1dfb70f2fa446a392947d31b2fb445b20bdd8b4a`. 시작 작업 트리에 product 1개/research 2개 수정, reviews/superpowers/testing 삭제, AGENTS/CLAUDE/harness/orca_plan 및 다른 미추적 자료가 있다. D-12에 따라 **HEAD + 시작 작업 트리 + task별 diff**가 비교 기준이다.
- 현재 제품 Kotlin/Swift/Gradle/schema/테스트 코드는 없다. 아래 경로·API·명령은 새 구현의 계약/예정값이며 존재하거나 실행된 사실이 아니다. Architecture 소유 파일은 이 문서 하나다. product/research/orca_plan/AGENTS 및 제품 코드는 수정하지 않았다. nested subagent를 사용하지 않았다.
- 실제 모델 근거: 현재 `orca orchestration worker-show --dispatch ctx_30c53b3bb5e6 --json`의 `launch.requested`와 `launch.effective`가 모두 `codex / gpt-6.1-sol / high`다. 복구 시도는 기존 382행 초안을 재대조하며, 조정자의 지시에 따라 추가 웹 조사 없이 필수 누락·오류만 이 파일에서 수정한다.

### 범위 잠금

| 범위 | 이 설계의 결과 |
|---|---|
| S1 | Implementation T1에서 D-09 충돌 문구만 최소 수정; 문서 권위는 이 설계와 Planning에 기록 |
| S2 | T0/T2: KMP/CMP, Android APK·host test, Intel iOS Simulator 앱·common test |
| S3 | T3: 유일한 외부 JSON Schema `sync-event` v1.0, 양 target golden; 나머지 두 모델은 합성 commonTest domain fixture |
| S4~S6 | T4: Clock·알람 계산·복용 상태·repository 원자 계약, revision/history/tombstone |
| S7 | T5: 명시적 in-memory graph의 Simulator 수직 흐름·접근성 |
| S8 | T2/T6: 암호화 SQL spike, native 키·백업 read-back·삭제·동일 contract suite |

서버/Firebase/UID 매핑/로그인/앱 잠금/실제 알림·권한/질병 수집/콘텐츠 출력·수집/TTS/실기기/참여자 배포/실제 데이터/실제 백업 복원/장기 migration·rotation/commit은 제외한다. `scheduled`는 계산된 예정 상태이며 OS 예약 성공의 증거가 아니다. 전체 MVP와 첫 달 실기기 목표를 완료했다고 표현하지 않는다.

## 2. Architecture: 최소 구조와 데이터 흐름

단일 `composeApp` KMP 모듈과 얇은 `iosApp` 진입점을 우선한다. Android application plugin을 같은 모듈에 둘 수 있는지는 G1에서 확인한다. 선택 plugin이 별도 앱 모듈을 요구하면 `androidApp`은 entrypoint/manifest/resources만 소유하고 공통 로직은 이동하지 않는다. 이를 T2의 경로 매핑표에 고정한다. domain/feature/storage별 Gradle 모듈, DI framework, 서버 abstraction, 미래 알림 adapter는 만들지 않는다.

| 경계 / 예정 패키지 | 입력 → 출력 | 책임·소비자 |
|---|---|---|
| `feature/medication/*Screen` | state + 사용자 event → 렌더링/event 전달 | Compose 공통 화면. Clock·계산·SQL 호출 없음 |
| `*ViewModel` | draft/event, AppClock, CareRepository → StateFlow UI state | 검증 요청·단일 command·commit 뒤 snapshot 반영. 플랫폼 타입 없음 |
| `domain/meal`, `domain/alarm`, `domain/medication` | 검증된 시간·상태 → immutable 값/검증 오류 | 날짜 계산과 상태 불변식. 저장·OS 호출 없음 |
| `core/time/AppClock` | 없음 → Instant | 현재 시각의 유일한 seam. 시스템 구현은 플랫폼 adapter, 고정 구현은 테스트 fixture |
| `contract/SyncEvent*` | JSON → 검증된 event / ContractError | wire 검증과 canonical fingerprint. schema가 외부 shape 기준 |
| `data/CareRepository`, `data/SyncEventStore` | 원자 command/합성 event → receipt/snapshot/명시 거부 | 같은 adapter/transaction 엔진의 두 production seam |
| `data/memory`, `data/local` | 동결 계약 → atomic state/영속 DB | memory는 copy-on-write+mutex, SQL은 실제 transaction |
| `platform/*`, `data/local/PlatformPersistence` | 플랫폼 컨텍스트 → key/driver/backup/Clock 결과 | expect/actual의 Android/iOS framework 경계 |
| `app/AppContainer` | 명시 graph mode → VM/repository | 담당자 소유 composition. 보안 실패 시 자동 memory 전환 금지 |

```text
MealTimeChanged / AlarmTimingChanged → VM draft (아직 저장 아님)
SaveSchedule → domain validate + dated calculation → CareRepository.saveSchedule(command)
  → transaction: expected generation/revision 검사 → meal/alarm/occurrence + history + receipts + outbox
  → commit → repository snapshot 발행 → VM이 snapshot에서 일정/성공 표시
AlarmOpened → VM 선택 화면만; repository mutation 없음
ResultSelected → CareRepository.recordResult(command) → 같은 원자 경로 → snapshot에서 선택 결과 표시
합성 applyRemote(event) → strict validation → 같은 engine의 apply → commit → snapshot (outbox echo 없음)
deleteAll(command) → 전체 purge + tombstone + deletion outbox + generation 증가 → commit → 빈 snapshot
```

UI에는 `CareRepository`와 `AppClock`만 주입한다. adapter에는 driver/key provider/backup excluder 등 실제 production 경계를 주입한다. 원자성 시험은 driver transaction/실제 write의 실패를 사용하며 성공을 강제하는 test-only API는 추가하지 않는다.

## 3. Contracts / State transitions: 외부 계약

### 3.1 유일 wire 계약 `sync-event` v1.0

T3가 `contracts/mvp-v1/sync-event.schema.json` 하나를 만든다(JSON Schema draft 2020-12). envelope의 **필수 키는 정확히** `schema_version,event_id,record_id,revision,operation,occurred_at,payload`다. 모든 객체 층에서 미정의 키 거부. 자유 map/blob/memo 없음. schema + golden이 외부 shape 기준이고 Kotlin 검증이 같은 제약을 구현하며 SQL은 저장 표현이다.

| 필드 | 동결 규칙 |
|---|---|
| schema_version | 문자열 `1.0`만. 알 수 없는 버전은 ContractError |
| event_id / record_id | UUID 표준 8-4-4-4-12 hex 문자열. schema format을 활성화하고 Kotlin에서도 검사. 예시의 `uuid` literal은 문서 예시이지 valid fixture 아님 |
| revision | JSON integer, 1..9007199254740991. 내부 Long, 연산 overflow는 거부. genesis=1 |
| operation | `upsert` 또는 `delete_tombstone` |
| occurred_at | offset/Z가 있는 RFC3339 실제 유효 날짜·시각; fractional second 0..9자리. zone 없는 local timestamp·잘못된 날짜 거부. Kotlin parse와 runner format 검사 일치 |
| payload | upsert면 아래 strict union. delete_tombstone이면 **JSON null만**, 삭제된 원문·type·reason 포함 금지 |

foundation upsert payload는 세 가지다. 데이터 문서의 전체 MVP enum에서 `disease_selection`과 `delivery_event`는 **알려진 후속 미지원 type**이며 v1.0 foundation decoder/schema가 거부한다. 전체 MVP enum을 삭제·재정의하지 않고 이 task의 지원 부분집합을 고정한다. 후속 확장은 별도 계약 검토가 필요하다. DeliveryEvent wire를 몰래 추가하지 않는다.

| type | 허용 필드와 조건(표에 없는 필드 금지) |
|---|---|
| `meal_time` | 필수 `type,meal_slot,local_time,time_zone`. slot=`breakfast/lunch/dinner`; time=`HH:mm` 24시간; zone=명시 IANA ID(UTC 포함). 식사 record 하나/slot |
| `alarm_setting` 상대형 | 필수 `type,alarm_type,meal_slot,offset_minutes,time_zone`; alarm_type=`before_meal/after_meal`; offset_minutes=양의 정수(위 안전 정수 범위); fixed local_time 금지 |
| `alarm_setting` 지정형 | 필수 `type,alarm_type,local_time,time_zone`; alarm_type=`fixed_time`; meal_slot/offset_minutes 금지 |
| `medication_result` | 필수 `type,scheduled_at,system_status`. scheduled_at은 occurred_at과 같은 timestamp 규칙. status=`scheduled/responded/no_response/notification_failed`. **responded만** 필수 `user_result=taken/skipped/unsure`; 나머지는 키 자체 부재, 명시 null도 거부 |

IANA zone의 의미 검증은 Kotlin `TimeZone.of`와 runner의 고정된 zone 목록 검사로 함께 수행한다. 목록은 T3에서 양 target 라이브러리가 처리 가능한 이름을 확인해 fixture와 고정한다. 금지 enum/shape 검사는 schema만으로 수행하며 의미 validator를 schema PASS로 혼동하지 않는다. 날짜 범위/간격 overflow는 command validation에서 거부하고 큰 간격을 임의 30분으로 바꾸지 않는다.

`medication_result` record는 한 예정 occurrence의 현재 상태다. alarm/meal 연결은 내부 domain metadata이며 wire에 새 필드를 추가하지 않는다. 시작 scheduled 상태도 이 type으로 표현하고 응답은 같은 record_id의 다음 revision으로 수정한다. 모든 내부 record에는 synthetic actor `developer_fixture`, 생성 시각과 수정 이력이 있다. 인증·실사용자 UID·Google 정보는 넣지 않는다. envelope에 승인되지 않은 actor 필드를 추가하지 않는다.

### 3.2 strict decode, fixture 및 동등성

- 공통 codec: unknown key ignore/coerce/default enum 금지. decode → shape/meaning/invariant 검사 → validated event. typed 직접 생성도 검증 factory를 통과한다. invalid input은 저장 호출 전 전체 거부한다. 중복 JSON key는 전처리에서 거부한다.
- valid round-trip은 JSON 구조 비교(객체 key 순서/공백 제외)다. 선택 필드 부재와 null은 구별한다. wire timestamp 원문은 encode 때 보존하여 offset/fraction의 임의 정규화가 round-trip을 깨지 않게 한다.
- event body 동등성은 검증된 구조적 값이다. 공백/key 순서는 무시한다. UUID는 lowercase, timestamp는 UTC epoch seconds+nanos, integer는 십진 정수로 canonicalization하고 모든 허용 key를 사전순, 배열은 순서 유지, UTF-8 compact JSON으로 만든 뒤 SHA-256 fingerprint를 저장한다. 비교 대상은 event_id 제외한 envelope 전체이며 schema_version·record_id·revision·operation·occurred_at·payload의 의미값 변경은 충돌이다. nonce나 직렬화 공백으로 달라지지 않는다. canonical golden을 양 target에서 검사한다.
- receipt는 event_id + fingerprint + record_id/revision만 보유하고 raw payload를 복제하지 않는다. fingerprint도 가명 기술정보이며 익명으로 부르지 않는다. 실패 event를 processed로 기록하지 않는다.
- valid fixtures: 세 type의 모든 분기, 4 status 및 3 result, delete null, offset/Z·fraction, UUID. invalid: 모든 unknown enum/key, responded missing/null, 비응답 각각 result present/null, 잘못된 type/operation/version/id/time/revision, 상대·지정 혼합, tombstone 원문, 후속 disease/delivery. valid/invalid가 schema runner와 Kotlin 양 target에서 동일해야 한다.
- golden은 `contracts/mvp-v1/fixtures/{valid,invalid}`를 유일 원본으로 한다. T2/T3 담당자가 빌드 때 commonTest용 Kotlin resource literal을 생성/동기화해 iOS에도 제공하고 원본 hash를 확인한다. JVM classloader만 쓰는 fixture loader는 금지한다.
- ContentItem/DeliveryEvent는 `commonTest/kotlin/carefull/fixtures/DomainFixtures.kt`의 **비직렬화 합성 값과 불변식 fixture만** 둔다. ContentItem은 source 기관/문서/버전 또는 개정일 누락 검사와 validation_only 표시; DeliveryEvent는 synthetic content ID/source module/variant/action/time/latency만. 실제 건강 문구·질병 표시명·network·UI·DB 연결과 외부 schema/Serializable wire 타입은 만들지 않는다.

### 3.3 적용 결과와 판정 우선순위

`ApplySyncResult = Applied | DuplicateEvent | ConflictEventBody | RejectedStaleRevision | RejectedRevisionGap | RejectedByTombstone | ContractError`. platform/storage failure는 별도 `PersistenceError`이며 거부와 구별한다. Applied/Duplicate만 성공 계열이고 Duplicate는 무변경이다.

transaction 안의 판정 순서는 다음과 같다.

1. strict validation 실패 → ContractError, mutation 0.
2. **upsert 대상 tombstone 존재 → RejectedByTombstone**, revision이 더 높거나 과거 성공 event와 같은 ID여도 복원 불가. record ID는 영구 종료한다. 새 입력에는 새 record ID를 사용한다.
3. receipt의 event_id 존재 → 같은 fingerprint면 DuplicateEvent, 다르면 ConflictEventBody. tombstone 자체 재전송은 여기서 멱등 처리된다.
4. tombstone 없는 record의 현재 revision N(없으면 0) → N+1만 Applied, ≤N은 Stale, ≥N+2는 Gap. type 변경·불변 occurrence identity 변경도 ContractError. occurred_at의 신선함으로 순서를 우회하지 않는다.
5. current/history/receipt와 필요한 local outbox를 함께 commit한다. 모든 거부·예외는 이력/outbox/receipt/current 변화 0.

삭제 fence revision T가 있는 record에 **다른** delete event가 오면 3의 ID 멱등·충돌 검사를 먼저 하고, 새 ID이면 revision ≤T는 RejectedStaleRevision, T+1은 RejectedByTombstone, ≥T+2는 RejectedRevisionGap으로 반환한다. 종료된 record에는 다음 유효 수정이 없으며 모든 재삭제 거부는 무변경이다. 로컬 delete 재시도는 원래 command ID/receipt로 성공 확인한다. 최초 delete 대상은 로컬로 알려진 record만(전체 삭제 contract); 임의 미존재 record 생성은 합성 apply에서 revision 1 tombstone으로 종료 fence만 만들 수 있다.

## 4. 공통 시간·도메인·repository 계약

### 4.1 시간 계산

`AppClock.now(): Instant`를 주입한다. system clock은 androidMain/iosMain adapter 밖에서 직접 읽지 않는다. VM이 now를 한 번 읽어 command의 시각과 오늘 조회 기준으로 전달한다. `TimeZone.currentSystemDefault`는 domain에서 쓰지 않으며 모든 schedule에 explicit zone을 저장한다.

`calculateOccurrence(setting, meals, mealDate, zone)`는 **지정 식사 날짜**의 immutable occurrence를 반환한다. 상대형은 mealDate+LocalTime을 zone의 Instant로 변환한 뒤 Duration을 더하거나 뺀다. fixed는 같은 날짜의 지정 LocalTime을 해당 zone으로 변환한다. 출력은 scheduledAt(Instant)과 조회용 zone이며 local date도 assert한다. AC-04의 2026-10-07 08:00 Seoul 식전 30분은 현지 07:30 = **2026-10-06T22:30Z**다. 자정 사례는 2026-10-07 00:10−30분 → 2026-10-06 23:40, 식후 23:50+30분 → 다음날 00:20. 초안의 afterExclusive보다 과거인 값을 next라고 반환하는 예시는 채택하지 않는다.

필요한 next 선택은 계산과 분리하여 `nextOccurrence(afterExclusive,...)`가 candidate Instant **> afterExclusive**만 고른다. 오늘 목록은 해당 zone의 오늘 시작 ≤ scheduledAt < 다음날 시작으로 필터하며 식사 날짜와 알람 날짜를 혼동하지 않는다. 순수 계산은 기기 시각/입력 변경/DB 조회가 없다. DST gap/overlap은 선택 datetime API의 문서화된 변환 규칙을 T4 fixture로 고정한다. Seoul AC를 바꾸지 않으며 여행·기존 기록 zone 재해석은 추가하지 않는다.

기본 30분은 draft 제안값이며 사용자 확인 후에만 저장된다. 미입력 meal은 상대 alarm validation error다. fixed는 meal 없이 가능하다. 수정 시 이미 응답된 또는 지난 occurrence의 scheduledAt/결과/이력은 유지하고 미래 미응답 occurrence만 새 meal/alarm revision에 맞춰 원자 재계산한다. 반복 알림 예약이나 무한 미래 occurrence 미리 생성은 없다. 이번 flow는 선택한 날짜의 일정만 materialize하며 오늘 조회/결과용 identity는 alarm record ID + mealDate + zone으로 내부 연결한다.

### 4.2 상태와 UI

| event / 입력 | 저장된 상태 변화 | UI 결과 |
|---|---|---|
| AlarmOpened | 없음; scheduled/null·revision·outbox 유지 | 해당 occurrence 선택 화면 |
| ResultSelected taken/skipped/unsure | responded + 선택값, 다음 revision, 이전값 history | commit 뒤 repository에서 다시 읽어 표시 |
| 응답 수정 | 같은 record, 다음 revision, history 유지 | 최신 snapshot 표시 |
| no_response / notification_failed 합성 event | result 키 없음/domain null | 시스템 사실만 표현. 실제 timeout/알림 adapter 없음 |
| invalid 조합 / missing meal | mutation 없음 | 검증 메시지, draft 유지 |
| transaction 오류 | snapshot 변화 없음 | 오류·재시도, 성공 메시지 없음 |

VM state에는 draft, snapshot, 선택 ID, `isSaving`, validation/error, confirmation을 분리한다. 빈 draft/오늘 일정 없음은 안내, 로딩은 표시, 저장 중 해당 action은 비활성화한다. offline에서는 같은 로컬 흐름이고 네트워크 성공 문구를 만들지 않는다. 식사 입력은 draft, SaveSchedule이 3개 식사·설정·발생 예정 건의 하나의 성공 단위다. 결과는 optimistic success로 바꾸지 않는다.

### 4.3 동결 seam과 원자 action

```text
CareRepository
  observeSnapshot(): Flow<CareSnapshot>  // generation 포함, commit 후만 발행
  saveSchedule(SaveScheduleCommand): MutationReceipt
  recordResult(RecordResultCommand): MutationReceipt
  deleteAll(DeleteAllCommand): DeletionReceipt
SyncEventStore
  pending(limit): List<ValidatedSyncEvent>
  applyRemote(ValidatedSyncEvent): ApplySyncResult  // 합성 로컬 입력; transport 없음
```

두 interface는 **같은 adapter**가 구현한다. UI에 `enqueue`, 개별 saveMeal/saveAlarm/saveOccurrence, 서버 acknowledge는 노출하지 않는다. local mutation이 검증→expected generation/revision 확인→domain+history→outbox+receipt를 원자 처리한다. applyRemote는 outbox에 echo하지 않는다. pending은 read-only이며 ack가 없으므로 서버 완료를 주장하지 않는다.

Command는 operation ID, 고정 event ID 목록·occurredAt·actor, expected snapshot generation, 변경 대상 expected revision을 가진다. 생성 시 한 번 배정하고 오류 뒤 같은 action retry에는 **동일 command**를 재사용한다. 사용자가 draft를 바꾸면 새 command다. adapter는 operation ID와 canonical command fingerprint의 receipt를 transaction에 보관하여 동일 retry는 동일 receipt, 다른 body는 conflict를 반환한다. VM isSaving과 별개로 엔진 mutex/SQL transaction 최신값 검사로 경쟁을 막는다.

memory는 transaction 시작 state의 copy에서 모든 write를 수행한 뒤 한번 교체한다. SQL은 동일 transaction에 모든 row를 기록한다. commit 전 취소/실패는 전부 rollback, commit 뒤 취소는 저장을 되돌렸다고 말하지 않고 원래 command receipt/snapshot을 재조회한다. 오류 메시지는 payload/키/SQL 원문을 포함하지 않는다.

## 5. Failure handling / Data lifecycle: 삭제·저장

SQL schema v1은 `record_current`, `record_history`, `event_receipt`, `command_receipt`, `outbox`, `tombstone`, `store_meta(generation,schema_version)` 및 typed meal/alarm/occurrence projection을 하나의 암호화 DB에 둔다. 민감 payload는 승인 type의 typed column만 사용한다. raw JSON dump나 자유 text 저장은 없다. history는 actor·생성/변경 시각·revision과 당시 승인 필드를 보존한다. local 관계와 projection은 wire 새 계약이 아니다. index는 record_id/revision, event_id, outbox 순서에 필요한 것만 둔다.

전체 삭제는 **한 transaction**에서 다음을 수행한다.

1. 저장/합성 apply와 직렬화하고 모든 live record 및 revision을 읽는다.
2. 각 record N+1 tombstone과 delete null event/outbox를 생성한다.
3. meal/alarm/occurrence/result current·projection·history 건강 payload, 과거 pending upsert, 관련 raw 캐시를 제거한다. event/command receipt의 payload 복제는 원래부터 없고 기존 command receipt는 제거한다.
4. 최소 fence(record ID, 마지막 revision, 삭제 시각), delete outbox, event fingerprint receipt, 이번 삭제 command의 최소 receipt만 유지한다. 이전 삭제 fence는 계속 유지한다. generation을 증가시킨다.
5. commit 후만 빈 snapshot을 발행하고 VM draft·selection·메시지 캐시를 지운다. 재시작 후도 빈 조회와 fence가 유지된다.

tombstone/outbox/domain/history 제거 중 **어느 단계라도 실패하면 모두 rollback**한다. 삭제 전에 만들어 둔 save command는 generation mismatch로 거부한다. 삭제 후 명시적으로 새 draft를 만든 action은 새 generation·새 record ID를 써야 한다. 동일 삭제 command retry는 command receipt를 generation 검사 전에 확인해 멱등 성공한다. 이것이 UI 버튼 비활성화만으로 해결되지 않는 경쟁 경계다.

일반 수정의 history 보존(AC-10)은 전체 삭제 뒤 건강 원문을 남기는 근거가 아니다. 로컬 삭제는 logical purge/fence이며 flash storage forensic erasure를 증명하지 않는다. tombstone/ID/fingerprint는 기술 잔존 가명정보다. 서버 없는 단계에서는 로컬 계약만 증명한다. 서버 ack 이후 purge/보존기간/key 제거 정책은 정하지 않는다. **전체 삭제 때 key를 제거하지 않는다**(재시작 fence 읽기 필요). key-loss는 별도의 일회성 security fixture에서만 시험한다.

최초 DB schema v1과 unsupported schema 오류를 기록한다. 오래된/더 높은 버전을 만나면 기존 DB 유지+명시 오류이며 파괴적 recreate/migration-on-error 금지. 장기 migration·rotation 검증은 N/A지만 최초 schema·fixture version과 실패 경로는 T6에 포함한다.

## 6. 플랫폼 암호화·키·백업 lifecycle

`PlatformPersistence`는 secure key provider, encrypted driver factory, backup excluder를 조합하고 `Ready(repository)` 또는 명시 `KeyMissing/KeyAccessFailed/UnwrapFailed/CipherUnavailable/DatabaseReadFailed/BackupExclusionFailed/UnsupportedSchema`를 반환한다. open handle 성공만으로 Ready를 반환하지 않는다.

| 상태 | 정책 |
|---|---|
| DB 없음, key 없음 | secure random 32-byte DB secret 생성→플랫폼 보관→암호화 DB 생성→cipher/row/backup 확인 |
| DB 없음, 유효 key 존재 | 기존 key 재사용; crash 후 최초 초기화 retry 가능 |
| DB 있음, key 존재 | 복원/재사용→cipher 확인→실제 schema·row 읽기→backup 속성 확인 |
| DB 있음, key 없음/손상/접근 불가 | 기존 DB 보존, 실패. 새 key/빈 DB 생성 금지 |
| key envelope만 있고 wrapping alias 없음 | DB 유무와 무관하게 fail-closed; 자동 덮어쓰기 금지 |
| cipher 불명/잘못된 key/query 실패/backup 확인 실패 | 실패. 평문 driver·메모리 성공 fallback 없음 |

- **Android:** Keystore의 추출 불가 AES wrapping key와 무작위 SQLCipher DB secret은 다르다. `encoded`로 Keystore key를 꺼내 DB에 주지 않는다. AES-GCM(version, nonce, ciphertext, tag; alias/context를 AAD)로 DB secret을 감싼 envelope를 app-private `noBackupFilesDir/carefull/key/db-key.envelope`에 원자 저장한다. raw secret은 필요한 최소 시간 메모리에만 있고 코드/평문 파일/로그에 없다. 실제 Keystore generation/reuse/alias loss/unwrap tamper는 Emulator instrumentation에서 시험한다. hardware backing/StrongBox/생체 인증을 보장하지 않는다. [Keystore 공식 근거](https://developer.android.com/privacy-and-security/keystore).
- **iOS:** secure random DB secret을 Keychain generic password에 저장한다. `kSecAttrAccessibleWhenUnlockedThisDeviceOnly`, `kSecAttrSynchronizable=false`, 안정된 service/account를 사용한다. 기존 항목의 값과 attrs를 함께 조회하며 duplicate/OS 오류를 삼키지 않는다. 현재 foreground Simulator 범위에서 background/passcode-only 정책을 추가하지 않는다. 실제 attrs read-back은 G3/G4다. 근거와 SDK header 확인은 [플랫폼 검토 F10](platform-security-review.md)에 기록되어 있다.
- **DB driver:** SQLDelight 공통 typed SQL + SQLCipher 후보. G2에서 양 플랫폼 앱과 test binary의 실제 SQLCipher linkage 및 x86_64 slice를 확인한다. `cipher_version` nonempty, key 적용 후 실제 schema/query/marker row read가 필요하다. wrong key는 실제 읽기 실패로 판단한다. [SQLCipher API](https://www.zetetic.net/sqlcipher/sqlcipher-api/).
- **파일:** Android는 dedicated app-private DB `databases/carefull/carefull.db`, iOS는 `Application Support/CarefullStore/carefull.db`. DB/WAL/SHM/journal/임시 생성 파일과 envelope를 목록화한다. temporary storage는 메모리만 쓰도록 선택 binary 설정을 확인하고 파일 temp가 생기면 제외/marker 검사를 함께 적용한다. raw marker 검사는 파일·sidecar·envelope·진단 로그 전체를 검사하되 marker 부재 하나로 암호화를 판정하지 않는다. [SQLCipher 설계](https://www.zetetic.net/sqlcipher/design/).
- **Android backup:** legacy `fullBackupContent`와 12+ `dataExtractionRules`를 manifest에 모두 연결한다. DB path는 database domain, key path는 실제 no-backup 위치임을 대조한다. key를 다른 app files에 복제하면 legacy/cloud/D2D 모든 mode에서 그 실제 path도 제외한다. dedicated DB 디렉터리는 legacy 및 cloud-backup/device-transfer 양쪽 exclude. allowBackup만으로 보장하지 않는다. merged manifest·패키지 APK 리소스를 확인한다. [Auto Backup 공식 근거](https://developer.android.com/identity/data/autobackup).
- **iOS backup:** 생성 전 directory, 생성 후 DB 및 모든 생성 sidecar에 `isExcludedFromBackup=true` 설정하고 각 값 read-back. reopen/replace/recreate 뒤도 재적용·재확인한다. nil/error/false는 실패다. Keychain attrs는 별도 검사한다.

그래프 선택은 `InMemoryDemo` 또는 `EncryptedSpike`를 개발 composition에서 명시한다. 보안 실패를 InMemoryDemo 성공으로 전환하지 않는다. default Simulator 수직 흐름은 합성 in-memory이며 저장소 spike는 같은 interface의 독립 테스트 graph다. 이 작업의 검증은 설정·read-back·Simulator/Emulator까지이고 실제 iCloud/iTunes/Android backup restore, 장치 잠금, 물리적 key 보호, 실기기는 NOT_RUN이다.

## 7. Dependencies / 선행 gate

각 dependency는 현재 소비자가 있다: CMP(공통 화면), coroutines(상태/직렬화), datetime(날짜/zone), serialization(sync codec), kotlin-test(공통 suite), SQLDelight(typed SQL), SQLCipher(암호화). JSON runner는 Python `jsonschema` 2020-12 + format checker를 후보로 하고 validator/format 보조 package 버전을 고정한다. Gradle wrapper/catalog와 Python 실행환경은 T2/T3에서 재현 가능하게 기록한다. 유료 artifact 구매·계정 가입은 하지 않는다. library/license 확인은 G2 종료 조건이다.

확인된 환경은 플랫폼 보고서의 읽기 probe: Intel x86_64/MacBookPro16,1, JDK 21.0.12.1, Xcode 26.5, Simulator runtimes, SDK 34·35, Gradle 8.14.5, AVD `Medium_Phone_API_36`다. 설치 사실과 호환성을 구별한다. 이 lead는 제품 build/probe를 실행하지 않았다.

| Gate | 상태 | 작업과 종료 조건 | 실패시 |
|---|---|---|---|
| G0 환경 | UNKNOWN(읽기 환경 근거 있음) | T0: host arch/JDK/Xcode/SDK/Simulator/AVD·path 재확인, 후보 baseline/파일 hash 기록 | 환경 누락을 제품 assertion 실패와 구분, 조정자 보고 |
| G1 Intel scaffold | **UNKNOWN / 선행 필수** | T2: Kotlin/CMP/Compiler/AGP/wrapper 후보 고정→resolve→Android common host tests 수>0/APK→iosX64 commonTest 수>0→Intel framework→Xcode Simulator 앱 build/run | ARM cross-compile·SKIPPED·NO-SOURCE로 대체 금지. T5/T6 확대 중단 |
| G2 native cipher | **UNKNOWN / G1 다음 선행 필수** | T2: Android native lib/iOS x86_64 slice, SQLDelight 연결/license/source provenance, 앱·test binary에서 cipher_version+실제 row read smoke | 평문 SQLite가 key pragma를 무시하면 실패. 후보 변경 후 G1/G2 재실행 |
| G3 key/encryption | UNKNOWN | T6: 생성/재사용/reopen/wrong·missing key/unwrap failure/key API failure/raw marker tests | DB 보존+명시 실패, AC-12 미충족 |
| G4 backup | UNKNOWN | T6/T7: iOS 파일/dir/Keychain attrs read-back, Android 두 rule·실제 path·APK 검증 | 성공 표시 금지, AC-13 미충족 |
| G5 UI/accessibility | UNKNOWN | T5/T7: 실제 Simulator flow/실패/최대 글자·touch frame·native semantics | unit만으로 UI PASS 금지 |

최신 버전을 자동 선택하지 않는다. [CMP 1.11.1 target 변경](https://kotlinlang.org/docs/multiplatform/whats-new-compose-111.html#changes-to-ios-target-support)은 iosX64 제거를 명시한다. 따라서 과거 Intel 지원 후보의 전체 dependency 조합이 필요하지만 **특정 구버전 조합이 Xcode 26.5와 호환된다는 확정값은 없다**. [KMP compatibility 표](https://kotlinlang.org/docs/multiplatform/multiplatform-compatibility-guide.html)와 [CMP versioning](https://kotlinlang.org/docs/multiplatform/compose-compatibility-and-versioning.html)을 후보 선정 근거로 쓰고 실제 build로 확정한다. wrapper embedded Kotlin을 앱 KGP 버전으로 해석하지 않는다.

G1/G2 실패가 반복되어 Intel 조합을 찾지 못하면 실패 명령/log/후보 표와 함께 조정자에게 NEEDS_CONTEXT를 반환한다. 정확한 질문: **“Intel 호스트에서 승인된 Simulator 범위를 충족하는 조합을 찾지 못했습니다; ARM 호스트 사용을 승인하시겠습니까, 아니면 foundation 범위를 별도 Planning에서 조정하시겠습니까?”** 영향: AC-01·08·12·13 실행 불가. host 전환/범위 축소/보안 우회는 자동 결정하지 않는다. 현재는 실행 전 UNKNOWN이므로 이 질문을 사용자 미결정 blocker로 새로 만들지 않는다.

## 8. Implementation tasks / 파일 소유권과 병합 순서

Implementation 담당자는 **Claude Sonnet 5.5**다. 조정자가 기존 Claude 구독 인증 및 requested/effective 모델 일치를 확인하고 dispatch한다. 이 문서는 실행을 대신 시작하지 않는다. 담당자 단독을 기본으로 하며 필요시 AGENTS의 조건부 두 역할만 Orca로 배정한다. UI 디자인 새 작업은 하지 않고 승인 flow의 최소 화면을 만든다.

소유자: **L**=Implementation 담당자(통합 책임), **D**=조건부 도메인·계약 작업자, **A**=조건부 adapter·UI 작업자. 실제 worker 미배정이면 L이 해당 소유권을 가진다. 병렬 wave에서는 L의 T6 storage와 A의 T5 UI가 분리되고 D는 계약 변경 대기/검토만 한다. 최대 두 조건부 역할, nested 금지, 동일 파일 동시 수정 금지.

| Task / 선행 | 고정 소유권·예정 경로 | 완료 조건·검증 |
|---|---|---|
| T0 시작 기준 / 없음 | L: `harness/03-implementation/carefull-app-foundation-2026-10-07/` 작업 기록 | status/HEAD·기존 파일 hash·소유권/모델·G0·명령 evidence 위치 기록. commit 없음 |
| T1 S1 / T0 | L: `product/MVP-요구사항.md`, `research/데이터-모델-RAG-실험-구현-순서.md`, `product/고혈압-당뇨병-케어-흐름.md`의 **D-09 충돌 부분만** | responded enum/설명, MVP §1·§11-10 Android 빌드+자동 테스트, 케어 흐름 비규범·후속 표시. 일정·윤리·제품 내용 확대 금지. 전후 diff 수동 확인(AC-14) |
| T2 scaffold·G1/G2 / T0 | L: root Gradle/wrapper/catalog/properties/gitignore, `composeApp/build.gradle.kts`, Android/iOS entrypoint·manifest, `iosApp/**`, `scripts/verify-local.sh`, `docs/build-toolchain.md`, 최소 cipher smoke | G1/G2 실제 증거. task/scheme/target·license·dependency version·source set 매핑 고정. 실패시 T5/T6 확대 중단 |
| T3 wire / T0, T2 fixture 전달 설정 협의 | D: `contracts/mvp-v1/**`, `scripts/verify-contracts.py`, runner requirements, common `contract/**`, commonTest `contract/**`,`fixtures/**` | schema/golden/Kotlin·canonical tests 양 target, 유일 schema, non-wire Content/Delivery fixture. §3 동결 |
| T4 domain/seam / T1, T2 G1, T3 | D: common `core/time/**`,`domain/**`,`data/CareRepository.kt`,`data/SyncEventStore.kt`, command/result/snapshot 타입, commonTest `domain/**`,`data/*Contract*` | Clock·날짜·state·원자 command·revision·delete/generation failure suite. interface 양 target compile. L이 파일 hash/계약/fixture/test matrix 검토 후 **FREEZE** 기록 |
| T5 memory/UI / T4 FREEZE, G1/G2 | A: common `data/memory/**`,`feature/medication/**`, commonTest `data/memory/**`,`feature/medication/**` | memory가 공유 contract 통과, VM success/error, Simulator in-memory flow·터치/큰 글자·semantics. 공통 계약/Gradle/entrypoint 직접 변경 금지 |
| T6 SQL/security / T4 FREEZE, G1/G2 | L: common `data/local/**`, `commonMain/sqldelight/carefull/db/**`, androidMain/iosMain `carefull/platform/**`, Android backup XML, native/instrumented security test·local contract binding | SQL 같은 suite, reopen/삭제/중간 write rollback, G3/G4. T5와 파일 공유 없음 |
| T7 통합 / T5,T6 | L: common `app/App.kt`,`app/AppContainer.kt`, 공통 AppIntegrationTest, platform entrypoint·manifest·iosApp XCTest/shared scheme, verify scripts·toolchain/evidence 기록 | composition 분리, 모든 §9 명령·native security·Simulator UI. 코드 후보/hash 고정해 Review 인계 |

플랫폼 clock actual은 L이 T2에서 준비하고 D의 T4 타입 확정 뒤 연결한다. adapter가 필요한 expect/actual 선언은 T4 전에 L/D가 경계를 합의해 공통 `PlatformPersistence`의 platform-neutral factory signature로 동결한다. G2 smoke 구현은 T6 production driver로 합치며 두 구현을 병행 유지하지 않는다.

**병합 순서:** T0 → T1 + T2/T3(서로 다른 파일, L의 공용 build 설정은 순차) → T4 → L의 FREEZE → T5/T6 병렬 가능 → T7 → Code Review(GPT-5.6 Sol, 읽기 전용) → Basic QA(Claude Opus 5.5). 공유 계약 변경이 필요하면 작업자는 파일을 수정하지 않고 L에 반환한다. L이 영향·AC·fixture를 확인해 D 소유권을 다시 열고, 계약 재검증/재동결 후 소비자 작업을 재개한다.

T3 fixture build wiring, T6 dependency/manifest 연결, T5 Simulator harness 연결은 **L만** 공용 파일에 반영한다. `commonTest/**` 같은 넓은 경로를 두 작업자에게 통째로 소유시키지 않는다. optional androidApp 경로는 T2에서 위 동일 소유자 규칙으로 매핑한다. task마다 시작/종료 file list·diff(미추적 파일 포함)·검증 command/log/hash를 기록한다. Review/QA 이후 변경은 새 후보로 관련 Review부터 되돌린다.

## 9. Test matrix / 명령과 실패 경계

아래 명령은 **예정 실행**이며 테스트 PASS가 아니다. T2가 `./gradlew tasks --all`, `xcodebuild -list`로 실제 이름을 확인한다. 표준 단일 모듈 후보의 구체 명령은 다음과 같고 plugin/module이 다르면 동일 검증을 수행하는 실제 task로 verify script와 evidence를 함께 바꾼다. 존재하지 않는 task를 임의 PASS 처리하지 않는다.

```sh
./gradlew --no-daemon tasks --all
xcodebuild -list -project iosApp/iosApp.xcodeproj
python3 scripts/verify-contracts.py
./gradlew --no-daemon :composeApp:testDebugUnitTest
./gradlew --no-daemon :composeApp:iosX64Test
./gradlew --no-daemon :composeApp:assembleDebug
./gradlew --no-daemon :composeApp:linkDebugFrameworkIosX64
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -destination 'platform=iOS Simulator,id=524954FC-70DF-4957-82FB-4C1375C7591F' -derivedDataPath build/ios-derived CODE_SIGNING_ALLOWED=NO build
./gradlew --no-daemon :composeApp:connectedDebugAndroidTest
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -destination 'platform=iOS Simulator,id=524954FC-70DF-4957-82FB-4C1375C7591F' -derivedDataPath build/ios-derived CODE_SIGNING_ALLOWED=NO test
./gradlew --no-daemon :composeApp:processDebugManifest
/Users/user/Library/Android/sdk/build-tools/35.0.1/aapt2 dump xmltree --file AndroidManifest.xml composeApp/build/outputs/apk/debug/composeApp-debug.apk
./scripts/verify-local.sh
```

Simulator UDID는 환경 예시이며 T0에서 available runtime으로 확인·고정한다. AVD 부팅/adb 연결은 instrumentation 선행 조건이다. commonTest는 Android host와 실제 iosX64 test에서 실행한다. SQL contract/security는 Android Emulator와 iOS native suite(앱 환경이 필요하면 XCTest app harness)에서 **실제 driver와 플랫폼 key**로 실행한다. JVM SQLite/fake Keychain 결과는 native cipher PASS가 아니다.

verify-local은 G0 → schema runner → 두 target 공통 suite → APK/framework/Xcode build → native contract/security/backup → Simulator flow 검증의 명령 결과를 수집한다. shell pipefail/명시 exit 검사로 실패를 전파하고 test count 0, skipped/no-source, invalid fixture를 실수로 통과한 runner를 실패 처리한다. 수동 접근성 관찰은 후보에 연결된 QA evidence로 보완하며 자동 완료와 구분한다.

| AC | task / suite·명령 | platform·관찰 / 실패 경계 | 실행 상태 |
|---|---|---|---|
| AC-01 | T2,T7; `./scripts/verify-local.sh`, host test·iosX64Test·assembleDebug·Xcode build | 두 공통 target test count>0, APK/app artifact. 어느 실패든 nonzero; ARM framework만으로 Intel 앱 성공 금지 | APPROVED / UNVERIFIED |
| AC-02 | T3; `python3 scripts/verify-contracts.py` | valid 전부 accept, invalid 전부 reject. format/unknown 모든 층·result 조합·null·schema 개수 확인. Content/Delivery schema가 생기면 FAIL | APPROVED / UNVERIFIED |
| AC-03 | T3; 두 공통 명령의 `ContractFixtureTest` | 동일 golden strict round-trip·canonical body, Content/Delivery 비-wire fixture. unknown/default/coerce 또는 target 차이면 FAIL | APPROVED / UNVERIFIED |
| AC-04 | T4; 두 공통 명령의 `AlarmCalculatorTest` | 08:00→07:30/08:30, fixed 동일·30분 제안/사용자 값. zone 명시, 결과 date/Instant 확인 | APPROVED / UNVERIFIED |
| AC-05 | T4; 같은 suite | 00:10−30분 전날 23:40 및 식후 다음날, 입력 immutable. 시간만 assert해 날짜를 놓치면 FAIL | APPROVED / UNVERIFIED |
| AC-06 | T4,T5; 고정 Clock unit + commonMain 시계 호출 검색/읽기 review | 기기 시각 변경 없이 동일 결과; adapter 밖 system now/implicit zone 호출이면 FAIL | APPROVED / UNVERIFIED |
| AC-07 | T4,T5; `MedicationResultTest`,`MedicationFlowViewModelTest` 두 target | open 전후 domain/revision/history/outbox 동일; 각 3 result만 responded. open에 mutation 또는 실패시 success면 FAIL | APPROVED / UNVERIFIED |
| AC-08 | T5,T7; Xcode Simulator build/test + 같은 후보 수동 native 관찰 | 식사 3개→식후 저장→오늘→결과가 repository snapshot에서 표시. default/최대 글자·작은 화면/keyboard·light/dark·48pt 실제 frame·label/role/선택값/focus. unit만으로 native UI PASS 금지 | APPROVED / UNVERIFIED |
| AC-09 | T4~T7; 공통 VM/memory suite + native SQL rollback suite·Simulator 오류 사례 | 첫 write 후 outbox/두 번째 write 실패·취소 주입, 부분 row 0/이전 snapshot 유지/성공 없음. meal missing 상대 alarm validation. 첫 write 전 throw만으로 원자성 PASS 금지 | APPROVED / UNVERIFIED |
| AC-10 | T4~T6; shared `CareRepositoryContract`,`SyncEventStoreContract` 양 adapter binding | same E/body Duplicate, E/different Conflict, N+2 Gap, ≤N Stale; N+1/history, 경쟁 두 N+1, SQL reopen receipt. reject state 0, fingerprint key 순서 같음. 두 adapter 결과 차이면 FAIL | APPROVED / UNVERIFIED |
| AC-11 | T4,T6,T7; shared delete contract + native SQL close/reopen integration | snapshot/history/old outbox health 없음; delayed upsert(any revision) Tombstone. tombstone→outbox→purge 각 중간 실패 rollback. generation stale save 거부, 삭제 retry duplicate, 다른 delete ID의 T/T+1/T+2 거부 무변경. 키 자동 제거/빈 DB recreate로 통과 금지 | APPROVED / UNVERIFIED |
| AC-12 | T2,T6; G2/G3, connected instrumentation + iOS native/XCTest `PersistenceSecurityTest` | 실제 cipher/version/row, same-key reopen, wrong/missing key/unwrap fail, DB·sidecar/temp/envelope/log raw marker·raw key 미발견. handle만 성공·fake·평문 fallback이면 FAIL | APPROVED / UNVERIFIED |
| AC-13 | T6,T7; G4, native iOS attrs suite + merged manifest/APK dump | DB/dir/sidecar exclude read-back true, Keychain ThisDeviceOnly·sync false; Android legacy/cloud/D2D 규칙/path. nil/error/default true 금지. 실제 restore NOT_RUN | APPROVED / UNVERIFIED |
| AC-14 | T0~T7; status/HEAD·task diff/file hashes, 금지 검색+수동 타입/schema/SQL/log/UI review | 기존 modified/deleted/untracked 보존, D-09 최소 문구만 변경, commit 없음, 자유 blob·금지 필드 없음. rg 0건만으로 의미 검증 대체 금지 | APPROVED / UNVERIFIED |

보조 명령: `rg -n 'Clock\.System|System\.currentTimeMillis|NSDate\(|TimeZone\.currentSystemDefault' composeApp/src/commonMain`, `rg -n 'drug_name|medication_name|dose|dosage|prescription|blood_pressure|blood_glucose|OCR|raw_audio|google_email|profile_photo' composeApp contracts`, `git diff --check`, `git status --short`, `git rev-parse HEAD`. 영어/한국어 동의어와 중립 필드명도 수동 확인한다. 허용된 medication_result 또는 문서 금지 예시는 false positive로 분류하고 실제 수집 필드와 구별한다.

실패 주입은 transaction의 첫 실제 row 이후 다음 write/commit 전 취소, SQL constraint/driver 오류, key provider 접근 실패, backup setter/read-back 실패에 배치한다. 실패한 후보와 이후 수정 후보의 PASS를 섞지 않는다. 합성 snapshot/marker/screenshots만 저장하며 로그는 error code·stage·revision 등 필요한 기술값만, payload/키/SQL parameter 원문 없음.

## 10. Review items: 최종 판정

`OK`는 이 설계의 해결, `CHANGE`는 기존 초안에 대한 변경을 구현 task로 배정함, `UNKNOWN`은 명시 gate의 실행 증거 대기, `N/A`는 범위 제외다. CHANGE가 미결정 계약을 뜻하지 않으며 각 연결 task가 구현해야 한다.

| review-sections 항목 | 결과 | 근거·task·gate / N/A 이유 |
|---|---|---|
| 1-1 AC/범위 | OK | S1~S8/14 AC, §1·9; 후속 MVP 제외 |
| 1-2 최소 모듈/의존성 | OK | §2·7; 단일 공통 모듈, 필요시 얇은 앱 entrypoint만 |
| 1-3 화면/계산/시간/저장 | OK | §2·4 흐름 |
| 1-4 commonMain platform type | OK | interfaces platform-neutral, T4/T7 import review |
| 1-5 플랫폼 API만 adapter | OK | Clock/key/driver/backup만; auth/notification/TTS 미구현 |
| 1-6 production seam 테스트 | OK | transaction/driver/key/backup 주입, §9 |
| 2-1 transaction 순서 | CHANGE | 분리 save→saveSchedule 원자 command, §4.3/T4 |
| 2-2 사용자/시스템·open 분리 | OK | §4.2, AC-07 |
| 2-3 실패/취소/retry/중복 | CHANGE | operation ID·generation/revision·commit 이후 재조회, T4~T6 |
| 2-4 실제 오류/fail-closed | OK | §5~6; 무조건 recreate/fallback 금지 |
| 2-5 계약 기준 | OK | §3 schema/golden 외부, Kotlin 동일 검사, SQL 내부 |
| 2-6 unknown/invalid 전체 거부 | OK | strict codec/constructor/모든 key/null, T3 |
| 2-7 responded 충돌 | CHANGE | 승인 D-09, T1 문구/T3~4 불변식 |
| 3-1 Clock/date/timezone | OK | §4.1/T4 |
| 3-2 자정/식사 수정 이력 | OK | dated calculation, 미래 미응답 재계산, 응답/지난 것 유지 |
| 3-3 예약/도착/open/기록 | OK | scheduled는 계획, 실제 예약·도착 없음 |
| 3-4 권한/예약 실패 | N/A | 실제 알림·권한 제외; enum 존재가 구현 아님 |
| 3-5 rolling 상한/기간 | N/A | 후속 알림 task |
| 3-6 background 보장 | N/A | 예약/주기 worker 없음; 앱 오늘 조회만 Clock 사용 |
| 4-1 수집/저장/log/삭제 | OK | 합성 승인 type, §5~6/AC-14 |
| 4-2 event_id/record_id/revision | OK | §3.3 역할/receipt 동결 |
| 4-3 stale/next/gap | OK | 명시 결과·genesis1 |
| 4-4 tombstone 지연 복원 | OK | 삭제 ID 영구 종료, upsert 우선 거부 |
| 4-5 tombstone/outbox/delete 원자성 | CHANGE | history/old upsert purge까지 단일 tx, T6 |
| 4-6 local/ack/key 제거 분리 | OK | local fence용 key 유지, server ack 없음 |
| 4-7 서버 없는 로컬 증명 | OK | transport/echo/ack 미구현 |
| 4-8 migration/fixture | CHANGE | 첫 schema version·unsupported fail-closed/T3·6; 장기 migration N/A |
| 5-1 키 lifecycle | CHANGE | §6 wrapping vs DB secret·기존 DB missing key, G3 |
| 5-2 평문 fallback | OK | 금지; cipher 실행은 G2/G3 UNKNOWN |
| 5-3 플랫폼 개별 backup/key | CHANGE | 실제 경로/attrs/APK read-back, G4 |
| 5-4 설정/restore 구별 | OK | configuration/read-back 범위, 실제 restore NOT_RUN |
| 5-5 auth/잠금/background | N/A | 승인 제외, 보호된 참여자 앱 주장 없음 |
| 5-6 합성 fixture/증거 | OK | 실제 건강/Google 데이터 없음 |
| 5-7 새 외부 전송 | N/A | runtime network/analytics/model 없음 |
| 6-1 출처 registry 연결 | N/A | 실제 콘텐츠 수집·전달 없음, fixture만 |
| 6-2 validation_only 출력 gate | N/A | 콘텐츠 출력 경로 없음; fixture를 available로 승격 금지 |
| 6-3 질병 추정 | N/A | 질병 입력·저장 없음 |
| 6-4 원문·기능성 문구 | N/A | 실제 corpus 없음 |
| 6-5 모든 출력 표현 검사 | N/A | 콘텐츠/TTS 출력 제외 |
| 6-6 검색/출처 실패 보류 | N/A | 검색/전달 pipeline 없음 |
| 6-7 자유 질의 API | N/A | 모델/API 추가 금지 |
| 6-8 URL/version/수집 검증 | N/A | corpus 수집 제외 |
| 7-1 empty/loading/error/offline | OK | §4.2 draft/오류/retry/local; 권한 거부 N/A |
| 7-2 질병 skip/change/delete | N/A | 질병 UI 제외, 전체 삭제는 repository 계약 |
| 7-3 큰 글자/대비/touch/TTS | UNKNOWN | G5: scroll·sp·48dp 및 실제 iOS 48pt node/대비/semantics. TTS N/A |
| 7-4 고지/119 | N/A | 승인된 개발자 foundation 제외; 참여자 배포 gate 미해소 |
| 7-5 잠금화면 일반 문구 | N/A | 실제 알림 없음 |
| 8-1 AC와 실제 경계 | OK | §9; native security는 mock으로 대체 금지 |
| 8-2 두 adapter 같은 suite | OK | 공유 production interface/contract, SQL reopen까지 |
| 8-3 환경/제품 결함 | OK | G0→G1→G2 순, assertion/환경 구분 |
| 8-4 KMP/CMP/Xcode 조합 | UNKNOWN | G1/G2 공식 근거+실제 Intel build 필수 |
| 8-5 단계 플랫폼 증거 | OK | Simulator/Android build·자동 테스트, 실기기 NOT_RUN |
| 8-6 동일 후보/재검증 | CHANGE | task별 hash/diff·T7 고정·Review/QA 재진입 |
| 8-7 비용/부하 | N/A | runtime network 없음·소량 합성; 병목 근거 없는 부하 테스트 없음 |

## 11. Decisions / Remaining blockers / 인계

| 감사 권고 | 최종 처리 |
|---|---|
| C-01/A-01/A-02 schema·payload·null·genesis | §3 strict 세 payload+delete null·미지원 후속 type·canonical/round-trip 동결; T3 |
| C-02 결과/open·경쟁 | §4.2~3 원자 result+command retry·snapshot, T4/T5 |
| C-03/A-03 conflict·revision·tombstone 우선순위 | §3.3 명시 반환·영구 fence 동결, T4/T6 |
| C-04/A-04 tx seam | 단일 adapter의 saveSchedule/recordResult, remote echo 금지, T4~T6 |
| C-05/A-05 delete purge·key 유지 | §5 전체 history/old outbox purge·generation·키 보존, T6 |
| C-06/A-06 cipher/key failure | §6 lifecycle 동결; 실제 linkage/속성은 G2/G3 UNKNOWN |
| A-07/C-07 backup·금지/전송 | §6 실제 경로/read-back·§9 AC-14, G4 UNKNOWN, 신규 전송 없음 |
| 플랫폼 필수 Intel/CMP | G1/G2 선행 gate; iosX64 지원 확정 사실 금지 |
| 플랫폼 필수 Keystore/row read/native tests | §6 wrapping·query; Emulator/Simulator suite, G2~G4 |
| 플랫폼 필수 원자 schedule/필요 UX | §4.3 saveSchedule, §9 실제 native 접근성 G5 |

승인에서 벗어난 새 제품 범위/개인정보/외부 전송/배포 결정은 없다. 계약 세부 shape·API·wrapping 속성·파일 경로는 승인 S1~S8의 routine 설계 구체화다. 검토자의 설계 미확정 사항은 모두 위에 처리했으며 남은 위험은 Intel dependency/license/linkage, 실제 key/backup behavior, 선택 CMP accessibility bridge의 **실행 UNKNOWN**이다. 사용자 승인이 기술적 실패를 PASS로 바꾸지 않는다.

이전 초안의 검증 기록: 지정 입력과 두 검토 대조 및 공식 KMP/CMP·Keystore/backup·SQLCipher 근거 확인. 복구 시도에서 수행한 검증: 승인 Planning·두 감사·단계 지침과 기존 Architecture 재대조, 코드 부재/작업 트리/HEAD 확인, Orca version-matched guide/runtime/check 및 현재 requested/effective 모델 확인, 문서 출력/14 AC/전체 review 번호·상대 링크·whitespace/기존 파일 SHA-256 보존 검사. 추가 웹 조사와 제품 build/probe는 수행하지 않았다. 최소 수정은 현재 dispatch·검증 이력 갱신, T1 선행 명시, 재삭제 T+1 거부 분기와 해당 시험 연결이다.

미실행: 앱 build·schema/Kotlin runner·native SQL/key/backup probe·Simulator UI/Emulator instrumentation은 코드 없음으로 NOT_RUN. 실기기·서명·실제 backup restore·서버/ack·참여자 배포·실제 콘텐츠·장기 migration/rotation은 범위 밖 NOT_RUN. AC-01~AC-14는 APPROVED / UNVERIFIED이며 이 문서의 검증 계획 존재를 구현 완료로 보고하지 않는다.

후보: 이전 시도가 추가한 `architecture.md`만 복구 시도에서 최소 수정, 나머지 시작 작업 트리 보존, commit 없음. 문서-only 후보이며 구현 후보가 아니다. 다음 담당자는 **Implementation Claude Sonnet 5.5**이고 첫 작업은 T0/G0와 T2/G1/G2다. 조정자는 산출물과 worker_done을 함께 확인한 뒤 배정한다. 후속 Code Review GPT-5.6 Sol와 Basic QA Claude Opus 5.5는 최종 같은 코드 후보의 AC/필수 결함을 검증한다.

**최종 Status: READY_FOR_IMPLEMENTATION.**
