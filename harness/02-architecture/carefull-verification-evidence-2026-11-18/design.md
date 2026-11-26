# 검증 단계 독립 실행과 증거 재사용 — Architecture

```text
Task / Stage / Attempt: carefull-verification-evidence-2026-11-18 / Architecture / 1
Scope: harness/01-planning/carefull-verification-evidence-2026-11-18/scope.md (Planning attempt 2 READY)
Role / Parent / Assigned: carefull_architecture / /root / /root/verification_architecture
Requested / Effective: gpt-6.1-sol / high; native 생성 도구의 carefull_architecture 고정 역할 계약과 정상 생성 ID가 근거(부모 확인).
Write scope: 이 design.md만. 앱·스크립트·기존 증거는 읽기 전용.
Resources: 정적 파일 읽기·설계 문서 작성. 빌드, 기기, collector, sudo 사용 없음.
Helpers: 생략. 단일 로컬 검증 경로이고 제품·개인정보 계약 변경이 없음. 손자 agent 없음.
Status: READY_FOR_IMPLEMENTATION
Next owner: 부모가 carefull_implementation에 아래 고정 경계·파일 소유권과 Planning을 전달.
```

## 1. 결정과 적용 경계

승인된 두 정책을 `carefull-verification-v1`로 구현한다. 같은 후보의 유효한 독립 결과 집계는 제품 AC-01의 완료 경로가 될 수 있다. 후보 간 재사용은 단계별 실제 적격성 시험과 독립 Code Review·Basic QA를 통과한 규칙에만 허용한다. 처음에는 활성 qualification이 **0개**다. 코드에 `QUALIFIED=true`를 넣거나 과거 PASS를 새 receipt로 포장하지 않는다.

Python 표준 라이브러리 CLI, 고정 단계 목록, 파일 기반 evidence store를 쓴다. DB·서비스·플러그인 시스템·원격 cache·새 Python runtime dependency를 추가하지 않는다. 기존 `jsonschema`는 계약 검증의 기존 의존성으로 유지한다. 병렬 실행은 제공하지 않는다. 전체 wrapper와 개별 단계는 같은 executor를 사용하고, 도입 시에는 변경 전 실제 `verify-local.sh`와도 대조한다.

제품 domain, sync-event/revision/tombstone, 암호화·삭제·백업 정책, 앱 UI와 콘텐츠 상태는 변경하지 않는다. 로그·화면·DB fixture는 기존 합성 namespace만 쓴다. 실제 복원, 실기기/arm64/서명·배포는 기존 `NOT_RUN` 경계를 유지한다. 기존 repair-case8의 focused 두 시험 PASS와 전체 QA BLOCKED는 그대로다.

더 작은 대안인 기존 shell 함수별 수동 실행만으로는 provenance·선행 artifact·실패 계보를 검증할 수 없다. 반대로 동적 DAG 엔진이나 범용 cache 서버는 현재 소비자가 없다. 아래 15개 고정 stage와 세 모듈이 필요한 최소 경계다.

## 2. 모듈과 CLI 계약

| 경로 | 책임·공개 인터페이스 |
|---|---|
| `scripts/verify.py` | 얇은 진입점. `verification.cli.main(argv) -> int` 호출 |
| `scripts/verification/evidence.py` | 후보 inventory/snapshot, canonical digest, strict schema, atomic seal, receipt 재검증, 동등성·집계·qualification 검사. `capture(root, store, task) -> Candidate`, `validate_receipt(path, context) -> Validation`, `decide_reuse(stage, candidate, source, context) -> Decision`, `aggregate(candidate, ledger, profile) -> Aggregate` |
| `scripts/verification/stages.py` | 고정 `StageSpec` 목록, scope projection·artifact edge·자원·필수 gate/test selector, native command argv, raw 결과 정규화. `plan(candidate, profile, context) -> Plan`, `execute(spec, context, parents) -> StageResult`. 실제 command는 shell 문자열 보간 대신 argv로 실행 |
| `scripts/verification/cli.py` | 인자, ledger, exclusive lease, subprocess group lifecycle, 위 함수 연결. `run`과 `full`의 실행 경로 공유. policy/required 목록을 CLI로 축소할 수 없음 |
| `scripts/test_verification.py` | 실제 임시 파일·프로세스와 CLI를 사용하는 계약/실패 시험. native 명령 mock 시험은 runner 배선 시험으로만 표시 |
| `scripts/qualify-verification.py` | qualification matrix 실행/비교 보조. 임시 mutation snapshot과 실제 runner를 호출하며 source를 수정하지 않음. 활성화 판정은 evidence 모듈 한 곳에서 수행 |

`__init__.py`만 추가하고 모듈을 더 나누기 전 현재 소비자를 확인한다. schema는 typed dataclass/명시 검사로 구현해 같은 필드를 JSON schema와 중복 관리하지 않는다. Python 3.9 문법으로 `/usr/bin/python3` collector와 호환을 유지하며 verifier의 선택된 Python 경로·버전은 별도로 기록한다.

```text
python3 -I scripts/verify.py capture --task T --store build/verification
python3 -I scripts/verify.py plan --candidate CANDIDATE_JSON --profile full
python3 -I scripts/verify.py run STAGE --candidate CANDIDATE_JSON --attempt 1 [--parent STAGE=RECEIPT] [--sim UDID] [--serial SERIAL] [--reuse]
python3 -I scripts/verify.py full --candidate CANDIDATE_JSON --profile full --fresh --sim UDID --serial SERIAL
python3 -I scripts/verify.py aggregate --candidate CANDIDATE_JSON --ledger RUN_JSON --profile full [--shadow]
python3 -I scripts/verify.py import-legacy --report PATH --store build/verification
python3 -I scripts/qualify-verification.py check MATRIX_JSON
python3 -I scripts/qualify-verification.py activate ACTIVATION_JSON
```

