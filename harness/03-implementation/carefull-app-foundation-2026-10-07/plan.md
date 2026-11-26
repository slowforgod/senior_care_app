# Implementation Plan — carefull-app-foundation-2026-10-07

담당: Implementation lead (Claude Sonnet 5.5; 수신증 `launch.requested.model = claude-sonnet-5-5`) · Orca task `task_839f28974f24`, dispatch `ctx_7b12a5cca9d7` · 작성 2026-10-08
후속 갱신 2026-10-08 오후: 사용자가 iOS 26.5 platform 설치를 승인·설치한 뒤 사용자 직접 지시로 Implementation을 이어서 진행했다(Claude Opus 5.5 세션, Orca lifecycle 메시지 없음). iOS 실행 크래시 원인·수정, Simulator UI 증거, iOS S8 일부(Keychain·백업 제외)를 추가했다. 아래 §6~§9는 이 후속 후보 기준으로 갱신했다.
후속 정정·보강 2026-10-09(task-id 동일, 새 Orca task `task_be2e8959c17f`): §10 참조.
입력: [scope.md](../../01-planning/carefull-app-foundation-2026-10-07/scope.md), [architecture.md](../../02-architecture/carefull-app-foundation-2026-10-07/architecture.md)(+ 계약·개인정보 감사, 플랫폼·보안 검토).

## 1. Plan 확인 (SKILL 1단계)

- **기준 HEAD:** `1dfb70f2fa446a392947d31b2fb445b20bdd8b4a` (commit 없음, D-12).
- **시작 시점 작업 트리:** [baseline-status.txt](baseline-status.txt)(`git status --short`)와 [baseline-sha256.txt](baseline-sha256.txt)(수정·미추적 파일 SHA-256; 삭제 6건은 파일 없음으로 제외). 사용자 기존 변경 — product 1개/research 2개 수정, reviews·superpowers·testing 삭제, AGENTS/CLAUDE/MVP-개요/data/harness/orca_plan/출처 레지스트리/.docx 미추적 — 은 보존한다. 이 task가 수정할 수 있는 기존 파일은 D-09의 3개 문서(T1)뿐이다.
- **코드 baseline:** 제품 Kotlin/Swift/Gradle/schema/테스트 코드 없음. 모든 파일이 새로 생긴다.
- **명시된 결정:** D-01~D-12, S1~S8, AC-01~AC-14(APPROVED/UNVERIFIED). **구현상 가정:** 라이브러리 버전은 G1/G2 실제 build로 확정(아래 §6 기록).
- **선행 결정 필요 여부:** 시작 시점에는 없음. G1/G2가 반복 실패하면 Architecture §7의 질문(Intel→ARM 호스트 또는 범위 조정)으로 BLOCKED 보고한다. 자동 결정하지 않는다.
- **환경(G0) 확인 2026-10-08:** x86_64 / Intel i9-9880H, JDK 21.0.12.1, Xcode 26.5(17F42), iOS 26.0 Simulator(iPhone 17 Pro `524954FC-…`), Android SDK platform 34·35, build-tools 35.0.0/35.0.1/36.0.0, Gradle 8.14.5, Python 3.11.7(anaconda)+jsonschema 4.19.2, AVD `Medium_Phone_API_36`(emulator/adb는 PATH에 없고 SDK 경로 직접 사용 여부는 T6에서 확인), Maven Central·Google Maven HTTP 응답 확인(빌드 의존성 해석용; 앱 런타임 외부 전송 아님).
- **환경 추가(후속, 사용자 승인):** Xcode 26.5용 iOS 26.5 platform 설치됨. Simulator `iPhone 17 Pro (CEB78CCC-1804-44BB-83EB-3436F44A5E8A)`, iOS 26.5. `verify-local.sh`의 기본 `SIM_ID`를 이 기기로 바꿨다(`CAREFULL_SIM_ID`로 재지정 가능).

## 2. 협업 결정

**담당자 단독(L).** 조건부 subagent는 배정하지 않는다. 이유: 공유 계약(T3/T4)이 아직 없고, G1/G2 gate 결과에 따라 모든 후속 파일이 바뀔 수 있으며, 공용 Gradle 파일을 L이 순차로 편집해야 해서 독립 병렬 이득이 작다. G1/G2 통과 후 T4 FREEZE 이후에도 이득이 입증되지 않으면 계속 단독으로 진행한다(변경 시 이 문서의 §4에 기록). 아래 D/A 소유권 표기는 Architecture 명칭을 따르되 소유자는 모두 L이다.

## 3. Task 분해 → AC 매핑

| Task | AC | 선행 | 동작·파일(소유자 L) | 검증 |
|---|---|---|---|---|
| T0 | AC-14 | — | 이 문서, baseline-*, G0 | status/HEAD/hash 기록 |
| T1 (S1) | AC-14 | T0 | `product/MVP-요구사항.md`, `research/데이터-모델-RAG-실험-구현-순서.md`, `product/고혈압-당뇨병-케어-흐름.md` D-09 충돌 문구만 | 전후 diff |
| T2 (S2, G1/G2) | AC-01, AC-12(G2) | T0 | root Gradle/wrapper/catalog/properties/.gitignore, `composeApp/build.gradle.kts`, Android/iOS entrypoint·manifest, `iosApp/**`, `scripts/verify-local.sh`, `docs/build-toolchain.md`, cipher smoke | G1: host test(>0), iosX64Test(>0), APK, framework, Xcode build. G2: cipher smoke |
| T3 (S3) | AC-02, AC-03 | T2 | `contracts/mvp-v1/**`, `scripts/verify-contracts.py`, `commonMain/contract/**`, `commonTest/contract/**`, `commonTest/fixtures/**` | schema runner, 양 target ContractFixtureTest |
| T4 (S4~S6) | AC-04..07, 09..11 | T1, T2/G1, T3 | `core/time/**`, `domain/**`, `data/CareRepository.kt`, `data/SyncEventStore.kt`, 타입, commonTest 계약 suite | 양 target test; FREEZE 기록 |
| T5 (S7) | AC-06..09 | T4 FREEZE | `data/memory/**`, `feature/medication/**`, 테스트 | VM/memory suite, Simulator flow(G5) |
| T6 (S8) | AC-09..13 | T4 FREEZE, G2 | `data/local/**`, `sqldelight/**`, `platform/**`, backup XML, native 보안 테스트 | G3/G4 |
| T7 통합 | AC-01, 08, 14 | T5, T6 | `app/**`, entrypoints, verify scripts, evidence | §9 전 명령 |

## 4. 공유 계약 (동결 원본 = Architecture §3~§6)

`sync-event` v1.0 schema + golden(§3.1~3.2), `ApplySyncResult` 판정 순서(§3.3), `AppClock`/`calculateOccurrence`(§4.1), `CareRepository`/`SyncEventStore`(§4.3), `PlatformPersistence` 결과 sealed(§6). 구현 중 변경이 필요하면 이 표에 이유·영향 AC를 추가 기록한다(현재 변경 없음).

## 5. 파일 소유권·병합 순서

