# Architecture 계약·개인정보 감사

작성일: 2026-10-07 · 역할: 조건부 subagent 계약·개인정보 감사자(단독, nested subagent 없음)

- Orca task-id: `task_c8fbfc4eaac1`; dispatch-id: `ctx_c2e09d08b22c`.
- 제품 작업: `carefull-app-foundation-2026-10-07`.
- 입력: [승인 Planning](../../01-planning/carefull-app-foundation-2026-10-07/scope.md), [AGENTS](../../../AGENTS.md), [Architecture 실행 지침](../SKILL.md), [검토 항목](../sections/review-sections.md), 아래 기준 문서·초안.
- 산출물/수정 권한: 이 파일 하나. product/research/orca_plan/AGENTS 및 다른 작업자의 산출물은 수정하지 않았다.
- 다음 담당자: Architecture lead. 이 감사의 권고는 lead가 확정할 설계 입력이며 새 제품 결정·최종 Architecture 승인·구현 PASS가 아니다.

## 1. 후보와 판정

**감사 완료, 설계 보완 필요(`NEEDS_CHANGES` 권고).** 승인 범위 자체를 다시 결정받을 필요는 없다. 다만 §7의 계약 세부사항을 lead가 동결하기 전에는 해당 구현을 시작하지 않는 것이 안전하다.

기준 HEAD는 `1dfb70f2fa446a392947d31b2fb445b20bdd8b4a`다. 실제 기준은 HEAD만이 아니라 Planning §0 및 D-12의 미커밋 작업 트리다. 읽기 시점에 제품 코드·Gradle·Swift·JSON schema/fixture가 없음을 `rg --files`로 확인했다. `orca_plan` 두 문서는 구현 사실이나 승인된 전체 설계가 아닌 검토용 입력이다. `OK`는 문서 수준의 정합성, `CHANGE`는 초안/인계 설계의 보완 필요, `UNKNOWN`은 계약 또는 실행 증거 미확정, `N/A`는 이번 감사 또는 승인 범위 밖을 뜻한다.

관련 AC-02·03·07·10·11·12·13·14는 모두 **APPROVED / 실행 결과 UNVERIFIED**다. §5에 검증 방법과 최소 실패 사례를 연결했다. 코드가 없으므로 단위·계약·SQL·암호화·Simulator 테스트는 실행하지 않았다.

### 입력 고정 기록(SHA-256)

읽은 작업 트리 파일의 해시이며 승인 여부를 나타내는 서명은 아니다. 동시 작업 때문에 달라진다면 lead는 새 후보를 재대조해야 한다.

| 파일 | SHA-256 |
|---|---|
| `AGENTS.md` | `77c5dcabd2c59688a124392808d51fbab0d8b932818bb91d7bd52dee1a61bb6e` |
| `harness/01-planning/carefull-app-foundation-2026-10-07/scope.md` | `7e313f9dcbe7226c7080ae1c01d83d8d2fa1c850aaaa15c44ce91929961888b4` |
| `harness/02-architecture/SKILL.md` | `274765776c178602aea4d705d60329ca92c5315976b7132a88815ba38b7b4712` |
| `harness/02-architecture/sections/review-sections.md` | `2fc7a6de74cd54e682b84fc66a32193e16d1f5d36350f2d3fe11dec33a9ddd07` |
| `product/MVP-요구사항.md` | `dfe59f6687f0aa1b59f744ad66ee0cd3bd35049a4a4649be14e7702c06e6b866` |
| `research/데이터-모델-RAG-실험-구현-순서.md` | `ca4dd240a620b808e17b68e801ab5254b2368531a01f1a3edf6885b7c8de67cd` |
| `research/연구윤리-및-동의-절차.md` | `003a17ea7d6a429fd14f48a780c72a6e04efaa876b6119d08f60164e84ead0e7` |
| `orca_plan/2026-10-02-carefull-app-foundation-design.md` | `1e50a33fda11b979380f939ec5751da601c00a02e51c171b63e297f99297c8df` |
| `orca_plan/2026-10-02-carefull-app-foundation-implementation-plan.md` | `4b53dcca3441d61b193030213c91376912022a1a4b31bb3736574ba12caf6cb2` |

## 2. 승인 우선순위와 확인된 충돌

| 근거 | 감사 결과 / 적용 방법 |
|---|---|
| D-08 / S1~S8 | 전체 foundation 범위를 유지한다. S8을 생략하거나 암호화를 평문으로 대체할 권한은 없다. SQL adapter는 spike여도 AC-10~13의 범위 내 증거가 필요하다. |
| D-09 / AC-02·07 | 정규 상태는 `scheduled / responded / no_response / notification_failed`. 연구 데이터 문서 §3.1 예시는 `responded`지만 §3.2 enum 표에는 아직 빠져 있다(48~49행 대 67행). MVP §6.3에도 응답 상태 표기가 빠져 있다. 결정을 다시 묻지 말고 Implementation의 허용된 최소 문서 정리 대상으로 인계한다. |
| D-09 / Android | MVP §1의 Android 시제품, §11-10의 미결정 표현보다 승인된 빌드+자동 테스트가 우선한다. 본 감사에서는 원문을 수정하지 않는다. |
| D-10 / S3 | 초안 설계 §2-2 및 구현 Task 2의 `content-item.schema.json`, `delivery-event.schema.json`, Task 4의 세 계약 wire 타입을 그대로 채택하면 범위 위반이다. 외부 schema는 `sync-event` 하나, 나머지 두 모델은 합성 공통 domain fixture로 한정한다. |
| D-11 / AC-13 | Simulator와 Android build/자동 테스트까지. 실기기·복원·서버 ack·참여자 배포를 완료로 보고하지 않는다. 연구 일정의 실기기 목표를 이번 문서 수정 권한으로 확대하지 않는다. |
| D-12 / AC-14 | 초안의 task별 commit 지시는 배제한다. 시작 상태와 task별 diff/파일 목록을 인계한다. 초안 Agent 1~5 조직도도 AGENTS의 담당자+조건부 두 역할보다 우선하지 않는다. |