- `run` 기본값은 fresh다. 명시 선행 receipt가 없거나 무효하면 필요한 stage를 출력하고 `NOT_RUN(dependency)`/exit 3; 이전 build 폴더 검색·자동 선행 빌드·sudo 시작은 없다. `--reuse`는 승인된 수용 경로만 선택하고 거부 시 이유와 재실행 계획을 반환한다. 무거운 실행으로 몰래 전환하지 않는다.
- `full --fresh`는 전체 단계 fresh 실행이다. `full --reuse`는 plan에 실행/재사용을 표시한 뒤 미적격/불일치 stage를 실제 실행한다. 모두 직렬이다. 선행 실패의 소비자는 NOT_RUN, 독립 stage는 계속해 원래 wrapper의 진단성을 유지한다.
- `plan`은 읽기 전용이다. 현재 dependency/env 지문을 확보하는 데 명령이 필요하면 `NEEDS_PREFLIGHT`로 표시한다. `run/full`만 명시된 non-build resolution/preflight를 수행한다. plan 호출이 Gradle build나 기기 boot를 시작하지 않는다.
- `scripts/verify-local.sh`는 호환 wrapper로 바꾼다. 무인자 = 기존 host+iOS 범위인 `local`; `--with-emulator` = `full`; 둘 다 기본 fresh. 기존 `CAREFULL_SIM_ID`, `CAREFULL_AVD`, SDK 선택·AC05 wait 설정은 명시 context로 정규화한다. 모르는 옵션은 비0.
- `full` profile은 15개 전부 필수다. `local`은 Android 계측/installed/offline 세 단계만 제외한다. local exit 0은 `LOCAL_PROFILE_PASS`이고 **전체 제품 AC-01 PASS가 아니다**. 집계 profile을 receipt에서 추측하거나 missing Android를 skip으로 채우지 않는다.
- 공통 exit: `0=요청 범위의 유효한 완료`, `1=실제 gate/test FAIL 또는 미해결 필수 FAIL`, `3=증거 무효·환경/선행/중단/미검증`. argparse 사용 오류는 2. aggregate는 0/1/3만 반환한다. 원래 subprocess exit/signal은 별도 필드에 보존한다.

## 3. 고정 stage·입출력·실행 자원

표의 parent는 **artifact/provenance 의존**이다. 표 순서는 full의 기본 실행 순서일 뿐 추가 cache edge가 아니다. 같은 기기 사용 순서는 lease로 보장한다. 부모 receipt·artifact는 명시 경로로 받아 검증하고 소비 artifact를 현재 attempt 작업 폴더에 물질화한다.

| ID | 입력과 parent | 실제 gate / 보존 출력 | 자원 |
|---|---|---|---|
| `contracts` | `contracts/**`, 생성 Kotlin fixture, `verify-contracts.py`, requirements·Python/tzdata; 공통 소스 clock 검사; snapshot 시 원본 git diff 검사 | schema/golden·generated literal 일치, commonMain의 Clock adapter 밖 clock 금지, `git diff --check`. raw log·fixture 목록·gate별 exit. `--write` 금지 | host |
| `dependencies` | setup/tamper/license script, notice/pin, 실제 SQLCipher archive·framework/header/license bytes·도구 | 정상 pin/setup, 잘못된 archive 거부, 모든 기존 cache tamper control, license pin. 검증된 전체 slice/tree·원본 archive/license manifest | SQLCipher cache + host |
| `jvm` | Gradle closure, commonMain/commonTest, androidMain/androidDebug/androidUnitTest 등 실제 debug unit compilation 입력 | `:composeApp:testDebugUnitTest`, 기존 필수 6 suite·XML 전체 IDs/건수/0 skip. 실행 전 결과 지우고 테스트 task 강제 실행 | Gradle |
| `ios-native` | Gradle closure, commonMain/commonTest/iosMain/iosTest/nativeInterop; parent `dependencies` | `:composeApp:iosX64Test`, 기존 필수 7 suite·XML·실제 SQL adapter. JVM으로 대체 불가 | Gradle/Kotlin Native |
| `android-build` | Gradle closure, commonMain/androidMain/androidDebug/androidRelease 및 resources/manifest; 계측용 commonTest/androidInstrumentedTest | debug/release APK, `assembleDebugAndroidTest` test APK, lintDebug; merged manifest·lint report·resolved dependency manifest. variant별 정확한 path와 producer ID | Gradle/SDK |
| `android-static` | parent `android-build`; backup/network 검사기; source audit가 읽는 composeApp/src·iosApp 앱/hosted test; runtime dependency graph | 기존 backup-rule 검사(복원 NOT_RUN), debug/release no-network permission, sources/dependencies 검사, release-APK injection 제거와 debug 양성대조. 원문 tool output | host/Gradle resolution |
| `ios-build` | parent `dependencies`; Gradle closure+commonMain/iosMain/nativeInterop, iosApp 앱/hosted/UI test·pbxproj·scheme·plist | `linkDebugFrameworkIosX64`, 기존 Debug Simulator build, Debug `build-for-testing`, Release build. app/hosted test/UITest runner·framework·`.xctestrun`·Release app 전체 tree manifest | Gradle/Xcode/명시 Simulator |
| `ios-static` | parent `ios-build`; network/linkage/symbol 검사기 | Info.plist frame key, embedded SQLCipher pin/linkage·system SQLite 금지, 세 이미지 symbols와 실제 compiled 양성대조, Release injection 제거와 Debug 양성대조. 재빌드 없이 두 build를 검사 | host/Xcode tools |
| `ios-xctest` | parent `ios-build`; required selectors·fixture·target env | `test-without-building`으로 기존 전체 hosted/UI 시험(AC05 control class만 제외). xcresult·log·전체 test IDs/건수/0 skip·현재 앱/hosted cipher 표지·전후 설치 identity | 명시 Simulator |
| `ac05-harness` | driver/collector/audit/dynamic-caller·test script와 도구 | 기존 `test_ac05_harness.py` 전부 + DR3-01/02/03 회귀. suite/IDs/건수와 raw log. 이 결과는 packet 관찰 PASS가 아님 | host; sudo/기기 없음 |
| `ac05-prepare` | parent `ios-build`; audit/collector/driver·도구 | `prepare --no-build`를 명시 context에서 실행: 전체 app/test/runner/resource·xctestrun identity, 감사 원문·hash, collector hash·문법. runtime PASS 없음 | host; runtime prepare의 Simulator 식별 |
| `ac05-observe` | parents `ac05-prepare`, `ac05-harness`; 같은 정확한 built tree·target env | 새 PID preflight → 새 checkpoint/READY → 두 control PID → clean flow/PID/window → STOP/FINAL → raw capture·marks·audit·설치 identity·binding·verdict | 명시 Simulator+사람 collector |
| `android-instrumentation` | parent `android-build`; 정확한 app/test APK, runner·필수 selector·device fixture | 명시 SERIAL에서 실제 Android 계측, 기존 필수 5 suite·모든 commonTest coverage·XML IDs/건수/0 skip, 설치 app/test identity | 명시 emulator |
| `android-installed` | parent `android-build`; app bytes·installed-flow script·5 scenario fixture | install 후 restart/failure/postcommit/lostkey/delete·raw file/inventory, force-stop 경계·namespace/실제 설치 APK identity·화면/log. installDebug의 숨은 build 금지 | 같은 emulator |
| `android-offline` | parent `android-build`; app bytes·installed-flow script·restart/delete fixture | 독립 install 확인 후 airplane mode에서 restart/delete·read-back·raw file 검사. 시작 airplane 상태와 최종 복구 확인 | 같은 emulator |