모든 새 파일은 L 단독 소유, 병렬 작업자 없음, 동시 수정 없음. 병합 순서: T0 → T1 + T2 → T3 → T4 → FREEZE → T5/T6(순차) → T7 → Review 인계. 기존 파일 중 수정 허용: T1의 3개 문서만(`.gitignore`는 tracked 파일이라 build 산출물 패턴만 append).

## 6. 구현 기록 (Task별 결과·증거)

증거 로그는 [evidence/](evidence/)에 복사했다(원본 `build/evidence/`, gitignore). 후보 파일 SHA-256: [candidate-sha256.txt](candidate-sha256.txt).

| Task | 결과 | 핵심 증거 |
|---|---|---|
| T0 | DONE | 기준 HEAD·상태·hash 기록(§1). G0 읽기 확인 |
| T1 | DONE | D-09 문구 6곳만 수정(아래 §7) |
| T2 / G1 | DONE (iosX64 범위) | Gradle 쪽: Kotlin 2.3.10 / CMP 1.10.3 / AGP 8.13.2 / Gradle 8.14.5, iosX64. Xcode 쪽: iOS 26.5 platform 설치 후 `xcodebuild … build` PASS, 앱 설치·실행·렌더링 확인(아래 §6.1 크래시 수정 후). 이전 BLOCKED_ENV 로그는 [evidence/g1-xcode*.log](evidence/)에 이력으로 남김 |
| T3 | DONE | `contracts/mvp-v1/sync-event.schema.json` 하나, valid 14 / invalid 45(+duplicate-key·float·array·not-json). `scripts/verify-contracts.py` 통과, Kotlin `ContractFixtureTest` 양 target 통과, canonical 본문·SHA-256 golden은 Python으로 독립 계산 |
| T4 | DONE | AppClock/알람 계산/`CareEngine`(순수 규칙)/`CareRepository`·`SyncEventStore`. 아래 FREEZE |
| T5 | PARTIAL | in-memory adapter·ViewModel·Compose 화면 구현, VM/계약 테스트 양 target 통과. **Simulator에서 실제 실행:** XCUITest가 식사 3개→식후 30분→저장→오늘 일정(08:30/12:30/18:30 예정)→알람 열기(상태 불변)→복용함 선택→`응답함: 복용함`까지 통과, 스크린샷 [evidence/screens/](evidence/screens/). 2026-10-09: 최대 글자 label 겹침·키보드 미닫힘 수정, XCUITest 단언 추가(§10.3). Android 에뮬레이터에서 앱 화면 실행은 여전히 안 함 |
| T6 / S8 | PARTIAL | **Android:** 이전 후보에서 Emulator instrumentation 85건 PASS. 2026-10-08 최종 후보는 에뮬레이터 환경 문제로 재실행 불가였으나, 2026-10-09 최종 후보에서 85건 PASS(§10.4). **iOS:** Keychain DB secret provider(`IosSecureKeyProvider`)와 백업 제외(`IosBackupExclusion`)를 구현, 앱 호스트 XCTest 6건 + iosX64Test 3건으로 실제 read-back PASS. **iOS SQLCipher·iOS SQL adapter·암호화 DB 열기는 MISSING → 명시적 보류 spike(§10.5)** |
| T7 | PARTIAL | `scripts/verify-local.sh`가 Info.plist 검사·XCTest/XCUITest·xcresult 건수 검사를 포함하도록 확장, `scripts/gen-ios-project.rb` 추가. iOS 단계 전부 PASS. `--with-emulator` 실행은 Android 에뮬레이터 환경 문제로 exit 1(§7) |

### 6.1 iOS 실행 크래시 — 원인과 수정 (후속)

- **증상:** Xcode build 성공 후 앱이 실행 즉시 종료(`EXC_BAD_ACCESS / SIGSEGV`, fault 위치 `libunwind.dylib` `_Unwind_RaiseException`). `simctl launch --console`은 pid만 출력하고 Kotlin 예외 문구가 나오지 않았다([evidence/ios-crash-console-launch.log](evidence/ios-crash-console-launch.log)).
- **근거:** 이후 crash report의 faulting thread가 symbolicate되어 `androidx.compose.ui.uikit.PlistSanityCheck.performIfNeeded` → `ThrowException` → `__cxa_throw` → `_Unwind_RaiseException`(libdispatch utility-QoS 큐)임을 확인했다([evidence/ios-crash-analysis.txt](evidence/ios-crash-analysis.txt); 같은 stack 3회 재현). 빌드된 dylib의 UTF-16 문자열에서 던지는 메시지 "`Info.plist` doesn't have a valid `CADisableMinimumFrameDurationOnPhone` entry …"를 추출했고, 생성된 Info.plist(`plutil -p`)에 해당 키가 없음을 확인했다. 즉 Kotlin 예외는 CMP의 Info.plist 검사이고, dispatch 스레드에서 unwind 중 SIGSEGV로 나타났다.
- **원인 분류:** 제품(빌드 설정) 결함. `GENERATE_INFOPLIST_FILE=YES`만 쓰고 CMP가 요구하는 키를 넣지 않았다. 앞의 가설 (1) 앱 코드 예외, (3) x86_64 unwind 문제, (4) 링크 설정은 stack이 PlistSanityCheck를 가리켜 기각했다(bisect 불필요).
- **수정:** `iosApp/iosApp/Info.plist`(키 1개: `CADisableMinimumFrameDurationOnPhone=true`)를 추가하고 `INFOPLIST_FILE`로 생성 Info.plist에 병합. 검사를 끄는 `ComposeUIViewController` 설정은 쓰지 않았다. 수정 후 앱 프로세스 유지·새 crash report 없음·화면 렌더링 확인.
- **회귀 방지:** `verify-local.sh`가 빌드된 앱 Info.plist의 키를 PlistBuddy로 검사하고, XCUITest `testLaunchRendersMedicationScreen`이 실제 실행·첫 화면 렌더링을 확인한다. commonTest로는 재현할 수 없는 Info.plist 원인이라 공통 단위 테스트는 추가하지 않았다.
- **같이 발견·수정한 화면 결함:** 첫 실행 스크린샷에서 제목이 상태 표시줄/Dynamic Island와 겹쳤다(`ContentView`가 `.ignoresSafeArea()`이고 Compose root가 inset을 적용하지 않음). `App.kt`에서 `Surface(fillMaxSize)` + `safeDrawingPadding()`으로 수정(Android targetSdk 35의 edge-to-edge에도 해당). XCUITest가 제목 y=78pt(이전 약 16pt)를 확인.

**FREEZE (T4):** `CareRepository`(observeSnapshot/saveSchedule/recordResult/deleteAll), `SyncEventStore`(pending/applyRemote), `ApplySyncResult`, `CareCommand`·`MutationResult`·`RejectionReason`, `CareSnapshot`은 Architecture §4.3 그대로이며 구현 중 변경하지 않았다. 계약 변경 없음.

