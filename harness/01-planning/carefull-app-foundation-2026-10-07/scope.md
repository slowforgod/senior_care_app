# Planning — carefull-app-foundation-2026-10-07

작성일: 2026-10-07 · 담당: Planning (Claude Opus 5.5, 단독 수행, 조건부 subagent 미사용) · Orca task: `task_f979e4a3e69f` (초안), `task_1a38df21c718` (사용자 승인 반영)

갱신 기록: 2026-10-07 — 사용자가 Q-01~Q-05 권고안을 전체 승인했다(Orca 조정자 경유 전달). 승인 내용을 §2·§3·§4·§5·§6·§7에 반영하고, 미결정 질문을 승인된 결정(D-08~D-12)으로 바꿨다. 이 갱신에서는 이 파일만 수정했다.

## 0. 기준 후보 상태

- 저장소 HEAD: `1dfb70f` (초기 커밋: 문서 세트). 작업 트리에 사용자의 미커밋 변경이 있다: `product/MVP-요구사항.md`, `research/데이터-모델-RAG-실험-구현-순서.md`, `research/연구윤리-및-동의-절차.md` 수정, `reviews/`·`superpowers/`·`testing/` 삭제, `AGENTS.md`·`CLAUDE.md`·`MVP-개요.md`·`harness/`·`orca_plan/`·`research/정보-출처-레지스트리.md`·`.docx` 미추적. 이 Planning은 위 파일을 읽기만 했고 수정하지 않았다.
- 코드·테스트: **없음.** `*.kt`, `*.gradle*`, `*.swift`, `*.xcodeproj`, JSON 계약 파일이 저장소에 없다. `docs/`에는 `.DS_Store`만 있다.
- 기준 문서는 작업 트리의 현재 내용(미커밋 수정 포함)을 읽었다.
- 로컬 도구 확인(읽기 전용, 2026-10-07): JDK 21.0.12.1, Xcode 26.5 (17F42), iOS 26.0 Simulator runtime, Android SDK platform 34·35, Homebrew `gradle@8`. 설계 초안이 전제한 도구는 설치돼 있다. 빌드 호환성은 확인하지 않았다.
- 인계 기준(D-12): commit이 없으므로 Architecture·Implementation은 시작 시점의 작업 트리(위 상태 + 이 Planning 산출물)를 비교 기준으로 기록하고, task별 diff로 인계한다.

## 출력

```text
Task: carefull-app-foundation-2026-10-07
Mode: HOLD_SCOPE
Goal / User: §1
In scope / Out of scope: §2 (S1~S8 승인)
Acceptance criteria: AC-01 ~ AC-14 (§3, 전부 APPROVED)
Constraints / Dependencies: §4
Decisions: §5 (D-01 ~ D-12, Q-01~Q-05 승인 반영)
Open questions: 없음 (§6, 승인 기록만 남김)
Next: Architecture (READY) — Codex GPT-6.1 Sol
```

## 1. Goal / User

**현재 상태:** 저장소에는 제품·연구 문서만 있고 앱 코드·빌드·테스트가 없다. `orca_plan/`의 앱 기반 설계·구현 계획은 "사용자 검토용 초안"이다(`orca_plan/README.md`). 이 Planning이 승인한 범위는 §2·§5에 기록된 부분뿐이며, 초안의 나머지 내용(예: ContentItem·DeliveryEvent JSON Schema, Task별 commit)은 승인되지 않았다.

**요청한 행동:** 앱 기반(foundation) 작업의 범위·제외 범위·검증 가능한 AC·의존성·결정 사항을 확정해 Architecture가 범위를 추측하지 않고 시작할 수 있게 한다.

**사용자와 성공 장면:**
- 직접 사용자는 1인 개발자(저장소 소유자)다. 이 단계는 연구 참여자에게 배포하지 않는다(설계 초안 §1, MVP §4 `validation_only`).
- 성공 장면: 개발자가 한 명령으로 Android debug build와 iOS Simulator build·공통 테스트를 함께 확인하고, Simulator에서 식사 시간 입력 → 알람 시각 계산 → 오늘 일정 확인 → 복용 결과 선택을 합성 데이터로 끝까지 실행한다. 이어지는 인증·알림·동기화·실기기 작업이 같은 계약(`sync-event`), Clock, repository seam 위에 붙을 수 있다.
- 간접 사용자(복약 중인 성인 본인)에 대한 가치는 MVP §9 수직 흐름의 기반을 만드는 것이며, 이 작업만으로 사용자용 기능이 완료되지는 않는다.

