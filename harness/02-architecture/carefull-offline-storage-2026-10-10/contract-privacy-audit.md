# Architecture — 계약·개인정보 감사

작성일: 2026-10-11 · 역할: 계약·개인정보 감사자 · Orca task `task_d3932b7be03d` / dispatch `ctx_c5fd0510128b`  
상위 작업: `carefull-offline-storage-2026-10-10` · 재개 Architecture 담당: `ctx_f21397614319`  
단계 담당자가 계약·설계·테스트 전략을 최종 확정한다. 이 문서는 독립 조건부 검토 결과이며 구현 승인 또는 QA PASS가 아니다.

## 판정과 고정 입력

**감사 완료, 설계 인계 판정 `NEEDS_CHANGES`.** 공통 `CareEngine`·wire v1.0·typed column을 유지하고 두 플랫폼이 작은 공통 SQL codec을 소비하는 방향은 승인 범위와 맞는다. 아래 C-01~C-07의 실패 계약과 검증 방법을 최종 설계에 반영하면 계약 측 제품 결정 blocker는 없다. iOS 앱·XCTest SQLCipher 링크/실제 row read gate는 **UNKNOWN / 미검증**이며 담당자가 독립적으로 해결해야 한다. 이 감사에서는 빌드·기기 시험·공식 라이브러리 조사 또는 새 dependency 선택을 하지 않았다.

- Planning: `harness/01-planning/carefull-offline-storage-2026-10-10/scope.md`, `HOLD_SCOPE`, D-01~D-10, AC-01~15 `APPROVED · UNVERIFIED`.
- 원본 snapshot SHA-256: `dcbb6ad2a3efd4ba1329158a31ee0751b47f40770e688c0032b5bdd2f31c480f`. 이번 감사에서 archive 해시 일치, 이전 후보 manifest 129/129개 일치·불일치 0건을 읽기 전용으로 확인했다. HEAD만을 비교 기준으로 사용하지 않는다.
- `AGENTS.md`, `harness/02-architecture/SKILL.md`, `sections/review-sections.md`, MVP §6.8·7·8, 데이터 문서 §3.1~3.2, 연구윤리 문서 §3.1·5를 기준으로 읽었다. 범위 밖 서버·참여자 배포를 이 검토의 수용 조건으로 추가하지 않는다.
- 재개 기록: `harness/cycle_report/carefull-offline-storage-2026-10-10-pause.md`. 이전 중단은 사용자 요청에 따른 중단이며 제품 실패 판정이 아니다.
- 고정 설계 방향: dispatch 요청 및 담당자 메시지 `msg_3cb845ac0ff3`의 공통 engine/typed schema, 작은 공통 SQL driver+codec, 증분 row 쓰기, 삭제 시 payload 없는 receipt/fence/tombstone 보존, history/upsert/이전 command intent 제거, 새 DB와 기존 DB 구분, version/meta/full-state 검증, transport/ack 없음. **완성된 `design.md`를 검토한 것은 아니다.**
- 이 문서만 작성했다. 제품/소스/빌드 설정/기존 보고서 수정, commit, 다른 작업자 배정, 네트워크 전송, 테스트 실행은 하지 않았다. 소스 위치의 줄 번호는 위 baseline을 가리킨다.

근거 표기: **SOURCE**는 저장소의 실제 코드/계약, **INFERENCE**는 그 코드에서 도출한 실패 경로·후보 설계 제약, **UNKNOWN**은 공식 자료나 실행 probe가 필요한 항목이다. SOURCE 판정은 런타임 PASS를 뜻하지 않는다. 아래 SQLCipher 설정 효과·iOS 링크를 외부 공식 사실로 확정하지 않는다.

## 보존할 실제 계약

