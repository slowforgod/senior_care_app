# 플랫폼·보안 Architecture 조건부 검토

작성일: 2026-10-07 · 역할: 플랫폼·콘텐츠 검토자(플랫폼·보안 중심) · 단독 수행, nested subagent 없음.

- Task: `task_8dde85837be7`, Dispatch: `ctx_ec9d11275711`.
- 고정 입력: [승인된 Planning](../../01-planning/carefull-app-foundation-2026-10-07/scope.md)의 S1~S8, AC-01~AC-14, D-01~D-12. Planning `READY`와 범위 승인은 확인했으며 제품 결정을 추가하지 않는다.
- 검토 기준: [Architecture 실행 문서](../SKILL.md), [review-sections](../sections/review-sections.md), 작업 트리의 `AGENTS.md`, `product/MVP-요구사항.md`.
- 비교 후보: HEAD `1dfb70f` + 기존 미커밋 작업 트리 + 승인 Planning. 제품 코드·Gradle wrapper·Xcode 프로젝트·테스트는 아직 없다. 코드 findings나 AC PASS 보고가 아니라 구현 전 설계 검토다.
- `orca_plan/2026-10-02-carefull-app-foundation-{design,implementation-plan}.md`는 읽기 전용 초안이다. D-09~D-12와 충돌하는 schema·commit·실기기·역할 배정은 채택하지 않는다.
- 수정 소유권: 이 보고서 한 파일. product/research/orca_plan/AGENTS.md 및 기존 수정·삭제·미추적 파일을 변경하지 않는다.

## 1. 담당자에게 넘기는 결론

검토 산출물은 완료했다. **초안에 대한 권고 상태는 `NEEDS_CHANGES`**이며, 아래 변경점과 검증 계획을 Architecture 담당자가 통합해야 한다. `OK`는 설계 방향이 승인 범위에 맞는다는 뜻이며 구현·플랫폼 동작의 PASS가 아니다. `UNKNOWN`은 실제 실행 근거가 없다는 뜻이다.

| 우선순위 | 결과 | 수정·gate | 영향 |
|---|---|---|---|
| 필수 | CHANGE / UNKNOWN | 현재 호스트는 Intel Mac. 초안의 `iosSimulatorArm64Test`를 실행 경로로 고정하지 않는다. Intel용 `iosX64` 및 CMP·DB 의존성의 Simulator x86_64 slice가 있는 후보를 실제 빌드한다 | AC-01·08·12·13. ARM framework cross-compile은 Intel Simulator 실행의 대체 증거가 아니다 |
| 필수 | CHANGE | Android Keystore의 추출 불가 wrapping key와 SQLCipher용 무작위 DB key를 구분한다. DB key는 암호화된 envelope만 파일에 저장하고 메모리에서만 복원한다 | AC-12·13. Keystore 키를 `encoded`로 꺼내 SQLCipher에 전달하는 설계 금지 |
| 필수 | CHANGE | DB open 성공 조건에 SQLCipher 존재 확인과 실제 schema/row 조회를 포함한다. 잘못된 키·키 분실·unwrap 실패 시 기존 DB를 유지하고 오류를 반환한다 | AC-12. 단순 handle 생성이나 `PRAGMA key` 수행을 성공으로 기록하지 않는다 |
| 필수 | CHANGE | Android 실제 Keystore·native SQLCipher 검증은 Emulator 자동 테스트로 분리한다. host unit의 fake 결과를 플랫폼 보안 PASS로 승격하지 않는다 | AC-01·12·13. 실기기 추가가 아니라 승인된 Android 자동 테스트의 실제 경계 검증 |
| 필수 | CHANGE | iOS 파일·디렉터리 속성 read-back 및 Keychain 속성 조회, Android 두 규칙의 merged manifest/APK 연결 검증을 명령에 넣는다 | AC-13. 설정 파일 존재와 실제 backup/restore 증거를 분리 |
| 필수 | CHANGE | `SaveSchedule`의 식사·설정·예정 건 저장을 하나의 repository 원자 동작으로 연결하고 결과 저장 후 snapshot을 읽는다 | AC-08·09. 별도 저장 호출 도중 실패하면 부분 성공 위험 |
| 필요 | CHANGE | 큰 글자·대비·터치 영역·native accessibility node 확인을 Simulator 사례로 명시한다 | AC-08. common unit test는 실제 렌더링·접근성 bridge를 증명하지 않음 |

현재 조정자는 Intel gate를 새 제품 결정이 아닌 호스트 호환성 gate로 기록하고 검토를 계속하도록 회신했다. 버전 선택이나 호스트 변경 승인은 이 보고서가 대신하지 않는다. 호환 조합을 찾지 못하면 실패 근거를 Architecture 담당자에게 반환하며 범위 축소·ARM 호스트 이전을 자동 실행하지 않는다.

## 2. 확인된 환경과 근거의 한계

다음은 이번 작업에서 실행한 **읽기 전용 probe**다. 설치된 도구의 존재를 확인했으며 앱 빌드·Keychain 생성·DB 생성·Simulator 부팅은 수행하지 않았다.