### Architecture 대비 구현 선택·이탈 (Code Review가 볼 것)
1. **SQLDelight 미사용.** Android는 SQLCipher API를 직접 쓰고 같은 `CareEngine` 규칙을 SQL 트랜잭션 하나로 영속화한다(`SqlCareStore`). 이유: iOS 쪽을 실행 검증할 수 없어 공통 SQLDelight 계층의 이점이 없다. 영향 AC: AC-09~13. 매 action마다 전체 테이블을 delete+insert로 재기록한다(소량 합성 데이터 기준 spike).
2. **SQLCipher `net.zetetic:sqlcipher-android` 4.9.0**(4.19.x는 compileSdk 36 요구, 미설치). 라이선스·출처 검토는 사람 확인 필요.
3. **ID는 operationId에서 결정적으로 파생**(`derivedUuid`)해 command 재시도가 같은 event/record ID를 만든다. Architecture의 "고정 event ID 목록" 대신 파생 방식 — 외부 계약 불변.
4. **도메인 제한:** 상대 알람 간격은 1..1440분(wire는 더 넓음). 초과는 거부하며 30분으로 대체하지 않는다. 원격 적용에서 1440 초과는 `ContractError`.
5. 알람 삭제·변경 시 이전 고정 알람 정리는 범위 밖(저장은 upsert 전용). 전체 삭제만 지원.
6. `InMemoryCareStore.beforeCommit`/`SqlCareStore.afterTableWrite`는 실패 주입용 production 훅(성공을 강제하는 API 아님).
7. `AppContainer`는 `InMemoryDemo`만 구성한다. 암호화 저장소는 앱 composition에 연결하지 않았고 독립 instrumentation graph로만 검증했다(Architecture §6과 동일).
8. 빌드 설정: 수동 `dependsOn(commonTest)`는 default hierarchy를 끊어 iOS 컴파일을 깨뜨림(발견 후 `srcDir` 방식으로 교체, 최종 후보에서 재검증).
9. **(후속) Simulator 빌드 서명:** Architecture §9 명령의 `CODE_SIGNING_ALLOWED=NO` 대신 프로젝트 기본값을 ad-hoc "Sign to Run Locally"(`CODE_SIGN_IDENTITY=-`, team/계정 없음, Simulator 전용)로 바꿨다. 근거: 서명 없이 실행하면 앱 호스트 XCTest에서도 Keychain이 `errSecMissingEntitlement(-34018)`을 반환했다([evidence/ios-hosted-keychain-unsigned-34018.log](evidence/ios-hosted-keychain-unsigned-34018.log)). `CODE_SIGNING_ALLOWED=NO`로도 앱 build·실행 자체는 된다. 영향 AC: AC-12/13 iOS.
10. **(후속) Keychain 시험 위치:** Kotlin/Native `iosX64Test` 실행 파일(simctl standalone)에서는 Keychain이 `errSecNotAvailable(-25291)`이라([evidence/iosX64Test-keychain-standalone-errSecNotAvailable.log](evidence/iosX64Test-keychain-standalone-errSecNotAvailable.log)) Keychain 사례는 앱 호스트 XCTest(`iosApp/iosAppTests`, Swift)로 옮겼다. 파일 백업 제외 사례는 `iosX64Test`와 앱 호스트 양쪽에서 실행. Swift 테스트는 Kotlin provider 결과와 별개로 Security/Foundation API로 독립 read-back한다.
11. **(후속) iOS 실패 타입:** `PersistenceFailure`/`KeyResult`는 Android처럼 platform source set(iosMain)에 두었고 iOS에는 `BackupExclusionFailed`가 있다. 공통 계약(CareRepository/SyncEventStore/sync-event)은 변경하지 않았다. iOS adapter는 앱 composition에 연결하지 않았다(암호화 DB가 없으므로 `PlatformPersistence` 조합 없음).
12. **(후속) Xcode project 생성기:** `iosApp/iosApp.xcodeproj`는 `ruby scripts/gen-ios-project.rb`(xcodeproj gem 1.27.0)로 재생성한다. target 3개(`iosApp`, `iosAppTests` 앱 호스트, `iosAppUITests`), 모두 x86_64 Simulator.

### T1 문서 수정 상세 (D-09; 기존 사용자 변경은 보존)
- `product/MVP-요구사항.md`: §1 "Android 시제품" → "iOS(iPhone) 시제품"; §6.3 시스템 상태에 `응답함` 추가 + 설명 한 문장; §11-10 끝에 "결정(2026-10-07): 빌드 + 자동 테스트까지".
- `research/데이터-모델-RAG-실험-구현-순서.md`: §3.2 표 `system_status`에 `responded`/`응답함` 추가; §11-10 끝에 같은 결정 문구.
- `product/고혈압-당뇨병-케어-흐름.md`: 제목 아래 비규범·후속 범위 안내 인용문 1개 추가.
- `.gitignore`(tracked)에 build 산출물 패턴 append.
- 기준 hash 비교: baseline 25개 중 23개 불변, 2개(위 product/research 문서)만 변경. 삭제된 6개 파일 상태 그대로, 새 commit 없음.

## 7. Self-Check (SKILL 5단계)

환경: Intel i9-9880H(x86_64), macOS, JDK 21.0.12.1, Xcode 26.5(17F42) + iOS 26.5 platform, Simulator iPhone 17 Pro iOS 26.5(`CEB78CCC-…`), Gradle 8.14.5, AVD `Medium_Phone_API_36`(x86_64 google_apis_playstore). 후보 = HEAD `1dfb70f` + 작업 트리(§8, [candidate-sha256.txt](candidate-sha256.txt) 127개). 최종 후보의 마지막 소스 수정 16:06:20 이후 아래 두 번의 전체 실행을 했고, 실행 뒤 후보 hash 127개 전부 일치를 다시 확인했다.

1. `./scripts/verify-local.sh` → **exit 0**, 13단계 전부 PASS ([evidence/verify-final-ios-noemu.log](evidence/verify-final-ios-noemu.log)).
2. `./scripts/verify-local.sh --with-emulator` → exit 1. iOS·Gradle 단계는 1과 같이 전부 PASS, **Android instrumentation 단계만 FAIL(환경)** ([evidence/verify-final-ios.log](evidence/verify-final-ios.log)).

| 명령/단계 | 결과 (최종 후보) |
|---|---|
| `python3 scripts/verify-contracts.py` | PASS: schemas=1 valid=14 invalid=45 failures=0 |
| `./gradlew :composeApp:testDebugUnitTest` | PASS: 56 tests, skipped 0, failed 0 |
| `./gradlew :composeApp:iosX64Test` | PASS: 59 tests(공통 56 + `IosBackupExclusionTest` 3), skipped 0, failed 0 |
| `./gradlew :composeApp:assembleDebug` | PASS |
| `./gradlew :composeApp:linkDebugFrameworkIosX64` | PASS |
| `xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -destination 'platform=iOS Simulator,id=CEB78CCC-1804-44BB-83EB-3436F44A5E8A' -derivedDataPath build/ios-derived build` | PASS (ad-hoc Simulator 서명, 이탈 9) |
| 빌드된 앱 Info.plist `CADisableMinimumFrameDurationOnPhone` | PASS (`true`) |
| `xcodebuild … -resultBundlePath build/evidence/ios-uitest.xcresult test` | PASS: xcresult tests=9 passed=9 failed=0 skipped=0 — `iosAppTests.KeychainBackupTests` 6건 + `iosAppUITests.CarefullFlowUITests` 3건 |
| `./gradlew :composeApp:connectedDebugAndroidTest` | **FAIL(환경, 제품 테스트 0건 실행)**: ddmlib `ShellCommandUnresponsiveException`으로 에뮬레이터 속성 조회 실패 → "Unknown API Level", "0 of which were compatible". 3회 재시도(에뮬레이터 cold boot·4GB 포함) 모두 동일([evidence/android-connected-blocked-env.log](evidence/android-connected-blocked-env.log)). 대체로 `adb shell am instrument`를 직접 실행했으나 테스트 프로세스가 시작 중 ANR로 종료(`failed to complete startup`, 0건)([evidence/android-am-instrument-blocked-env.log](evidence/android-am-instrument-blocked-env.log)). 같은 시점 guest는 system_server 사망·Bluetooth abort 반복·GMS provider timeout 등 정상 상태가 아니었다 |
| Clock 직접 호출 검색(commonMain) | PASS(0건) |
| `git diff --check` | PASS |
| 기준 hash(`shasum -c baseline-sha256.txt`) | 25개 중 23개 일치, 불일치 2개는 D-09 문서(이전과 동일) |