## 2. In scope / Out of scope

이 범위는 `orca_plan/2026-10-02-carefull-app-foundation-design.md` §4의 "앱 개발 1~5번"을 옮긴 것이며, 사용자가 2026-10-07에 **S1~S8 전체를 HOLD_SCOPE로 승인**했다(D-08). 초안과 다른 부분은 D-09~D-12가 우선한다.

### In scope (승인)

| # | 항목 | MVP 근거 |
|---|---|---|
| S1 | 문서 권위 관계와 계약 충돌 정리. `system_status`에 `responded` 추가, Android 유지 수준을 "빌드 + 자동 테스트"로 기록, 이전 케어 흐름 문서에 비규범·후속 범위 표시. product/research 문서는 **이 충돌에 해당하는 부분만 최소 수정**하며 사용자의 기존 미커밋 변경을 보존한다(D-09) | MVP §1·§3·§6.3·§9·§11-10, 데이터 문서 §3 |
| S2 | KMP + Compose Multiplatform scaffold. Android debug build, iOS Simulator build, 공통 테스트가 양 target에서 실행 | MVP §3·§8, §9 Android 조건 |
| S3 | `sync-event` v1.0 wire 계약(JSON Schema) — **외부 JSON Schema는 이것 하나**. 정상·거부 golden fixture, Kotlin 타입·fixture 테스트. ContentItem·DeliveryEvent는 JSON Schema 없이 공통 domain fixture(합성 데이터)로만 둔다(D-10) | MVP §8, 데이터 문서 §3 |
| S4 | 주입 가능한 Clock, 식사 시간 기준 알람 시각 순수 계산(식전·식후·시각 지정, 기본 30분 제안, 자정 넘김, 명시적 time zone) | MVP §6.2·§8 |
| S5 | 복용 결과 도메인: `user_result`와 `system_status` 분리, 알람 열기 ≠ 복용 기록. 응답 시 `system_status = responded`(D-09) | MVP §6.3 |
| S6 | repository·sync event store interface와 공통 contract test(멱등 `event_id`, revision 규칙, tombstone) | MVP §7·§8 |
| S7 | in-memory adapter 위의 Compose 수직 흐름(식사 시간 → 알람 설정 → 오늘 일정 → 결과 선택), 큰 글자·최소 터치 목표. 실행 대상은 iOS Simulator(D-11) | MVP §5 1~3·7, §8 |
| S8 | 암호화 로컬 저장소 **spike**: 플랫폼 키 관리(Keychain `ThisDeviceOnly`/Keystore), 백업 제외 설정과 read-back, 삭제 tombstone, 평문 fallback 금지 | MVP §7·§8 |

### Out of scope

설계 초안 §4·§16과 일치시키되, MVP 문서에 근거가 있는 항목과 이번 승인으로 제외된 항목만 둔다.

- Firebase Authentication, UID 매핑 서버, 앱 잠금(생체 인증·PIN) — MVP §6.1, 후속 작업
- 로컬 알림 예약·권한 요청·iOS 롤링 재예약·Android 정확 알람 — MVP §6.2, 후속 작업(상한값 실측은 MVP §11-9 미결정)
- 네트워크 동기화 서버, 서버 tombstone 보존·ack
- ContentItem·DeliveryEvent의 외부 JSON Schema·wire 계약(D-10)
- 질병 선택 화면·저장(MVP §6.4), 정보 전달·콘텐츠 코퍼스·표현 규칙 검사기·금지 질문 차단(§6.5~6.6), 고정형·적응형 실험
- 안전 고지·119 연락 동작 화면(§6.7). 이 작업의 화면은 참여자에게 배포하지 않으므로 MVP §9 조건의 일부로 남는다
- TTS 읽어주기
- iPhone 실기기 코드 서명·설치·실행(D-11, 후속 task), ad-hoc/TestFlight 배포, 실제 iCloud·iTunes·Android 백업 복원 시험
- Android를 연구 실행 플랫폼으로 확장하는 작업(빌드·자동 테스트 유지만 범위, D-09)
- 이전 케어 흐름 문서의 기능 구현(비규범·후속 범위 표시만 S1에 포함)
- DB migration·key rotation 장기 검증
- 연구 참여자 데이터, 실제 질병별 콘텐츠, 외부 모델 제공자 전송
- MVP §10 명시적 제외 범위 전체(카메라·OCR, 약명·용량·처방, 혈압·혈당, 자유형 질의응답 등)
- Android application ID·Apple bundle ID 최종값
- git commit(D-12)