| Probe | 관찰값 | 판정 한계 |
|---|---|---|
| `git rev-parse --short HEAD`, `git status --short` | HEAD `1dfb70f`. product 1개·research 2개 기존 수정, reviews/superpowers/testing 기존 삭제, AGENTS/CLAUDE/harness/orca_plan 등 미추적 | 작업 트리 보존 기준. 다른 작업자의 동시 추가 문서는 별도 소유권 |
| `rg --files -g '*.kts' -g '*.kt' -g '*.swift' -g 'gradlew' -g 'libs.versions.toml'` | 일치 파일 없음 | 앱 코드·실행 task 미존재. 아래 명령은 구현 예정 명령 |
| `uname -m`, `sysctl -n hw.model` | `x86_64`, `MacBookPro16,1` | Intel 호스트. ARM Simulator를 실행할 수 있다고 추정하지 않음 |
| `sw_vers` | macOS `26.6.2`, build `25G83` | 실제 개발 호스트 값 |
| `java -version` | JDK `21.0.12.1` | 설치 JDK. 앱 JVM target 선택과 별개 |
| `/usr/local/opt/gradle@8/bin/gradle --version` | Gradle `8.14.5`, JVM 21, OS x86_64 | 출력의 embedded Kotlin `2.0.21`은 앱 Kotlin/KGP 버전이 아님. wrapper 조합 미검증 |
| `xcodebuild -version`, `xcode-select -p`, `xcrun --sdk iphonesimulator --show-sdk-version` | Xcode `26.5 (17F42)`, `/Applications/Xcode.app/Contents/Developer`, SDK `26.5` | Kotlin/CMP와의 build 호환성 UNKNOWN |
| `xcrun simctl list runtimes`, `xcrun simctl list devices available` | iOS 26.0 및 18.3/18.4/18.5 runtime. iPhone 17 Pro `524954FC-70DF-4957-82FB-4C1375C7591F` 등 모두 Shutdown | runtime 목록은 앱 실행 성공 증거가 아님 |
| SDK 경로 `ls`, `/Users/user/Library/Android/sdk/platform-tools/adb version` | Android platforms 34·35, build-tools 35.0.0/35.0.1/36.0.0, adb 35.0.2 | SDK 있음. `adb`·`sdkmanager`는 PATH에서 발견되지 않음. cmdline-tools 디렉터리 없음 |
| `/Users/user/Library/Android/sdk/emulator/emulator -list-avds` | `Medium_Phone_API_36` 및 android-36 system image 존재 | Emulator 부팅·테스트·hardware-backed Keystore 미검증 |

일부 optional `sysctl` OID와 cmdline-tools 경로 조회는 존재하지 않아 nonzero였다. 제품 실패가 아니라 환경 조회 결과로 구분했다. 테스트에 필요한 SDK·Emulator·JDK 경로는 통합 스크립트에서 사전 검사하고, 사용 가능한 AVD가 없으면 누락을 숨기지 않는다.

### 공식 근거(2026-10-07 열람)와 해석