**Simulator 관찰(자동, XCUITest; 스크린샷 [evidence/screens/](evidence/screens/)):**
- `01-launch`: 첫 화면, 제목이 상태 표시줄 아래(y=78pt).
- `02-inputs` → `03-saved-today`: 08:00/12:00/18:00 입력, 식후 기본 30분, 저장 → "저장했습니다.", 08:30·12:30·18:30 "예정".
- `04-result-choices`: 알람 열기 후 상태 변화 없음 확인, 결과 버튼 3개.
- `05-result-recorded`: "기록했습니다.", 08:30 "응답함: 복용함", 나머지 "예정" 유지.
- 터치 프레임(pt): save 370×56, open_alarm 370×56, result_taken/skipped/unsure 각 370×56 (모두 ≥44pt 단언 PASS).
- `06/07-large-text`(`UICTContentSizeCategoryAccessibilityXXXL`): 제목 높이 37.7→67.7pt, save 370×61pt로 Dynamic Type 반영 확인. **결함:** 알람 간격 입력의 floating label("식사 몇 분 후 (기본 30분)")이 2줄로 줄바꿈되며 위의 식전/식후/시각 지정 chip 영역과 겹친다. 기능(탭·저장)은 동작.
- 관찰(결함 아님, QA 확인용): 시간 입력에 일반(한글) 키보드가 뜨고 저장 후에도 키보드가 닫히지 않는다. 화면 내용은 키보드 위로 inset된다.

**iOS 보안 read-back(앱 호스트 XCTest, Simulator Keychain 실물):** `KEYCHAIN_READBACK accessible=aku sync=0 valueBytes=32`(독립 `SecItemCopyMatching`; `aku` = `kSecAttrAccessibleWhenUnlockedThisDeviceOnly`), 재사용 시 같은 32바이트, DB 있음+key 없음 → `KeyMissing`이고 항목 생성 안 됨, 약한 접근성(`AfterFirstUnlock`)·길이 16 항목 → `KeyAccessFailed`이고 기존 항목 값·속성 보존. 백업: 앱 컨테이너 `Library/Application Support/CarefullStore` 디렉터리와 그 안의 `carefull.db`, `-wal`, `-shm`(합성 marker 파일) 모두 `isExcludedFromBackup=true` read-back, 새 파일은 `false`(음성 대조군).

테스트 중 발견·수정한 결함(원인 구분, 후속): Info.plist 키 누락으로 실행 크래시(제품/빌드 설정 결함, §6.1), safe area 미적용으로 제목이 상태 표시줄과 겹침(제품 결함, 수정), `isExcluded`가 없는 경로에 `false`를 반환(제품 결함: 없는 파일은 null로 수정 — 테스트 기대가 먼저 실패해 발견), standalone test binary의 Keychain `-25291`과 무서명 앱의 `-34018`(환경, 시험 위치·서명 방식 변경으로 해결). 실패한 중간 후보의 PASS는 최종 후보 증거에 섞지 않았다.

## 8. 후보 상태·변경 파일 소유

- **Review base:** HEAD `1dfb70f2fa446a392947d31b2fb445b20bdd8b4a` + 시작 시점 작업 트리([baseline-status.txt](baseline-status.txt), [baseline-sha256.txt](baseline-sha256.txt)).
- **Candidate:** 위 base + 이번 task 변경(commit·staged 없음, 전부 unstaged/untracked). 식별: [candidate-sha256.txt](candidate-sha256.txt) 127개 파일(생성 방법: `composeApp contracts scripts docs iosApp gradle gradlew gradlew.bat build.gradle.kts settings.gradle.kts gradle.properties`의 untracked 파일 + `.gitignore product research`의 수정 tracked 파일의 SHA-256).
- **이번 task가 만든 untracked:** `build.gradle.kts` `settings.gradle.kts` `gradle.properties` `gradle/**` `gradlew` `gradlew.bat` `composeApp/**` `contracts/**` `iosApp/**` `scripts/**` `docs/build-toolchain.md` 및 이 task 디렉터리. 소유자는 모두 L.
- **후속에서 바뀐 파일(이전 후보 119개 대비):**
  - 신규: `iosApp/iosApp/Info.plist`(크래시 수정), `iosApp/iosAppUITests/CarefullFlowUITests.swift`(XCUITest 3건), `iosApp/iosAppTests/KeychainBackupTests.swift`(앱 호스트 XCTest 6건), `composeApp/src/iosMain/kotlin/carefull/platform/IosSecureKeyProvider.kt`, `…/IosBackupExclusion.kt`, `composeApp/src/iosTest/kotlin/carefull/platform/IosBackupExclusionTest.kt`, `scripts/gen-ios-project.rb`.
  - 수정: `composeApp/src/commonMain/kotlin/carefull/app/App.kt`(safe area), `iosApp/iosApp.xcodeproj/project.pbxproj`·`xcshareddata/xcschemes/iosApp.xcscheme`(생성기로 재생성: Info.plist, 테스트 target 2개, ad-hoc 서명), `scripts/verify-local.sh`(기본 SIM_ID, Info.plist 검사, XCTest/XCUITest·xcresult 건수 단계, `CODE_SIGNING_ALLOWED=NO` 제거), `docs/build-toolchain.md`.
- **이번 task가 수정한 tracked:** `.gitignore`, `product/고혈압-당뇨병-케어-흐름.md`, `product/MVP-요구사항.md`·`research/데이터-모델-RAG-실험-구현-순서.md`(D-09 문구만). 후속에서 tracked 파일 추가 수정 없음.
- 사용자 기존 변경(`research/연구윤리-및-동의-절차.md` 수정, `reviews/`·`superpowers/`·`testing/` 삭제, AGENTS/CLAUDE/harness/orca_plan/data/docx 등)은 손대지 않았다. commit 없음.
- subagent 미사용(§2).

## 9. AC 상태와 Handoff