`android-installed → android-offline`은 기본 순서만이다. offline은 normal 결과를 소비하지 않으므로 normal receipt 없이도 실행할 수 있고 full 집계에는 둘 다 필요하다. `ios-static`/`ac05-prepare`가 pass해도 `ios-xctest`/`ac05-observe`를 대신하지 않는다.

기존 gate 대응표와 exact command argv·required suite 목록은 `StageSpec`에 명시하고 Implementation evidence에 원본 `verify-local.sh` hash와 함께 남긴다. XCTest는 총 건수 외에 현재 source에 선언된 test discovery 목록과 실행 IDs를 대조한다. 알려진 required suite, 테스트 선택·명시 제외 목록을 hash한다. observer control의 두 실행과 flow selector는 별도 gate다. 새 test가 추가됐는데 기존 required 목록만 통과하는 경우 거부한다.

## 4. 후보·입력 closure·무효화

### 4.1 후보와 실행 복사본

`capture`는 git tracked뿐 아니라 ignored 상태와 무관하게 선언된 입력 root를 walk한다. 경로·type·logical mode·bytes hash·symlink target과 **경로 목록 자체**를 정렬해 기록한다. 추가/삭제/rename/mode 변경이 드러나야 한다. HEAD·git status·mtime은 설명용이다. 출력 root인 build, composeApp/build, .gradle, .kotlin, xcuserdata와 명시된 harness evidence/candidate snapshot은 입력에서 제외한다. 그 외 authored docs도 후보 identity에는 포함하되 stage projection과 구분한다. `.gitignore`는 inventory 정책 입력이며 그 변경으로 source를 숨길 수 없다.

candidate JSON은 전체 inventory digest, Planning 승인 문서 hash, policy/rule digest, 원본 git diff 검사 exit·patch hash, snapshot 위치를 가진다. `.git`·인증/비밀·사용자 HOME 전체는 복사하지 않는다. `git diff --check`는 원본에서 capture 전후에 수행하고 결과를 결속한다. snapshot에서 빈 git repo를 만들어 해당 검사를 통과시킨 것으로 대신하지 않는다.

한 후보의 source snapshot을 복사해 실행한다. 입력 파일은 write bit를 제거하고 logical mode는 원본 manifest에 보존한다. 미리 만든 build/.gradle/.kotlin/composeApp/build만 writable이다. 빌드가 source root에 쓰기를 요구하면 실패를 조사하고 명시 출력 경로로 옮긴다. 원본 workspace의 중간 수정→원복이 현재 시험의 소스로 소비되지 않는다. snapshot input을 before/after 재검사하고 새 파일도 탐지한다. native mutable state는 불변 snapshot이라고 주장하지 않으며 preflight/cleanup으로 따로 기록한다.

### 4.2 stage projection

- `G`: root build/settings/gradle.properties, `gradle/**`(wrapper JAR 포함), gradlew, composeApp/build.gradle.kts와 사용 init script/실제 local.properties의 비밀 없는 해석값. 모든 Gradle stage에 포함한다.
- commonMain 변화는 JVM·양 플랫폼 producer·소비자에, commonTest/생성 fixture 변화는 JVM·ios-native·Android test APK/계측에 포함한다. 첫 버전의 android-build는 app/test APK를 한 stage에서 생성하므로 공통 시험 수정도 Android build 전체를 무효화한다. 이 보수성은 허용한다.
- android source set/resource/manifest 변화는 Android compilation 소비자에, iosMain/nativeInterop/Swift 앱·test/scheme 변화는 iOS 소비자에 포함한다. Swift-only 수정이 Android build에 전파되지 않음을 qualification으로 확인한다. 단 `android-static` source audit는 Swift 앱/hosted source도 실제 읽으므로 별도 무효화될 수 있다.
- schema/fixture 변화는 contracts와 생성 Kotlin fixture·공통시험 소비자에, 검사 script 변화는 해당 verdict에 포함한다. SQLCipher pin/사용 bytes 변화는 dependencies와 iOS 소비자, Android resolved SQLCipher AAR 변화는 Android 소비자에 전파한다.
- 각 stage의 executor·validator·catalog·test selector·fixture 정의는 input이다. 첫 버전은 **verifier 세 모듈과 qualification 검사기 전체 digest**를 rule digest로 쓴다. 변경 시 모든 관련 qualification을 무효화한다. 성능을 위해 validator 변경을 무시하지 않는다.
- 새 source set·xcconfig·build root 파일·symlink 외부 입력·미분류 실행 파일을 발견하면 `UNKNOWN_INPUT`으로 재사용 거부한다. 입력 closure를 추정으로 채우지 않는다. 문서/기존 보고서·캡처가 비영향이라는 것은 현재 build·검사에서 소비하지 않는 명시 분류에 한한다. 새 경로를 일괄 docs로 분류하지 않는다.

