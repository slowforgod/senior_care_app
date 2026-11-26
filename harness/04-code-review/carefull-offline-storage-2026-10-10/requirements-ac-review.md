# Requirements / AC review — carefull-offline-storage-2026-10-10

- task-id: `carefull-offline-storage-2026-10-10`
- review role: 요구사항·AC 검토자 (read-only)
- review task / dispatch: `task_fb398fa83a31` / `ctx_6b2ea7700953`
- review base: Planning `baseline/source-snapshot.tar.gz`, SHA-256 `dcbb6ad2a3efd4ba1329158a31ee0751b47f40770e688c0032b5bdd2f31c480f`
- frozen candidate: 165-path `candidate-sha256.txt`, manifest SHA-256 `159cff84cc233e266c1ea74eb43ddd336e173f4bdf072163121a9298e21e9b32`
- candidate delta: 26 modified / 42 added / 1 removed; preservation 507 checked / 0 mismatching
- verdict: **NEEDS_CHANGES**

필수 입력은 모두 열람할 수 있었고 후보를 수정하지 않았다. Planning AC와 Architecture 계약, 후보 diff·신규 파일, 실제 앱 진입점, 저장 adapter/codec, 테스트와 최종 증거를 대조한 결과 P1 2건, P2 1건이 확인됐다. 또한 최종 후보에 대해 승인된 단일 통합 명령이 다시 실행되지 않아 AC-01은 `UNVERIFIED`다.

## Findings

### RA-01 — P1 — iOS 앱 그래프가 store owner를 보존·종료하지 않아 같은 DB의 stale writer를 만들 수 있다

**근거.** `composeApp/src/iosMain/kotlin/carefull/MainViewController.kt:16-20`은 controller가 생성될 때마다 `IosStorage.open(...)`을 직접 호출한다. `composeApp/src/iosMain/kotlin/carefull/platform/IosStorage.kt:21-28`은 매 호출마다 새 SQLCipher store/connection과 `close` callback을 반환하지만 process holder가 없다. 공통 `App`은 `StorageOpenResult.Ready.close`를 보관하거나 호출하지 않는다(`composeApp/src/commonMain/kotlin/carefull/app/App.kt:44-56`). 반대로 이 문제를 막으려는 `StorageHolder`는 “two connections never write the same database”라는 계약을 갖지만(`composeApp/src/commonMain/kotlin/carefull/app/StorageHolder.kt:6-20`) 생산 iOS 경로에서 사용되지 않는다. Architecture는 app graph당 한 번 열고 app lifetime 동안 소유하며 dispose 시 writer와 직렬화해 닫도록 요구한다(`harness/02-architecture/carefull-offline-storage-2026-10-10/design.md:42`).

**재현 조건과 영향.** SwiftUI가 `ComposeView`/UIViewController를 다시 만들거나 같은 프로세스에서 두 scene/controller가 겹치면 이전 handle을 닫는 경로 없이 새 handle이 같은 DB를 연다. 각 `SqlCareStore`는 독립적인 cached `CareState`와 mutex를 가진다(`composeApp/src/commonMain/kotlin/carefull/data/sql/SqlCareStore.kt:51-60`); generation 쓰기는 DB 현재값에 대한 CAS 없이 수행된다(`composeApp/src/commonMain/kotlin/carefull/data/sql/SqlStateCodec.kt:453-455`). SQLite가 transaction을 직렬화해도 다른 store의 cache는 새로고침되지 않으므로 두 번째 writer가 stale state에서 transition을 만들어 현재값·history·outbox를 덮거나 다음 재오픈을 fail-closed 손상 상태로 만들 수 있다. native handle 누수도 남는다. 단일 controller를 띄운 기존 iOS 테스트와 공통 holder 단위 테스트는 이 생산 호출 경계를 실행하지 않는다.

**최소 수정.** iOS production composition도 namespace별 process owner/`StorageHolder`를 통하도록 하고 controller/scene 수명 종료와 reopen을 하나의 직렬화된 ownership 정책으로 연결한다. 실제 Swift host에서 controller 재생성/중첩 시 connection 1개만 열리고 stale write가 불가능하며 최종 owner 종료 때 close되는 회귀 테스트를 추가한다. Android의 `releaseAll()` 후 비동기 close 경계도 같은 불변식으로 재확인한다.

### RA-02 — P1 — iOS SQLCipher setup의 fast path가 실제 빌드 입력의 무결성을 다시 검증하지 않는다