| AC | 상태 | 근거 / 미검증 |
|---|---|---|
| AC-01 | DONE | 최종 후보에서 `./scripts/verify-local.sh` exit 0: host 56·iosX64 59(skip 0), APK, iosX64 framework, Xcode Simulator build, Simulator XCTest 9건. 앱 실행·렌더링 확인. iosX64(Intel)만이며 ARM은 범위 밖 |
| AC-02 | DONE | runner 통과, 외부 schema 1개 |
| AC-03 | DONE | 양 target round-trip·거부·canonical golden; Content/Delivery는 비직렬화 fixture |
| AC-04 | DONE | `AlarmCalculatorTest` 양 target |
| AC-05 | DONE | 자정 전/후 날짜, 입력 불변 |
| AC-06 | DONE | 고정 Clock 테스트, commonMain 시스템 시계 호출 0건 |
| AC-07 | DONE | repo·VM 테스트 + Simulator XCUITest: 알람 열기 후 상태 문구 불변, 선택 시에만 `응답함` |
| AC-08 | PARTIAL | (2026-10-09 갱신: 최대 글자 label 겹침·키보드 미닫힘 결함은 수정·XCUITest 통과, §10.3. 아래 '미충족' 중 label 항목은 해소) Simulator에서 식사 3개→식후 30분→저장→오늘→결과 흐름이 repository snapshot 표시로 통과(XCUITest), 결과·저장·열기 버튼 실제 frame 370×56pt, 최대 글자에서 Dynamic Type 반영·save 61pt. **미검증:** 작은 화면 기기·dark mode·VoiceOver label/role/focus 수동 관찰 NOT_RUN, 오류 화면(Simulator) NOT_RUN, Android 화면 실행 NOT_RUN |
| AC-09 | PARTIAL | VM·memory(양 target)·Android SQL rollback(이전 후보 Emulator) PASS. iOS SQL 없음(MISSING), Simulator 오류 화면 NOT_RUN. Android SQL은 최종 후보(2026-10-09) 85건 PASS(§10.4) |
| AC-10 | PARTIAL | 공유 계약 suite: memory 양 target(최종 후보) PASS, Android 암호화 SQL은 최종 후보 PASS(§10.4). iOS SQL adapter MISSING(보류 spike, §10.5) |
| AC-11 | PARTIAL | memory 양 target PASS, Android SQL 최종 후보 PASS. iOS MISSING(보류 spike) |
| AC-12 | PARTIAL | Android: 최종 후보 PASS(cipher_version, wrong key, envelope 삭제·변조, raw marker 등; §10.4). iOS: Keychain DB secret 생성/재사용/fail-closed(`KeyMissing`, 약한 속성·길이 거부, 덮어쓰기 없음) 실물 PASS. **iOS SQLCipher·암호화 DB·raw marker 검사 MISSING — 보류 spike(§10.5), NOT_RUN** |
| AC-13 | PARTIAL | iOS: Keychain `WhenUnlockedThisDeviceOnly`·`synchronizable=false` 독립 read-back PASS, 앱 컨테이너 store 디렉터리+db/wal/shm(합성 파일) `isExcludedFromBackup=true` read-back PASS(음성 대조군 포함). 실제 SQLCipher DB와 그 sidecar에 대한 적용, reopen/recreate 재적용은 iOS DB가 없어 NOT_RUN. Android: 규칙·경로 검사 최종 후보 instrumentation PASS. 실제 backup restore NOT_RUN |
| AC-14 | DONE | 금지 필드 0건(신규 파일 포함 수동 확인: Keychain에는 무작위 secret만, 백업 테스트 파일은 합성 marker), 기존 변경 hash 보존(수정 2개는 D-09), commit 없음 |

```text
Task / Approved plan / Architecture: carefull-app-foundation-2026-10-07 / scope.md (D-01~D-12) / architecture.md + 두 검토 보고서
Review base / Candidate: HEAD 1dfb70f + 시작 작업 트리 / 위 + 이 task의 unstaged·untracked 변경 (candidate-sha256.txt, 127개)
Acceptance: §9 표 (DONE: AC-01~07, AC-14 / PARTIAL: AC-08~13)
Changed files: §8 (후속 변경 목록 포함)
Tests: commonTest 56건(host) / 59건(iosX64, iOS 백업 3건 포함), Simulator XCTest 9건(Keychain·백업 6 + XCUITest 3), Android instrumentation 85건(최종 후보 2026-10-09 PASS)
Self-Check: §10.4 (verify-final2.log exit 0 + android-connected-final.log exit 0); §7은 2026-10-08 이력
Contract changes / Remaining risks: 공유 계약 변경 없음; 이탈 12가지(§6); 아래 위험
Basic QA targets: Simulator 수직 흐름 재현, 최대 글자 label·키보드 수정 확인, 작은 화면·dark mode·VoiceOver, 오류 표시, Android 에뮬레이터에서 앱 실행과 instrumentation 재실행, iOS Keychain/백업 read-back
Status: NEEDS_CHANGES
```

### Status 판단과 남은 위험 (2026-10-08 기록 — 현재 상태는 §10.6이 우선)
- **NEEDS_CHANGES 사유(구현 누락·결함):** (1) iOS SQLCipher·iOS 암호화 저장소가 없다(AC-09~13 iOS 절반 MISSING). (2) 최대 글자에서 입력 label이 chip과 겹치는 AC-08 결함. 이 둘은 환경 부족이 아니라 구현이 남은 항목이다. 여기에 (3) 최종 후보에서 Android instrumentation을 실행하지 못했다(BLOCKED_ENV). 최종 후보의 Android 쪽 차이는 `App.kt`(UI 루트, instrumentation 대상 아님)뿐이지만, 이전 후보 PASS를 최종 후보 PASS로 쓰지 않는다.
- **iOS SQLCipher MISSING의 정확한 사유:** 설정된 저장소(Maven Central/Google)에 Kotlin/Native·iOS용 SQLCipher artifact가 없고, 캐시된 `net.zetetic:sqlcipher-android`(4.9.0/4.19.1)는 Android `.so`만 담는다. iOS에 연결하려면 SQLCipher C 소스(zetetic/sqlcipher, GitHub)를 vendoring해 amalgamation+CommonCrypto로 빌드하거나 CocoaPods/SPM 의존성을 추가해야 한다. 둘 다 새 제3자 소스 출처·라이선스 결정이고 Architecture G2가 "license/source provenance"를 종료 조건으로 두므로 승인 없이 진행하지 않았다. 평문 SQLite fallback은 만들지 않았다. 추가로 iOS용 SQL adapter(Android `SqlCareStore` 대응, cinterop sqlite3 API)와 보안·계약 native suite가 필요하다.
- **필요한 사용자 결정(정확한 질문):** "iOS SQLCipher를 (a) zetetic/sqlcipher 공개 소스를 저장소에 vendoring해 빌드, (b) CocoaPods `SQLCipher` 또는 SPM 패키지 추가, (c) 이번 foundation 범위에서 제외하고 후속 task로 미루기 중 어느 방식으로 진행하시겠습니까? (a)/(b)는 라이선스·출처 확인이 필요합니다." 영향: AC-09~13 iOS 절반.
- **최대 글자 label 겹침:** 수정은 입력 label 배치 변경(예: label을 입력란 위 별도 Text로)이라 화면 디자인 결정이 포함된다. AGENTS.md에 따라 새 UI 디자인은 하지 않았고, 최소 수정 방향만 기록한다.
- Android 에뮬레이터: 이 호스트의 Play 이미지 AVD가 부팅 후 40분 이상 GMS 갱신·ANR로 포화되어 ddmlib가 기기를 인식하지 못했다. 다른 시점 또는 google_apis(비 Play) 이미지에서 `./scripts/verify-local.sh --with-emulator` 재실행이 필요하다.
- Keystore 하드웨어 보호·StrongBox·생체 인증, iOS Keychain의 실기기 보호 수준은 주장하지 않는다. Simulator Keychain 결과를 실기기 보증으로 확대하지 않는다. Simulator 서명은 ad-hoc(계정 없음)이다.
- NOT_RUN: 실기기, 실제 iCloud/iTunes/Android backup restore, 서버/ack, 장기 migration·key rotation, 참여자 배포, dark mode, VoiceOver.
- 호스트 부수 영향(후속): Simulator `CEB78CCC…`에 앱·테스트 runner 설치, Keychain 테스트 항목은 테스트마다 삭제, 앱 컨테이너 `CarefullStore`는 테스트 후 삭제. Android 에뮬레이터를 두 번 부팅·종료했다(시작 시 꺼져 있었음). 에뮬레이터 부하를 줄이려 Simulator를 잠시 종료했다가 다시 부팅해 원래 Booted 상태로 돌려놓았다. Xcode 구성요소 추가 설치 없음.
- (2026-10-08 기록, §10.6으로 대체) 다음 담당자: Code Review. 위 두 구현 누락은 Implementation으로 되돌아올 항목이므로 Review는 현재 후보의 결함·이탈(특히 §6 이탈 9~12, `IosSecureKeyProvider`의 fail-closed 경로, `verify-local.sh` 변경)을 읽기 전용으로 검토하고, iOS DB 관련 AC는 MISSING으로 다룬다.