### 후속 작업 경계

이 작업 완료는 MVP §9 "첫 달 수직 흐름 완료"가 아니다. §9 항목 중 이 작업이 기반만 제공하는 것: 알람 발생(알림 예약 없음), 오프라인 동기화(서버 없음), 삭제(기기만, 서버 없음), 백업 제외(설정·read-back만, 복원 시험 없음), iPhone 실기기 동작(Simulator만).

데이터 문서 §8 1개월차의 "첫 주 말까지 iPhone 실기기 최소 수직 슬라이스" 목표는 이 foundation이 대체하지 않으며, **후속 task로 연기**됐다(D-11). 후속 task가 실기기 설치·로그인·알림·동기화를 이 작업의 계약·Clock·repository seam 위에 붙인다.

## 3. Acceptance criteria

모든 AC는 합성 데이터만 사용한다. 상태 표기: 사용자가 2026-10-07에 범위와 Q-01~Q-05를 승인했으므로 AC-01~AC-14는 모두 `APPROVED`다. 이 상태는 판정 기준이 확정됐다는 뜻이며, 코드가 아직 없으므로 검증 결과는 전부 미검증이다. 검증 결과는 Implementation·Code Review·Basic QA가 별도로 기록한다.

| ID | 사전 상태 | 동작 | 관찰 결과(판정 기준) | 상태 |
|---|---|---|---|---|
| AC-01 | 깨끗한 checkout, 로컬 도구(§0) 존재 | 로컬 통합 검증 명령 1개 실행 | 공통 테스트 PASS(Android host·iOS Simulator target 각각), Android debug APK 생성, iOS Simulator용 Xcode build 성공이 모두 출력된다. 한 플랫폼이 실패하면 명령이 0이 아닌 종료 코드로 끝난다. 실기기 build·서명은 요구하지 않는다(D-11) | APPROVED |
| AC-02 | 계약 fixture 존재 | JSON Schema runner로 `sync-event` fixture 검증 | `valid/` 전부 통과, `invalid/` 전부 실패. 최소 거부 사례: 알 수 없는 enum, `responded`인데 `user_result` 없음, `scheduled`/`no_response`/`notification_failed`인데 `user_result` 있음, 정의되지 않은 필드. 저장소의 외부 JSON Schema는 `sync-event` 하나뿐이며 ContentItem·DeliveryEvent schema 파일이 없다(D-10) | APPROVED |
| AC-03 | 같은 fixture, 공통 domain fixture | Kotlin 계약 타입으로 decode/encode, domain fixture 로드 | `sync-event` valid fixture round-trip 결과가 원본 JSON과 같다. invalid fixture는 예외로 거부되며 기본값 대체가 없다. Android·iOS target 양쪽에서 같은 테스트가 PASS. ContentItem·DeliveryEvent는 공통 테스트의 domain fixture(합성 데이터)로만 존재하고 wire 직렬화 계약으로 노출되지 않는다 | APPROVED |
| AC-04 | 아침 08:00, time zone `Asia/Seoul` | 아침 식전 30분 알람 계산 | 07:30 KST 결과. 식후 30분은 08:30, 시각 지정은 지정 시각 그대로. 식전·식후 기본 간격은 30분으로 제안되고 사용자가 바꾼 값이 결과에 반영된다 | APPROVED |
| AC-05 | 식사 00:10 | 식전 30분 알람 계산 | 전날 23:40(날짜가 올바름). 입력 객체는 변경되지 않는다 | APPROVED |
| AC-06 | 고정 Clock 주입 | 시간 의존 로직 테스트 | 기기 시각을 바꾸지 않고 테스트가 결정적으로 통과한다. 공통 코드에서 시스템 시계를 직접 읽는 호출이 Clock adapter 밖에 없다 | APPROVED |
| AC-07 | `scheduled` 상태의 예정 건 | 알람/예정 건을 연다 | `user_result`가 null로 유지되고 상태가 바뀌지 않는다. 이후 `복용함 / 건너뜀 / 기억 안 남` 중 하나를 선택해야만 `system_status = responded` + 해당 `user_result`가 저장된다 | APPROVED |
| AC-08 | in-memory adapter로 앱 실행(iOS Simulator) | 식사 시간 3개 입력 → 식후 30분 알람 저장 → 오늘 일정 확인 → 결과 선택 | 계산된 일정이 화면에 보이고, 선택 결과가 repository snapshot에서 다시 읽은 값으로 표시된다. 결과 action의 터치 영역은 44pt/48dp 중 큰 값 이상이다. 실기기 증거는 요구하지 않는다(D-11) | APPROVED |
| AC-09 | repository 저장이 실패하도록 주입 / 식사 시간 미입력 | 저장 동작 | 저장 실패 시 성공 메시지가 표시되지 않고 오류 메시지가 표시되며 부분 저장이 없다. 식사 시간 미입력 상태의 식전·식후 알람 저장은 검증 메시지로 막힌다 | APPROVED |
| AC-10 | 같은 `record_id`의 현재 revision N | 동일 `event_id`·동일 본문 재적용 / 동일 `event_id`·다른 본문 / revision N+2 / revision ≤ N | 각각 멱등 성공(1회만 반영) / 충돌 / gap 거부 / stale 거부로 **서로 구분되는** 결과를 반환한다. 이전 revision은 이력으로 남는다. in-memory·SQL adapter가 같은 contract test를 통과한다 | APPROVED |
| AC-11 | 식사·알람·복용 기록 존재, 오프라인 | 전체 삭제 → 앱 재시작 → 같은 `record_id`의 지연 upsert 적용 | 사용자 데이터 조회가 비어 있고 지연 event는 tombstone으로 거부되어 데이터가 복원되지 않는다. tombstone과 outbox 기록은 같은 transaction이며, 한쪽 실패 시 둘 다 남지 않는다 | APPROVED |
| AC-12 | 암호화 DB 생성 | 같은 key 재오픈 / 잘못된 key / key 삭제 후 재오픈 / raw bytes 검사 | 재오픈 성공 / 실패 / 실패 / 테스트용 평문 marker 미발견. 암호화 실패 시 평문 DB로 fallback하지 않고 실패로 보고된다. 키는 코드·평문 파일에 없다 | APPROVED |
| AC-13 | iOS Simulator, Android build | 백업 제외·키 속성 확인 | iOS: DB 파일·디렉터리의 `isExcludedFromBackup` read-back이 true, Keychain 항목이 `...ThisDeviceOnly`·비동기화. Android: `dataExtractionRules`(12+)와 11 이하 백업 규칙이 manifest에 연결되고 DB·key 경로를 제외한다. 실패는 성공으로 기록되지 않는다. 실제 복원 시험은 미실행으로 명시한다 | APPROVED |
| AC-14 | 작업 시작 시점의 작업 트리 기준과 task별 diff(D-12) | 금지 데이터 검색(약명·용량·처방·혈압·혈당·이미지·OCR·음성 원문, Google 이름·이메일·사진)과 기존 파일 비교 | 타입·schema·fixture·DB·로그·화면에 금지 필드가 없다. 사용자 기존 수정·삭제·추가 파일이 보존된다. product/research 문서 변경은 D-09가 허용한 충돌 부분(`responded`, Android 유지 수준, 케어 흐름 비규범 표시)에 한정되고 그 밖의 사용자 내용은 그대로다. 새 commit이 없다 | APPROVED |