권위 근거: [MVP §7~8](../../../product/MVP-요구사항.md), [데이터 문서 §3](../../../research/데이터-모델-RAG-실험-구현-순서.md), [윤리 §3.1·5](../../../research/연구윤리-및-동의-절차.md). 아래 finding은 [설계 초안 §7~12](../../../orca_plan/2026-10-02-carefull-app-foundation-design.md)와 [구현 초안 Task 2·4·6·8](../../../orca_plan/2026-10-02-carefull-app-foundation-implementation-plan.md)을 비교한 것이다.

## 3. 계약·실패 경로 권고

### C-01. schema와 Kotlin 검증을 같은 계약으로 고정 — CHANGE

승인된 envelope 필드는 `schema_version / event_id / record_id / revision / operation / occurred_at / payload`다. `schema_version=1.0`, `operation=upsert|delete_tombstone`, ID 형식, 양의 정수 revision, timezone이 있는 시각, payload discriminator와 허용 필드를 schema와 Kotlin 양쪽에서 검사하도록 lead가 구체화해야 한다. 최초 revision=1은 초안의 제안이며 lead가 계약에 명시해야 한다. `format` 문자열만 썼다고 validator가 실제 ID/시각 형식을 검사한다고 가정하지 않는다.

- 객체 모든 층에서 미정의 필드를 거부한다. envelope만 `additionalProperties=false`여도 payload에 자유 필드가 들어가면 AC-02·14를 충족하지 못한다.
- domain의 `userResult=null`과 wire의 필드 부재를 구분한다. D-09/AC-02에 따라 비응답 상태는 wire에 `user_result`를 **넣지 않는** 안을 권고한다. `user_result:null`도 필드가 존재하므로 거부 fixture에 넣는다. `responded`는 `taken|skipped|unsure` 하나를 반드시 포함한다.
- unknown enum, unknown key, 누락·잘못된 조합을 decode/검증에서 전체 거부하고 저장을 호출하지 않는다. typed object의 직접 생성 경로도 불변식을 우회하지 못해야 한다.
- Kotlin decode가 성공했다는 이유만으로 상태 조합 검증이 완료된 것은 아니다. 동일 invalid golden fixture를 schema runner와 Kotlin validator에 적용한다. JSON 객체의 키 순서·공백이 다른 경우를 포함한 구조적 round-trip을 사용한다.
- 금지 데이터 회피용 자유 `Map<String, Any>`, raw JSON blob, 자유 메모 필드를 persistence에 넘기지 않는다.

**UNKNOWN:** 데이터 §3.2의 `payload.type`에는 `disease_selection`과 `delivery_event`도 있지만 이번 범위는 질병 저장과 DeliveryEvent wire 계약을 제외한다. 세 foundation payload(`meal_time`, `alarm_setting`, `medication_result`)와 delete payload의 정확한 형태도 원문에 완전한 정의가 없다. lead는 D-10과 충돌하지 않는 지원 범위를 명시하고 future type을 임의 기본 payload로 decode하지 않아야 한다. 외부 DeliveryEvent 직렬화를 추가하려는 선택은 사용자 승인 없이는 진행할 수 없다. 단순히 전체 MVP enum이 존재한다는 이유로 제외 기능의 수집·저장·wire를 구현하지 않는다.

### C-02. 사용자 응답과 시스템 사실 분리 — OK 방향 / CHANGE 인계

`AlarmOpened`는 선택 화면만 열고 domain 상태·revision·outbox를 변경하지 않는다. `ResultSelected`의 저장 성공 후에만 `responded + 해당 user_result`가 repository snapshot에 나타난다. 알림 도착/열기에서 `taken`을 추론하지 않는다. 이번 단계에는 실제 알림 adapter가 없으므로 `notification_failed`를 실제 알림 실행 증거로 보고하지 않는다.

결과 수정 시 같은 `record_id`, 다음 revision, 이전 revision 이력을 사용한다(AC-10). 빠른 두 번 누르기/동시 수정은 transaction 안의 최신 revision 확인으로 처리하며 UI의 `isSaving`만으로 경쟁을 막았다고 가정하지 않는다. 저장 실패 시 원래 snapshot을 유지하고 성공 메시지를 표시하지 않는다. cancellation이 commit 이후 도착한 경우에도 이미 저장된 사실을 rollback했다고 표현하지 말고 재조회로 확인해야 한다. 사용자 action retry에 기존 `event_id`를 재사용하는 시점은 lead가 정한다.

### C-03. 멱등·revision 결과가 모두 관찰 가능해야 함 — CHANGE