## 10. 후속 정정·보강 (2026-10-09, Claude Sonnet 5.5 `claude-sonnet-5-5`, Orca task `task_be2e8959c17f`, dispatch `ctx_41f8a63c7ba6`)

### 10.1 기록 정정 — `xcodebuild -downloadPlatform` 시도
- 이전 worker가 `xcodebuild -downloadPlatform`을 시도한 시점은 조정자의 "다운로드 금지" 회신 **이전**이며, 에스컬레이션을 보낸 **같은 shell 호출** 안이었다. 명령은 `-exportPath` 단계에서 실패했고 그 전에 다운로드·프로세스·볼륨이 생기지 않았다. 따라서 **회신 이후의 지시 위반으로 기술하지 않는다.**
- 증거 범위: 이 정정은 조정자 지시서가 제공한 사실이다. 해당 시도의 원본 로그는 [evidence/](evidence/)에 보존돼 있지 않아(`grep -i downloadPlatform|exportPath evidence/*` 일치 0건) 로그로 독립 확인하지 못했다. 보존된 로그는 설치 전 상태를 보여주는 `g1-xcode*.log`("iOS 26.5 is not installed")뿐이다.

### 10.2 플랫폼 설치와 크래시 수정 기록
- 사용자가 iOS 26.5 platform 설치를 승인했고 설치됐다. 로그 근거: `xcrun simctl list runtimes`에 `iOS 26.5 (26.5 - 23F77)`가 존재하고 이후 build·test가 그 Simulator에서 통과한다(§7, [evidence/verify-final2.log](evidence/verify-final2.log)). 승인 행위 자체의 기록은 이 저장소에 로그로 없고 사용자 직접 지시에 근거한다. 이번 task에서 platform을 추가 다운로드·설치하지 않았다.
- Xcode/Simulator 실행 크래시는 `iosApp/iosApp/Info.plist`에 `CADisableMinimumFrameDurationOnPhone=true`를 추가해 해결됐다. 근거: [evidence/ios-crash-analysis.txt](evidence/ios-crash-analysis.txt)(crash stack이 `PlistSanityCheck`), 수정 후 앱 실행·XCUITest 통과, `verify-local.sh`의 빌드 산출 Info.plist 키 검사 PASS(verify-final2.log). 위 로그가 보이는 범위 밖(다른 기기·OS)의 해소는 주장하지 않는다.

### 10.3 결정 불요 결함 2건 수정
- 파일: `composeApp/src/commonMain/kotlin/carefull/feature/medication/MedicationFlowScreen.kt`, `iosApp/iosAppUITests/CarefullFlowUITests.swift`. 도메인·공유 계약 변경 없음.
- **최대 Dynamic Type label 겹침:** floating label(줄바꿈 불가)을 입력란 위 일반 `Text`(`<tag>_label`)로 옮기는 `LabeledField`로 교체. 시각 디자인 결정이 아닌 겹침 해소 최소 수정(문구·크기 동일).
- **시간 입력 키보드 미닫힘:** 모든 입력에 `ImeAction.Done` + `onDone`에서 `clearFocus`/`keyboard.hide()`, 저장 버튼 클릭 시에도 먼저 닫음. 알람 간격 입력은 `KeyboardType.Number`(값 검증은 기존 도메인 그대로). 시간 입력은 콜론 때문에 기본 문자 키보드 유지.
- **테스트:** 이 프로젝트에 Compose UI 테스트 의존성이 없어(`composeApp/build.gradle.kts`) XCUITest에 추가했다: (a) 최대 글자에서 `offset_label`이 입력란과 chip 아래에서 겹치지 않음(`LARGE_TEXT_LAYOUT chip=(y324,h56) label=(y392,h45) field=(y441)` → chip 끝 380 ≤ label 392, label 끝 437 ≤ field 441), (b) 키보드가 뜬 것을 확인한 뒤 Return으로 닫힘, (c) 간격 입력 포커스 후 저장 버튼으로 닫힘. 스크린샷 [evidence/screens/08-large-text-offset-label.png](evidence/screens/08-large-text-offset-label.png) 육안 확인(겹침 없음). Android 키보드 동작은 자동 테스트가 없고 NOT_RUN(Android 화면 실행 안 함).

### 10.4 최종 후보 검증 (소스 마지막 수정 이후)
환경: 동일 호스트(Intel, Xcode 26.5, iOS 26.5 Simulator `CEB78CCC-…`). Android는 설치된 유일한 이미지 `android-36 google_apis_playstore x86_64`(AVD `Medium_Phone_API_36`)를 `-no-snapshot -wipe-data -no-window`로 cold boot(새 이미지 다운로드 없음; AVD 데이터만 초기화). 부팅·`sys.boot_completed=1`·SDK 36 확인 후 실행.

| 명령 | 결과 | 증거 |
|---|---|---|
| `./gradlew --no-daemon :composeApp:connectedDebugAndroidTest` | **PASS: 85 tests, failures 0, skipped 0, exit 0** | [android-connected-final.log](evidence/android-connected-final.log), [TEST-Medium_Phone_API_36(AVD) - 16-_composeApp-.xml](evidence/) |
| `./scripts/verify-local.sh` | **exit 0**, 13단계 PASS: schema valid14/invalid45, host 56(skip 0), iosX64 59(skip 0), APK, framework, Xcode build, Info.plist 키, Simulator XCTest 9/9(새 단언 포함), clock 검색 0건, `git diff --check` | [verify-final2.log](evidence/verify-final2.log) |