오프라인 경계는 이 작업에 서버가 없으므로 AC-11의 로컬 outbox·tombstone까지만 판정한다.

## 4. Constraints / Dependencies

**제약 (기존 승인 문서와 2026-10-07 승인 근거)**
- 비즈니스 로직·데이터·화면은 공통 모듈, 플랫폼 API만 `expect/actual` (MVP §8).
- 시간 의존 로직은 주입 가능한 Clock (MVP §8).
- 로컬 저장소 암호화, 키는 Keychain/Keystore, 코드에 키 금지 (MVP §8).
- 백업 제외는 플랫폼별로 각각 구현·검증, `allowBackup`만으로 가정 금지 (MVP §7).
- unknown enum 거부, 코드값 영문 snake_case (데이터 문서 §3.2). `system_status` 정규값은 `scheduled / responded / no_response / notification_failed` (D-09).
- 외부 JSON Schema는 `sync-event` 하나 (데이터 문서 §3, D-10).
- 합성 데이터만, 외부 전송 없음, `validation_only` 콘텐츠 참여자 노출 금지 (MVP §4·§7, 데이터 문서 §9).
- 기존 작업 트리 변경 보존. product/research 문서는 D-09의 충돌 부분만 최소 수정하고, 수정 전후 diff로 사용자 내용이 보존됐음을 보인다. `orca_plan/`·`AGENTS.md`는 이 task에서 수정하지 않는다.
- git commit 없음. 각 Implementation task는 변경 파일 목록과 diff로 인계한다 (D-12).
- 실행 대상은 iOS Simulator와 Android build·자동 테스트까지 (D-09, D-11).
- Implementation subagent는 AGENTS.md 규칙(공유 계약 확정 후 adapter·UI 병렬, 최대 두 역할, 파일 소유권 선기록)을 따른다. 설계 초안의 Agent 1~5 구성은 Architecture가 이 규칙에 맞게 재배치한다.