구현 초안 Task 6의 `ApplySyncResult`에는 동일 event ID/다른 본문의 **충돌 결과가 없다**. AC-10의 네 결과를 구분하도록 `ConflictEventBody` 등에 해당하는 명시 결과를 추가할 것을 권고한다(최종 이름은 lead 소유). `Applied`, `DuplicateEvent`, `ConflictEventBody`, `RejectedStaleRevision`, `RejectedRevisionGap`, `RejectedByTombstone`의 의미와 무변경 여부를 contract test에 고정한다.

동일 본문 비교는 JSON 문자열 공백·키 순서보다 검증된 event의 구조적 값으로 정의하는 안을 권고한다. `record_id / revision / operation / occurred_at / payload / schema_version` 변경은 본문 충돌이다. 영속 멱등 영수증과 실제 record/outbox 갱신을 같은 transaction에 두어 재시작 뒤에도 중복이 적용되지 않게 한다. 영수증에 건강 payload 원문을 복제할 필요는 없다. 검증된 표현의 fingerprint를 쓴다면 canonicalization 규칙과 충돌 처리를 문서화하고 fingerprint도 기술 메타데이터로 취급한다.

현재 revision N에 대해 새 event의 N+1만 수용, N+2는 gap, N 이하는 stale다. 같은 ID/같은 본문의 재전송은 revision 검사보다 먼저 멱등 처리할 수 있어야 하며(일반 정상 record), duplicate는 이력/outbox/snapshot을 추가하지 않는다. `occurred_at`이 더 최근이라는 이유로 revision gap을 수용하지 않는다. 실패한 event를 processed로 기록하면 다음 재시도를 영구 차단하므로 실패 transaction은 영수증까지 rollback한다.

**UNKNOWN:** tombstone과 duplicate/conflict가 동시에 해당하는 event의 판정 우선순위는 승인 문서에 없다. 삭제된 record의 지연 upsert는 AC-11이 요구하는 tombstone 거부를 관찰할 수 있도록 우선 처리하고, tombstone 자체의 같은 ID 재시도는 멱등 처리하는 안을 lead에게 권고한다. 삭제 뒤에도 어떤 경로든 데이터·이력·outbox upsert를 다시 만들지 않는 것이 필수다.

### C-04. CareRepository/SyncEventStore seam이 transaction을 쪼개지 않아야 함 — CHANGE

화면/VM은 domain `CareRepository`와 Clock만 소비한다. `SyncEventStore`는 미래 전송/외부 event 적용 seam이며 UI가 `recordMedicationResult()` 뒤 `enqueue()`를 따로 부르면 안 된다. 초안의 두 interface는 단독으로는 원자성을 보장하지 않는다.

최소 구조 권고는 **하나의 adapter가 두 seam을 구현하고 같은 transaction 엔진을 공유**하는 것이다. 각 repository mutation이 검증→최신 revision 읽기→domain/current+history 갱신→outbox/멱등 메타데이터 기록→commit을 소유한다. commit 이후에만 snapshot을 발행한다. SQL과 memory에 같은 의미의 atomic apply를 적용한다. 단일 adapter 소비자를 위해 별도 범용 transaction framework를 만들 필요는 없다.

`applyRemote`는 여기서는 합성 로컬 계약 입력이지 네트워크 수신 구현이 아니다. remote 적용을 로컬 변경처럼 다시 outbox에 넣는 echo loop는 만들지 않는 안을 권고한다. `acknowledge()`를 호출했다고 서버 삭제 완료를 뜻하지 않으며, 이 단계에는 실제 ack transport가 없다. `pending()` 조회는 tombstone을 포함하되 삭제된 건강 payload를 노출하지 않는다.

식사 저장·알람 저장·occurrence 생성이 한 사용자 action의 성공 단위라면 각 suspend method를 차례로 호출하는 방식은 부분 저장 위험이 있다(AC-09와 인접). action 단위 원자 command 또는 adapter transaction 내부 조합을 lead가 선택해야 한다. 외부 UI에 SQL driver나 플랫폼 타입을 노출하지 않는다.

### C-05. 전체 삭제 원자성과 최소 잔존 데이터 — CHANGE

설계 초안 §11은 tombstone+outbox 기록 다음 사용자 데이터를 지우는 순서만 적었다. 둘 사이 crash가 가능하므로 **삭제까지 같은 transaction**으로 묶어야 한다. 각 record의 다음 revision tombstone, deletion outbox, current rows, 이전 revision 건강 payload, 기존 pending upsert payload 제거가 한 성공 단위다. 일부 record만 삭제되면 전체 삭제 성공을 반환하지 않는다.