`input_id = sha256(canonical(stage ID, policy/rule, projection manifest, argv/selection, fixture, env/dependency fingerprint, parent artifact manifest + 필요한 producer provenance))`다. 원래 candidate ID는 receipt에 별도로 기록한다. 정적 artifact-only gate는 artifact bytes/tree와 도구/검사기/정책이 같으면 producer 재실행 자체는 무효화 이유가 아니다. source/dependency provenance를 읽는 gate는 그 provenance도 포함한다. 순서 edge로 불필요한 무효화를 전파하지 않는다.

### 4.3 환경·실제 dependency

호출 시 env를 allowlist로 구성한다. JAVA_HOME/SDK/DEVELOPER_DIR/PATH/locale/timezone·명시된 CAREFULL 설정을 정규화하고 알려지지 않은 build override는 거부한다. 토큰·암호를 기록하지 않는다. Gradle user init script·user gradle.properties가 몰래 소비되지 않도록 verifier 소유 Gradle user home을 사용한다. 사용자 cache를 쓸 때는 읽은 설정/실제 bytes의 manifest가 필요하다. Kotlin/Native 별도 home도 명시한다.

각 관련 stage는 해석된 executable realpath·버전·binary hash, OS build/arch, JDK/Gradle/Kotlin·compiler/plugin, 실제 resolved artifact 목록·bytes hash, 선택 SDK/build-tools·Xcode/SDK/runtime 식별·내용 seal, native compiler/dependency root를 결속한다. resolution은 원본 artifact를 현재 경로에서 다시 hash하며 version 문자열만 비교하지 않는다. compiler/plugin 및 native SDK의 consumed-file closure를 좁게 입증하지 못하면 선택된 installation/package root tree를 보수적으로 fingerprint한다. mtime-only cache로 이 검사를 생략하지 않는다. 내용을 검증할 수 없는 설치·동적 dependency는 `closure_complete=false`로 fresh 실행은 가능하되 증거 재사용을 차단한다. 최초 native qualification은 이 실제 범위를 확인해야 한다.

기기 관련 지문은 정확한 UDID 또는 SERIAL·OS/runtime build·API/ABI·AVD image, locale/timezone·clock fixture, app/test runner 설정·권한·namespace/초기 DB·key fixture 규칙을 포함한다. 랜덤 namespace 문자열은 실행마다 다르므로 입력 key에는 fixture 규칙/버전을 넣고 receipt에 실제 namespace와 초기화 관측을 넣는다. 원본 namespace를 현재 상태로 가장하지 않는다. 기기 연결/설치/PID/airplane 상태의 live preflight는 새 runtime 실행마다 수행한다.

## 5. evidence·수용 계약

store는 `candidates/<candidate-id>/`, `runs/<run-id>/<stage>/<attempt>/`, `objects/<sha256>/`, `qualifications/`로 한정한다. source snapshot과 stage scratch는 sealed raw evidence와 분리한다. 출력 파일을 동일 경로에 재시도하지 않는다. objects는 완결 artifact 사본이며 app/framework/runner/.xctestrun/APK/xcresult/로그의 디렉터리 전체 inventory를 갖는다. bundle 내부 상대 symlink는 대상이 bundle 안에 있을 때만 허용하고 target도 manifest에 포함한다. evidence 밖 symlink·절대/`..` 참조·path traversal은 거부한다.

### 5.1 Receipt v1 필수 필드

| 묶음 | 필드와 제약 |
|---|---|
| identity | `schema=1`, task/stage/attempt/run/receipt ID, original candidate ID·manifest hash, stage policy/rule digest, purpose=`product|qualification|probe`, 실행 role/agent와 모델 근거 참조 |
| inputs | stage projection manifest+digest, `closure_complete`, env/dependency/fixture manifest+digest, 실제 argv/cwd/selector, 명시 parent receipt·artifact ID |
| execution | `executed=true`, 시작·종료 wall/UTC offset·monotonic duration, subprocess PID/birth identity·argv·원래 exit/signal/timeout, resource lease ID, cleanup 결과 |
| results | 각 mandatory gate의 expected/actual/exit, `PASS|FAIL|BLOCKED|NOT_RUN`와 원인, test ID 전체·total/pass/fail/error/skip, required/discovery 누락 목록. non-test gate는 counts=null이며 종류를 명시 |
| artifacts | 각 raw/정형 결과·빌드/설치 identity의 상대 path/type/size/hash·전체 tree manifest. XML/xcresult/observer binding 원본 포함 |
| completion | before/after input/artifact 검증, complete 여부, retry-of와 해결 근거, 원래 실패 계보, receipt digest·atomic seal |

JSON duplicate key, 알 수 없는 schema/enum, 누락 필드, bool을 count로 사용, 음수/NaN·모순 count/time, depth>32 또는 metadata>4 MiB는 진단과 함께 거부한다. raw artifact는 streaming hash하므로 이 metadata 상한을 xcresult 크기에 적용하지 않는다. malformed/deep JSON은 traceback-only 종료 대신 `INVALID_EVIDENCE`/exit 3으로 남긴다. 기존 validator가 못 읽는 새 schema를 default 값으로 보충하지 않는다.

runner는 자식 종료·artifact copy/hash 검증·cleanup을 확인한 후 temporary receipt를 fsync/atomic rename하고 마지막에 O_EXCL `SEALED.json`을 생성한다. seal 없는 partial, seal 후 mismatch, 완료 디렉터리 overwrite는 수용 불가다. seal된 FAIL/BLOCKED도 원문 보존용이며 PASS로 수용하지 않는다. manual receipt나 `--success` seal 명령은 없다.

### 5.2 실행·재사용·집계 분리

`ReuseDecision`은 새 파일이며 `executed=false`, 원본 receipt/hash·원래 candidate/실행 시각·현재 candidate, 현재 input/env/artifact hash, qualification ID, validator 시각·수용/거부 이유를 가진다. 원본 execution receipt를 수정하지 않는다. 같은 후보도 closure·seal·현재 증거 검증이 필요하며 candidate만 같아서 PASS하지 않는다. 후보가 다르면 추가로 해당 단계/rule의 활성 qualification이 필요하다. 완결 관찰을 재사용하면 **그 당시 window의 증거를 동등성 판정으로 수용**했다고 표시한다. 새로운 관찰·새 READY·새 test 실행으로 표시하지 않는다.