**근거.** `scripts/setup-sqlcipher-ios.sh:18-20`은 marker 문자열과 `sqlite3.h` 존재만 확인하고 즉시 성공한다. archive SHA-256 검사는 fast path 이후에만 수행된다(`scripts/setup-sqlcipher-ios.sh:25-39`), 추출된 framework binary의 hash/manifest 검사는 없다. Gradle과 Xcode는 이 추출 경로의 `SQLCipher.framework`를 직접 cinterop/link/embed한다(`composeApp/build.gradle.kts:10-20,29-35`; `scripts/gen-ios-project.rb:37-42`). `scripts/check-license-pin.sh:8-21`도 pin 문자열과 license copy만 확인한다. 이는 “한 개의 pinned official archive를 hash-verifying setup script로 검증하고 같은 경로를 소비한다”는 Architecture 계약(`design.md:109-111`)을 충족하지 못한다.

**재현 조건과 영향.** 한 번 정상 추출해 marker가 남은 뒤 git-ignore된 `build/third-party/.../SQLCipher.framework`가 손상·교체되더라도 header가 남아 있으면 setup은 0을 반환한다. 이후 build는 archive pin으로 검증되지 않은 암호화 구현을 link/embed할 수 있어 암호화 dependency provenance가 보장되지 않는다. AC-15의 버전·출처·고지는 기록됐지만 실제 소비 bytes와 그 근거의 연결은 끊긴다.

**최소 수정.** 매 실행마다 archive hash를 검증한 뒤 원본에서 원자적으로 재추출하거나, pinned archive로부터 생성한 전체 추출 manifest(최소 framework executable, headers, license)를 검증한 경우에만 fast path를 허용한다. marker/header만 맞춘 cache 및 framework byte 변조가 non-zero로 거부되고 정상 cache는 통과하는 negative/positive test를 통합 gate에 추가한다.

### RA-03 — P2 — 재시작 화면은 첫 persisted snapshot 전에 편집 가능해 Architecture의 hydration 순서를 어긴다

**근거.** storage가 열리면 `MedicationUiState()` 기본값을 즉시 노출하고(`composeApp/src/commonMain/kotlin/carefull/feature/medication/MedicationFlowViewModel.kt:77-80`) snapshot hydration은 별도 coroutine collector가 나중에 수행한다(`:87-101`). 편집 guard는 `storageUnavailable`만 확인하며 hydration 완료 여부를 확인하지 않는다(`:105-115`); UI도 같은 조건만으로 controls를 enable한다(`composeApp/src/commonMain/kotlin/carefull/feature/medication/MedicationFlowScreen.kt:83-104`). 테스트는 첫 snapshot 전 입력이 가능하다는 현재 동작을 명시적으로 고정한다(`composeApp/src/commonTest/kotlin/carefull/feature/medication/MedicationFlowHydrationTest.kt:100-108`). Architecture는 첫 committed snapshot으로 hydrate한 뒤 편집을 enable하도록 요구한다(`design.md:46`).

**재현 조건과 영향.** 저장된 일정이 있는 앱을 다시 열고 첫 flow emission 전에 사용자가 field를 입력하면 `draftEdited=true`가 되어 persisted editor hydration이 영구 건너뛰어진다. 화면은 snapshot projection과 다른 partial/default draft를 유지하고, 너무 이른 save는 stale generation 오류가 되거나 사용자가 기존 설정을 보지 못한 채 다시 편집해야 한다. 정상적으로 기다린 restart XCUITest가 통과해도 이 race는 검증하지 않는다.

**최소 수정.** available/loading/ready를 구분해 첫 snapshot 전 모든 편집·저장·결과 동작을 disable하고, 첫 snapshot 반영 후에만 ready로 전환한다. 현재 “edits before first snapshot are kept” 테스트를 “controls/actions are unavailable until hydration, persisted draft is shown first” 회귀로 바꾸고 delayed flow를 사용하는 화면/VM 테스트를 추가한다.

## AC-01..15 결과

