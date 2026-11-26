# Architecture 플랫폼·보안 조건부 검토

작업: `carefull-offline-storage-2026-10-10` · 검토일: 2026-10-11 KST  
Orca task: `task_e58ddf7c6d79` / dispatch: `ctx_c9751f354f34`  
역할: 플랫폼·보안 검토자, 읽기 전용. 다음 담당: Architecture lead `ctx_f21397614319` (root가 최종 보고 전달). 구현·제품 결정·추가 작업자 배정 없음.

## 입력과 판정

- 고정 범위: `harness/01-planning/carefull-offline-storage-2026-10-10/scope.md`, 승인된 S1~S7 / AC-01~15 / D-01~10.
- 원본 archive SHA-256: `dcbb6ad2a3efd4ba1329158a31ee0751b47f40770e688c0032b5bdd2f31c480f`, 이번 검토에서 일치 확인. 기존 foundation 후보 manifest를 현재 소스에 대조하여 **129/129 OK, exit 0**. HEAD만으로 미추적 소스를 고정하지 않음.
- 읽은 실행 기준: `AGENTS.md`, `harness/02-architecture/SKILL.md`, `sections/review-sections.md`, 사용자 중단·재개 기록. 기존 제품 범위는 Planning에 고정된 승인 요구를 기준으로 함.
- 검토 설계: 공통 CareEngine·wire·typed column 유지, 양 플랫폼이 소비하는 작은 공통 SQL codec, 증가 목록의 최소 증분 저장, transport/ack 구현 없음. 최종 `design.md`가 아니라 dispatch 지시와 lead 메시지 `msg_03053ee92f83`의 제안 상태를 검토했다.
- lead 추가 제안: 공식 SQLCipher.swift 4.10.0, DELETE journal, `temp_store=MEMORY`, `secure_delete=ON`, 삭제 시 VACUUM/파일 재생성 없음, 실제 journal의 transaction 중 read-back, 커밋 후 제외 검사 실패는 committed/blocked 상태로 구분.

**검토 결과: NEEDS_CHANGES.** 아래 PS-01~04를 최종 계약·테스트에 명시하면 닫을 수 있는 설계 보완 사항이다. iOS 연결 gate는 이 검토에서 **UNKNOWN / NEEDS_CONTEXT**이며 lead 소유의 실행 증거가 필요하다. 이 보고서 완료는 Architecture READY 또는 앱 QA PASS가 아니다. 모든 AC의 새 후보 실행 판정은 아직 UNVERIFIED다.

## 공식 근거·로컬 관찰·추정의 구분

공식 페이지는 2026-10-11 KST에 읽었다. 공식 문서의 지원 설명은 현재 앱의 연결 성공을 증명하지 않는다.