집계는 (1) 현재 candidate/policy/profile 고정 → (2) schema/path/seal/hash → (3) closure/input/env/parent artifact·설치 binding → (4) raw exit/XML/xcresult·discovery/required coverage → (5) observer의 모든 raw binding 재검증 → (6) qualification/재사용 판정 → (7) 실패 계보·모든 필수 stage 확인 순서다. 저장된 summary의 `PASS`나 `.xcresult` 파일 존재만 믿지 않는다. source test discovery와 xcresult test IDs는 선택된 도구가 실제로 읽었는지도 확인한다.

run ledger는 stage 시도와 retry를 append-only로 보존한다. aggregate는 임의 receipt glob에서 유리한 PASS를 골라 쓰지 않고 현재 ledger의 명시 selection과 모든 관련 시도를 검증한다. 같은 key의 FAIL 뒤 PASS는 `retry-of`·원인·해결 근거가 필요하다. 미해결 PRODUCT/TEST FAIL 또는 원인 UNKNOWN을 단 한 번의 PASS로 닫지 않는다. 환경 block은 새 preflight·cleanup/재시도 연결로 해소할 수 있다. qualification/probe ledger의 의도적 실패는 product 시도와 분리하되 product evidence로 수입하지 않는다. duplicate stage/receipt, missing mandatory stage, 미해결 실패는 비0다.

hash/readonly/seal은 로컬 작업자의 실수·혼합 탐지를 위한 것이다. 같은 사용자가 원본과 hash를 함께 위조하는 것을 막는 서명/원격 attestation은 범위 밖이다. 독립 reviewer/QA가 같은 sealed 원본을 확인한다. 외부 출처 불명 receipt는 수용하지 않는다.

## 6. native adapter 변경과 실패 처리

### 6.1 기존 shell/native 배선

- unit/native/계측 결과 폴더와 xcresult는 현재 attempt에서 새로 만든다. Gradle test task에는 `--rerun-tasks` 등 실제 테스트 재실행을 보장하는 기존 task 옵션을 쓰고 테스트 task가 `UP-TO-DATE/FROM-CACHE/NO-SOURCE`라면 fresh 시험 receipt를 만들지 않는다. build 단계의 cache는 별도 `build_cache` 필드로 기록할 수 있다.
- `check-network-capability.sh`는 명시 merged manifests/APK/app/Release app/dependency report path를 받아야 한다. `ios-release`의 build와 검사 책임을 나누고 standalone 기본 build 동작은 호환 가능하게 유지한다. `find|head`, `ls|head`로 과거 artifact를 선택하는 수용 경로는 제거한다. 각 artifact에 대한 nonempty·shape·positive control 보호를 유지한다.
- `check-backup-rules.sh`는 명시 debug/release APK와 aapt2 경로를 받는다. resource table에서 실제 Release resource path를 푸는 기존 검사는 유지한다.
- iOS XCTest와 observer는 **같은 `ios-build`가 보존한** 전체 products/`.xctestrun`을 사용한다. absolute path가 있는 xctestrun은 원본과 relocation mapping·파생 xctestrun hash를 함께 보존하고, 실제 해석된 app/test/runner 모두 동일 sealed tree임을 검증한다. missing bundle을 기본 DerivedData에서 찾아 보충하지 않는다.
- 앱 cipher 표지는 `log show --last 3h`를 제거하고 현재 attempt의 launch PID·시작/종료 시각·설치 app identity에 결속된 simulator log stream으로 수집한다. hosted 표지는 해당 test log/xcresult에 결속한다. marker 미관측은 BLOCKED/FAIL 사유를 남기며 과거 marker로 대체하지 않는다.
- Android는 모든 adb에 `-s SERIAL`, Gradle connected test에는 명시 `ANDROID_SERIAL`을 사용한다. 단일 device 검증과 실제 대상 read-back을 남긴다. install은 보존 APK로 수행하고 `pm path`의 모든 base/split APK를 pull/hash해 기대 설치 집합과 대조한다. 알 수 없는 split은 거부한다. UI fixture namespace는 기존 합성 경로만 쓴다.
- Android offline 시작 시 airplane 상태를 읽고 finally에서 **원래 상태로** 복구·read-back한다. 실패·signal에서도 runner cleanup이 이를 시도하고 복구 미확인은 incomplete다. 사용자의 일반 데이터나 전체 기기를 초기화하지 않는다.

### 6.2 AC05 checkpoint와 raw 수용

기존 관찰 방법·권한 범위를 유지한다. prepare의 무권한 준비/감사·built identity가 끝난 뒤 run에서 현재 설치 확인·두 PID preflight를 수행하고, 그 뒤에만 `AC05_AWAITING_COLLECTOR`를 연다. wait 기본 1800초, collector watchdog 15분, READY 잔여 최소 600초, FINAL bounded polling을 줄이거나 없애지 않는다. verifier/agent는 sudo를 호출하지 않는다.

매 observe attempt는 암호학적 random request ID와 **고유한 빈 collector root**를 만든다. 변경하지 않은 `ios_pktap_collector.py`를 `<attempt>/collector/scripts/ios_pktap_collector.py`에 bytes 동일·단독 소유·group/world write 금지로 복사한다. collector가 자기 script의 부모 root에 세션을 만드는 기존 동작을 이용한다. 사람에게 그 정확한 사본의 hash 확인+기존 sudo 명령을 제공하고 driver의 session root를 그 root로 고정한다. 다른 request root의 READY는 검색하지 않는다. privileged 명령 인자/환경으로 임의 command를 받는 기능을 추가하지 않는다.

checkpoint 기록은 request/task/attempt/candidate/build ID·UDID·collector hash·명령·시작/마감/monotonic budget·nonce root를 담는다. 요청 당시 root가 비어 있음, checkpoint 뒤 READY/collector start, PID birth identity/생존·script hash·종료/STOP 없음·잔여 budget을 확인한다. 단순 mtime 수정이나 사람의 “시작함” 응답은 자격이 아니다. wall clock 순서가 모순되거나 READY source를 입증하지 못하면 만료/차단한다. 늦은 응답은 새 request에만 연결한다. 대기 전후·controls 뒤·flow 전후 built/installed **전체 bundle** identity와 prepared audit hash를 확인한다.