| AC | 상태 | 코드·테스트·실행 증거와 최신성 판정 |
|---|---|---|
| AC-01 | **UNVERIFIED** | `scripts/verify-local.sh:60-147`이 단일 gate를 정의한다. 이전 full run 2는 host 87/87, iosX64 141/141, Android 144/144, Xcode 22/22, EXIT=0이었으나 이후 observer/control/project/docs가 바뀌었다. 최종 수정본의 `--with-emulator`는 재실행되지 않았고 runs 3/4/5는 ABORTED다. 영향 iOS suite 22/22와 harness 35/35는 통과했지만 AC가 요구하는 최종 후보의 단일 통합 명령을 대체하지 않는다. |
| AC-02 | **DONE** | `MainActivity.kt:28-34`는 process holder의 encrypted graph를, `MainViewController.kt:16-20`은 iOS encrypted store를 주입한다. 양 플랫폼 installed log의 `GRAPH_MARKER mode=EncryptedDevice`와 실제 DB/key 생성 증거가 있다. 첫 실행 범위는 충족하지만 RA-01의 재생성 수명 결함은 별도다. |
| AC-03 | **PARTIAL** | iOS XCUITest 및 Android installed force-stop flow는 meals/alarm/today/result 재시작 복원을 통과했고 product/storage 코드는 그 후 변하지 않았다. 그러나 RA-03 때문에 첫 snapshot 전에 UI가 editable하여 Architecture가 요구한 “hydrate before edits”는 보장되지 않는다. |
| AC-04 | **DONE** | shared/native suite `SqlNativeSuite.kt:320-339`가 동일 record revision 1 증가, history 1/2/3, ordered outbox와 reopen을 검증한다. installed skipped 전환 flow도 run 2에서 통과했고 관련 product/storage 코드는 이후 불변이다. |
| AC-05 | **DONE** | Android airplane-mode restart/delete와 no-INTERNET static gate가 통과했다. 최종 iOS session `20261012T124642-4c87e88d`는 run exit 0, 두 native control PID 각각 UDP4/UDP6/TCP4 관측, clean flow 3 PID, retained 22, unattributed 0, control 외 app packet 0, kernel drops 0, stop_file 종료, relevant installed/built runtime image hash 일치를 기록한다. audit는 dynamic callers를 열거·처분하고 dlsym string/indirect ref 및 packet observer의 한계를 명시했다. host network 차단이나 보편 failed-API interception은 승인 기준이 아니다. |
| AC-06 | **DONE** | memory/Android/iOS contract와 native reopen suite가 event idempotency/body conflict/revision gap·stale/tombstone persistence를 실행했다(`SqlNativeSuite.kt:269-318`). 87/141/144 결과 이후 해당 domain/storage/Android 코드는 불변이다. RA-01은 adapter 단독 contract가 아니라 app owner 경계 결함이다. |
| AC-07 | **DONE** | 실제 table phase별 failure와 reopen full-state equality(`SqlNativeSuite.kt:89-169`), commit unknown/rollback failure/post-commit unavailable(`:171-249`)가 양 native adapter에서 실행됐다. product/storage는 후속 AC05 harness 변경에 영향받지 않았다. |
| AC-08 | **DONE** | debug-only injection source set/Swift `#if DEBUG`, installed failure UI, restart 이전값 유지, Release 문자열 부재가 run 2에서 검증됐다. 후속 iOS project 재생성 뒤 영향 suite 22/22와 Release/static check가 통과했다. |
| AC-09 | **DONE** | same/wrong/missing key, corrupt/zero-byte/unknown artifact, Android envelope tamper, installed lost-key UI와 unchanged bytes가 native/hosted/installed tests에 있다(`SqlNativeSuite.kt:414-521`). 자동 reset·memory/plaintext fallback 호출은 보이지 않았다. |
| AC-10 | **DONE** | raw marker/key scan + non-plaintext header + wrong-key rejection + nonempty cipher version을 결합해 판정한다(`SqlNativeSuite.kt:523-545`); installed artifact/log scans도 양 플랫폼 증거에 있다. |
| AC-11 | **DONE** | 일치 version, future/old/mismatched witnesses, missing meta/table과 unchanged fixture를 실제 DB reopen에서 검증한다(`SqlNativeSuite.kt:476-494`). |
| AC-12 | **DONE** | delete cancel/confirm/restart installed flow, payload purge·marker 부재·영구 fence(`SqlNativeSuite.kt:359-386`), delayed upsert tombstone rejection과 재오픈이 확인됐다. |
| AC-13 | **DONE** | iOS real directory/DB/active journal flag read-back, reopen/delete/regeneration 및 Keychain ThisDeviceOnly/non-sync 테스트가 실행됐다(`IosStoreFileSecurityTest.kt:42-179`). 실제 backup restore는 승인된 대로 `NOT_RUN`이다. |
| AC-14 | **DONE** | debug/release merged manifest와 두 backup rule set, installed inventory가 DB/sidecar/envelope를 덮는지 확인했다. 실제 restore는 criterion의 “가능하면” 범위이며 `NOT_RUN`으로 공개됐다. |
| AC-15 | **PARTIAL** | baseline preservation 507/0, 금지 데이터/네트워크/외부전송 부재, no new commit, Community license/version/notices는 확인됐다. 다만 RA-02 때문에 pinned archive와 실제 link/embed되는 extracted framework bytes의 무결성 연결은 불완전하다. |

## Scope / diff coverage