Android 실행은 마지막 UI 소스 수정 이후이며 그 뒤 소스 변경이 없다(이후 변경은 plan·evidence·hash 문서뿐). 이 emulator 실행에서 UI(`MedicationFlowScreen`)는 instrumentation 대상이 아니다.

### 10.5 보류된 후속 보안 spike — iOS SQLCipher / Keychain / 백업 통합
이 task에서 **하지 않는다**: SQLCipher C 소스 vendoring, CocoaPods/SPM 의존성 추가, 라이선스·출처 판단. 별도 후속 spike로 분리한다(§9 질문 (a)/(b)/(c)는 여전히 사용자 결정 대기, 영향 AC-09~13 iOS 절반). 범위: iOS 암호화 DB 열기, iOS SQL adapter + 공유 계약 suite, Keychain secret과 DB 연결(fail-closed 재검증), DB·WAL·SHM 실제 파일 백업 제외·재적용, raw marker 검사. 현재 상태: 기존 Keychain provider·백업 제외 read-back(합성 파일)만 PASS이며 AC-09~13의 iOS 부분은 **PARTIAL / NOT_RUN**이다.

### 10.5b 후보 hash 재생성
[candidate-sha256.txt](candidate-sha256.txt) 127개를 최종 소스 수정·검증 뒤 재생성했다(이전 126개 대비: `MedicationFlowScreen.kt`·`CarefullFlowUITests.swift` 변경, `research/정보-출처-레지스트리.md`(기존 사용자 untracked 파일)가 이전 목록에서 누락돼 추가됨). `shasum -c`로 재확인.

### 10.6 상태·AC·인계
| AC | 상태 | 변경 |
|---|---|---|
| AC-01 | DONE | 최종 후보 verify-final2 exit 0 |
| AC-02~07, AC-14 | DONE | 변동 없음(최종 후보 재실행 통과) |
| AC-08 | PARTIAL | label 겹침·키보드 수정 확인(§10.3). 작은 화면·dark mode·VoiceOver·Simulator 오류 화면·Android 화면 NOT_RUN |
| AC-09~11 | PARTIAL | Android SQL 최종 후보 PASS, iOS SQL MISSING(§10.5) |
| AC-12 | PARTIAL | Android PASS(최종 후보), iOS Keychain PASS, iOS SQLCipher NOT_RUN |
| AC-13 | PARTIAL | Android PASS, iOS 합성 파일 read-back PASS, 실제 DB 적용·restore NOT_RUN |

- **Status: NEEDS_CHANGES** (iOS SQLCipher/보안 경계 미완료). Foundation `READY_FOR_REVIEW`를 주장하지 않는다.
- 다음 담당자: 조정자/사용자 결정 gate(§9 (a)/(b)/(c) 질문). 모든 AC가 완료되기 전에는 Code Review로 넘기지 않는다.
- 남은 위험: 실기기·실제 backup restore·VoiceOver·dark mode·작은 화면 NOT_RUN; Simulator Keychain 결과를 실기기 보증으로 확대하지 않음; Android 에뮬레이터는 단일 Play 이미지(부팅 후 정상이었으나 이전 saturation 재발 가능).
- 부수 영향: AVD 사용자 데이터 wipe, Simulator `CEB78CCC` 재실행, 새 commit/reset/삭제 없음, subagent 없음.

## 11. 결정 기록 — SQLCipher Community Edition 라이선스·출처 gate 승인 (2026-10-09)

기록자: Claude Sonnet 5.5 `claude-sonnet-5-5`, Orca task `task_cc31e864b052`, dispatch `ctx_8095f6181ab8`. 승인 행위는 조정자 지시서가 전달한 사용자 결정에 근거하며, 이 저장소에 별도 로그는 없다.

| 항목 | 내용 |
|---|---|
| 결정일 | 2026-10-09 |
| 승인자·역할 | 사용자 — 이 개인 프로젝트의 단독 소유자(sole owner) |
| 승인 대상 | SQLCipher **Community Edition**의 license/provenance gate(Architecture G2의 "license/source provenance" 종료 조건 중 라이선스·출처 항목) |
| 적용 범위 | **향후** iOS 암호화 spike(§10.5)에 한정. 이 승인만으로 코드·의존성·소스가 추가되지 않는다. |

### 11.1 승인에 따르는 준수 의무
1. **공식 소스·버전 고정:** 공식 출처의 소스를 사용하고, 사용할 버전을 명시적으로 pin한다(구체 출처·버전은 spike 시작 시 기록).
2. **제3자 고지:** 필요한 제3자 고지(notice)를 배포 **전에** 사용자가 접근할 수 있게 한다.
3. **갱신·취약점 검토:** 의존성 갱신과 취약점 검토는 프로젝트 소유자의 책임으로 남는다.

### 11.2 이 승인이 하지 않는 것
- 소스 vendoring / CocoaPods / Swift Package Manager 중 **어느 것도 선택하지 않는다.**
- 상용·엔터프라이즈 라이선스에 대한 어떤 주장도 하지 않는다(Community Edition 범위에만 해당).
- AC 상태를 바꾸지 않는다. 의존성 추가·소스 vendoring·패키지 다운로드·제품 코드 변경 없음. Code Review는 시작하지 않았다.

### 11.3 유지되는 결정과 남은 기술 결정 (BLOCKED_DECISION)
- **유지:** iOS SQLCipher 작업은 통합 방식 선택 전까지 보류한다(§9, §10.5). §10.5의 "라이선스·출처 판단은 하지 않는다"는 이 task 범위 제한으로 유지되며, 라이선스·출처 gate 자체는 이 §11에서 승인됐다.
- **남은 선택(§9 질문 (a)/(b)/(c) 중 방식 부분):** (a) zetetic/sqlcipher 공개 소스를 저장소에 vendoring해 빌드, (b-1) CocoaPods `SQLCipher`, (b-2) Swift Package Manager 패키지, (c) 이번 foundation 범위에서 제외하고 후속 task로 연기 — 중 하나.
- **영향:** 선택 전까지 AC-09~13의 iOS 절반은 PARTIAL/NOT_RUN(§10.6)이며, Status는 `NEEDS_CHANGES`, Code Review로 넘기지 않는다.
- 후보 상태: 코드 후보 변경 없음([candidate-sha256.txt](candidate-sha256.txt)는 이 문서 편집과 무관, 재생성하지 않음). 다음 담당자: 사용자/조정자(통합 방식 선택).

## 12. QA 결함 D-01~D-03 수리 (2026-10-09, Claude Sonnet 5.5 `claude-sonnet-5-5`, Orca task `task_9f0937fcc01c`, dispatch `ctx_e215065aeda9`)

입력: [Basic QA 보고서](../../05-basic-qa/carefull-app-foundation-2026-10-07/qa-report.md) D-01/D-02/D-03. 범위 밖(도메인·계약·저장소·SQLCipher·제품 문구·개인정보 경계)은 변경하지 않았다. subagent 없음, commit/reset/삭제 없음.