| 경계 | SOURCE 근거 | 유지 조건 |
|---|---|---|
| 화면→repository | `CareRepository.kt:11-19` | 한 사용자 호출이 한 원자 action. snapshot은 commit 후에만 공개. 저장 실패는 `PersistenceException`, 규칙 거부는 `MutationResult.Rejected`. |
| sync seam | `CareRepository.kt:32-35` | `pending(limit)` 읽기 전용, `applyRemote(event)` 로컬 합성 적용. ack/transport 구현 없음. 미래 ack는 별도 설계 지점이며 현재 pending을 제거하지 않는다. |
| 상태 소유 | `CareState.kt:32-42` | generation/current/history/event receipts/command receipts/outbox/fences가 하나의 논리 커밋이다. 키는 여기에 넣지 않는다. 앱 graph마다 단일 store/DB 소유자를 명시한다. 현재 mutex는 store 인스턴스별이므로 같은 DB에 여러 cached store를 동시에 만들지 않는다. |
| wire/검증 | `SyncEvent.kt:141-195`, `contracts/mvp-v1/sync-event.schema.json` | wire v1.0/fixture 불변. unknown enum/추가 필드/잘못된 payload 거부. revision은 1~9007199254740991. DB version과 wire version은 별개다. DB decode도 검증된 타입을 구성하며 default enum으로 바꾸지 않는다. |
| event identity | `CareEngine.kt:126-152`, `SyncEvent.kt:308-349` | 같은 event ID/정규 본문이면 duplicate, 다른 본문이면 conflict. fingerprint는 canonical body의 해시이며 raw JSON 해시로 대체하지 않는다. raw timestamp는 outbox에서 그대로 유지하되 fingerprint는 instant를 정규화한다. |
| revision | `CareEngine.kt:146-165` | current n에 대해 ≤n stale, n+1 적용, ≥n+2 gap. payload 종류 변경 거부. 원격 적용은 history/receipt/current를 갱신하지만 outbox에 echo하지 않는다. |
| 삭제 우선순위 | `CareEngine.kt:132-144` | fence가 있는 record의 **모든 upsert**는 revision과 receipt 조회 전에 `RejectedByTombstone`. 삭제 전 수용했던 upsert의 재전송도 삭제 뒤에는 이 결과다. tombstone 재전송은 receipt duplicate 판정 가능. fence의 새 tombstone은 ≤f stale, f+1 terminated, 더 크면 gap. 우선순위를 임의로 바꾸지 않는다. |
| 전체 삭제 | `CareEngine.kt:99-121` | current/history 전부 제거, 과거 command receipts 제거 후 이번 삭제 receipt만 남김, upsert outbox 제거, 이전 다른 record의 tombstone 유지+새 tombstone 추가, 기존 event receipts와 fences 보존. fence revision은 삭제 이벤트의 revision(current+1). 키와 DB를 삭제하지 않는다. |
| record별 원격 삭제 | `CareEngine.kt:154-164` | 해당 record의 current/history/outbox 제거, receipt와 fence 추가. unrelated history/outbox/command receipts는 그대로 유지. 전체 삭제와 혼동하지 않는다. |
| command retry | `CareEngine.kt:242-263`, `CareState.kt:49-55` | receipt 검사 후 generation 검사. operation ID와 본문 일치 시 같은 receipt, 다른 본문은 conflict. UUID는 결정적으로 파생된다. 동일 값 저장도 command receipt가 새로 추가될 수 있으므로 current/generation 변화 없음만으로 쓰기를 생략하면 안 된다. generation은 row 수가 아니라 완결 command 기준이다. |

## 구체적 변경·종료 조건

### C-01 — 기존 DB를 빈 새 DB로 초기화하지 않기 (`CHANGE`, AC-09·11)

**SOURCE:** `EncryptedPersistence.kt:31-56`은 존재 여부를 키 provider에 넘기지만 DB open은 `openOrCreateDatabase`, schema 결정에는 기존 파일 여부를 넘기지 않는다. `SqlCareStore.kt:98-113`은 user_version=0이고 테이블이 없으면 schema를 생성한다. **INFERENCE:** 키가 남은 0바이트 기존 파일 또는 인식 불가 빈 DB가 새 DB로 취급될 수 있다. 이번 감사에서는 실제 truncation probe를 실행하지 않았다.

최소 변경: open 이전에 `new/existing`을 고정하고, **기존 파일은 절대 schema create 경로로 보내지 않는다**. 기존 0바이트·version0·필수 구조 누락·키 없음·손상을 오류로 반환하고 원본을 지우거나 대체하지 않는다. 새 파일 생성/키 저장 도중 실패 후 남은 부분 파일도 다음 실행에서 자동 reset하지 않는다는 실패 정책을 명시한다. iOS에도 동일 조건을 적용한다.