`ios_ac05_session.py`에 명시 `--context JSON`을 추가해 app/products/xctestrun/output/session/collector 경로를 한 번 검증하고 모든 함수가 같은 context를 사용하게 한다. raw run의 binding에 그 context hash·parent receipts·request/session·전후 설치 tree·실제 audit exit를 포함한다. 수용 경로는 `--app`와 고정 APP가 다른 문제를 허용하지 않는다.

DR3-01은 delayed writer가 `wait_for_final` 진입 **후 실제 parse 실패를 1회 이상 관측한 뒤** FINAL을 완성하고 결과/retained FINAL을 검증하도록 고친다. DR3-02의 wrong types/deep FINAL은 strict validator에서 incomplete로 보존한다. DR3-03의 evaluate는 원본 verdict/SHA256SUMS를 수정하지 않는 새 derived 경로만 허용하고, 완전한 원본 binding 없이 audit/flow/identity 기본 true/0을 넣어 PASS하지 않는다. legacy manual evaluate는 최대 UNVERIFIED다.

0 packet만으로는 PASS가 아니다. 현재 두 control PID와 udp4/udp6/tcp4·port·성공 test, clean flow의 exact PIDs/전체 window·성공, target-filtered capture·FINAL lifecycle/drop counters·marks, built/audit/installed binding이 전부 필요하다. capture/FINAL 부분 쓰기는 bounded wait 후 INCOMPLETE. 다른 attempt의 raw 조각은 hash가 맞아도 binding 불일치로 거부한다. 새 runtime 실행에는 언제나 새 PID preflight와 새 READY가 필요하며 과거 receipt의 live readiness를 사용하지 않는다.

### 6.3 자원과 중단

store 바깥 workspace 공통 위치에 OS exclusive lock을 잡아 이 verifier의 모든 build/native 실행을 직렬화한다. lock FD는 실행 child에도 유지되게 하여 부모가 사라졌는데 child가 쓰는 동안 재할당하지 않는다. lease metadata는 run ID·PID/birth identity·stage·snapshot/build/cache/UDID/SERIAL·시각을 가진다. 외부 Xcode/Gradle 실행을 lock으로 막았다고 주장하지 않으며 부모의 소유권 확인과 before/after artifact identity를 함께 쓴다.

각 명령은 소유 process group으로 시작한다. cancel/timeout/signal은 partial log·원래 exit를 보존하고 자기 group만 종료·wait한다. collector는 해당 request 세션의 STOP만 쓰고 FINAL/프로세스 종료를 확인한다. 시스템 전체 adb/Simulator/Gradle 프로세스를 kill하지 않는다. cleanup/자원 반환 확인이 없으면 lease를 안전하게 재사용할 수 없다고 보고 BLOCKED다. 독립 stage의 기존 sealed 완료 receipt는 보존한다. SIGKILL에서 seal이 없으면 incomplete이며 살아 있는 child가 lock을 유지한다. timeout/기기 종료는 제품 결함의 RED로 쓰지 않는다.

## 7. 단계별 qualification과 legacy

두 수용 능력을 나눈다. `SAME_CANDIDATE_AGGREGATION`은 receipt/집계 구현의 shadow·negative matrix·실제 full parity가 독립 리뷰/QA를 통과한 뒤 활성화한다. 후보 간 능력은 **stage별** `CROSS_CANDIDATE_REUSE`다. shadow는 수용 가능성만 보고하며 제품 AC-01을 PASS로 올리지 않는다. fresh full 실행 결과는 별도로 원래 의미로 보고할 수 있다.

`ActivationRecord v1`은 capability/stage ID, policy·전체 rule digest·scope/command/required-selector digest, matrix manifest와 모든 real receipt/hash, baseline runner hash·parity comparison, 독립 Code Review/Basic QA 보고서 hash·agent/역할·검토 후보 ID·각 verdict, parent 수용 기록을 필수로 가진다. `qualify check`는 사례와 binding/누락을 검사하고 `activate`는 검증된 record를 store의 append-only ledger에 등록한다. report의 PASS 문자열만 검색하지 않고 해당 단계·rule에 대한 구조화된 수용 항목을 보고서와 함께 남긴다. 구현 agent가 self-check만으로 activation을 만들 수 없다. 이것은 이미 승인된 기술 적격성 확인이며 새 사용자 승인 gate가 아니다.

각 stage의 공통 matrix는 ① 같은 후보 원본+재사용 ② 비영향 수정 ③ 영향 source/test/script/새 파일/삭제/mode/selector/fixture 수정 ④ dependency/tool/env 수정 ⑤ artifact 바꿔치기/삭제/재서명 ⑥ raw/receipt 손상·혼합/0 test/skip/required 누락 ⑦ interruption/lock ⑧ 실패 뒤 무해결 PASS 거부다. 해당 stage에 비적용인 항목은 근거와 동등한 실패 경계를 적고 reviewer/QA가 확인해야 한다. 각 영향·비영향 대표 source mutation에서는 **해당 후보의 실제 fresh 전체 profile 실행**과 독립 실행/aggregate를 대조한다. 무효화·required gate/test coverage·exit가 같고 새 실행/재사용이 정확히 표시돼야 한다. 빌드가 일부 UP-TO-DATE인 것과 stage 재사용은 구분한다.

도입 baseline은 변경 전 `verify-local.sh`와 그 검사 script/source를 qualification evidence에 동결한다. 같은 합성 fixture/도구·기기로 원본 전체 `--with-emulator`와 새 full-fresh를 실제 실행해 gate coverage·test IDs/제외·counts·exit·native artifact 선택을 비교한다. 서로 공유한 mocked StageSpec만 비교하는 시험은 이 증거가 아니다. 원본 git diff 검사도 실제 원본 candidate에 대해 실행한다. source/환경 차이·의도된 강화(현재 PID marker, strict binding, 원래 airplane 복원)를 명시한다. 원본이 env block이면 new full도 PASS parity를 주장할 수 없고 그 native qualification은 BLOCKED다.