### 12.1 변경 파일 (이번 수리만)
| 파일 | 변경 |
|---|---|
| `composeApp/src/commonMain/kotlin/carefull/feature/medication/MedicationFlowScreen.kt` | D-01: `LabeledField`의 `OutlinedTextField`에 `.semantics { contentDescription = label }` 추가(보이는 라벨·입력 동작 불변) |
| `composeApp/src/androidMain/kotlin/carefull/MainActivity.kt` | D-03: `enableEdgeToEdge(SystemBarStyle.light(TRANSPARENT, TRANSPARENT))`(상태/내비게이션 바) — 고정 light 테마에 맞춘 어두운 아이콘 |
| `composeApp/src/androidInstrumentedTest/kotlin/carefull/ui/AccessibilityTreeTest.kt` (신규) | D-01 Android: UiAutomation 접근성 노드 트리(의존성 추가 없음) |
| `composeApp/src/androidInstrumentedTest/kotlin/carefull/ui/SystemBarsTest.kt` (신규) | D-03: night mode에서 `APPEARANCE_LIGHT_STATUS/NAVIGATION_BARS` |
| `iosApp/iosAppUITests/CarefullFlowUITests.swift` | D-01 `testTextInputsExposeAccessibleNames`(라벨 + `performAccessibilityAudit(.sufficientElementDescription)`, `@available(iOS 17)`), D-02 `testLargestTextNextFieldFocusesOnFirstTapAfterReturn`(+ `waitForStableFrame`) |
| `harness/03-implementation/.../plan.md`, `candidate-sha256.txt`(129개; 이전본 `candidate-sha256.before-d01-d03.txt`), `evidence/` | 문서·증거 |

### 12.2 RED → GREEN
| 결함 | RED (수정 전) | GREEN (최종 후보) |
|---|---|---|
| D-01 iOS | `meal_breakfast label=''` → `accessible label '' lacks '아침 식사 시간'` FAIL ([d01-d02-red-ios.log](evidence/d01-d02-red-ios.log)) | 5개 입력 label이 `아침/점심/저녁 식사 시간 (예: 08:00)`, `식사 몇 분 후 (기본 30분)`(value `30`), `알람 시각 (예: 21:00)`; audit "no description" 0건 ([d01-green-ios-focused.log](evidence/d01-green-ios-focused.log), 17 Pro 및 SE3 [d01-d02-green-se.log](evidence/d01-d02-green-se.log)) |
| D-01 Android | `EditText #0 has no accessible name` FAIL ([d01-d03-red-android.log](evidence/d01-d03-red-android.log)) | 이름 `[아침…, 점심…, 저녁…, 식사 몇 분 후 (기본 30분)]` 4개 PASS |
| D-03 | `status bar icons are light on a light surface` FAIL (같은 로그) | night mode `appearance=24`(LIGHT_STATUS 8 + LIGHT_NAV 16), 스크린샷 [d03-night-mode-after-fix.png](evidence/screens/d03-night-mode-after-fix.png)에서 시계·아이콘이 어둡게 보임 |
| D-02 | iPhone SE 3rd, XXXL: Return 뒤 `scrollTo`(swipe) 직후 탭 → `keyboards=0 hasKeyboardFocus=false`, 탭 전후 frame y 354→344.5 FAIL ([d02-red-se.log](evidence/d02-red-se.log)). iPhone 17 Pro에서는 같은 순서로 재현되지 않음([d02-red-ios.log](evidence/d02-red-ios.log)) | frame이 안정된 뒤 한 번 탭 → 키보드 표시·focus true: 17 Pro, SE3 모두 PASS ([d02-red-se-stable.log](evidence/d02-red-se-stable.log), d01-d02-green-se.log) |

**Android 이름의 위치(정직한 한계):** Compose는 text field의 contentDescription을 EditText 노드 자신이 아니라 **하위(비포커스) View 노드**로 노출한다(`merge`/`label`/`placeholder` 시도는 EditText 자체의 content-desc/hint를 채우지 못했다; uiautomator 덤프로 확인). TalkBack은 포커스 가능한 노드의 이름이 없으면 비포커스 하위 노드의 설명을 읽으므로 테스트는 "노드 자체 → 없으면 비포커스 하위"로 이름을 계산한다. 실제 TalkBack 음성 확인은 NOT_RUN.

**D-02 원인 판단:** 제품 레이아웃은 Return 뒤 정지해 있다(SE3, 12회·0.25초 간격 probe에서 frame 불변). 실패 탭은 직전 `swipeUp`의 스크롤 감속 중에 도착해 UIScrollView가 스크롤 정지에 소비한 것이다(탭 전후 frame 이동). 따라서 D-02는 **제품 코드 변경 없이** 회귀 테스트(안정화 대기 후 1탭)만 추가했다. 감속 중 탭은 표준 iOS 동작이라 제품 결함으로 보지 않는다는 판단이며, 사람 손 터치 재현은 하지 않았다. 코디네이터/Code Review가 이 분류에 동의하지 않으면 후속 결정이 필요하다.

### 12.3 최종 후보 Self-Check
환경: 동일 Intel 호스트, Xcode 26.5, iOS 26.5 Simulator(17 Pro `CEB78CCC-…`; SE3은 임시 생성 후 삭제), Android `Medium_Phone_API_36`(API 36) 이번 실행에서 `-no-snapshot` 부팅.

| 명령 | 기대 | 실제 |
|---|---|---|
| `./scripts/verify-local.sh --with-emulator` ([verify-final3.log](evidence/verify-final3.log)) | 전 단계 PASS | **exit 0**, 14/14 PASS |
| schema | valid 14 / invalid 45 | 통과 |
| host / iosX64 | >0, skip 0 | 56 / 59, skip 0, fail 0 |
| Simulator XCTest | skip 0 | xcresult **11/11 passed**, skipped 0 (기존 9 + D-01, D-02) ([final3-ios-uitest.xcresult](evidence/final3-ios-uitest.xcresult)) |
| Android `connectedDebugAndroidTest` | skip 0 | **87/87**, failures 0, skipped 0 (기존 85 + 2) ([TEST-android-final3.xml](evidence/TEST-android-final3.xml), [d01-d03-green-android-full.log](evidence/d01-d03-green-android-full.log)) |
| `git diff --check`, clock 검색 | 0건 | PASS |
| 후보 hash | 129개 일치 | `shasum -c` 전부 OK |

### 12.4 상태·인계
- Candidate: §8 후보 + 12.1 변경(129개 hash). **이전 Code Review·Basic QA 증거는 이 변경 후보에 대해 stale**이다.
- AC 변동 없음: AC-08은 접근성·키보드·시스템 바 증거가 늘었으나 VoiceOver/TalkBack 실제 음성·실기기·사람 터치 NOT_RUN으로 PARTIAL 유지. AC-09~13 iOS는 **iOS SQLCipher 옵션 (c) 보류**(관련 없는 기존 커버리지 공백)로 PARTIAL 유지.
- **Status: READY_FOR_REVIEW** (D-01~D-03 GREEN + Self-Check 통과; D-02는 위 원인 분류 포함). Foundation 전체 AC 완료를 주장하지 않는다.
- 다음 담당자: Code Review Codex GPT-5.6 Sol (이후 Basic QA 재실행).
- 부수 영향: 에뮬레이터 부팅·종료(night mode no 복원), 임시 SE3 Simulator 생성·삭제, `build/` 임시 백업 파일(gitignore).