검증: 양 플랫폼에서 정상 기존 DB, 0바이트 기존 DB+남은 키, 키 없는 기존 DB, 암호화되었지만 version0/빈 구조인 기존 DB, 잘못된 키, page 손상. open 실패 전후 기존 파일·키/envelope의 보존과 schema 생성 부재, 실행 앱의 기록 차단을 확인한다. 잘못된 키는 cipher_version 조회만으로 판정하지 않고 실제 암호화 page read를 요구한다.

### C-02 — metadata와 완전한 typed-state 읽기를 fail-closed로 만들기 (`CHANGE`, AC-06·09·11)

**SOURCE:** `SqlCareStore.kt:100`은 user_version=1이면 검증을 끝낸다. `load:175`는 `store_meta` 행이 없으면 generation=0으로 대체하며 `schema_version`을 읽지 않는다. records/history/receipts/fences에는 `SyncEvent` 생성자 수준의 ID·revision 검증이 모두 적용되는 것은 아니다. meta는 alarm key가 null이면 나머지 meta 필드를 무시한다(`:180-184`). payload reader는 선택한 kind에 필요한 필드만 읽는다(`:237-249`).

최소 변경: 공통 codec에서 지원 user_version과 store_meta의 단일 필수 행·일치 schema_version·유효 generation·필수 테이블/컬럼을 검사하고 **누락 시 0/default 복구하지 않는다**. raw column의 null/type/range를 검증한 뒤 공통 타입을 만든다. current/history/outbox의 payload enum·상태/결과 조합, record ID/revision, meta 필드의 함께 있음/함께 없음, receipt 식별자/형태, current↔fence의 모순 등 엔진이 소비하는 불변식을 명시한다. 논리적으로 손상된 row는 부분 load나 무시 없이 전체 open 실패로 처리한다. 새로운 wire/schema 확장이나 DB 자동 repair는 필요 없다.

검증: store_meta 삭제, meta schema_version/user_version 불일치, 지원보다 높은 버전, unknown kind/enum, scheduled+user_result, partial meta, 잘못된 revision/null 수치. 각 경우 오류·쓰기 차단·논리 상태 변경 없음. existing schema v1 정상 fixture는 양 플랫폼 모두 그대로 재오픈한다. 상위 버전을 내리거나 다시 생성하지 않는다.

### C-03 — 증분 쓰기에서 삭제·순서·NULL·receipt-only 변경을 보존하기 (`CHANGE`, AC-04·06·07·12)

**SOURCE:** 현재 `SqlStateCodec.persist:116-172`는 일곱 테이블 전체 삭제/재삽입이다. history는 id, outbox는 seq 순서로 읽는다(`:188-210`). `CareState`에는 이 SQL id/seq가 없다. 전체 재삽입은 payload의 이전 nullable 컬럼을 자동으로 비우지만 UPDATE 방식은 별도 처리가 필요하다.

최소 계약:

1. codec의 입력은 previous/next `CareState`. SQL driver에는 bind/execute/query/transaction만 두고 Android Cursor/ContentValues 또는 iOS C pointer를 commonMain에 노출하지 않는다. 두 실제 소비자가 있으므로 공통 codec의 이유가 있다. 별도 query language/dependency 도입 없이 typed column/DDL/행 검증을 공유할 수 있다.
2. current는 record ID로 변경/삭제, receipt maps와 fence maps는 키로 차이만 반영. history/outbox는 정상 추가의 기존 순서를 유지하며 suffix만 append하고, 삭제에서는 사라진 record/event의 row를 제거한다. `event_id`/`record_id+revision` 등 현재 논리 identity와 SQL id/seq의 대응을 명시한다. 임의 sort로 pending 순서를 다시 만들지 않는다.
3. 전체 삭제는 history/upsert outbox/이전 command receipt 제거를 수행하고 **보존할 기존 tombstone/event receipt/fence**를 건드리지 않는다. 원격 단일 삭제는 해당 record 범위만 제거한다. receipt-only no-op command도 persist한다.
4. UPDATE는 관련 없는 nullable payload/meta 컬럼과 `user_result`를 명시적으로 NULL 처리한다. 이전 user_result 또는 payload 종류의 값이 남아 read-back/삭제 검사를 오염시키지 않도록 한다. 모든 값은 parameter bind; payload/key를 SQL 문자열·로그에 삽입하지 않는다.
5. metadata generation을 엔진의 next 값으로 한 번 저장한다. table 수/row 수에 따라 증가시키지 않는다. 공통 engine 규칙을 플랫폼별로 재구현하지 않는다.