| 구분 | 확인 내용과 한계 |
|---|---|
| 공식: Apple SQLCipher | [Zetetic Community 연결 안내](https://www.zetetic.net/sqlcipher/sqlcipher-apple-community/)는 공식 Swift Package와 소스 amalgamation 연결을 모두 설명한다. SQLCipher 헤더의 codec define, Security/Foundation 링크, 다른 SQLite 링크 제거, 사용하는 테스트 target에 대한 설정도 명시한다. 이번 KMP 조합의 동작은 별도 probe 대상이다. |
| 공식: 패키지·라이선스 | [SQLCipher.swift](https://github.com/sqlcipher/SQLCipher.swift)는 Zetetic의 공식 패키지이며 BSD 형태의 고지 의무를 설명한다. 로컬 `probe/scratch/SQLCipher.swift-4.10.0/Package.swift`는 Swift tools 6.0, iOS 13 이상, XCFramework binary target을 선언한다. 이는 패키지 파일 관찰이며 바이너리의 모든 slice 또는 앱 실행 검증은 아니다. |
| 공식: 키 설정·검증 | [SQLCipher API](https://www.zetetic.net/sqlcipher/sqlcipher-api/)는 첫 DB 작업 전에 키를 설정하고 실제 schema read로 잘못된 키를 판별하도록 설명한다. `cipher_version`만 있거나 open 호출만 성공한 경우에는 암호화 DB 사용을 입증하지 못한다. |
| 공식: temp·journal | [SQLCipher 보안 설계](https://www.zetetic.net/sqlcipher/design/)는 DB/journal/WAL 페이지 암호화와 file temp store 비활성화 필요를 설명한다. 모든 임시 파일이 자동 암호화된다는 주장은 금지한다. [SQLite temp 파일](https://www.sqlite.org/tempfiles.html)은 rollback journal이 쓰기 중 생성되어 commit/rollback 때 사라지는 수명을 설명한다. |
| 공식: 삭제 설정 | [SQLite secure_delete](https://www.sqlite.org/pragma.html#pragma_secure_delete)는 ON이 삭제 내용을 덮어쓰며 삭제·수정 전에 활성화해야 함을 설명한다. 현재 ordinary table에는 적용 가능한 최소 대안이다. 물리 매체·OS snapshot의 forensic 삭제까지 증명한 것은 아니다. |
| 공식: Android 연결 | [sqlcipher-android](https://github.com/sqlcipher/sqlcipher-android)는 Community Maven 경로와 native library 명시적 로드를 설명한다. 현재 pin은 `net.zetetic:sqlcipher-android:4.9.0`; 웹 README 최신 버전으로 이번 작업에서 바꾸지 않는다. 기존 AAR가 최종 emulator ABI에서 실제 로드되는지는 새 후보 시험으로 확인한다. |
| 공식: Keystore | [Android Keystore](https://developer.android.com/privacy-and-security/keystore)는 플랫폼 키의 비추출성과 hardware 지원 조건을 구분하고 main thread에서 키 작업을 피하도록 한다. DB secret은 기존 코드에서 RAM에 unwrap되므로 DB secret 자체가 Keystore 안에서만 사용된다고 보고하지 않는다. hardware/StrongBox 보장은 주장하지 않는다. |
| 공식: Keychain | [Apple WhenUnlockedThisDeviceOnly](https://developer.apple.com/documentation/security/ksecattraccessiblewhenunlockedthisdeviceonly)의 공식 DocC JSON을 읽었다. 잠금 해제 중 접근, 다른 기기로 비이전을 설명한다. 이것을 모든 종류의 백업에서 Keychain item이 전혀 존재하지 않는다는 주장으로 확대하지 않는다. 비동기화는 별도 속성 read-back이다. |
| 공식: iOS backup | [Apple isExcludedFromBackupKey](https://developer.apple.com/documentation/foundation/urlresourcekey/isexcludedfrombackupkey)의 공식 DocC JSON을 Python urllib로 메모리에만 읽었다(web 파서는 실패). Boolean 속성이며 일부 파일 연산이 값을 reset하므로 저장 때 다시 설정하라고 설명한다. OS backup restore는 미실행이다. |
| 공식: Android backup | [Android Auto Backup](https://developer.android.com/identity/data/autobackup)은 noBackupFilesDir 제외, directory exclude의 하위 경로 적용, Android 11 이하/12 이상 규칙 구분을 설명한다. cloud와 device-transfer 각 section의 규칙을 따로 검사해야 한다. 설정/경로 대조는 실제 복원과 별개다. |
| 과거 로컬 실행 | 기존 QA `harness/05-basic-qa/carefull-app-foundation-2026-10-07/evidence/rerun/qa-rerun-verify-local.log:1879`~1885에 directory·수동 생성 DB/WAL/SHM true 및 Keychain `accessible=aku sync=0` 기록이 있다. 기존 hosted test는 SQLCipher가 만든 파일을 쓰지 않았다. 이번 실제 DB/journal/오류 흐름의 PASS로 재사용하지 않는다. |
| 현재 로컬 소스 | Android 암호화 adapter는 존재하나 `App.kt`/`AppContainer.kt`/양 플랫폼 진입점은 메모리 그래프다. iOS에는 키·백업 유틸만 있고 production SQL driver/linkage는 없다. 소스 검토 사실이지 실행 결과는 아니다. |
| lead probe | 기존 `probe/evidence/cipher-link-build.log:925`~928은 KMP `sqlite3`/`sqlite3_stmt` unresolved reference로 실패했다. 새 `cipher-link-resume.log`에는 검토 시점에 gate 성공 표지가 확인되지 않았다. 현재 probe 결과는 lead가 제출·판정한다. 실패를 라이브러리 사용 불가로 단정하지 않는다. |

## PS-01 — 기존 파일을 새 DB로 자동 초기화할 수 있는 open 경계 (필수)

근거: `EncryptedPersistence.kt:31`~56은 기존 파일 존재를 키 생성 판단에만 쓰고 `openOrCreateDatabase` 후 `ensureSchema`를 호출한다. `SqlCareStore.kt:98`~113은 user_version=0이고 테이블이 없으면 **기존 파일 여부와 무관하게** schema를 만든다. load의 generation 조회는 singleton metadata 행 부재를 0으로 바꾼다.

실패 경로: 키/envelope가 남아 있고 DB가 0바이트로 잘렸다면 빈 DB로 취급되어 schema 생성 경로에 진입할 수 있다(소스로 도출한 경로, 이번 런타임 재현 미실행). cipher-valid 파일에서 metadata 행만 없어진 경우에도 generation=0으로 계속할 수 있다. AC-09/11의 자동 초기화 금지와 충돌한다.

최소 변경: 양 플랫폼 모두 **이번 open 전에 DB가 없었음을 확인한 생성 경로만** schema 생성 허용. 기존 파일은 CREATE 플래그 없이 열고, 빈 파일·version 0·필수 table/column 부재·store_meta singleton 부재·metadata schema_version 불일치·잘못된 generation/enum/payload를 거부한다. 알려진 version 검사·검증을 writable schema/지속 PRAGMA보다 먼저 수행한다. 단순히 파일 크기만 검사하는 것은 불충분하다. 접근·권한·disk 오류도 Failed 상태로 매핑하고 기존 파일/키를 제거하지 않는다. 새 생성 도중 실패한 파일의 재개/정리는 기존 파일 자동 초기화 예외로 숨기지 말고 fail-closed로 문서화한다.

시험: 양 플랫폼 (a) 정상 같은 키, (b) 잘못된 키, (c) key/envelope 부재, (d) envelope tag 변조(Android), (e) random corruption, **(f) 기존 0바이트 DB+유효 키, (g) cipher-valid version 0 empty DB, (h) version 1에서 store_meta 삭제/불일치, (i) 상위 version**. 기존 DB·envelope bytes/hash, 파일 목록, metadata를 전후 대조하고 생성/삭제/fallback 없음 및 앱 오류를 확인한다. schema first-page read만으로 전체 payload 손상 검증을 주장하지 않는다.

## PS-02 — 실제 파일 백업 제외와 transaction 완료 상태 (필수)

근거: `IosBackupExclusion.kt:27,45`~52는 고정 suffix의 **현재 존재 파일**만 검사한다. 기존 XCTest는 수동 생성 WAL/SHM만 확인한다. DELETE journal을 쓰면 open/close 후 검사만으로 transaction 중 생긴 `-journal`을 놓친다. Android 실제 경로는 `databases/carefull/carefull.db`와 `noBackupFilesDir/carefull/key/db-key.envelope`; envelope `.tmp`도 같은 no-backup directory지만 현재 경로 검사는 실물 전체 inventory가 아니다.

최소 변경: iOS store directory를 파일 생성 전 제외·read-back하고 최초 schema 쓰기와 모든 실제 table write 이후 journal이 존재하는 동안 DB/journal 및 directory를 제외·read-back한다. commit 전 nil/error/false면 rollback하고 Failed로 반환한다. rollback 뒤 남은 파일과 reopen/delete 뒤 재생성 파일도 다시 대조한다. fixed suffix 목록 외 store directory와 사용한 temp 경로의 실제 inventory를 기록하며 새 파일이 있으면 규칙/속성 검사에 포함한다. MEMORY temp 설정을 각 connection에서 read-back하고 알 수 없는 PRAGMA 무시를 성공으로 간주하지 않는다. 비사용 WAL/SHM은 **NOT_CREATED**, backup PASS가 아니다.

lead의 committed/blocked 제안을 지지한다. **COMMIT 뒤 검사 실패는 이미 저장된 transaction을 rollback했다고 보고할 수 없다.** 최소 계약에 precommit 실패/rollback, commit 성공, postcommit 정책 실패/committed blocked를 구분한다. 후자는 새 쓰기 차단·성공 문구 억제와 함께 내부 state/command receipt를 실제 disk commit에 맞추거나 재로드하고 재시도 중복을 방지한다. 최초 schema 생성에도 동일한 원칙을 적용한다. 일반 PersistenceException으로 커밋된 디스크와 미커밋 메모리를 그대로 둬서는 안 된다.

Android는 병합 APK manifest와 legacy/cloud/device-transfer **각 section**을 dump하여 실제 DB/journal/envelope/tmp 경로에 대응시킨다. 현재 `PersistenceSecurityTest.parseExcludes`는 section을 합쳐 보기 때문에 한 section의 exclude가 빠져도 통과할 수 있다. runtime 파일 생성 시점 목록과 규칙을 대조하고 저장 경로가 옮겨지면 검사도 갱신한다. allowBackup flag 하나로 전체 비전송을 증명하지 않는다.

시험: 양 플랫폼 첫 생성/저장/result/delete, table별 실패, rollback/reopen/delete 후 반복. iOS backup setter/read-back 실패를 commit 전·후에 각각 주입하고 reopen 논리 상태와 error/block UI를 확인한다. Android 규칙 section 하나의 누락이 검사 실패하는 negative control을 둔다. 실제 backup restore는 범위 밖 **NOT_RUN**, bmgr 사용 가능 여부는 환경 증거로 별도 표시한다.

## PS-03 — 키·그래프·오류 UI를 실행 앱에서 닫는 계약 (필수)

기존 키 provider의 방향은 유지 가능하다. iOS는 32-byte 길이, WhenUnlockedThisDeviceOnly, synchronizable=false를 read-back하고 missing item+existing DB를 거부한다. Android는 AES-GCM wrapping alias+version AAD, envelope 존재/alias 부재/unwrap 오류를 구분한다. 키 생성·암호화 open은 UI main thread를 막지 않도록 플랫폼 실행 경계에 둔다. 성공/실패 모두 raw secret의 짧은 수명과 finally wiping을 유지한다. Android create의 envelope write 실패 때 생성된 secret도 지우는 경로를 고정한다(현재 create의 exception 경로에는 그 finally가 없음).

현재 AppContainer에는 ready/failed storage 상태가 없고 ViewModel은 mutation PersistenceException만 표시한다. startup failure를 빈 정상 CareSnapshot·InMemoryDemo로 바꾸지 않는 composition 계약이 필요하다. **Loading → EncryptedReady 또는 StorageFailed**를 정하고, 실패에서는 저장/result/delete 버튼을 차단하며 일반적인 저장 불가 안내를 기존 UI에 표시한다. raw OS/database 오류·SQL·payload·key를 화면/로그로 전달하지 않는다. 키 오류 자동 reset 버튼은 D-04에 따라 추가하지 않는다. 잠금 중 Keychain 접근 제한은 문서화하되 이번 범위 밖 background 기록을 위해 접근성을 낮추지 않는다.

debug marker는 storage graph 이름/버전/성공·실패 kind 정도만 출력한다. test-build-only 실패 주입은 실제 실행 앱의 결과 기록 transaction을 실패시키며 release에 활성화할 수 없어야 한다. UI가 성공을 먼저 표시하지 않는지와 앱 재시작 시 persisted schedule이 draft/선택 상태에 올바르게 투영되는지도 AC-03/08에서 확인한다.

## PS-04 — 공통 codec·증분 쓰기·삭제와 검증 명령 (필수)

현재 소비자가 양 플랫폼이므로 작은 공통 typed codec은 타당한 최소 후보다. SQLDelight 도입은 이 범위를 위해 필수로 보이지 않는다. commonMain에 Android ContentValues/Cursor나 iOS pointer/framework가 새지 않게 driver의 query/bind/transaction 경계만 둔다. compile/link 안정성이 없는 상태에서 새 계층을 검증 완료로 보고하지 않는다.

기존 full rewrite를 증분으로 줄일 때 current·history·outbox·event/command receipt·fence·generation을 **하나의 실제 transaction**으로 유지해야 한다. history/outbox append는 이전 prefix를 보존하는 일반 mutation에만 적용한다. `CareEngine.deleteAll`은 history와 payload가 남은 outbox/receipt를 제거하고 tombstone을 보존하므로 삭제를 append-only delta로 처리하면 안 된다. seq/id 순서와 중복 command의 무쓰기 동작을 재오픈 후 검증한다. 이는 계약 리뷰와 중복되는 경계이므로 lead가 finding을 합친다.

DELETE journal+secure_delete ON은 typed ordinary tables와 tombstone 유지에 맞는 최소 후보이며 새 VACUUM/파일 교체를 피할 수 있다. 그러나 **암호문 raw marker 부재는 삭제 전에도 참**이므로 삭제 성공의 단독 증거가 아니다. secure_delete read-back, decrypted queries의 current/history/upsert-outbox payload 부재, fence 유지, journal 소멸/잔존 목록, raw bytes 검색을 함께 기록한다. key 제거 또는 DB 재생성으로 fence를 잃는 대안을 쓰지 않는다. no-VACUUM 방침에 없는 WAL을 생성한 경우에는 별도 cleanup 계약 없이 PASS할 수 없다.

기존 `scripts/verify-local.sh`는 Android emulator 검증이 `--with-emulator` 때만 포함된다. 새 AC-01의 단일 통합 명령은 이 옵션을 포함하거나 양 플랫폼 필수 실행으로 바꾸며 test count>0/no skip과 실패 exit를 강제해야 한다. 환경 불가를 자동 PASS로 보고하지 않는다.

## AC별 검증 인계

아래는 실행 결과가 아닌 필요한 시험 계획이다. heavyweight build/probe는 lead와 Implementation/QA가 소유한다.

| AC | 필요한 관찰/시험 | 이번 검토 상태 |
|---|---|---|
| 01 | pinned 패키지+앱/KMP hosted XCTest에서 cipher_version, encrypted row same-key reopen, wrong-key 실제 read 실패. 통합 명령 Android emulator 포함 | UNKNOWN: lead linkage gate |
| 02~04 | 양 플랫폼 encrypted graph/key/file marker, 설치 앱 저장/result/force-stop/relaunch, revision/history/outbox order | UNVERIFIED |
| 05 | Android flight mode에서 Wi-Fi도 실제 비활성 확인; iOS Simulator는 호스트 실제 네트워크 차단/100% loss 증거. 앱 내부 offline flag만으로 대체 금지. 재시작 전체 흐름 + 병합 INTERNET 부재/iOS 호출·의존성 검사 | UNVERIFIED |
| 06 | 같은 CareStoreContract를 memory/Android SQL/iOS SQL에 실행, event 충돌·gap/stale/fence/receipt를 reopen 후 다시 확인 | UNVERIFIED |
| 07~08 | save/result/delete의 실제 table write마다 실패 주입, current/history/outbox/양 receipt/fence/generation 전체 논리 상태 동일. 설치 앱 error/no-success와 재시작 | CHANGE: 범위 넓힌 실패 행렬 필요 |
| 09·11 | PS-01 전체 open 행렬, existing bytes 보존, higher/metadata version 검증, failed graph UI | CHANGE |
| 10 | transaction active/failed/closed 때 실제 DB/journal/temp/envelope/tmp/log 전체 scan. plaintext negative control + cipher_version + wrong-key 증거 병행, raw key는 로그에 출력하지 않음 | CHANGE |
| 12 | cancel 유지, delete+reopen 빈 상태, late same-id upsert 거부+다시 reopen, selected purge read-back+논리 payload 부재+raw scan | CHANGE |
| 13 | 실제 SQLCipher 생성 directory/DB/journal과 재생성 파일 속성, nil/error/false 실패. Keychain 독립 read-back, 잠금/접근 실패 매핑 | CHANGE; restore NOT_RUN |
| 14 | 최종 APK manifest/XML section별 dump+실제 파일 inventory, 가능 시 bmgr 로컬 시험 | CHANGE; restore NOT_RUN |
| 15 | baseline diff/manifest, 허용 파일 목록, 금지 데이터/전송/의존성/고지·pin·hash 확인, commit 없음 | 현재 원본 129/129 OK; 최종 후보 UNVERIFIED |

wrong-key/corruption probe는 첫 API 성공이 아니라 실제 row read까지 요구한다. 일반 write hook 예외는 real mid-transaction rollback을 검증하지만 실제 disk-full/permission 오류와 같은 시험이라고 쓰지 않는다. disk failure를 주장하려면 반환 코드/예외와 앱 오류 경로가 있는 native 실패 사례를 별도로 기록한다. 오프라인 시험 뒤 환경 복구는 QA 책임이며 이 검토는 호스트 네트워크를 변경하지 않았다.

## Architecture 검토 항목 적용표

| 항목 | 결과 | 이유/후속 |
|---|---|---|
| 1 범위·구조 | OK / UNKNOWN | engine/wire 유지·작은 공유 codec 후보는 범위 적합. 최종 contract/driver surface는 lead 확정 필요 |
| 2 데이터 흐름·상태 | CHANGE | startup Failed와 postcommit blocked·snapshot/receipt 재동기화 계약 필요 |
| 3 시간·알림 | N/A(예약·권한·background) | 실제 알림은 제외. 기존 Clock/계산 유지와 saved-state reopen은 AC-03 회귀 확인 |
| 4 저장·삭제·동기화 | CHANGE | PS-01/04; 로컬 fence/outbox만 검증, transport/ack/server tombstone N/A |
| 5 보안·플랫폼 | CHANGE / UNKNOWN | PS-01~03 적용, iOS actual linkage gate UNKNOWN |
| 6 콘텐츠·출처 | N/A | 질병/정보/콘텐츠 수집·TTS·원문·승인 gate 변경 없음 |
| 7 UX·접근성 | CHANGE / N/A | error/loading/blocked 접근성·button 상태 적용. 화면 재설계/알림 잠금화면/질병 선택은 N/A |
| 8 테스트·운영 | CHANGE / UNKNOWN | 설치 앱·native 파일 행렬 필요. 이번에는 source/read-only hash 검사만 실행; 새 build 미실행 |

## 종료 및 lead의 닫기 조건

1. 최종 design에 PS-01~04의 open·backup·commit outcome·UI·증분/삭제·테스트 계약을 반영하고 구현 파일 소유자를 지정한다. 승인된 범위 안 routine 선택이며 새 제품 판단을 요구하지 않는다.
2. lead가 iOS KMP + hosted 앱/XCTest의 pinned SQLCipher gate 로그/xcresult/동일 후보를 제출한다. x86_64 Simulator 현재 scope와 package에 포함된 arm64 slice 존재는 별개이며 arm64 실동작·실기기/배포는 NOT_RUN으로 기록한다. SPM 실패 시 공식 source 대안의 flag/header/library/test-link 계약과 실행 근거를 새로 고정하고 두 library를 동시에 넣지 않는다.
3. package artifact provenance/hash·버전·공식 라이선스/고지를 인계한다. 패키지 다운로드는 build setup이며 앱의 사용자 데이터 transport를 추가할 근거가 아니다.
4. 이후 Implementation → Code Review → Basic QA가 새 고정 후보에서 시험한다. 원본/과거 probe의 성공을 새 후보 PASS로 전용하지 않는다.

보안 경계의 새 사용자 결정이나 라이선스 구매·계정·외부 전송 blocker는 발견하지 않았다. **미해결 기술 gate는 lead iOS 연결 증거이며 필수 설계 보완은 위 네 항목이다.** 이 검토는 지정 리뷰 파일만 생성했고 source/product/build/prior report, dependency, network 설정, git history를 변경하지 않았다. 수행: 공식 근거 읽기, 기존 소스/시험/로그 읽기, snapshot SHA 확인, manifest 129/129 확인. 미수행: 새 빌드·런타임 probe·테스트·실제 backup/restore·offline 환경 변경.