- 식사·알람·occurrence·복용 결과와 과거 수정 이력/파생 snapshot을 함께 제거한다. 이력 보존(AC-10)은 삭제 전의 의미이며 전체 삭제(AC-11/개인정보 요구)를 무효화하지 않는다.
- 삭제 전 만들어진 미전송 upsert를 outbox에 남겨 미래 서버로 보낼 수 있게 해서는 안 된다. payload와 raw processed event 저장본도 삭제한다. 식사/알람에 외래키로 묶인 occurrence까지 enum별로 열거해 검사한다.
- 삭제 fence와 tombstone outbox는 record ID, revision, 삭제 시각·필수 기술값만 남기는 안을 권고한다. delete payload에 삭제된 건강 원문을 싣지 않는다. tombstone/ID는 익명 데이터로 부르지 않는다.
- tombstone이 있는 같은 `record_id`는 지연 upsert로 재생성하지 못한다. `revision > tombstone`인 upsert도 복원 우회가 될 수 있으므로 새 사용자 기록은 새 ID를 사용하는 안을 권고한다. 이를 영구 record 종료로 할지는 lead가 계약에 명시한다. tombstone 이하 거부만 구현하고 더 큰 revision을 무조건 수용하지 않는다.
- 재시작 후 화면 캐시와 repository 조회가 모두 비어야 하고, 지속된 tombstone이 지연 event를 차단해야 한다. memory 재생성만으로 이 지속성을 증명할 수 없다.
- 전체 삭제와 새 저장/remote apply가 경쟁하면 transaction 직렬화와 generation/상태 확인으로 삭제 완료 전후의 의미를 고정한다. UI에서만 버튼을 막는 방식은 충분하지 않다.

**키 lifecycle:** 로컬 전체 삭제 성공과 서버 ack/키 제거는 다른 사실이다. 현재 서버가 없으므로 최소 tombstone/outbox를 읽을 키는 유지한다는 초안 방향이 AC-11 재시작 검증과 맞는다. 키 제거 후 기존 DB 재오픈 실패는 AC-12의 별도 failure fixture다. 전체 삭제 과정에서 키를 먼저 없애 tombstone까지 유실하거나 새 빈 DB를 자동 생성해 성공으로 표시하지 않는다. 서버 ack 뒤 purge·키 rotation·보존기간은 이번 작업에서 결정/구현하지 않는다.

### C-06. 키 분실·잘못된 cipher·백업 실패 fail-closed — CHANGE / 실행 UNKNOWN

키 최초 생성(새 DB 없음)과 재사용(기존 DB 있음)을 분기한다. 기존 DB+키 없음/손상/접근 실패는 명시 오류로 종료하며 새 key 생성, DB 삭제, 평문 driver, memory adapter로의 자동 성공 fallback을 허용하지 않는다. memory UI 검증 모드는 명시적으로 선택된 합성 개발 모드일 수 있지만 암호화 실패의 fallback으로 쓰면 안 된다.