검증: 두 번 결과 수정 후 current revision/history의 이전 값/outbox 순서/raw timestamp를 재오픈 비교, unchanged save의 operation receipt 재오픈 retry, 여러 날짜 이력+이전 tombstone이 있는 전체 삭제, 원격 단일 삭제의 unrelated row 보존, 삭제→새 ID 저장→다시 삭제, NULL clearing. 테스트에서 full logical state와 SQL 순서를 읽고 기존 엔진을 oracle로 비교한다. 새 production test-only 조회 API를 만들 필요 없이 저장 adapter 경계의 통합 fixture로 검사한다.

### C-04 — rollback과 commit 이후 실패를 구분하기 (`CHANGE`, AC-07·08·13)

**SOURCE:** 현재 Android는 transaction 종료가 성공한 뒤에 cached state/snapshot을 교체한다(`SqlCareStore.kt:63-75`). `PersistenceException` 주석은 commit 실패를 뜻한다(`CareModel.kt:92-93`). iOS 백업 helper는 DB와 알려진 sidecar를 확인하지만 저장 transaction과 연결되어 있지 않다(`IosBackupExclusion.kt:43-52`).

**INFERENCE:** 새 codec에서 COMMIT 뒤 backup read-back·VACUUM 등 작업이 실패하고 일반 commit 실패로 던지면 DB는 next인데 cache/UI는 previous가 된다. retry가 중복 row 쓰기/이력 재기록 또는 잘못된 generation 판단을 일으킬 수 있다. snapshot 계산도 가능하면 commit 전에 완전히 계산하여 post-commit throw 경로를 줄인다.

최소 변경: transaction begin→real row writes→필수 pre-commit 보안 검사→commit 확인→cache/snapshot 공개의 순서와 cancellation 지점을 명시한다. rollback 실패/commit 결과가 불확실하면 store를 unavailable로 만들고 동일 cached 상태에서 계속 쓰지 않는다. **commit 이후 검사 실패는 rollback을 주장하지 않는다**. 실제 committed 상태를 재확인하되 정상 성공 문구 대신 보안/저장 불가 오류와 기록 차단을 보인다. 삭제 purge의 후처리도 같은 규칙이다. 재오픈 후 durable receipt/fence가 retry의 근거가 된다. 이는 transport ack 또는 새 복구 UI가 아니다.

검증: save/result/delete 각각에서 각 실제 table-write 직후 실패(증분으로 쓰기가 없는 테이블은 그 사례에서 N/A), commit 직전 cancellation, transaction 종료 실패, backup read-back 실패 전/후 commit. commit 전 실패는 **모든 일곱 논리 집합**이 재오픈 후 previous와 같고 snapshot/성공 문구 없음. commit 후 failure 사례는 durable next와 unavailable 상태를 증명하고 rollback PASS로 세지 않는다. 기존 outbox/tombstone 한 지점 실패만으로 대체할 수 없다.

### C-05 — 논리 삭제와 파일 잔여물 검증을 분리하기 (`CHANGE`, AC-10·12·13·14)

**SOURCE:** 엔진의 논리 삭제는 payload current/history/upsert outbox를 지우고 최소 식별자·revision·fingerprint/tombstone을 남긴다. 현재 Android open/persist에는 명시적 secure_delete/VACUUM/journal/temp 정책이 없다. 기존 raw marker 시험은 암호화 marker 부재를 확인하며, 그것만으로 삭제된 plaintext가 복호화 가능한 free page에서 제거됐다는 사실을 증명하지 않는다.