초기 자격화 순서는 `contracts` → `dependencies/jvm` → 플랫폼 build/static/native → runtime이다. 실제 coverage/환경 closure 증거가 확보된 stage만 활성화한다. native stage는 기기/설치 artifact 변경과 실제 runner 대조가 필요하고, observer는 새 collector 완결 관찰 및 wait 중 변경·stale READY 거부가 필요하다. fake tcpdump lifecycle 시험은 probe/자동 계약 검증이고 실제 packet 관찰을 대체하지 않는다.

rule/catalog/validator·scope·required selection 변경은 연관 activation을 거부하고 재자격화한다. 첫 버전의 전체 rule digest로 인해 보수적으로 전 stage가 재자격화될 수 있다. 일반 앱 변경에서는 이미 자격화된 규칙으로 자동 input/env/artifact 대조만 하고 matrix 전체를 반복하지 않는다. 완료 관찰의 시간에는 blanket TTL을 도입하지 않는다.

legacy import는 원본 report/candidate/time/path/hash와 확인된 artifact·누락 필드를 가진 `LEGACY_REFERENCE` index만 만든다. 원본 파일·판정을 덮어쓰지 않는다. 필수 provenance가 없는 과거 170-path manifest/xcresult/AC05 PASS는 새 수용 receipt로 승격하지 않는다. 충분한 과거 원본의 재평가는 새 derived verdict일 뿐이며 새로운 실행/관찰이 아니다. 이 릴리스의 acceptance는 새 trusted runner가 만든 receipt로 한정한다.

## 8. AC 시험 행렬

U=자동 계약/임시 파일·실제 child process, I=실제 CLI/executor 통합, N=선택 native 기기의 실제 실행. U의 stub native 명령은 probe이며 제품 검증 결과로 기록하지 않는다. 아래 시험은 구현 후 실행할 계획으로 현재 모두 `NOT_RUN`이다.

| Planning AC | 사례·관찰 | 수준/명령·필요 증거 |
|---|---|---|
| VE-AC-01 | stage 하나 호출, parent 없으면 exit 3; 무관 command/boot/collector 0회 | U/I `python3 -I scripts/test_verification.py`; 실제 `verify.py run contracts`, native stage 단독 실행 command log |
| VE-AC-02 | 동일 후보 완결 receipt 검증, 원래 시각/count/ID 보존·실행 0회 | U/I same-candidate shadow→활성 집계 전후 비교·ReuseDecision |
| VE-AC-03 | common/Swift/Android/schema·새 경로/삭제/mode·SDK/selector 각각 mutation, 영향/비영향 기대표 대조 | U scope tests + I/N qualification matrix. Swift-only에서 Android build 보존, Android-only에서 iOS 보존; source audit 교차 입력은 무효화 |
| VE-AC-04 | malformed/deep/duplicate JSON, traversal/symlink·raw/XML/xcresult/artifact/seal 손상, counts/exit 모순 | U/I 각각 비0·정확한 reason·원본 불변; 실제 xcresult parser 사례 포함 |
| VE-AC-05 | 0 packet+control 누락/drop/unknown PID/identity/FINAL 누락·attempt 혼합 | U 기존 harness+새 strict binding, N 실제 fresh observer control/capture/flow·완결 raw 집합 |
| VE-AC-06 | delayed FINAL의 실제 parse retry, wait 중 artifact 변경, 옛/만료/dead/늦은 READY·wall 모순 | U 실제 delayed writer/clock probe, N 실제 checkpoint·변경 전에 controls 0회·새 request 필요 |
| VE-AC-07 | dummy owned child cancel/timeout/SIGKILL·동시 lock, native disconnect | U/I process/FD/partial seal 부재·남은 child 중 lock 거부. N 안전한 실행 중단·lease 반환 기록 |
| VE-AC-08 | 다른 app/test APK/runner·SERIAL/UDID/fixture, offline 시작 on/off 양쪽 | I/N 실제 install read-back hash·초기 namespace·airplane 원래 상태 복구. 일반 사용자 데이터 미접근 |
| VE-AC-09 | 각 mandatory FAIL/BLOCKED/NOT_RUN, duplicate selection, UNKNOWN 실패 후 단일 pass | U aggregate 1/3 우선순위·모든 원래 시도 출력. I 실제 테스트 실패 fixture의 계보 |
| VE-AC-10 | legacy import/evaluate, unbound audit/flow를 기본값으로 보충 시도 | U/I 원본 hash 불변·LEGACY_REFERENCE/UNVERIFIED·새 derived path·수용 거부 |
| VE-AC-11 | 원본 full, 새 full-fresh, 독립 실행 집계의 실제 gate/ID/count/exit 비교; observer/Android 제거 | I/N 원본 frozen hash·전체 로그·parity JSON; 필수 누락은 비0. local은 전체 AC-01 아님 |
| VE-AC-12 | 다른 candidate/policy/rule/미적격 stage·env/artifact 혼합 | U/I stage별 activation 없으면 reject, 자격화된 일치 입력만 원본+현재 동등성 기록 |
| VE-AC-13 | stage별 영향/비영향 mutation full-rerun·tamper/env/interruption matrix와 독립 검토 | I/N `qualify-verification.py check MATRIX_JSON`; report-bound activation. mock-only/NOT_RUN을 QUALIFIED로 못 등록 |
| VE-AC-14 | 자격화 후 일반 앱 수정에서 input 대조와 필요한 stage만 실행 | I/N `verify.py full --reuse`; fresh full과 결과 대응·실행/재사용 수·원래 시각 표시·matrix 재실행 0회 |

N 실행 자원은 기존 Intel host의 iosX64 범위, 명시 iOS Simulator UDID와 Android AVD/SERIAL이다. 실제 OS/runtime/도구 버전과 준비 상태는 Implementation/QA preflight가 기록한다. 이 Architecture가 과거 report의 환경을 현재 실행 가능하다고 보증하지 않는다. 빌드·복원·실기기·권한 checkpoint를 정적 분석 PASS로 표시하지 않는다.