**의존성**
- 도구: JDK 21, Xcode 26.5, iOS 26.0 Simulator, Android SDK 34·35, Gradle — 설치 확인됨(§0). Kotlin·Compose MP·AGP·SQLDelight·SQLCipher 버전 호환성은 미확인이며 Architecture/Implementation의 compatibility gate에서 실제 build로 고정한다.
- 순서 의존: 문서 충돌 정리(S1)·계약(S3)·scaffold(S2) → 도메인·interface(S4~S6) 동결 → UI(S7)·저장소 spike(S8) 병렬 → 통합.
- 외부 의존: 없음(네트워크 서비스·계정·서명 불필요). Apple Developer Program·실기기는 이 범위에 필요 없다(D-11).

## 5. Decisions

| ID | 결정 | 근거 | 승인 여부 |
|---|---|---|---|
| D-01 | 기본 모드 `HOLD_SCOPE`, 범위 = 설계 초안 §4 "1~5번"(S1~S8) | AGENTS.md, Planning SKILL, Orca 작업 지시 | 승인됨(2026-10-07, D-08) |
| D-02 | 플랫폼은 KMP + Compose MP, 연구 실행은 iOS, Android는 빌드·자동 테스트 유지 | MVP §3·§9 | 승인됨(MVP 문서 + 2026-10-07 Q-02 승인으로 Android 유지 수준 확정, D-09) |
| D-03 | 이전 케어 흐름 문서(`product/고혈압-당뇨병-케어-흐름.md`)는 구현 근거로 쓰지 않음 | Planning SKILL, 설계 초안 §3 | 승인됨(harness 지침). 비규범·후속 범위 표시 추가 승인(D-09) |
| D-04 | 합성 데이터·개발자 검증만, 참여자 배포 없음, 외부 전송 없음 | MVP §4·§7, 데이터 문서 §9 | 승인됨 |
| D-05 | 암호화 실패·백업 제외 실패 시 평문 fallback·성공 표시 금지(fail-closed) | MVP §8, 설계 초안 §12 | MVP 요구에서 도출. 구체 라이브러리 선택은 Architecture |
| D-06 | `sync-event` v1.0 필드(`schema_version`, `event_id`, `record_id`, `revision`, `operation`, `occurred_at`, `payload`)와 `delete_tombstone` 사용 | 데이터 문서 §3.1 | 승인됨(데이터 문서). `responded` 추가는 D-09로 승인 |
| D-07 | Kotlin package root `carefull`, 최종 app/bundle ID 보류 | 설계 초안 §6 | 단순 구현 선택 → Architecture에 위임 |
| D-08 | (Q-01) S1~S8 전체를 `HOLD_SCOPE`로 승인. S8 암호화·백업 spike를 분리하지 않는다 | 사용자 승인 2026-10-07 | **승인됨** |
| D-09 | (Q-02) (i) `system_status` 정규값에 `responded` 추가 — 사용자가 결과를 선택하면 `responded` + `user_result`, 그 외 상태에는 `user_result` 없음. (ii) Implementation은 `product/MVP-요구사항.md`·`research/데이터-모델-RAG-실험-구현-순서.md`·`product/고혈압-당뇨병-케어-흐름.md`에서 이 충돌(`responded` enum, MVP §1 "Android 시제품" 표기와 §11-10 Android 유지 수준, 케어 흐름 비규범·후속 범위 표시)에 해당하는 부분만 최소 수정할 수 있다. 사용자의 기존 미커밋 변경은 덮어쓰거나 되돌리지 않는다. (iii) Android 유지 수준은 "빌드 + 자동 테스트"로 확정 | 사용자 승인 2026-10-07, 데이터 문서 §3.1·§3.2, MVP §1·§3·§6.3·§9·§11-10 | **승인됨** |
| D-10 | (Q-03) 외부 JSON Schema는 `sync-event`만 둔다. ContentItem·DeliveryEvent는 schema·wire 계약 없이 공통 domain fixture(합성 데이터)로만 둔다. 설계 초안 §2-2·Task 2의 해당 schema는 채택하지 않는다 | 사용자 승인 2026-10-07, 데이터 문서 §3 "첫 달 계약은 `sync-event` 하나" | **승인됨** |
| D-11 | (Q-04) foundation 실행 대상은 iOS Simulator까지. 데이터 문서 §8의 "첫 주 말 iPhone 실기기 수직 슬라이스" 목표는 이 task가 대체하지 않고 후속 task로 연기한다. 코드 서명·기기 등록은 범위 밖 | 사용자 승인 2026-10-07 | **승인됨**. 데이터 문서 일정과의 차이는 이 결정으로 기록한다(데이터 문서 일정 문구 수정은 D-09 범위가 아님) |
| D-12 | (Q-05) git commit 없이 task별 작업 트리 diff로 인계한다. 각 담당자는 시작 시점 기준 상태와 자기 변경 파일 목록을 보고하고, Code Review는 그 diff를 비교 기준으로 쓴다. 설계 초안의 Task별 commit 지시는 채택하지 않는다 | 사용자 승인 2026-10-07 | **승인됨** |