최소 변경: 담당자가 journal/temp/secure-delete 정책, 설정 시점과 read-back, 삭제 성공의 경계를 구체적으로 정한다. SQLCipher의 실제 설정 효과는 공식 근거 및 probe로 확인한다(**현재 UNKNOWN**). 최소 범위는 키/DB를 유지한 payload purge이며, key 제거 또는 file 재생성으로 receipt/fence/outbox를 잃으면 안 된다. VACUUM을 택하면 transaction 밖 실패/임시 파일/원본 보존을 C-04와 연결한다. raw marker 부재는 AC의 관찰 조건으로 유지하되 forensic erase 보장으로 확대하지 않는다.

검증: 삭제 직전·직후·재오픈 후 current/history/upsert outbox payload 없음, 남은 receipt는 fingerprint/식별자만, tombstone payload=null, 높은 revision 지연 upsert도 거부. DB/실제 생성된 WAL/SHM/journal/임시 파일/envelope/log에서 synthetic marker/raw key 검색과 탐지기 평문 control을 함께 실행한다. 키 문자열/SQL payload/예외 cause를 앱 로그에 출력하지 않는다. 실제 생긴 파일 목록을 기준으로 iOS fresh-URL 제외 read-back 및 Android merged manifest/두 백업 규칙을 대조한다. helper의 suffix 목록만 검사하여 알 수 없는 임시 파일을 놓치지 않는다. iOS는 쓰기·rollback·재오픈·삭제 후 새로 생긴 sidecar도 검사한다. 실제 백업 복원은 범위 밖 `NOT_RUN`이다.

### C-06 — 증분 SQL의 성장 개선 한계를 명시하기 (`CHANGE`, AC-04·06·15)

**SOURCE:** `CareState`는 전체 history/outbox/receipt/fence를 메모리에 둔다. engine은 immutable collection 추가/복사, schedule의 logical-key 검색, snapshot 정렬을 수행한다. SQL load도 전체 상태를 읽는다. transport/ack가 없으므로 pending과 receipts가 누적되는 것은 현재 계약이다.

최소 변경: 증분 저장을 **SQL 재쓰기량 개선**으로 설명하고 메모리 사용/startup load가 bounded라고 주장하지 않는다. 현재 범위에서 임의 cap/TTL/receipt pruning/outbox ack를 추가하면 재시도·삭제 fence 계약이 바뀌므로 하지 않는다. record/history/event identity에 맞는 기존 index를 유지하고, 추가 index는 실제 소비 query가 필요할 때만 정한다. 큰 ORM·별도 cache/paging 엔진은 현 범위의 필수 조건이 아니다.

검증: 합성 누적 fixture에서 한 결과 변경은 unrelated history/outbox/receipt를 재쓰기하지 않는지 row-write trace로 확인하고 전체 재오픈 동일성 확인. 삭제는 삭제할 row 수만큼 작업이 늘어날 수 있음을 허용한다. 실행 시간·row 수·파일 크기 관찰을 남기되 승인되지 않은 성능 SLA나 거대한 부하 시험을 새 gate로 만들지 않는다. 일반 `pending(limit)` 사용은 읽기 전용이고 음수 limit의 현재 거부 동작을 임의 기본값으로 바꾸지 않는다.

### C-07 — 저장 graph 교체와 실행 화면 복원을 함께 설계하기 (`CHANGE`, AC-02·03·08·09)

**SOURCE:** `AppContainer.kt:12-22`는 InMemoryDemo만 사용한다. `MedicationFlowViewModel.kt:75-76`의 snapshot collector는 draft를 복원하지 않는다. `MedicationFlowScreen.kt:95,105,116,125`는 meals/settings의 snapshot이 아니라 `mealInputs`, 기본 mode, fixedTimeText, offsetText를 표시한다. DB만 연결하면 재시작 뒤 today 결과는 복원돼도 식사·알람 입력은 빈 값/기본값일 수 있다.