Android Keystore key material은 추출되지 않는 방식으로 사용된다. 따라서 raw passphrase를 받는 DB 라이브러리를 고르면 Keystore key 자체를 꺼내 SQLCipher에 준다는 설계는 피해야 한다. **Keystore wrapping key + 암호화된 DB secret blob + 최소 생존기간의 메모리 DB secret**을 후보로 검토하고 실제 라이브러리 API와 연동 probe로 확인한다. blob 저장 위치·nonce/tag·백업 제외·키 없는 기존 blob 실패까지 lead가 고정해야 한다. 이는 후보 설계이며 채택·구현 증거가 아니다. [Android Keystore 공식 문서](https://developer.android.com/privacy-and-security/keystore)

SQLCipher 후보는 주 DB만 검사하면 부족하다. 공식 문서는 DB 및 WAL/journal page 암호화와 별개로 file-based temporary store를 주의하도록 설명한다. 선택한 binary/driver의 실제 cipher 동작을 조회와 잘못된 key 실패로 확인하고, 합성 marker를 DB·WAL·journal·생성된 임시 파일/진단 로그에서 검사한다. 단순 key pragma 성공이나 파일 header 변화만으로 암호화 PASS라 하지 않는다. marker 미발견은 AC-12의 관찰 증거이며 전체 보안 감사를 대신하지 않는다. [SQLCipher 공식 설계](https://www.zetetic.net/sqlcipher/design/)

iOS는 DB 파일과 디렉터리의 `isExcludedFromBackup` setter 결과와 read-back, Keychain의 `ThisDeviceOnly`·비동기화 속성을 별도로 확인한다. 재오픈/파일 교체 이후에도 read-back을 검증한다. Apple 문서 페이지는 URL을 확인했으나 이번 텍스트 열람으로 API 설명 본문이 노출되지 않아 구체 접근성 enum 선택·현재 OS 동작은 플랫폼 검토자/Simulator probe로 확인해야 한다. [Apple backup 속성](https://developer.apple.com/documentation/foundation/urlresourcevalues/isexcludedfrombackup), [Apple Keychain 속성](https://developer.apple.com/documentation/security/ksecattraccessibleafterfirstunlockthisdeviceonly)

Android는 manifest의 두 backup rule 연결, 실제 DB·wrapped key blob 경로와 XML domain의 일치, Android 12+의 cloud backup와 device transfer 양쪽 제외를 검사한다. 특정 mode 규칙이 빠지면 다른 mode 제외가 대신 적용되지 않는다. 최신 공식 문서의 cross-platform transfer 표기는 선택 SDK의 적용 여부를 플랫폼 검토자가 확인할 항목이며 이번 감사가 지원 범위를 확장하지 않는다. XML 존재나 host mock만으로 Keystore/복원 PASS를 주장하지 않는다. [Android Auto Backup 공식 문서](https://developer.android.com/identity/data/autobackup)

### C-07. 금지 데이터와 외부 전송 — OK 범위 / 구현 UNKNOWN

현재 저장 대상은 합성 식사 시각·알람 시각·복용 결과와 필요한 record/event/revision/actor 기술값이다. 약명·용량·처방·혈압·혈당·이미지·OCR·음성 원문·Google 이름/이메일/사진 필드는 타입/schema/fixture/DB/로그/화면에 넣지 않는다. `medication_result`, `user_result=taken`은 승인된 데이터이므로 금지 검색의 단어 hit만으로 결함이라 하지 않는다. payload/예외 메시지에 raw JSON·SQL parameter·키를 로깅하지 않는다. 합성 사용자 ID/actor는 인증 통합을 뜻하지 않는다.

서버·Firebase·analytics/crash upload·모델 API를 이 작업의 실행 경로에 추가하지 않는다. build dependency 다운로드와 앱 건강 데이터 런타임 전송은 구분한다. 연구 동의/IRB/외부 제공자 승인은 미확정이지만 D-04의 합성 개발에는 차단 사유가 아니다. 참여자 수집·배포 또는 신규 전송을 추가하려는 순간 해당 동의/보안 결정이 필요하다. ContentItem은 합성 콘텐츠 domain fixture로만 검증하고 실제 콘텐츠 제공 엔진으로 연결하지 않는다. DeliveryEvent domain fixture에는 정보 본문·질병 표시명을 넣지 않고 합성 항목 ID·출처 모듈 등만 사용한다.

## 4. review-sections 적용 결과

번호는 각 절의 bullet 순서를 따른다. 기본 항목은 모두 확인했고, 다른 담당자의 실행 검토가 필요한 항목은 `UNKNOWN`으로 남긴다.

| 검토 항목 | 판정 | 근거·보완·확인 방법 |
|---|---|---|
| 1-1 범위/AC | CHANGE | D-10으로 초안의 추가 schema/wire 제거, D-11·12 적용(§2). |
| 1-2 기존 모듈/신규 의존성 | UNKNOWN | 기존 코드 없음. 단일 adapter/transaction 엔진 권고(C-04); DB/cipher 조합은 build probe 필요. |
| 1-3 화면/시간/저장 경계 | OK | 초안 VM→domain→repository, AppClock 방향은 범위와 맞음. 실제 코드 검증 별도. |
| 1-4 commonMain 플랫폼 독립 | UNKNOWN | interface에 framework 타입을 넣지 않는 권고; 코드 없음, 양 target compile 필요. |
| 1-5 플랫폼 adapter 최소화 | OK | S8 키/backup만 분리, 알림·로그인·잠금·TTS 후속. |
| 1-6 production 경계로 테스트 | OK | 두 adapter에 같은 contract suite 적용, UI 전용 test-only API 불필요. |
| 2-1 순서/transaction | CHANGE | 결과+history+outbox+receipt 및 delete까지 원자 범위 명시(C-04·05). |
| 2-2 사용자/시스템 상태 | OK | D-09·AC-07 확정; 열기는 무변경(C-02). |
| 2-3 실패/취소/재시도/중복 | CHANGE | commit 이후 취소, 동일 event 다른 본문, 동시 revision 검증 추가(C-02·03). |
| 2-4 실재 실패/fail-closed | OK | outbox 실패, DB key 손실, backup read-back 실패는 실제 경계에 대응. |
| 2-5 schema/Kotlin/저장 기준 | CHANGE | SyncEvent schema+golden fixture 기준과 Kotlin 의미 검증 일치 선언(C-01). |
| 2-6 unknown/payload 전체 거부 | CHANGE | 모든 객체 층/직접 생성/명시 null fixture까지 필요(C-01). |
| 2-7 responded 충돌 해결 | OK | 승인 D-09 존재. 허용된 Implementation 문서 정리는 아직 실행 전. |
| 3-1 Clock/date/timezone | UNKNOWN | S4 범위. 본 감사는 event 시각과 injected Clock만 확인; 계산 검토는 lead/플랫폼 검토. |
| 3-2 자정/식사 수정/기존 기록 | UNKNOWN | 자정 AC-05는 있음. 수정 시 기존 occurrence/이력 변경 의미는 lead의 domain 계약 필요. |
| 3-3 예약/도착/열기/기록 | OK | 실제 예약·도착은 제외, 열기/기록 구분은 AC-07. |
| 3-4~6 권한/rolling/background | N/A | 실제 알림 예약·권한·rolling은 승인된 후속 범위. |
| 4-1 수집/위치/로그/삭제 | CHANGE | outbox/history/raw event 저장본까지 삭제 범위 열거(C-05·07). |
| 4-2 event ID/record ID/revision | CHANGE | 충돌 결과 누락, 멱등 receipt 지속성·원자성 명시(C-03). |
| 4-3 stale/next/gap | OK | AC-10 구분 확정. genesis/판정 순서 구체화는 §7. |
| 4-4 tombstone 지연 upsert | CHANGE | 더 큰 revision 우회, 재시작, 중복 판정 순서까지 테스트(C-03·05). |
| 4-5 tombstone/outbox/delete 원자성 | CHANGE | 사용자 데이터 삭제도 transaction 안에 포함, 실패 단계별 주입(C-05). |
| 4-6 로컬 삭제/ack/key | CHANGE | 키 보존 중 최소 기술 메타데이터만 잔존, 실제 ack/최종 key purge는 후속. |
| 4-7 서버 없음의 증명 한계 | OK | AC-11 로컬 계약만, 미래 서버 호환은 미검증. |
| 4-8 fixture/DB migration | N/A | 기존 DB 없음, 장기 migration은 명시 제외. v1 golden freeze와 후속 version gate는 인계. |
| 5-1 키 생성/재사용/분실 | CHANGE | 기존 DB+키 없음은 새 DB 생성 없이 fail-closed; Android wrapping 연동 필요(C-06). |
| 5-2 평문 fallback 금지 | OK | D-05·AC-12 확정, 실제 driver 증거는 UNKNOWN. |
| 5-3 Android/iOS 개별 검증 | CHANGE | wrapped blob·DB sidecar 경로와 backup read-back/Keychain query 확인(C-06). |
| 5-4 설정 대 실제 복원 | OK | 설정/read-back까지만 AC-13, 실제 복원 NOT_RUN 기록. |
| 5-5 인증/잠금 | N/A | 후속 범위; 합성 전용 foundation의 사용자 제품 완성을 주장하지 않음. |
| 5-6 합성 fixture/로그/스크린샷 | OK | 모든 AC 합성 데이터. 금지 원문 진단 출력은 C-07에서 제한. |
| 5-7 신규 외부 전송 | OK | 이번 범위 없음. 새 전송을 추가하면 승인 gate가 필요. |
| 6-1~2 출처·validation_only | N/A | 콘텐츠 전달 엔진 제외. domain fixture를 참여자/화면 전달로 연결하지 않는 경계만 확인. |
| 6-3 질병 상태 추정 | N/A | 질병 선택/저장 제외. future enum을 임의 기본값으로 만들지 않는 C-01 적용. |
| 6-4~6 원문/표현/출력 보류 | N/A | 실제 콘텐츠 출력 없음, 후속 구현. |
| 6-7 자유형 질의 API | OK | 질의용 모델/API 추가 금지(C-07). |
| 6-8 콘텐츠 수집 유효성 | N/A | corpus 수집 제외. |
| 7-1 빈 상태/저장 오류/오프라인 | CHANGE | 저장 실패 시 기존 snapshot 유지·부분 저장 금지(C-02·04). 로딩 UI는 lead 확인. |
| 7-2 질병 건너뛰기/변경 | N/A | 질병 UI 제외. 전체 로컬 삭제는 C-05 적용. |
| 7-3 접근성/TTS fallback | UNKNOWN | 큰 글자/터치 목표는 S7에서 별도 검증; TTS 제외. |
| 7-4 안전 고지/연락 | N/A | foundation 화면 범위에서 제외됐음. 참여자 배포 허용으로 해석하지 않음. |
| 7-5 잠금화면 일반 문구 | N/A | 실제 알림 미구현, 알람 모델에 약명·질병명 추가 금지. |
| 8-1 AC별 관찰/실제 경계 | CHANGE | §5의 shared fixture, SQL failure injection, 플랫폼 증거를 실행 계획으로 채택 필요. |
| 8-2 같은 두 adapter 계약 | OK | AC-10·11 공통 suite. SQL 실제 파일/reopen 증거 추가. |
| 8-3 환경/제품 결함 구분 | UNKNOWN | scaffold/toolchain 없음; 공식 근거→compile→DB probe→contract→통합 순서 권고. |
| 8-4 조합 공식 근거/실제 build | UNKNOWN | SQLDelight/SQLCipher는 후보. compatibility 실제 build는 미실행. |
| 8-5 플랫폼 증거 | OK | D-11 Simulator/Android 범위 및 실기기 후속 구분. |
| 8-6 동일 코드 후보 | CHANGE | D-12 작업 트리+task별 diff, 실행 시 hash/파일 목록 재고정. 변경 후 기존 PASS 재사용 금지. |
| 8-7 비용/부하 | N/A | runtime network 없음, 합성 소량 데이터; 병목 증거 없는 부하 테스트 불필요. |

## 5. AC별 검증과 최소 실패 사례

아래는 **예정 검증**이며 실행 명령/target의 실제 이름은 scaffold가 고정된 뒤 lead/Implementation이 기록한다. 실패 주입은 production adapter의 transaction/driver 경계를 사용하고 fixture를 통과시키기 위한 test-only 우회 API는 추가하지 않는다.

| AC | 검증 방법 / 증거 | 최소 실패 사례와 기대 결과 |
|---|---|---|
| AC-02 | 유일 `sync-event.schema.json`에 shared valid/invalid golden runner. validator 버전·format 검사 설정·fixture별 expected/actual·종료 코드 기록. `contracts` schema 목록 검사. | `responded`인데 result 없음/null; 다른 세 status 각각 result 존재(명시 null 포함); status/result/type/operation unknown enum; payload 또는 envelope unknown key. 전부 FAIL, 한 필드도 저장 없음. 추가 ContentItem/DeliveryEvent schema가 있으면 scope FAIL. |
| AC-03 | 동일 golden을 Android host와 iOS Simulator Kotlin decode→의미 검증→encode 구조 비교. 직접 domain 생성의 불가능 조합도 검사. domain ContentItem/DeliveryEvent는 비-wire fixture로 로드. | unknown enum/key를 ignore/default/coerce하여 성공하거나 `responded`+null이 저장 가능하면 FAIL. 비응답 fixture encode에 `user_result:null`이 생겨 원본/스키마와 달라지면 FAIL. 두 target 결과가 다르면 FAIL. |
| AC-07 | 고정 Clock+repository snapshot으로 AlarmOpened 전후 domain/revision/history/outbox 전체 비교. 세 ResultSelected 각각 responded/result와 1회의 원자 mutation 관찰. 저장 오류 snapshot/메시지 검증. | scheduled 건 열기만 했는데 taken/responded/revision/outbox가 변하면 FAIL. 결과 action 저장 실패인데 성공 메시지/새 snapshot이면 FAIL. |
| AC-10 | 같은 shared `CareRepositoryContract`/`SyncEventStoreContract`를 memory·실제 encrypted SQL factory에 적용. N→N+1, history 조회, SQL close/reopen, event receipt 개수/내용 비교. | N 상태에 같은 E/같은 body 두 번→1회 반영+Duplicate; 같은 E/다른 body→Conflict; 새 E/N+2→Gap; 새 E/N 또는 N-1→Stale. 거부 시 current/history/outbox/receipt 변화 없음. 두 adapter가 다른 결과/데이터를 남기면 FAIL. 경쟁 N+1 두 건에서 2회 반영되지 않아야 함. |
| AC-11 | 식사·알람·occurrence·복용 결과와 history/pending upsert를 넣고 offline deleteAll. SQL reopen 뒤 모든 domain/history 건강 payload와 old outbox를 검사하고 persisted tombstone으로 지연 upsert 적용. transaction 단계마다 실패/취소를 주입. | tombstone insert 후 outbox 실패 또는 outbox 후 domain/history 삭제 실패→전체 rollback, 성공 표시 없음, 반쪽 tombstone/outbox 없음. 성공 delete 뒤 revision≤tombstone upsert→Tombstone 거부+빈 snapshot. higher revision 우회/old queued upsert/과거 history 원문 잔존도 검사. partial record 삭제나 재시작 뒤 복원되면 FAIL. |
| AC-12 | 실제 cipher DB에 고유 합성 marker 쓰기, close→같은 key reopen 조회, 다른 key/key 삭제 실패, DB·sidecar/temp/log bytes 검사, cipher 미연동 실패 주입. key 생성·재사용 API 호출과 secret 파일 위치 검사. | 기존 DB에 wrong/missing key인데 새 DB/key 생성 또는 평문/memory fallback 성공이면 FAIL. native open handle만 성공하고 첫 query가 실패하는 경우를 PASS로 착각하지 않음. marker·키·raw payload가 file/log에서 발견되면 FAIL. |
| AC-13 | iOS Simulator 실제 URL resource read-back(DB 파일+directory), Keychain item attrs query. Android merged manifest+legacy/new XML 경로/mode 검사와 packaged build 증거. host 검증/실제 플랫폼 실행을 분리해 기록. | backup setter/read-back 불일치, synchronizable true, ThisDeviceOnly 아닌 key 속성, 잘못된 XML domain/path 또는 mode 제외 누락→FAIL. read-back 예외를 true로 기본값 대체하면 FAIL. 실제 backup/restore는 NOT_RUN. |
| AC-14 | 시작 파일 status/hash+task별 diff와 종료 상태 비교. 새 code/schema/fixture/SQL/log/UI를 한·영 금지 필드명 및 자유 blob 경로로 검색하고 hit의 문맥 수동 판정. HEAD 동일·새 commit 없음 확인. | `dose`, `prescription`, `blood_pressure`, `image`, `raw_audio`, Google email/photo 등이 unknown extra field→decode/생성/저장/로그 성공하면 FAIL. 기존 사용자 수정 복원/삭제, 허용 충돌 밖 product/research 수정, commit 생성이면 FAIL. 문서의 금지 설명과 허용 medication_result 이름 hit는 별도 판정. |

추가 공유 사례: 동일 ID/본문인데 JSON key 순서만 다른 재전송, 두 transaction의 동시 revision 경쟁, delete 실패 뒤 재시도, tombstone event 자체 duplicate, 삭제 직전 pending upsert의 제거, SQL reopen 후 idempotency, key blob은 남았으나 Keystore key 손실, cipher binary가 평문 SQLite인 경우. 어느 거부 경로도 health payload/키를 오류 로그에 노출하지 않는다.

## 6. 구현 소유권 인계 권고

이 감사자는 위 경로를 만들거나 수정할 권한이 없다. 아래는 lead가 Implementation 담당자에게 배정할 **후보 경로**이며 현재 파일 존재를 뜻하지 않는다.

| 선행 순서 | 담당 소유 경계 | 후보 경로 / 동결 조건 |
|---|---|---|
| 1 | Implementation 담당자 또는 지정 계약 작업자 단독 | D-09 최소 문서 충돌 정리, `contracts/mvp-v1/sync-event.schema.json`, shared fixtures, `carefull/contract/SyncEvent`와 domain validators. 지원 payload·absence/null·delete 형태 먼저 동결. |
| 2 | 도메인·계약 담당 단독 | `CareRepository`, `SyncEventStore`, 결과 타입, shared contract suite. atomic mutation·history/delete·revision precedence 확정 후 adapter 담당에게 넘김. |
| 3 | adapter·UI 담당 / 저장 adapter 담당 분리 | memory/VM/UI 파일과 SQL/platform key/backup 파일을 분리. 같은 contract/Gradle/manifest 파일을 동시에 수정하지 않음. manifest·dependency 연결은 담당자 한 명이 순서대로 통합. |
| 4 | Implementation 담당자 통합 | composition과 actual platform tests/verify 명령. test suite 소비자가 공유 interface 수정이 필요하면 소유자에게 반환하고 새 후보로 contract를 다시 실행. |

AGENTS의 최대 두 조건부 역할을 유지하고 초안의 다섯 agent 배정을 복사하지 않는다. 실제 SQL driver·Keystore·Keychain은 host mock으로 덮지 않는다. Android host에서 native key API를 시험할 수 없는 경우 host contract와 플랫폼 probe를 구분하고 그 공백을 기록하며 임의 PASS로 대체하지 않는다.

## 7. lead가 해결할 결정·잔여 위험

| ID | 필요한 동결/확인 | 권고 및 추가 사용자 승인 필요 여부 |
|---|---|---|
| A-01 | sync-event 지원 payload와 delete payload shape | 세 foundation payload 및 최소 delete를 우선 구체화하고 disease/delivery future type 경계 기록. D-10을 보존하는 설계 세부화는 lead가 수행. DeliveryEvent wire/질병 수집 추가는 승인 범위 밖이므로 사용자 결정 필요. 이 감사자는 공개 계약 enum 축소/확대를 확정하지 않음. |
| A-02 | 필수/금지 result, canonical body, genesis revision | 비응답 wire field 부재, schema/Kotlin 공통 검증, 최초 revision 1을 권고. 승인 AC의 구체화로 lead가 동결 가능; AC를 바꾸면 사용자 결정 필요. |
| A-03 | 결과 타입·idempotency/tombstone precedence | 충돌 결과 추가, 삭제 record upsert 거부 우선, duplicate는 무변경을 권고. 반환 계약의 구체화는 lead가 문서화; 삭제 ID 재사용/복원 허용은 승인 없이 도입하지 않음. |
| A-04 | local command/SyncEventStore transaction seam | 하나의 adapter 공유 엔진, result/history/outbox/receipt 원자 mutation 권고. API 이름/SQL 조합은 routine 설계. 건강 DB/outbox를 외부 서비스로 분리하는 선택은 신규 전송/보안 결정이므로 사용자 승인 필요. |
| A-05 | 전체 삭제 때 purge 목록과 잔존 메타데이터 | 과거 health history/pending upsert/raw receipt payload 삭제, 최소 tombstone/outbox+키 보존을 권고. 승인된 로컬 계약 구현에 새 사용자 결정 불필요. 새로운 보존기간·서버 ack/purge 정책은 후속 위험 결정. |
| A-06 | cipher/secure-key 실제 조합과 키 분실 오류 | wrapping 후보+실제 probe, plaintext fallback 금지. 선택 라이브러리/속성/지원 SDK는 공식 근거와 build로 확인. 증거 부족은 UNKNOWN이며 승인으로 기술 실패를 PASS로 바꿀 수 없음. |
| A-07 | backup 실제 경로와 read-back 범위 | DB/sidecar/key blob 위치와 legacy/cloud/device-transfer 규칙 대조. 플랫폼 검토자 결과를 합쳐야 함. 실제 restore/실기기는 D-11로 제외, 별도 사용자 결정 없이 확장하지 않음. |

현재 감사 완료를 막는 blocker는 없다. 최종 Architecture의 `READY_FOR_IMPLEMENTATION`은 위 설계 선택이 합의·문서화되고 플랫폼/콘텐츠 검토 결과가 통합된 뒤 lead만 판정한다. 이 문서의 UNKNOWN은 구현 실패 판정이나 범위 축소 승인이 아니다.

## 8. 수행 검증 / 미실행 / 완료 인계

- 수행: Orca `skills get orchestration`과 `status --json` 확인, checkpoint `check`, 정해진 cadence heartbeat; 지정 9개 입력 읽기·비교; `git status --short`, HEAD, 코드/schema 파일 목록 검색; 입력 SHA-256 고정 및 작성 후 9개 해시 동일 확인; 공식 Android Keystore/Backup·SQLCipher 자료 확인(2026-10-07). Apple 링크는 본문 확인 한계를 §3에 명시했다. 보고서의 AC 8개 행·검토 상태·상대 링크·whitespace를 파일 직접 검사했다(미추적 파일이므로 `git diff --check`만으로 보고서 검증을 대신하지 않음).
- 미실행: JSON schema/Kotlin runner, adapter contract, 실제 SQL rollback/reopen, cipher·키·backup probe, Android/iOS build, Simulator UI, 실기기/backup restore/서버 호환·ack. 앞의 실행 항목은 코드/도구 조합이 아직 없어 실행하지 않았고 뒤의 실기기·restore·서버는 승인 범위 밖이다.
- 후보 상태: 문서 전용 작업 트리, 기존 수정·삭제·미추적 파일을 보존. 이 감사 task의 변경 파일은 본 보고서 하나이며 commit 없음.
- 최종 인계: `task_c8fbfc4eaac1` 감사 산출 완료; 관련 AC 모두 검증 계획 연결/실행 UNVERIFIED; blocker 없음; 잔여 C-01~07/A-01~07은 Architecture lead가 통합·동결할 사항.