## 6. Open questions

결과를 바꾸는 미결정 사항은 **없다.** 2026-10-07 사용자가 아래 권고안을 전체 승인했고, 각 질문은 §5의 결정으로 대체됐다. 원래 질문과 영향 분석은 추적용으로만 남긴다.

| 질문 | 승인된 답 | 결정 | 반영 위치 |
|---|---|---|---|
| Q-01 범위 승인 (HOLD vs S8 분리) | (a) S1~S8 전체 HOLD | D-08 | §2, AC-11~AC-13 유지 |
| Q-02 `responded`·문서 수정 권한·Android 수준 | `responded` 추가 / 충돌 부분만 최소 수정, 기존 변경 보존 / Android 빌드+자동 테스트 / 케어 흐름 비규범·후속 표시 | D-09 | S1, S5, §4, AC-02·AC-07·AC-14 |
| Q-03 ContentItem·DeliveryEvent schema | (a) 외부 JSON Schema는 `sync-event`만, 나머지는 공통 domain fixture | D-10 | S3, Out of scope, AC-02·AC-03 |
| Q-04 첫 주 실기기 슬라이스 | Simulator까지만, 실기기 목표는 후속 task로 연기 | D-11 | §2 후속 경계, AC-01·AC-08 |
| Q-05 git commit 권한 | commit 없이 task별 diff로 인계 | D-12 | §0, §4, AC-14 |

Architecture로 넘기는 단순 구현 선택(사용자 결정 불필요): Gradle 모듈 분할 정도, SQLDelight/SQLCipher 등 라이브러리·버전(공식 호환성 + 실제 build로 확정, 실패 시 평문 우회 없이 spike 실패로 기록), JSON Schema runner, ContentItem·DeliveryEvent domain fixture의 위치·형태(D-10 범위 안), Kotlin 패키지 구조, ViewModel 형태, subagent 배치.

## 7. Next

`Architecture` — **READY.** 범위(S1~S8), AC-01~AC-14(`APPROVED`), 결정 D-01~D-12가 확정됐다. Architecture 담당(Codex GPT-6.1 Sol)은 이 문서를 입력으로 설계·계약, 데이터 흐름, 작업 순서, 테스트 전략을 만든다. 인계 시 유의 사항:

- product/research 문서 수정은 D-09의 충돌 부분으로 한정하고, 해당 수정을 Implementation 작업으로 배정한다(Architecture는 수정 내용과 검증 방법만 정한다).
- commit 없이 task별 diff로 인계하므로(D-12), 작업 순서에 각 task의 시작 기준 상태 기록과 변경 파일 소유권을 포함한다.
- 실기기·알림·로그인·동기화는 후속 task 경계로 두되(D-11), 이 작업의 seam이 그 작업을 막지 않도록 설계한다.