최소 변경: 열린 DB graph와 unavailable 상태의 composition 계약, 첫 loaded snapshot의 식사/기존 알람 표시·draft 초기화를 명시한다. subsequent snapshot이 사용자의 수정 중 draft를 덮어쓰지 않게 한다. 여러 기존 알람 설정은 현재 표현 가능한 방식 안에서 표시·선택하며 새 재설계를 추가하지 않는다. open 오류나 post-commit 보안 오류에서는 성공 표지 없이 오류 상태와 기록 차단. 저장/삭제 failure retry의 command receipt와 generation 정책을 유지한다.

검증: 양 설치 앱에서 force terminate/force-stop→relaunch 후 식사 입력·알람 설정·today 결과 모두 확인. 스냅샷 수신 중 draft 수정 보존, 기존 실패 주입 경로로 result 실패 UI, 실행 앱 key loss→relaunch의 unavailable UI. adapter reopen test를 프로세스 재시작 UI 증거로 대체하지 않는다.

## AC 검증 배치와 현재 공백

전부 현재 후보에서 `UNVERIFIED`. 기존 단계 PASS는 이 task의 증거가 아니다.

| AC | 최소 인계 검증 | baseline 공백 / 소유 |
|---|---|---|
| 01 | 통합 명령 nonzero 전파, 앱·XCTest cipher_version+실제 encrypted row read | iOS link gate UNKNOWN; Architecture lead |
| 02 | 양 플랫폼 앱 기본 graph/DB path/플랫폼 키 생성 표지 | 메모리 기본 graph만 있음; Implementation+QA |
| 03 | 설치 앱 save/result→강제 종료→재실행, 모든 표시 일치 | adapter reopen≠실행 앱 restart, draft hydration 없음; C-07 |
| 04 | Taken→Skipped의 current revision/history/outbox 순서, close/reopen 비교 | contract 결과 시험은 history row 직접 조회/재오픈 없음; C-03 |
| 05 | 지정 네트워크 차단에서 전체 앱 흐름, merged INTERNET 부재/iOS call 정적 검사 | 서버 없이 오프라인 로컬까지만; QA |
| 06 | 공통 contract를 메모리/Android/iOS에 적용, 각 receipt/conflict/stale/gap/fence 판정 전에 재오픈 | `CareStoreContract.kt:178-199,246-290` 대부분 reopen 없음; 삭제 한 사례만 `:233` reopen. 재오픈 뒤 command retry/conflict와 canonical timestamp도 추가 |
| 07 | table-write 실패×save/result/delete, 일곱 집합 logical equality after reopen | Android `PersistenceSecurityTest.kt:176-209`는 한 outbox/save와 tombstone/delete, snapshot/pending 일부만 검사. result/history/receipts/fences 완전 rollback 공백; C-04 |
| 08 | 실제 실행 앱 result 쓰기 실패 오류·성공 없음·재시작 이전 값 | ViewModel mock 시험만으로 대체 불가; QA |
| 09 | same/wrong/missing/tampered/corrupt DB/key 및 truncation, 원본 보존·기록 차단 | Android 일부 보안 시험 있음, 손상/0byte/iOS/앱 key loss 공백; C-01·02·07 |
| 10 | 모든 실제 파일+log/raw marker/key 검색, cipher_version/wrong key/control | 기존 파일 검색은 닫은 DB 이름 prefix 위주, live sidecar/temp/log 확대 필요; C-05 |
| 11 | 동일/미래 version 및 meta 누락/불일치 거부 | 현재 user_version만 확인, missing meta defaults 0; C-02 |
| 12 | 앱 삭제 취소/확인/restart, payload purge+영속 fence+late upsert+재재시작 | 논리 삭제 일부 contract 있음, physical policy/앱 반복 증거 공백; C-03·05 |
| 13 | 실제 iOS dir/DB/sidecar/temp 재생성 read-back, Keychain attrs | 키/helper 시험만 있고 DB와 결합 없음; 복원 NOT_RUN |
| 14 | 실제 Android 파일 목록↔merged manifest/rules cloud+device-transfer+legacy | 기존 경로/XML 시험은 생성 파일 전체 열거 아님; 복원 NOT_RUN |
| 15 | 원본129 비교+선언 변경 목록, 금지 fields/외부 전송 없음, dependency 출처/버전/라이선스/고지 | 이번 감사 원본129 일치만 확인; 최종 후보 검토 및 새 iOS dependency 근거는 담당자 인계 |