- 비교 기준은 dirty HEAD diff가 아니라 Planning source archive다. `changed-files.txt`의 26 modified / 42 added / 1 removed를 분류하고 `source-diff/` 및 현재 실제 경로에서 앱 진입점, 공통 engine/codec/store, 양 native session/key/backup adapter, UI/VM, native/installed tests, build/license/network/AC05 scripts를 대조했다.
- 제거된 Android 전용 `platform/SqlCareStore.kt`는 공통 `data/sql` 구현으로 대체됐다. 공통 계약과 양 native consumer의 실제 호출을 확인했다.
- AC05 후속 변경은 observer/control/Xcode project/docs에 한정되고 product/domain/storage/Android bytes는 이전 full run 이후 불변이라는 Implementation manifest와 후보 hash를 대조했다. 최종 AC05 run은 최신 script의 실제 PID parser/banner fix를 사용했다.
- 범위 밖 cloud/server/account/transmission/notification, physical/arm64/signing/deployment, 실제 backup restore는 구현·PASS로 주장되지 않았다. 이전 small-screen 2건과 old-Android 접근성 3건은 Planning D-10에 따라 별도 항목이며 이번 저장 diff가 영향을 바꾼 근거는 없었다.
- 새 dependency는 SQLCipher Community 4.10.0(iOS)/4.9.0(Android)뿐이며 소스·버전·라이선스 기록은 범위 안이다. RA-02는 dependency 선택이 아니라 소비 artifact 검증 구현의 결함이다.

## Checklist 결과

1. **요구사항·계약: finding.** 범위 자체는 지켰으나 one-store lifetime와 hydrate-before-edit Architecture 계약이 생산 호출에서 누락됐다.
2. **로직·오류 경로: finding.** store 내부 commit disposition/fail-closed는 계약과 맞지만 app-level 복수 owner가 독립 cached state를 허용한다.
3. **테스트: finding / coverage gap.** contract/native/installed evidence는 폭넓으나 생산 iOS controller 재생성과 delayed hydration UI 경계를 검증하지 않는다. 최종 통합 gate 미실행으로 AC-01은 UNVERIFIED다.
4. **저장·동기화: finding.** typed schema, incremental diff, receipts/fences/outbox/reopen은 테스트됐지만 RA-01이 single-owner 전제를 깨뜨린다.
5. **보안·개인정보: finding.** key/file encryption, fail-closed, backup exclusions, no-network 경계는 대체로 맞으나 RA-02의 dependency artifact 검증이 부족하다.
6. **콘텐츠·AI 출력: N/A.** 이번 diff에 질환 콘텐츠/LLM 출력 경로가 없다.
7. **UI·접근성: finding.** 저장 실패 disabled state는 있으나 hydration 완료 전 controls가 enabled된다. 기존 별도 P3는 범위 밖이다.
8. **시간·알림: N/A/보존.** Clock/ID injection은 유지됐고 notifications는 scope 밖이다.
9. **빌드·설정: finding / coverage gap.** dependency cache fast path 결함과 final integrated verifier latestness gap이 있다.

## QA / 재검토 대상

1. RA-01 수정 후 iOS controller/scene 재생성 및 overlap을 실제 host에서 실행해 하나의 store/connection, stale write 없음, owner 종료 close를 확인한다. Android finish→즉시 reopen도 같은 불변식으로 회귀한다.
2. RA-03 수정 후 delayed first snapshot에서 controls/actions가 disabled이고 persisted meal/alarm draft가 먼저 나타난 뒤 편집 가능해지는지 검사한다.
3. RA-02 수정 후 정상 archive/cache positive control과 marker/header만 유지한 변조 cache, archive 변조, framework executable 변조 negative control을 실행한다.
4. 수정된 최종 후보를 새로 freeze/hash한 뒤 Code Review를 다시 수행하고 `scripts/verify-local.sh --with-emulator` 전체를 한 번 실행한다. 0 tests/skips, final AC05 observer 결과, host 87/iOS 141/Android 144/Xcode 22 계열의 최신 결과를 새 후보에 묶는다.
5. 실제 backup restore, physical device/arm64, signing/deployment는 계속 `NOT_RUN`이며 별도 배포 승인 없이는 PASS로 승격하지 않는다.

## Review limits

- 이번 역할은 read-only static/evidence review이며 새 build/full suite/native capture를 실행하지 않았다.
- AC05 판단은 승인된 process-attributed packet observation + relevant capability audit 기준에 한정한다. universal failed-API interception이나 host-network-disabled 조건을 새로 추가하지 않았다.
- `__preview.dylib`는 audit에는 app-owned image로 포함됐지만 launcher의 load commands는 runtime `iosApp.debug.dylib`만 로드하고 preview image는 직접 로드하지 않는다. installed identity가 실제 flow의 launcher/debug dylib/SQLCipher bytes를 build/audit와 일치시킨 점을 AC05에 사용했다. 이후 dynamic load 가능성을 audit가 처분하지 못하면 AC05를 다시 `UNVERIFIED`로 내려야 한다.

Status: **NEEDS_CHANGES**