## 9. 구현 순서·파일 소유권·완료 조건

모든 코드의 통합 소유자는 Implementation 담당자 한 명이다. 아래는 의존 순서이며 동시에 같은 파일을 쓰지 않는다. helper가 필요하면 부모에게 요청한다. 독립 reviewer/QA는 고정 후보 읽기 전용이다.

1. **입력/receipt/집계 계약:** `scripts/verification/evidence.py`, `scripts/test_verification.py`. actual temporary tree에서 추가/삭제/mode·unknown root·tamper/seal·deep JSON·계보 테스트가 실패함을 확인한 뒤 구현한다. 기존 원본 runner/hash를 Implementation evidence에 보존한다. 완료: fail-closed U 시험과 capture가 동작하며 qualification은 모두 비활성.
2. **고정 catalog/runner/CLI:** `scripts/verification/stages.py`, `cli.py`, `__init__.py`, `scripts/verify.py`, `test_verification.py`. 위 15 stage·필수 gate·explicit parent·lease/child cleanup·profile/exit 구현. 완료: host 실제 contracts/dependencies stage 및 dummy-process 실패/lock을 실행하고 parent 부재 시 native 실행 0회 확인. 이 단계의 mock native 결과는 probe로만 기록.
3. **명시 artifact native 연결:** `scripts/check-network-capability.sh`, `check-backup-rules.sh`, `ios_ac05_session.py`, `android_installed_flow.py`, `test_ac05_harness.py`와 앞 모듈. collector 원본은 변경하지 않는다. XCTest identity/log stream, test discovery, actual APK install identity, offline restore, context·raw binding·DR3 회귀를 구현한다. 완료: 해당 자동 회귀와 real stage command 배선 검증; native 미실행은 그대로 표시.
4. **wrapper·qualification:** `scripts/verify-local.sh`, `scripts/qualify-verification.py`, verifier 모듈/시험. 기존 옵션·exit/필수 coverage 대응표와 empty-by-default activation 구현. 완료: 실제 원본/new full parity·negative matrix를 저장하고 legacy import/수용 거부 확인. activated record는 source 밖 append-only evidence에 두어 activation 때문에 검토 코드 후보가 바뀌지 않게 한다.
5. **고정 후보 Self-Check → 독립 Code Review → Basic QA:** Implementation 보고서·candidate manifest, qualification matrix/실행 로그·stage별 `QUALIFIED|UNQUALIFIED|BLOCKED|NOT_RUN`을 인계한다. QA가 실제 fresh/full/standalone와 native 사례를 확인한 뒤 부모가 단계/version별 activation record를 수용한다. 수정 발생 시 새 후보·Code Review→필요 QA로 돌아간다. 미완료 native stage는 재사용 비활성이고 이 task 전체 적격성 완료로 보고하지 않는다.

새 테스트는 편의 함수 모양을 복제하지 말고 다른 입력이 잘못 통과하는 결함을 잡는다. 실행 명령은 위 CLI와 `python3 -I scripts/test_verification.py`, 기존 `python3 -I scripts/test_ac05_harness.py`, shell syntax/`git diff --check`다. 실제 test 수·skip·시작/종료·exit는 실행 담당자가 기록하며 예상 숫자를 완료 증거로 쓰지 않는다. source ownership 밖 변경은 먼저 부모에게 반환한다.

## 10. 설계 검토와 인계 상태

| Architecture review 항목 | 판정·근거 |
|---|---|
| 범위/구조 | OK — 기존 스크립트 주변의 세 모듈·고정 stage, 제품 UI/commonMain 경계 변경 없음 |
| 데이터 흐름/상태 | OK — candidate→plan→explicit parents→raw results→seal→validation→aggregate. unknown/partial/default PASS 금지·원본/파생 분리 |
| 시간/알림 | N/A(제품 알림). harness checkpoint에는 wall/monotonic·새 request/READY 적용; 실제 동작 UNKNOWN→U/N 검증 계획 |
| 저장/삭제/동기화 | N/A(제품 계약 불변). evidence append-only·cleanup 실패는 위 계약으로 적용 |
| 보안/플랫폼 | OK(설계) — 기존 sudo collector method·대상 필터·로컬 보존 유지, 전체 관리자 실행/새 전송 없음. 실제 native identity/환경 closure는 UNVERIFIED |
| 콘텐츠/출처 | N/A — 콘텐츠 수집/제공 gate 변경 없음 |
| UX/접근성 | N/A — 앱 화면 변경 없음. CLI blocked 이유·원본/재사용 표시만 추가 |
| 테스트/운영 | OK(계획) — VE-AC 전부 연결, mock/probe와 real qualification 분리, 같은 자원 직렬·필수 미검증 숨김 금지 |

현재 미결정 제품/개인정보/배포 질문은 없다. 실제 환경·native 대조·collector 응답은 Implementation/QA의 실행 전제이며 Architecture blocker가 아니다. **READY_FOR_IMPLEMENTATION**은 설계와 시험 계획의 준비 판정이다. 코드·제품 AC·재사용 적격성의 PASS는 아니다.

이번 단계에서 실행한 것은 파일 읽기, git status 읽기, 이 문서 작성·정적 대조뿐이다. 계약 시험·빌드·lint·native command·xcresult 파싱·collector/sudo·기기 조작은 실행하지 않았다. 새로 수정한 파일은 이 문서 하나이며 기존 변경은 보존했다. 과거 provider/Orca 배정은 당시 증거로만 읽고 현재 실행에는 native Codex workflow를 적용했다.

근거: [Planning](../../01-planning/carefull-verification-evidence-2026-11-18/scope.md), [Architecture 지침](../SKILL.md), [review 항목](../sections/review-sections.md), [Codex workflow](../../codex-workflow.md), [기존 full runner](../../../scripts/verify-local.sh), [iOS driver](../../../scripts/ios_ac05_session.py), [collector](../../../scripts/ios_pktap_collector.py), [Android installed flow](../../../scripts/android_installed_flow.py), [static 검사기](../../../scripts/check-network-capability.sh), [DR3 기록](../../04-code-review/carefull-offline-storage-2026-10-10/delta-review-3.md).