추가 계약 경계: 최대 허용 revision 다음 local result/delete의 `SyncEvent` 생성은 범위 초과 예외가 가능하다(`CareEngine.kt:90-104`, `SyncEvent.kt:153`). 이 극단 fixture의 **변경 없음/유형화된 오류**를 테스트 전략에 명시한다. wire maximum을 늘리거나 wrap하지 않는다. 이 감사에서는 새 엔진 정책을 확정하지 않으며 일반 UI 실패와 rule rejection 중 매핑은 담당자가 기록한다.

## 검토 항목 적용/N/A

| Architecture 기준 | 결과 | 근거/범위 |
|---|---|---|
| 1 범위·구조 (기본) | OK 방향 / CHANGE 상세 | 작은 공통 codec 두 소비자, 플랫폼 key/driver/backup만 adapter. 공통 engine/wire 유지. C-03·07의 책임/ownership 명시 필요 |
| 2 흐름·상태 (기본) | CHANGE | C-01~04·07. validated wire가 기준, DB typed rows는 내부 표현. 저장/취소/retry/중복 결과를 commit 위치에 연결 |
| 3 시간·알림 | N/A 변경 | 계산·Clock·알림 예약 변경 없음. 기존 time/zone/raw timestamp 보존은 C-03 재오픈 검증 적용 |
| 4 저장·삭제·동기화 | CHANGE | 본 감사 핵심. 원격 seam도 합성 로컬 계약까지만 증명; 서버 tombstone/ack/계정 삭제 N/A |
| 5 보안·플랫폼 | CHANGE / UNKNOWN linkage | 키 provider 기존 계약 재사용, C-01·04·05. 백업 복원/잠금/키 rotation/백그라운드 접근성 변경 N/A |
| 6 콘텐츠·출처 | N/A | 질병/코퍼스/검색/RAG/TTS/participant output 변경 없음; 라이브러리 라이선스는 AC-15로 별도 적용 |
| 7 UX·접근성 | CHANGE 제한 | 기존 오류/로딩/unavailable·복원 상태 적용(C-07). 새 UI 디자인·질병 선택·알림·접근성 재설계 N/A; 이전 분리된 P3를 재판정하지 않음 |
| 8 테스트·운영 (기본) | CHANGE / UNKNOWN 실제 실행 | 위 AC matrix. 동일 후보와 원본 비교 증거 유지; iOS toolchain/link 공식 확인/probe는 lead 소유 |

## 종료·다음 담당자

- **새 제품/보안 승인 질문: 없음.** 기존 D-04~D-07과 승인된 구현 선택 안에서 해결 가능하다. tombstone 영구 보존/키 유지/외부 전송 없음은 그대로 따른다.
- **기술 blocker:** iOS 앱·XCTest SQLCipher 연결 gate UNKNOWN. 이전 pause 로그의 cinterop 타입 오류는 중단 시 사실이며 현재 적용 가능한 라이브러리 전체의 불가 판정은 아니다. 이 감사는 공식 Swift Package와 source 방식 중 하나를 선택하거나 성공을 주장하지 않는다.
- **설계 종료 조건:** C-01~07의 정확한 실패/삭제/증분/restore 계약과 AC 검증이 `design.md`에 반영되고 iOS gate 증거가 정리되어야 담당자가 `READY_FOR_IMPLEMENTATION`을 판정할 수 있다. 이것은 기존 코드 결함을 고치라는 구현 지시가 아니라, 선택한 새 후보가 만족할 구체적 조건이다.
- **실행 증거:** 원본 candidate manifest 129/129 일치와 archive SHA-256 확인, 코드/계약/기존 시험 정적 대조. 테스트·빌드·native UI·SQLCipher probe·외부 사실 확인은 **NOT_RUN**. AC PASS 없음.
- 다음: 조정자(root)가 이 artifact를 Architecture 담당 `ctx_f21397614319`에게 전달·대조. 담당자만 설계를 합치고 Implementation에 파일 ownership/순서/fixture/failure injection과 함께 넘긴다. 감사자는 제품/소스 수정·자동 다음 단계 실행을 하지 않는다.