| ID | 공식 출처 | 확인 사실 / 적용 |
|---|---|---|
| F1 | [KMP compatibility guide](https://kotlinlang.org/docs/multiplatform/multiplatform-compatibility-guide.html) | Kotlin/KGP별 Gradle·AGP·Xcode 표를 제공한다. 열람 시 표에 Xcode 26.5 조합은 없다. 따라서 설치 사실만으로 호환을 확정할 수 없다. Android plugin 선택에 따라 모듈·task 이름도 달라질 수 있다 |
| F2 | [CMP 1.11.1의 iOS target 변경](https://kotlinlang.org/docs/multiplatform/whats-new-compose-111.html#changes-to-ios-target-support), [Kotlin/Native target support](https://kotlinlang.org/docs/native-target-support.html) | CMP 1.11.1 문서는 `iosX64`를 모든 모듈에서 제거했다고 명시한다. Native 문서의 target 지원과 CMP artifact 지원은 별개다. 현재 호스트에서 최신 버전 자동 선택은 실행 가능성을 보장하지 않는다 |
| F3 | [CMP compatibility/versioning](https://kotlinlang.org/docs/multiplatform/compose-compatibility-and-versioning.html) | Compose Compiler plugin은 KMP plugin과 같은 버전을 사용한다. KMP/CMP/AGP/Xcode/Skiko 및 저장 드라이버 후보의 전체 조합을 빌드로 고정해야 한다 |
| F4 | [Android Auto Backup](https://developer.android.com/identity/data/autobackup) | Android 12+에서 일부 제조사 D2D 이전은 `allowBackup=false`만으로 차단되지 않는다. cloud와 device-transfer의 규칙은 별개다. no-backup 디렉터리는 백업 대상에서 제외된다 |
| F5 | [Android Keystore](https://developer.android.com/privacy-and-security/keystore) | Keystore key material은 앱 프로세스로 추출되지 않는다. hardware backing은 지원 조합·기기에 따라 다르다. Emulator 결과를 TEE/StrongBox 검증으로 표현하지 않는다 |
| F6 | [SQLCipher API](https://www.zetetic.net/sqlcipher/sqlcipher-api/) | 잘못된 키를 설정하는 것만으로 즉시 실패하지 않을 수 있어 실제 DB 읽기가 필요하다. `cipher_version`으로 로드된 SQLCipher를 확인할 수 있다 |
| F7 | [SQLDelight multiplatform driver 안내](https://sqldelight.github.io/sqldelight/2.2.1/multiplatform_sqlite/), [Zetetic Apple Community integration](https://www.zetetic.net/sqlcipher/sqlcipher-apple-community/), [SQLCipher 문서](https://www.zetetic.net/sqlcipher/documentation/) | SQLDelight driver 제공과 SQLCipher 연결 성공은 같은 사실이 아니다. 공식 Apple source/SPM 경로가 있어도 Kotlin/Native test binary와 앱 binary가 같은 암호화 library를 링크하는지는 UNKNOWN |
| F8 | [CMP iOS accessibility](https://kotlinlang.org/docs/multiplatform/compose-ios-accessibility.html), [Android Compose accessibility defaults](https://developer.android.com/develop/ui/compose/accessibility/api-defaults) | semantics가 iOS native 접근성에 연결되며 testTag를 XCTest에 사용할 수 있다. 실제 선택한 구버전 bridge는 검증해야 한다. Android 기본 최소 목표는 48dp이며 작은 node의 자동 확장에만 의존하면 터치 영역이 겹칠 수 있다 |
| F9 | [kotlinx-datetime 원본](https://github.com/Kotlin/kotlinx-datetime), [toInstant API](https://kotlinlang.org/api/kotlinx-datetime/kotlinx-datetime/kotlinx.datetime/to-instant.html) | 날짜·현지 시각·Instant·time zone은 구분된다. 라이브러리 버전에 따라 Instant/Clock의 패키지가 달라진다. DST 변환 규칙을 fixture로 명시하고 기기 기본 zone에 의존하지 않는다 |
| F10 | [Apple backup 속성](https://developer.apple.com/documentation/foundation/urlresourcevalues/isexcludedfrombackup), [Keychain 접근성](https://developer.apple.com/documentation/security/ksecattraccessiblewhenunlockedthisdeviceonly), [동기화 속성](https://developer.apple.com/documentation/security/ksecattrsynchronizable) + 로컬 SDK header probe | 웹 본문은 JS 제약으로 제한돼 SDK header도 확인했다. `NSURL.h:250`은 backup 제외 속성이 reset될 수 있음을 설명한다. `SecItem.h:588~597`은 WhenUnlocked/AfterFirstUnlock ThisDeviceOnly를 구분하며, `:244~246`은 동기화와 ThisDeviceOnly가 양립하지 않음을 설명한다 |

SDK 근거 경로: `/Applications/Xcode.app/Contents/Developer/Platforms/iPhoneSimulator.platform/Developer/SDKs/iPhoneSimulator.sdk/System/Library/Frameworks/{Foundation.framework/Headers/NSURL.h,Security.framework/Headers/SecItem.h}`. header 읽기는 속성 존재의 증거이며 앱의 read-back이나 기기 보안 성질 검증이 아니다. 위 버전 숫자는 **출처의 지원 변화·설치값**이며 앱 dependency 확정값이 아니다.

## 3. 구현 전 compatibility / security gate

| Gate | 순서·성공 조건 | 실패 경계 |
|---|---|---|
| G0 환경 | JDK·SDK·Xcode 선택·host arch·runtime·AVD 목록 기록. dependency 다운로드와 사용자 데이터 외부 전송을 구분 | 환경 누락은 제품 결함과 분리해 BLOCKED 증거로 반환 |
| G1 scaffold | Intel을 지원하는 후보의 Kotlin/CMP/Compose Compiler/Gradle wrapper/AGP 조합 선택 → dependency resolution → Android host commonTest → debug APK → `iosX64` commonTest 실제 실행 → Simulator framework → Xcode 앱 build | 최신 stable 자동 채택 금지. 테스트 SKIPPED/NO-SOURCE·ARM cross-compile만 성공이면 AC-01 미충족. Xcode unsupported 경고를 성공 선언에서 숨기지 않음 |
| G2 DB 연결 | 선택 후보의 Android native library·iOS x86_64 slice 확인, SQLDelight driver와 연결. 앱과 test binary에서 `cipher_version` nonempty 및 동일 fixture 저장·읽기 확인 | 평문 SQLite가 `PRAGMA key`를 무시하는 경로 차단. 중복 sqlite symbol·link 실패·상용 artifact 필요 여부·라이선스 조건은 기록. 새 유료 구매/서비스 가입 없이 검증 가능한 후보부터 조사 |
| G3 암호화·키 | 플랫폼 API에서 생성·재사용 → DB re-open, wrong-key, missing-key, unwrap failure, key API 오류 시험 → row/query failure 확인 → raw marker 검사 | 기존 DB 파일이 있는데 키가 없으면 새 key·빈 DB로 자동 교체하지 않음. key·SQL key 구문·payload 로그 금지. 암호화 실패는 에러, 평문 fallback 없음 |
| G4 백업 | iOS dedicated Application Support 하위 디렉터리 및 DB 파일 read-back, Keychain metadata read-back. Android merged manifest/APK의 두 XML 규칙과 실제 저장 경로 대조 | DB와 WAL/SHM/journal, key envelope 등 생성 파일도 범위에 넣음. recreate/replace 뒤 속성 재적용·재확인. 백업 제외 실패는 성공으로 기록하지 않음 |
| G5 UI | iOS Simulator에서 고정 Clock+in-memory flow 실행, repository 실패 주입, native accessibility tree·큰 글자·터치 영역·대비 관찰 | Compose unit PASS를 Simulator UX 증거로 대체하지 않음. 보안 실패 시 persistence graph를 memory graph로 자동 교체해 저장 성공처럼 표시하지 않음 |

G1과 G2를 UI 전체 작업 전에 작은 smoke로 확인할 것을 권고한다. 버전 고정은 Implementation에서 실제 검증한 catalog/wrapper와 명령 출력이 생긴 뒤 한다. 후보를 바꾸면 G1~G2와 영향받은 공통 테스트를 재실행한다.

### 키 수명·플랫폼 책임 권고

- **Android:** Keystore에 AES wrapping key를 생성하고, 무작위 SQLCipher DB key를 AES-GCM envelope로 암호화해 app-private `noBackupFilesDir` 등에 저장하는 방식을 후보로 둔다. nonce/tag와 ciphertext는 백업 제외 대상이며 raw DB key는 파일·코드·로그에 쓰지 않는다. 생성→재사용, alias 삭제, envelope 손상·분실 각각의 fail-closed 동작을 Emulator에서 확인한다. 하드웨어 backing·생체 인증 요구는 이번 scope에 추가하지 않는다.
- **iOS:** 무작위 DB key를 Keychain generic-password 항목에 보관한다. 현재 foreground 개발 흐름에는 `WhenUnlockedThisDeviceOnly` + `kSecAttrSynchronizable=false`를 권고한다. 필요 없는 passcode-only 속성으로 Simulator 실행 전제를 추가하지 않는다. 이미 존재한 항목은 값뿐 아니라 속성을 조회한다. Keychain 접근 실패·항목 부재·중복 항목 처리 결과를 오류로 구분한다. 향후 background 필요성이 생기면 접근성 정책을 다시 검토한다.
- **삭제:** 사용자 전체 삭제와 보안 테스트의 key 삭제는 다른 동작이다. 로컬 삭제는 암호화 DB의 tombstone/outbox를 유지하므로 즉시 key를 제거하지 않는다. key-loss 시험은 독립 임시 fixture에서 수행한다. 메타데이터 삭제·서버 ack·장기 key rotation은 후속 범위다.
- **한계:** SQLCipher는 key bytes가 앱 메모리에 존재해야 하는 경계를 가진다. Keystore wrapping은 디스크의 평문 key 방지를 위한 설계이며 메모리 공격 방지나 Secure Enclave에 DB key가 완전히 갇혀 있다는 주장이 아니다. Simulator/Emulator는 실제 복원·장치 잠금·물리적 hardware backing의 증거를 제공하지 않는다.

## 4. review-sections 항목별 판정

### §1 범위와 구조 — 기본 전 항목

| 항목 | 결과 | 근거·권고 |
|---|---|---|
| Planning AC 해결·후속 기능 제외 | CHANGE | S1~S8만 사용. 초안 ContentItem/DeliveryEvent 외부 schema·commit 단계는 D-10/D-12와 충돌. 알림·로그인·실기기·서버·배포 추가 금지 |
| 기존 모듈·최소 의존성 | OK / UNKNOWN | 기존 코드 없음. 단일 공통 모듈+플랫폼 entrypoint가 작은 시작점. AGP plugin 선택 때문에 Android 앱 모듈이 필요한지는 G1에서 확인; 미래 기능용 모듈은 추가하지 않음 |
| 화면 event와 계산·시간·저장 경계 | OK / CHANGE | ViewModel → domain 계산 → repository → snapshot 흐름은 적합. 저장 여러 단계는 원자 use-case 필요(AC-09) |
| commonMain 플랫폼 타입 의존 금지 | OK | 시간/domain/interface는 공통, Android Context·KeyStore·Foundation/Security 타입은 adapter 내부. 실제 코드 검사 미실행 |
| 플랫폼 API만 adapter 분리 | OK | 키·백업·DB driver·system Clock만 이번 소비자. 알림/TTS/auth adapter 구현은 N/A |
| production 경계로 테스트 | CHANGE | Clock/repository 주입은 적합. 보안 test-only bypass나 가짜 Keystore를 실제 adapter 증거로 사용하지 않음 |

### §2 데이터 흐름·§4 저장 연계 — 담당자 통합 필요

| 항목 | 결과 | 검토 경계 |
|---|---|---|
| 입력→검증→계산→원자 저장→snapshot | CHANGE | AC-09용 rollback 시험은 첫 write 뒤 다음 write에서 실패시켜 실제 중간 상태가 없음을 확인 |
| 사용자 결과·system_status, open과 선택 분리 | OK | 승인 D-09. open은 조회·선택 UI만, 응답 선택만 responded 저장 |
| 취소·중복 action·재시도 | CHANGE | 저장 중 action 중복 차단/직렬화, 취소는 transaction rollback. 오류 후 입력 유지·재시도 제공 권고 |
| 오류·fail-closed | OK / CHANGE | 실제 key/DB/backup/repository 실패에 연결. 암호화 실패를 메모리 저장 성공으로 바꾸지 않음 |
| schema·Kotlin·저장 의미·unknown enum·responded | OK / UNKNOWN | 승인 Planning이 기준. 계약 세부 검토는 계약·개인정보 감사자 결과와 통합하며 schema runner PASS는 아직 없음 |
| 민감 경로·로그·삭제 | CHANGE | dedicated storage 경로와 sidecar/key envelope까지 목록화. 합성 screenshot·fixture·로그만 사용 |
| event_id·revision·tombstone·transaction·이력 | OK / UNKNOWN | 승인 AC-10·11 공통 suite를 native SQL adapter에도 적용. 실제 원자성 미검증 |
| 로컬 삭제와 server ack/key removal 분리 | OK | 서버 없음, local tombstone/outbox만 증명. key 즉시 제거 금지 |
| migration·복구 | N/A / CHANGE | 장기 migration/rotation은 승인 제외. 최초 schema version과 unsupported version 오류는 기록하고 무조건 DB 삭제 후 재생성은 금지 |

### §3 시간과 알림

| 항목 | 결과 | 근거·권고 |
|---|---|---|
| Clock, 날짜·현지 시각·zone | OK / CHANGE | AppClock seam 적합. 계산 입력에 meal date/LocalTime/TimeZone 또는 dated LocalDateTime을 명시. 오늘 조회 날짜도 injected now를 explicit zone으로 변환 |
| 자정 전후 이동·식사 수정 | CHANGE | 00:10 식전→전날 23:40, 23:50 식후→다음날 00:20. 식사 수정은 미래 미응답 일정 재계산, 이미 기록된 occurrence는 이력 유지하도록 담당자가 계약 명시 |
| 계산과 실제 예약·도착·open·기록 구분 | OK / N/A | 계산·open·사용자 기록만 이번 범위. 예약·실제 도착 증명은 N/A; `scheduled`를 알림 예약 성공 증거로 해석하지 않음 |
| 권한 거부·예약 실패 | N/A | 로컬 알림·권한 요청이 승인 제외. notification_failed enum 존재가 adapter 구현 승인 아님 |
| iOS rolling 기간·상한·재충전 | N/A | 후속 task. 특정 상한 숫자를 이번 architecture에 확정하지 않음 |
| background 보장·앱 시작 | N/A / OK | background 예약 작업 없음. 앱 시작 시 injected now로 일정 조회할 수 있는 seam은 유지 |

AC-04·05는 **특정 식사 날짜의 계산**과 **afterExclusive 이후 다음 occurrence 선택**을 혼동하지 않아야 한다. 초안 `calculateNextOccurrence`를 유지하면 fixture의 afterExclusive를 목표 occurrence보다 이른 Instant로 명시하고 결과 날짜도 검사한다. 기기 local date나 `Clock.System`을 숨겨 읽지 않는다. 상대 간격은 meal local date/time을 명시 zone의 Instant로 바꾼 뒤 Duration을 더하거나 빼는 방식으로 문서화할 것을 권고한다. DST gap/overlap은 선택한 datetime API 규칙을 fixture로 고정하고, 여행·zone 변경 시 기존 기록 재해석 기능은 추가하지 않는다.

### §5 보안·플랫폼

| 항목 | 결과 | 근거·권고 |
|---|---|---|
| key 생성·재사용·보관·분실 | CHANGE | 플랫폼별 키 경로와 기존 DB+missing key 분기 필요. G3, F5/F10 |
| 평문 fallback 없음 | OK / CHANGE | 승인 fail-closed 유지. 실제 driver가 SQLCipher인지 G2 검사와 runtime read 필요 |
| 플랫폼별 백업·Keychain 속성 | CHANGE | iOS file+directory 및 metadata read-back, Android cloud/D2D+legacy manifest/APK 검사. F4/F10 |
| 설정과 restore 증거 분리 | OK | 실제 iCloud/iTunes/Android 복원 NOT_RUN을 명시. configuration/read-back만 AC-13 범위 |
| 인증·앱 잠금·background | N/A | D-11/S 범위에서 인증·PIN·생체 인증 제외. 보호된 사용자용 앱 완성을 주장하지 않음 |
| fixture·screenshot·로그 합성 | OK | AC-14. DB marker도 합성 문자열만 사용 |
| 신규 외부 전송·동의 | N/A | 계정·서버·모델 전송 없음. dependency 다운로드를 참여자 데이터 전송으로 해석하지 않음 |

### §6 콘텐츠·출처 — 모든 조건부 항목 N/A

| 항목 | 결과 | N/A 이유 |
|---|---|---|
| 출처 레지스트리·문서 version/license/review 연결 | N/A | 건강정보 수집·전달 없음. ContentItem은 D-10 합성 domain fixture만 |
| validation_only 출력 gate | N/A | 콘텐츠 UI·참여자 제공 없음. fixture를 실제 참여자 콘텐츠나 available로 승격하지 않음 |
| 미선택·모름·general_only와 질병 추정 | N/A | 질병 선택·저장 화면 자체가 범위 밖 |
| 원문·기능성 문구 보존 | N/A | 코퍼스·원문 수집·출력 없음 |
| 표현 검사 모든 출력 경로 | N/A | 콘텐츠·TTS 출력과 검사기 범위 밖 |
| 검색·출처·출력 실패 시 보류 | N/A | 검색/수집/전달 pipeline 없음 |
| 자유형 질의 모델·API | N/A | 자유형 질의 제외, dependency·키·API를 추가하지 않음 |
| 최종 URL·문서 version/format 확인 | N/A | 콘텐츠 수집 scope 없음. 이번 공식 개발 문서 열람은 제품 코퍼스 수집이 아님 |

### §7 UX·접근성

| 항목 | 결과 | 근거·권고 |
|---|---|---|
| 빈 상태·loading·저장 오류·offline | CHANGE | 예정 건 없음/필수 시간 없음의 안내, 저장 중 재클릭 차단, 실패 후 입력 보존·재시도, 성공 문구 제거. 서버 없음으로 offline에서도 로컬 flow 동일. 알림 권한 거부 UI는 N/A |
| 질병 건너뛰기·변경·삭제 | N/A | 승인 scope 제외. 삭제 contract와 질병 화면 구현을 혼동하지 않음 |
| 큰 글자·대비·touch·TTS fallback | CHANGE / N/A | 세 결과 action은 `sizeIn` 등 실제 최소 48dp, iOS에서도 더 큰 기준을 적용해 실제 frame 최소 48pt인지 검증. sp·글자 확대·줄바꿈·scroll·label/role/선택값·focus 확인. TTS는 제외 |
| 안전 고지·119 연락 | N/A | Planning 제외 및 개발자 합성 데이터 검증 한정. 참여자 배포의 MVP §9 gate는 해소되지 않음 |
| 잠금화면 일반 문구 | N/A | 알림을 발행하지 않음 |

이는 새 UI 디자인 작업이 아니라 승인 AC의 검증 조건이다. iOS Simulator에서 기본·가장 큰 접근성 글자 설정, 작은 화면/키보드 표시, light/dark 대비, result action label/선택상태/오류 접근성 node와 터치 frame을 관찰한다. 48dp를 48 physical pixels로 검사하지 않는다. 선택한 CMP 버전에서 testTag→native identifier mapping과 font scale 반영은 UNKNOWN이며 XCTest/Accessibility Inspector로 확인한다. 전용 high-contrast 테마 자동 지원도 가정하지 않는다.

### §8 테스트·운영 — 기본 전 항목

| 항목 | 결과 | 근거·권고 |
|---|---|---|
| AC 관찰·mock 밖 실제 경계 | CHANGE | 아래 matrix. Android native key/DB는 Emulator, iOS key/DB/backup/UI는 Simulator. unit은 시간·실패 주입·상태 전이 |
| memory/SQL 동일 contract | OK / UNKNOWN | 승인 AC-10·11 suite factory는 production repository interface 소비. 실제 native SQL suite 실행 미검증 |
| toolchain/제품 결함 구분 | CHANGE | G0→G1→G2→도메인→UI·보안 순. 환경 실패와 assertion 실패를 로그에 별도 표시 |
| KMP/CMP/Xcode/driver 조합 | UNKNOWN | Intel slice와 Xcode 26.5 실제 build가 필요. 라이브러리 버전 미확정 |
| 단계 플랫폼 증거 | OK | Simulator+Android build/자동 테스트만. 실기기·서명·복원·배포 PASS 주장 없음 |
| 동일 후보·재검증 | CHANGE | commit 없이 task 시작 상태·소유 파일·diff/파일 hash·명령 결과 연결. 이후 코드/설정 변경은 영향받는 Review/QA부터 재실행 |
| 비용·부하 | N/A | 네트워크/query loop/참여자 데이터 없음. 관찰된 병목 없는 부하 테스트·benchmark 추가 불필요 |

## 5. AC → 명령·플랫폼·실패 경계

모든 AC는 APPROVED이나 **구현 결과 `UNVERIFIED`**다. 다음은 구현 후 실행할 명령의 구체 형태이며 이 작업에서 실행한 PASS가 아니다. 모듈명·scheme·테스트 source set/task는 선택한 plugin에서 `./gradlew tasks --all`과 `xcodebuild -list`로 확인해 고정해야 한다. 특히 새 Android KMP plugin을 택하면 초안 task명을 그대로 보장할 수 없다.

| AC | 검증 명령/사례 | 플랫폼·관찰 | 실패 경계 |
|---|---|---|---|
| AC-01 | `./scripts/verify-local.sh`: 아래 host common test, native common test, debug APK, Xcode Simulator build를 순서 실행 | Android host+Intel iOS Simulator. 테스트 수>0 및 skipped/no-source 아님, APK 실제 생성, 앱 build 성공 | 어느 플랫폼·테스트가 실패해도 nonzero. framework compile만으로 앱 성공 표시 금지 |
| AC-04 | host unit의 `AlarmCalculatorTest` 및 iOS native commonTest | 날짜를 고정해 Seoul 08:00→07:30/08:30, fixed time 동일, 30분 기본 제안과 변경값 | zone·interval 누락/잘못된 zone은 검증 오류. system zone 암묵 사용 금지 |
| AC-05 | 같은 suite: 고정 날짜 00:10−30분, 23:50+30분, 입력 before/after 비교 | 양 공통 target. 전날/다음날 날짜까지 assert | LocalTime만 비교해 날짜 손실을 놓치지 않음. next-candidate 선택과 날짜 계산 분리 |
| AC-06 | `AlarmCalculatorTest`/ViewModel 고정 Clock 시험 + `rg -n 'Clock\.System|System\.currentTimeMillis|NSDate\(|LocalDate\.now|TimeZone\.currentSystemDefault' composeApp/src/commonMain` | 양 공통 target. 지금 조회는 adapter에서만, domain에 시간 입력 주입 | 검색은 code review 보조. 이름만 다른 직접 시간 조회까지 읽기 검토 |
| AC-08 | Simulator in-memory graph + 고정 Clock, XCTest 수직 흐름 또는 기록 가능한 동일 수동 사례. `xcodebuild ... test` | 식사 3개→식후 저장→오늘 일정→결과→repository snapshot. 기본/최대 글자 및 실제 터치 frame/label 증거 | 테스트 double state만 검사해 snapshot read를 생략하지 않음. 실패 graph를 성공 graph로 자동 바꾸지 않음 |
| AC-09 | host/iOS 공통 `MedicationFlow*Test`, repository transaction 중간 실패 주입, Simulator 동일 오류 화면 확인 | 성공 문구 없음·오류 있음·기존 snapshot 유지, 미입력 상대 알람 차단 | 첫 write 후 둘째 write 실패 및 cancellation로 rollback 확인. 버튼 누름 전 throw만으로 원자성 증명 금지 |
| AC-12 | Android Emulator instrumentation `*PersistenceSecurityTest`; iOS native security suite 및 필요시 앱 XCTest harness | real native SQLCipher+플랫폼 key: same-key re-open/row read 성공, wrong/missing key 실패, marker raw scan | `cipher_version` 빈값 실패. key 설정 후 실제 query 수행. main DB+WAL/SHM/journal 및 key envelope/log에 marker·raw key 없음. marker 미발견 하나로 암호화 확정 금지 |
| AC-13 | iOS native/harness에서 URL resource values 및 SecItemCopyMatching attributes 조회. Android `processDebugManifest`, APK manifest/resource dump+XML 검사 | iOS file/dir true, ThisDeviceOnly+sync false. Android `dataExtractionRules`/`fullBackupContent` 연결과 실제 DB/key 경로의 두 규칙 제외 | read-back nil/error는 실패. 12+ cloud/D2D·11 이하 모두 검사. 실제 backup/restore는 NOT_RUN |
| AC-14 | task별 diff, 금지 필드 `rg`, schema/fixture/SQL/type/log/UI 수동 대조, 시작 상태/hash 비교 | 새 필드·데이터 없음, 기존 수정/삭제/추가 보존, 새 commit 없음 | 검색 0건만으로 의미 검증 완료하지 않음. 약명/용량의 동의어·중립적 필드도 확인. 원래 문서의 금지 예시 문구를 신설 데이터로 오판하지 않음 |

구현 후 명령 예시(Intel 호스트·초안 모듈명을 유지한 경우):

```sh
./gradlew --no-daemon tasks --all
./gradlew --no-daemon :composeApp:testDebugUnitTest
./gradlew --no-daemon :composeApp:assembleDebug
./gradlew --no-daemon :composeApp:iosX64Test
./gradlew --no-daemon :composeApp:linkDebugFrameworkIosX64
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -destination 'platform=iOS Simulator,id=524954FC-70DF-4957-82FB-4C1375C7591F' -derivedDataPath build/ios-derived CODE_SIGNING_ALLOWED=NO build
./gradlew --no-daemon :composeApp:testDebugUnitTest --tests '*AlarmCalculatorTest*' --tests '*MedicationFlow*Test'
./gradlew --no-daemon :composeApp:connectedDebugAndroidTest
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -destination 'platform=iOS Simulator,id=524954FC-70DF-4957-82FB-4C1375C7591F' -derivedDataPath build/ios-derived CODE_SIGNING_ALLOWED=NO test
./gradlew --no-daemon :composeApp:processDebugManifest
/Users/user/Library/Android/sdk/build-tools/35.0.1/aapt2 dump xmltree --file AndroidManifest.xml composeApp/build/outputs/apk/debug/composeApp-debug.apk
rg -n 'drug_name|medication_name|dose|dosage|prescription|blood_pressure|blood_glucose|OCR|speech_input|google_email|profile_photo' composeApp contracts
git diff --check
git status --short
```

`connectedDebugAndroidTest`에는 AVD 부팅·adb 연결 사전 조건이 있으며 새 plugin/모듈을 고르면 해당 instrumentation task로 바꾼다. iOS native test process에서 Keychain/파일/driver 초기화에 필요한 앱 환경을 제공하지 못하면 동일 코드 경계를 앱 XCTest harness에서 시험하며 실패를 fake로 우회하지 않는다. common UI test API가 구버전 Intel 후보에서 불가능하면 common ViewModel tests + Simulator XCTest/native 관찰로 분리한다. unit PASS는 그대로 유지하되 platform 사례를 NOT_RUN으로 누락해 전체 PASS를 선언하지 않는다.

통합 명령에는 XML/resource 검사, 공통 contract suite와 보안 suite, 실행 platform별 테스트 count 및 artifact 경로를 포함한다. `set -e`/명시 exit 검사와 pipeline exit 전파를 적용하고, 테스트 선택 pattern이 0건이면 실패시킨다. XCTest 사용 시 shared scheme/test target도 구현 산출물이다. AC-14는 스크립트 검색과 Review가 함께 판정한다.

## 6. 미실행·인계·파일 보존

- 실행한 검증: 입력 문서 읽기, Git 상태/HEAD, 코드 파일 목록, toolchain·SDK·AVD·Simulator 목록, 공식 문서 열람, Apple SDK header 확인. 제품 build/test/security/backup read-back은 코드가 없으므로 모두 미실행이다.
- 보고서 자체 확인: 요청한 9개 AC 행과 6개 검토 영역(§1·3·5·6·7·8)의 존재를 검사했고, 아래 입력 7개 SHA-256이 작성 전후 일치했다. `git diff --check`도 exit 0이며 미추적 보고서의 trailing whitespace는 별도 검사했다.
- 미해결 항목: Intel 지원 dependency 조합, Xcode 26.5 실제 build, SQLCipher/SQLDelight native linkage와 license/artifact 경로, real-platform 자동 테스트 task명, 선택 CMP의 큰 글자/접근성 bridge. 이는 구현 compatibility gate이며 검토 누락을 성공으로 처리하지 않는다.
- 범위 밖 NOT_RUN: iPhone 실기기·서명·설치, 장치 잠금/hardware backing, 실제 iCloud/iTunes/Android restore, 장기 migration/rotation, 알림·권한·서버·인증·참여자 배포·콘텐츠 gate.
- 다음 담당자: Architecture lead(Codex GPT-6.1 Sol)가 계약·개인정보 감사자 결과와 이 권고를 통합해 설계·작업 순서·테스트 전략을 확정한다. Implementation 모델/작업 배정은 AGENTS.md와 조정자의 권한을 따른다.
- worker outcome은 검토 문서 완료에 대해 succeeded다. 전체 Architecture `READY_FOR_IMPLEMENTATION`, 전체 pipeline PASS, 승인 AC의 구현 완료를 이 subagent가 선언하지 않는다.

읽기 입력 SHA-256(보고서 작성 직전 기준, 기존 문서 보존 대조용):

```text
77c5dcabd2c59688a124392808d51fbab0d8b932818bb91d7bd52dee1a61bb6e  AGENTS.md
7e313f9dcbe7226c7080ae1c01d83d8d2fa1c850aaaa15c44ce91929961888b4  harness/01-planning/carefull-app-foundation-2026-10-07/scope.md
274765776c178602aea4d705d60329ca92c5315976b7132a88815ba38b7b4712  harness/02-architecture/SKILL.md
2fc7a6de74cd54e682b84fc66a32193e16d1f5d36350f2d3fe11dec33a9ddd07  harness/02-architecture/sections/review-sections.md
dfe59f6687f0aa1b59f744ad66ee0cd3bd35049a4a4649be14e7702c06e6b866  product/MVP-요구사항.md
1e50a33fda11b979380f939ec5751da601c00a02e51c171b63e297f99297c8df  orca_plan/2026-10-02-carefull-app-foundation-design.md
4b53dcca3441d61b193030213c91376912022a1a4b31bb3736574ba12caf6cb2  orca_plan/2026-10-02-carefull-app-foundation-implementation-plan.md
```
