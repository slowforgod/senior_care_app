# 검증 단계 독립 실행과 증거 재사용 — 승인 범위

작성일/갱신일: 2026-11-18 · Task: `carefull-verification-evidence-2026-11-18` · Planning / attempt 2 (attempt 1 분석을 이어서 갱신)

> **사용자 승인 1:** “1번은 파일 변동이 없다면 통과로 인정하도록 해.” 동일 후보의 파일과 관련 검증 입력이 변하지 않고 필수 증거가 유효하면 독립 실행 결과의 집계 성공을 AC-01로 인정한다. 이는 완료 의미에 대한 승인으로, 아직 구현되지 않은 집계기나 기존 증거를 자동 PASS로 승인한 것은 아니다. 도구·환경·fixture·artifact·실행 전제 검증은 유지한다.

> **사용자 승인 2 — 후보 간 재사용 조건부 허용:** “위에 검증방식을 이용해서 2번에 입력 의존 관계 검증이 충분하다고 판단하면 과거 통과 결과를 인정하도록 해.” 후보가 달라져도 단계별 입력의 완전성, 영향 있는 변경의 무효화, 영향 없는 변경의 구분, 누락·변조·중단·다른 artifact/환경 증거의 거부, 대표 변경 사례의 전체 재실행과 비교를 검증하고 독립 Code Review·Basic QA를 통과한 단계에 한해 과거 PASS를 재사용할 수 있다. 이 검증은 재사용 기능 도입 및 해당 검증기/의존 규칙 변경 시 수행하며 앱 변경마다 대조 시험 전체를 반복하지 않는다. 일반 변경에서는 검증된 규칙으로 현재 입력·환경·fixture·artifact·정책과 원본 증거를 자동 대조한다. 의존 관계나 증거가 불명확하면 재사용을 거부하고 영향받는 시험을 실행한다. 원래 candidate·실행 시각·결과를 보존하고 새 후보에 대한 동등성 판정을 별도 기록한다. 한 단계의 적격성을 다른 단계로 확대하지 않으며, runtime의 현재 preflight나 새 collector READY가 필요한 실행 전제를 과거 기록으로 대신하지 않는다. 현재 도구·기존 증거의 적격성은 아직 검증하지 않았고 기존 제품 QA 판정도 변경하지 않는다.

> **현재 실행 요청:** “재사용 도구 구현과 적격성 검증 수행해.” 두 승인을 전제로 Architecture → Implementation → 독립 Code Review → Basic QA를 진행한다. 별도 제품 기능 변경은 없다. attempt 1의 분석만 요청됨/미승인 상태는 역사적 상태이며, 아래는 현재 승인에 맞춘 구현 범위다.

```text
Mode: HOLD_SCOPE
Goal / User: 개발자가 필요한 검증만 독립 실행하고, 입력과 증거의 유효성을 확인해 불필요한 재실행을 줄인다.
Stage: 구현과 적격성 검증 승인됨. 이번 담당자는 Planning 승인 문서 갱신만 수행.
Role / Parent / Assigned: carefull_planning / /root / /root/verification_analysis
Attempt / Previous agent: 2 / /root/verification_analysis (동일 native agent 재개, 모델 변경 없음)
Requested model + effort: gpt-6.1-sol / high
Effective model evidence: 부모의 native carefull_planning 생성 응답·구조화된 호출 기록에 연결. 자기소개는 증거로 쓰지 않음.
Write scope: 이 scope.md만. 기존 코드·시험·보고서·승인 문서는 읽기 전용.
Resources: 파일 읽기와 이 scope 갱신만. 빌드·기기·수집기·인증·관리자 권한 사용 없음.
Helper: 생략. 한 검증 경로의 정적 분석이며 추가 작성자·기기 실행이 불필요함. 손자 agent 없음.
Result: READY — 범위·AC·승인 확정. 구현/적격성 검증은 아직 미실행. 기존 오프라인 QA 상태 변경 없음.
Open questions: 없음. schema/CLI/입력 closure/qualification matrix는 Architecture 책임.
Next: 부모가 Architecture 담당자에게 이 scope와 기존 후보·보고서를 인계.
```

## 1. 결론과 범위

권고안은 **독립 실행 가능한 단계 + 입력 지문과 원본 증거를 검사하는 집계기 + 기존 전체 실행 경로 유지**다. 단계 분리와 병렬화는 다르다. 각 단계에 명시적인 입력·출력·전제·자원 소유권이 있으면 하나만 재실행하거나 재개할 수 있다. 같은 Gradle 출력이나 Simulator를 공유하는 단계는 계속 직렬 실행한다.

두 종류의 “생략”을 구분해야 한다. Gradle/Xcode가 같은 명령 안에서 증분 빌드하는 것과, 검증기가 이전 시험 결과를 읽어 이번 시험 실행을 생략하는 것은 서로 다른 보증이다. 빌드 캐시 적중이나 `UP-TO-DATE`만으로 시험이 이번에 실행됐다고 기록하면 안 된다. 보존된 증거의 재사용은 실행 시점·후보·입력·원래 결과를 그대로 표시해야 한다.

**현재 승인에 따라 적격한 독립 결과의 집계도 AC-01로 인정한다.** 기존 Planning/Architecture/QA의 전체 명령 exit 0 기준은 과거 기준으로 보존하고, 이번 작업에서는 사용자 승인 1·2를 적용한다. 실제 구현·적격성 검증 전의 결과를 자동 PASS로 바꾸지는 않는다. 후보 간 재사용은 적격한 단계의 원본 결과와 현재 후보 동등성 검증을 연결하며, 영향받는 독립 리뷰·QA를 생략하거나 이전 후보 전체 PASS를 이식하는 권한이 아니다. [S1](#근거), [S2](#근거), [S3](#근거), [S8](#근거)

포함 범위는 계약·단위/네이티브 SQL 시험, Android/iOS 빌드와 정적 패키징 검사, iOS XCTest, iOS AC-05 준비·관찰, Android 계측·설치 흐름의 분해와 증거 검증이다. 단계 DAG, 무효화, 실패·중단 처리, 과거 증거 이행, 재사용 도구 구현 및 단계별 적격성 검증을 수행한다. 앱 기능·데이터 계약·오프라인 판정 방법·네트워크 권한·배포·실제 참여자 데이터는 변경하지 않는다. AC-13/14 실제 복원 시험은 기존 범위의 `NOT_RUN` 경계를 그대로 유지하며, 집계기가 새 필수 시험으로 만들거나 PASS로 바꾸지 않는다. 외부 캐시·클라우드 업로드·원격 CI·새 인증 경로도 이번 제안 밖이다. [S1](#근거), [S9](#근거)

## 2. 확인한 현재 동작과 반복 원인

| 확인한 동작 | 반복/오판 가능성 | 근거 |
|---|---|---|
| `verify-local.sh`가 계약, SQLCipher 준비/negative control, 라이선스, JVM/iosX64 시험, APK, lint, iOS framework, 정적 검사, Xcode/XCTest, iOS 관찰, Release 검사, Android 계측·설치 흐름을 순서대로 실행 | 뒤쪽 사람 전용 단계가 막혀도 앞쪽 전체를 다시 실행하는 운영이 생김. 스크립트는 개별 실패 후에도 독립/의존 여부를 구분하지 않고 다음 `step`으로 진행 | [verify-local.sh](../../../scripts/verify-local.sh):20–27, 60–111, 131–153 |
| Xcode `build` 후 `test`, 관찰 `prepare`가 다시 `build-for-testing` 수행 | 별도 빌드가 필요할 수 있으나 같은 산출물 재사용 계약이 없어 중복될 여지. 빌드 횟수·비용 절감 폭은 이 분석에서 측정하지 않음 | 같은 파일:88–109; [ios_ac05_session.py](../../../scripts/ios_ac05_session.py):486–512 |
| JVM/iosX64/계측 XML과 xcresult를 지운 뒤 실행하고 건수·skip·필수 suite 확인 | stale result 방어는 이미 존재. 독립 실행 시 이 보호를 유지해야 함. 전체 XCTest 건수만으로 특정 필수 test가 실행됐는지까지는 증명하지 못함 | verify-local:29–47, 67–73, 94–97, 134–137 |
| 고정 `build/ios-derived`, `build/evidence/ac05`, `build/evidence/android-installed*` 경로 사용 | 실행 간 overwrite·혼합 위험. 현재 관찰 경로는 산출물 변화에 일부 fail closed하지만 경로 격리가 독립 실행의 전제가 됨 | verify-local:52, 89, 139–143; ios driver:26–41 |
| iOS `prepare`가 감사 결과와 이미지/`.xctestrun` hash 저장, `run`이 대기 전후 hash 대조 및 설치 이미지 대조, `test-without-building` 사용 | 재사용의 좋은 출발점. 그러나 이것만으로 전체 소스·시험 runner·모든 bundle resource·환경 입력의 완전성을 증명하지는 않음 | ios driver:391–407, 429–445, 448–483, 518–610 |
| iOS cipher 앱 표지는 `log show --last 3h`에서 검색 | 새 전체 명령이 실행돼도 과거 표지가 섞일 수 있음. 향후 현재 attempt의 PID/시작/종료/설치 이미지에 결속할 필요. 이는 정적 관찰이며 실제 오통과를 재현한 결과는 아님 | verify-local:99–100 |
| Android 흐름은 시나리오별 DB·envelope·Keystore namespace 사용, force-stop 재시작, 비행기 모드 후 종료 시 disable | fixture 격리 기반은 있음. 기기 선택은 현재 `adb` 기본 선택에 의존하며 전역 logcat/비행기 모드도 공유 상태. 독립 실행에는 명시적 serial과 기존 상태 복구 계약이 필요 | [android_installed_flow.py](../../../scripts/android_installed_flow.py):2–9, 23–35, 424–482 |

현재 repair-case8 후보는 170-path manifest SHA-256 `779f257e30982fb1cd3d9dc55084a897eb1ea9547bdffd82e165c8f5dae1a12f`다. 보고서는 이전 후보에서 Swift UI test 한 줄만 바뀌었다고 기록한다. 독립 리뷰는 그 delta만 PASS, 독립 QA는 수정 흐름과 재시작 흐름 2개 시험 통과(exit 0, failed/skipped 0)를 보고했다. **전체 AC-01과 새 iOS 관찰은 미실행이므로 전체 QA는 BLOCKED**다. manifest 밖 파일 identity는 입증되지 않았다. 이 분석은 그 보고서의 증거를 읽었으며 manifest 170개나 결과 bundle을 재검증하지 않았다. [S5](#근거), [S6](#근거), [S7](#근거)

따라서 “한 줄만 바뀌었으니 나머지는 자동 PASS”도, “모든 문서 수정마다 모든 기기를 무조건 재실행”도 적절한 새 정책은 아니다. 먼저 입력 범위를 완성하고, 정확히 같은 후보에서 중단된 독립 단계의 완료 증거를 보존하는 것부터 시작한다. 후보가 바뀐 경우는 §8의 승인된 조건부 정책에 따라 단계별 적격성부터 입증한다.

## 3. 권고 단계 DAG와 입력·출력

아래는 Planning 수준의 책임 분해안이다. 실제 모듈·CLI 이름·schema는 승인된 범위 안에서 Architecture가 확정한다. 각 단계는 독립 진입점을 제공하되, 선행 산출물이 없거나 유효하지 않으면 이전 경로의 파일을 찾아 쓰지 않고 `BLOCKED / NOT_RUN`을 반환한다. 계약 시험이 제품 빌드의 기술적 선행은 아니지만 전체 완료에는 둘 다 필요하다.

```mermaid
flowchart TD
    I[고정 입력·정책·환경 식별] --> C[계약·golden fixture]
    I --> D[의존성 pin·license·negative control]
    I --> U[공통 JVM 단위]
    D --> N[iosX64 네이티브 SQL 시험]
    I --> A[Android debug·release·test APK·lint]
    D --> B[iOS framework·Debug build-for-testing·Release]
    A --> AS[Android manifest·패키징·백업 정적 검사]
    B --> BS[iOS 링크·symbol·Release 정적 검사]
    B --> X[iOS hosted XCTest·UI 전체 시험]
    B --> P[AC05 감사·built identity 준비]
    P --> R[새 PID preflight·collector READY·controls·flow 관찰]
    A --> E[Android 계측]
    A --> F[Android install·installed flow]
    F --> O[Android airplane installed flow]
    C --> G[증거 검증·AC 집계]
    U --> G
    N --> G
    AS --> G
    BS --> G
    X --> G
    R --> G
    E --> G
    O --> G
    D --> G
```

`F`의 일반 설치 흐름 결과도 집계에 필수다. 그림의 `F → O → G`는 선행 관계를 뜻하며, `O`가 `F`의 결과를 대신하지 않는다. 순서를 위한 edge와 입력 artifact 의존 edge는 구현에서 구분해 불필요한 전파를 줄인다.

| 단계 | 필수 입력/전제 | 보존 출력·판정 |
|---|---|---|
| I: 고정 입력 | 추적·미추적 앱/시험/스크립트/설정/fixture/빌드 입력 목록, 승인 정책, 변경·삭제 목록, 도구 해석 경로 | candidate/input manifest와 snapshot ID, 전후 확인, 단계별 읽기 범위·환경 지문. 누락은 미검증 |
| C/U/N: 계약·단위·네이티브 | schema/golden fixture, 해당 공통·플랫폼 소스·시험, Gradle/Kotlin/JDK/SDK, SQLCipher pin | raw stdout/stderr, XML 및 실제 test ID 목록, total/pass/fail/error/skip, 종료 코드. DB를 여닫는 네이티브 SQL 시험을 JVM 결과로 대체하지 않음 |
| D: 의존성 | 정확한 archive/AAR 등 실제 사용 dependency bytes, setup/check script, license pin, 도구 | hash 확인·사용 slice·license 결과와 위조/변조 거부 결과. 준비 실패면 해당 산출물 소비 단계 차단 |
| A/B: 양 플랫폼 빌드 | 소스·resources·manifest·pbxproj/scheme·Gradle 설정·wrapper·생성 스크립트·resolved dependency, target/variant/SDK/arch | APK/app/framework/test APK/runner/.xctestrun 및 bundle manifest, producer receipt, log. build cache hit/재사용과 실제 실행을 구분 |
| AS/BS: 정적 검사 | 정확한 APK/app bytes, merged manifest·규칙·runtime dependency graph, 검사기·negative/positive controls | 대상별 감사 원문/정형 결과. debug 양성대조를 Release 감사 성공 대신 쓰지 않음 |
| X: iOS XCTest | 검토된 test 포함 산출물과 `.xctestrun`, 명시 target UDID/OS/runtime, fixture/clock/locale, namespace, 설치/실행 상태 | xcresult·test IDs/건수·skip·로그·필요 화면, 현재 실행 app/hosted `cipher_version` 표지, 설치 이미지 identity. UI test와 hosted test 증거 구분 |
| P: iOS 관찰 준비 | 같은 app/test bundle bytes·`.xctestrun`, audit/collector source hash·해석기·검사 도구 | 감사 원본+hash, 전체 측정 입력 identity. 재사용 시 원본 감사 검증과 현 artifact 일치 확인. 아직 runtime PASS 아님 |
| R: iOS 관찰 | P가 가리키는 산출물, 새 preflight, 소유권, 검토된 수집기, 요청 ID·deadline, 새 READY, 충분한 watchdog | 두 control PID·패킷 종류·endpoint, clean flow/PID/window, 전후 설치 identity, capture·FINAL·marks·binding·verdict·hashes. 관찰 도중 재빌드 금지 |
| E: Android 계측 | 명시 serial/OS/API/ABI, app+test APK identity, runner·test selector, 초기 상태·namespace | 계측 원문/XML, required suite+test IDs/건수/skip/exit, 설치 package identity |
| F/O: Android 설치 흐름 | 동일 APK의 설치 확인, serial, 시작 상태/권한/namespace, 시나리오 목록·clock, O는 새 비행기 모드 read-back | force-stop/relaunch·UI·DB/파일 inventory·raw 검사·graph 표지, before/after 네트워크 설정·복구 결과. 시나리오 일부 통과를 전체로 확장하지 않음 |
| G: 집계 | 승인된 gate 목록, 동일 후보/정책 연결, 각 단계 원본+receipt 및 전후 상태 | AC별 직접 연결, 실행/재사용/미실행 구분, 검증 오류·무효화 이유·필요 단계 목록, 전체 exit. 자체적으로 앱 build/test/수집기를 시작하지 않음 |

X와 R은 각각 전체 XCTest와 관찰 controls/flow라는 다른 목적이다. 공통 fixture test가 일부 겹쳐도 관찰 시점의 flow를 예전 XCTest PASS로 대체할 수 없다. iOS binary build와 P를 공유하려면 `build-for-testing` 산출물로 전체 XCTest를 실행할 수 있는지, Release build가 Debug를 건드리지 않는지 먼저 검증해야 한다. 현재 fixed-path 스크립트에 경로 인자만 붙였다고 격리됐다고 판단하지 않는다.

## 4. 입력 식별과 무효화

핵심은 `candidate_id`와 `stage_input_id`를 분리하는 것이다. 전자는 검토·QA가 승인한 전체 후보를 식별하고, 후자는 해당 단계가 소비한 모든 의미 있는 입력을 식별한다. 단계 지문은 입력 목록 자체, 각 경로와 bytes/type/mode/추가·삭제, 명령 인자, 시험 선택과 fixture, runner/validator/policy version, toolchain/dependency/env, 선행 artifact digest를 정규화해 계산한다. HEAD나 `git status` 한 줄, 파일 mtime만 쓰지 않는다. 빌드 입력인 미추적 파일은 포함하고 결과 로그를 입력으로 순환 포함하지 않는다.

170개 manifest처럼 “열거한 파일만 일치”하는 것은 전체 입력 완전성과 다르다. root build 설정, 새 소스·새 resource, 파일 삭제, scheme/xcconfig, wrapper, `.xctestrun`·runner·test bundle, `.gitignore` 변경에 따른 누락도 탐지해야 한다. 값 비밀이 있는 환경은 허용 목록과 비밀이 아닌 식별자/존재 여부로 기록하며, 필요한 영향 입력이 안전하게 식별 불가능하면 재사용을 거부한다. 자격증명을 로그/manifest에 복사하지 않는다.

| 변화 | 기본 무효화 | 남길 수 있는 것 |
|---|---|---|
| 공통 domain/storage/UI 소스·공통 fixture·schema | 소비하는 JVM/네이티브 시험, 양 플랫폼 빌드·정적·runtime 및 후속 집계 | 원래 후보의 과거 결과. schema diff가 없다는 이유만으로 runtime을 생략하지 않음 |
| Swift UI test/helper/test plan/runner | 관련 test build·전체 XCTest·그 test bundle을 쓰는 관찰 준비/관찰 | Android 단계는 입력 독립성이 입증되면 재사용 후보가 될 수 있지만, 후보 간 재사용에는 해당 단계의 적격성 입증과 현재 동등성 검증이 필요 |
| Android 전용 코드/resource·manifest | Android build/lint/정적·계측·설치 흐름 | iOS dependency closure가 불변임이 입증된 과거 증거 |
| SQLCipher/dependency pin·resolved bytes·toolchain/SDK·build flags | 영향 플랫폼의 producer 및 그 artifact를 소비한 검사/시험 | 소스 전용 계약 결과도 실행기/정책 영향이 없는 경우에만 검토 |
| 검사기·정책·집계 schema·required test 목록 | 해당 verdict/집계 | 원본이 충분하면 새 validator로 별도 derived verdict 생성 가능. 관찰 누락은 replay로 생성 불가 |
| app/test artifact 삭제·변조/재서명·path의 다른 빌드로 교체 | 해당 artifact 소비 단계의 현재 재사용 자격 | 원본 evidence와 원래 결과는 보존. 재빌드 bytes가 다르면 기존 binary 감사/관찰은 새 bytes를 보증하지 않음 |
| 기기 OS/runtime/ABI·권한·locale·timezone·clock fixture·초기 DB/key 상태 | 관련 runtime 시험의 재사용 자격, live preflight | 다른 기기의 다른 조건 결과를 현재 결과로 합치지 않음 |
| 문서/화면 캡처 등 앱·검사 입력 밖의 변경 | 후보·보존 검사와 집계 재확인. 코드 입력 closure가 달라지지 않았는지 확인 | 같은 source/build identity의 계산 결과는 적격한 단계에 한해 승인 정책으로 재사용 가능 |
| 실행 중 입력 변화, resource lock 상실, 외부 작성자 존재 | 진행 중 결과 seal 금지, downstream 차단 | 변화 전 종료·완결된 stage receipt는 원래 후보에 남음. 부분 결과는 PASS 아님 |

무효화는 정해진 입력 edge의 후손으로 전파한다. 단순 단계 순서의 후손을 모두 재빌드할 필요는 없지만, 영향 범위를 증명하지 못하면 넓게 무효화한다. 비용을 줄이려고 의존 파일을 제외하는 allowlist를 만들지 않는다. 초기는 넓고 보수적인 플랫폼 입력 목록으로 시작하고, 검증된 경우에만 좁힌다.

producer를 다시 실행했더라도 artifact hash가 이전과 완전히 같은 경우, artifact만 소비하는 정적 검사는 이론상 재사용할 수 있다. 반면 source provenance·toolchain을 검사하는 gate는 producer 변경 자체가 입력이다. 이 구분은 gate별로 선언한다. 재현 빌드를 전제하지 않으며, path나 version label이 같다는 이유로 bytes 동등성을 추정하지 않는다.

## 5. 증거 schema와 검증 순서

권고 schema는 아직 구현 계약이 아니다. receipt 하나가 설명과 판정만 담고, 결론의 결정적 입력은 별도 불변 artifact로 보존한다.

| 묶음 | 필요한 필드/제약 |
|---|---|
| 식별·계보 | schema version, task/stage/attempt/run/receipt ID, 원래 candidate ID, 승인·review manifest ID, 부모 receipt/artifact ID, 실행자 role/agent ID, requested/effective model 근거 위치 |
| 입력 | 정규화한 명령 argv·cwd·선택 gate/variant/test IDs, input manifest+digest+scope, dependency/toolchain/env/fixture digest, producer receipt, installed app/test identity |
| 환경 | OS/build/arch, 실제 해석된 도구 경로+version/build, Xcode/SDK/runtime/simulator UDID, JDK/Gradle/Kotlin/Android SDK/AVD image/API/ABI/adb serial, locale/timezone/clock와 네트워크/권한/초기 DB·key namespace |
| 실행 | 시작·종료 wall time과 UTC offset, duration/가능한 monotonic 경과, process identity+시작 정보, resource lease, 명령 원래 exit/signal/timeout, 실행/빌드캐시/증거재사용 구분 |
| 결과 | PASS/FAIL/BLOCKED/NOT_RUN, 원인(PRODUCT_DEFECT/TEST_DEFECT/TOOL_ERROR/BLOCKED_ENV/INTERRUPTED/UNKNOWN), total/pass/fail/error/skip, 발견된 test IDs·required 누락, AC와 expected/actual |
| 산출물 | raw stdout/stderr/XML/xcresult/screenshots/app/APK/runner/감사/capture/FINAL/marks/identity의 상대 경로·크기·hash·type, archive/디렉터리의 전체 inventory, 검증 도구·판정 규칙 version |
| seal·재사용 | 전후 입력 일치, 완결 여부, atomic 완료 표지·receipt digest, 원본 receipt를 가리키는 재사용 검증 기록과 검증 시각/validator version, 실패/재실행 계보·대체 사유, 정리·자원 반환 결과 |

집계기는 다음 순서로 검증한다.

1. 승인된 정책과 현재 후보를 먼저 고정하고 mandatory gate/필수 test를 열거한다. 임의 gate 삭제·`--without-emulator` 실행이 전체 AC-01을 만족하지 않게 한다.
2. schema/type/길이·중복 ID·경로 범위·파일 type/존재와 digest를 검증한다. 결과 디렉터리 밖 경로 참조·예상하지 않은 symlink로 다른 결과를 가져오지 않는다. 원자적 seal 없는 receipt는 미완료다.
3. 입력 scope 완전성·현재 후보/정책·toolchain·fixture·선행 artifact/설치 identity를 대조한다. 원래 candidate와 현재 candidate가 다르면 해당 단계·검증기/의존 규칙 version의 적격성이 확인되고 현재 입력 동등성이 검증된 경우만 수용한다. 그 외는 재실행한다.
4. 원문 종료 코드와 XML/xcresult/test IDs·required coverage·skip을 대조한다. exit 0만, 파일 존재만, `TEST SUCCEEDED` 문자열만, 총 건수만으로 PASS를 인정하지 않는다. 필수 test 누락·0 tests·skip·모순·parse 실패는 미검증이다. 정의상 제외한 control test는 별도 R gate가 충족하는지 명시한다.
5. iOS 관찰은 raw capture·FINAL·marks·binding·감사·실행/설치 identity를 함께 검사한다. 두 PID의 양성대조·송신 종류·endpoint, READY 전후·관찰 종료 coverage·drop 0·exact attribution·flow 성공을 유지한다. 이를 raw log 없이 summary만으로 대체하지 않는다. [S4](#근거)
6. 모든 mandatory stage가 유효하고 미해결 필수 실패가 없을 때만 집계 통과다. 실패가 있으면 전체 비0, 실패 없이 미완료/무효/환경 차단이 있으면 전체 `BLOCKED`/비0다. 예시 exit 계약은 현행과 같은 `0=all valid PASS, 1=FAIL, 3=incomplete/BLOCKED`이며, Architecture가 기존 CLI와 호환되게 확정한다.

한 단계의 env 오류가 다른 플랫폼의 독립 단계 실행까지 막을 필요는 없다. 그러나 선행 실패를 무시하고 옛 build artifact를 소비하는 것은 금지한다. dependency 미충족 단계는 `NOT_RUN(reason=dependency)`로 남기고, 집계는 비0다. `FAIL`과 `BLOCKED`가 동시에 있으면 원래 사실을 모두 보존하고 전체 FAIL 우선으로 표시하되, 미완료 항목을 숨기지 않는다.

같은 key에서 실패와 이후 성공이 있으면 최신 성공만 골라 숨기지 않는다. 재시도 이유·후보/환경 변화·해결 evidence를 연결하고, 미해결 failure가 있으면 실패를 유지한다. 한 번의 성공이 flakiness나 원인 해결의 증명은 아니다. repair-case8의 “물리 원인 UNKNOWN, 단일 실행으로 신뢰성 입증 불가” 한계를 그대로 적용한다.

hash는 우발적인 변경·혼합 탐지 수단이다. 같은 사용자가 raw file과 receipt/hash를 함께 조작하면 authenticity를 보증하지 못한다. 이번 권고 trust boundary는 현재 로컬 작업자·검토자와 읽기 전용 보존 경로다. content-addressed append-only 경로와 seal 이후 overwrite 금지로 실수를 줄이고, 독립 리뷰/QA가 원본을 읽는다. 서명·원격 attestation/외부 증거 저장은 요구하지 않으며, 출처가 불명인 외부 receipt는 수용하지 않는다.

현재 `evaluate`는 CLI 기본값으로 unbound verdict를 만들고 같은 durable 파일을 덮어쓸 수 있다는 DR3-03이 기록돼 있다. 따라서 새 집계의 수용 대상은 결속된 `run` evidence로 제한한다. 재평가는 원본을 바꾸지 않는 새 derived receipt로 저장하고, 없는 identity/flow를 기본 true로 채우지 않아야 한다. malformed/deep FINAL의 DR3-02, 실제 polling을 입증하지 않는 DR3-01도 validator 재사용을 확대하기 전에 다룰 관련 위험이다. 원래 리뷰의 P3 비차단 판정을 이 분석이 소급 변경하지는 않는다. [S8](#근거)

## 6. 시간 freshness와 의미 freshness

| 종류 | 의미와 권고 |
|---|---|
| 완료 evidence의 시간 | “언제 관찰했는가”를 정확히 보존한다. 같은 완결 입력이라면 몇 시간/며칠 지났다는 사실만으로 계산 결과를 버릴 이유는 없다. 반대로 방금 생성된 evidence도 다른 candidate/SDK/fixture이면 무효다. 일괄 24시간 TTL 같은 새 규칙은 제안하지 않음 |
| 의미 freshness | source/test/runner/정책·dependency·환경·artifact·coverage가 현재 질문과 일치하는가. digest와 provenance 검사로 판정. 보존된 observation은 그 당시 window를 보증하며 현재 실행을 관찰했다고 표현하지 않음 |
| live 준비 freshness | device 연결·설치·PID·DB/키 초기 상태·권한·화면/잠금·비행기 모드·collector READY는 지금 동작할 전제다. 이전 receipt에서 가져올 수 없고 매 runtime attempt에 새로 관찰 |
| 제한 시간 | 현재 collector checkpoint는 기본 1800초, READY는 checkpoint 이후 생성·프로세스 생존·FINAL/STOP 없음·watchdog 잔여 600초 이상, collector watchdog 15분이다. 이는 cache TTL이 아니라 관찰 자격이다. 현재 제한을 늘리거나 제거하지 않음 |

현재 `find_ready(since)`는 READY mtime을 freshness 근거 중 하나로 쓰며 프로세스와 deadline을 함께 본다. mtime 복사/조정·wall-clock 점프에 강한 새 request nonce·session binding·monotonic budget은 구현 검토 사항이다. 현재 코드를 이미 그런 구조라고 설명하지 않는다. 시간 순서가 모순되거나 정확한 자격을 입증할 수 없으면 fail closed한다. 원본 관찰 window를 timestamp 재작성으로 “새 결과”로 만들지 않는다. [ios driver](../../../scripts/ios_ac05_session.py):293–354

네트워크 음성 증거는 특히 범위를 좁혀 표현한다. **0 packets**는 관찰자가 양성대조를 잡았고, drop/누락이 없고, 정확한 대상/PID와 전체 window가 결속됐을 때 그 흐름의 결과다. “모든 향후 실행에서 네트워크 없음”이나 “네트워크를 실제 차단했다”는 뜻이 아니다. 빈 grep, 빈 capture, 도구 실패를 부재 증명으로 쓰지 않는다. source/binary static audit도 검색 범위·원문 출력 shape·대조군이 있어야 한다. Android의 비행기 모드 read-back과 실제 앱 성공은 iOS process observation과 다른 방식의 증거로 남긴다. 호스트 네트워크 차단으로 바꾸지 않는다. [S2](#근거), [S4](#근거)

## 7. 실행·중단·자원 운영

독립 CLI는 기본적으로 선행 evidence를 검사해 필요한 준비가 무엇인지 알려준다. 무거운 전체 빌드·수집기를 숨겨서 자동 시작하지 않는다. 별도 `plan`/dry-run 성격의 출력으로 `reuse 가능 / rerun 필요 / blocked 이유`와 예상 사람 checkpoint를 먼저 보여주면 된다. 실제 명령명은 미확정이다.

- 모든 출력은 task/stage/attempt별 고유 경로를 쓴다. 공통 dependency cache는 유효 bytes를 확인하고 공유 사용·repair를 직렬화한다. 별도 DerivedData만으로 KMP framework 출력·Gradle cache·고정 경로 script까지 분리됐다고 가정하지 않는다.
- 부모가 shared Gradle/Xcode/SQLCipher 경로, Simulator UDID, adb serial, DB/key namespace, 증거 경로의 소유자·순서를 기록한다. 같은 iOS 기기를 쓰는 X와 R, 같은 Android 기기의 E/F/O는 직렬이다. 플랫폼이 달라도 공유 Gradle 출력이 있으면 직렬이다. 분리 확인 전 병렬 실행을 기본값으로 만들지 않는다.
- source/artifact는 검증 중 고정한다. lock 획득 후 재검사하고 종료 직전 다시 확인한다. 단순 전후 hash는 중간 변경→원복을 완전히 탐지하지 못하므로, 가능하면 immutable snapshot/artifact에서 실행한다. snapshot에 복사 못한 runtime state는 그 한계를 별도 기록한다.
- 취소·signal·timeout·기기 종료 시 원래 exit/로그·partial 결과를 보존하되 seal/PASS하지 않는다. 실행자가 만든 프로세스만 종료하고 process tree·PID 시작 identity·쓰기 종료를 확인한 후 resource lease를 반납한다. agent 중단 접수만으로 다음 실행자에게 기기를 넘기지 않는다. 확인 불가면 BLOCKED다.
- 원래 비행기 모드·잠금/전원 등 변경 상태를 기록하고 owned 변경만 복구한다. 현재 Android 스크립트의 unconditional disable은 향후 독립 runner에서 “원래 상태로 복구”하도록 설계할 항목이다. 기존 사용자 데이터나 기기 전체 초기화를 fixture 청소로 사용하지 않는다.
- iOS sudo는 사람이 검토된 정확한 collector만 Terminal에서 시작한다. 부모가 task/attempt/request ID, candidate/build ID, 기기·명령·hash·시각·마감을 안내하고 READY/생존/잔여 시간까지 확인한다. 마감 후 요청은 만료, 늦은 시작은 이전 요청 PASS 근거가 아니다. verifier/agent 전체 관리자 실행은 하지 않는다.
- 동일 입력의 앞쪽 완료 receipt가 남으면 중단 이후 해당 독립 단계만 새 attempt로 재시도할 수 있다. 완결 receipt는 승인된 검증기를 통과한 집계로 AC-01에 반영할 수 있으며, 미완료 조각은 사용할 수 없다. 새 후보·빌드가 생기면 관련 준비/관찰을 다시 자격화한다.

이 운영은 기존 [Codex 작업 운영](../../codex-workflow.md#실행-자원과-사람-개입)을 적용한 제안이다. 새 permission gate를 만들지 않는다. 사람 전용 권한 checkpoint와 승인 기준 변경만 부모/사용자에게 올린다.

## 8. 자율 결정과 사용자 결정

| 항목 | 처리/근거 |
|---|---|
| 단계별 진입점·입출력·단계 지문·원본 보존·불완전 시 차단·부분 실행 표시 | 구현 요청 승인됨. Architecture가 승인된 집계/조건부 재사용 기준 안에서 확정 |
| 출력 격리·기기 serial·전후 identity·resource lease·중단 기록·재시도 계보 | 프로젝트 기존 안전·재개 규칙의 구체화. 별도 제품 승인을 요구하지 않음 |
| 도구chain/env/fixture를 key에 포함, 모르는 입력은 재사용 거부, blanket TTL 미도입 | 근거 없는 동등성/시간 정책을 피하는 보수적 기본값. 좁은 env equivalence는 Architecture 검토 사항 |
| 원본과 derived verdict 분리, CLI 임의 기본값·summary만으로 PASS 금지 | 새 수용기에서 필요한 무결성 조건. 기존 P3를 소급 필수 결함으로 바꾸지 않음 |
| 외부 전송·원격 cache·참여자 데이터·배포·host network 변경 없음 | 현행 승인 유지. 새 범위로 제안하지 않음 |

**사용자 결정은 모두 확인됐으며 새 질문은 없다.**

1. **AC-01 집계 인정 — 승인됨.** 동일한 파일·관련 입력과 유효한 필수 증거를 검증한 집계 exit 0을 인정한다. 실제 단계를 새로 실행했는지, 원본 증거를 재사용했는지 정확히 구분한다.
2. **후보 간 재사용 — 조건부 승인됨.** 해당 단계의 입력 완전성·무효화/비영향 구분·증거 거부와 대표 변경의 전체 재실행 대조를 입증하고 독립 리뷰·QA를 통과한 단계만 허용한다. 적격성은 validator/의존 규칙 version과 단계에 결속한다. 관련 규칙이 바뀌면 재자격화하며 일반 앱 변경마다 적격성 대조 전체를 반복하지 않는다. 일반 변경은 자동 동등성 검증과 영향받는 실행/리뷰/QA를 수행한다. 불명확한 단계는 자동 실행으로 돌아간다.
3. **구현·적격성 검증 수행 — 승인됨.** 기본 직렬 실행, 보수적 입력 closure, 로컬 불변 evidence, 기존 full-run 경로 유지, 미적격 단계 reuse 비활성화를 기술 기본값으로 정한다. CLI/schema/시험 matrix·파일 소유권은 Architecture가 확정한다. 실기기/참여자 배포·외부 전송·제품 기능 확장은 포함하지 않는다.

## 9. 대안과 선택 이유

| 대안 | 이점 | 비용/한계 | 권고 |
|---|---|---|---|
| 현행 전체 명령만 유지 | 기존 AC 의미·운영 변화 최소 | 뒤쪽 env block 후 앞쪽 중복, 고정 출력과 사람 시점 부담 지속 | 호환·적격성 대조 및 재사용 거부 시 실행 경로로 유지 |
| 단계 분리 + 전체 실행 wrapper + 검증 집계 | 정확히 필요한 단계 재시도, 기존 full run 보존, 입력/증거 검증을 먼저 성숙시킬 수 있음 | schema·artifact 보존·검증기 유지비, 단계별 적격성 입증 필요 | **선택·승인됨**. 동일 후보 집계 및 적격 단계의 후보 간 재사용, 기본 직렬 |
| 변경 파일만 보고 공격적으로 단계 생략 | 실행량을 크게 줄일 가능성 | 숨은 빌드/시험/env 입력·새 파일 누락·기기 상태·bundle 변화로 오통과 위험. 기존 정책과 충돌 | 초기 도입 제외 |

“자동으로 모든 단계를 병렬화”는 별도 대안으로 채택하지 않는다. 자원 분리가 입증된 뒤 독립 노드만 병렬 실행할 수 있다. 성능 향상 수치·절감률은 측정 전에는 제시하지 않는다.

## 10. 향후 검증 전략과 수용 기준

아래 `VE-AC-*`는 사용자 승인 방향에서 확정한 새 검증 도구의 수용 기준이며, 기존 제품 `AC-01..15`를 재번호화하거나 대신하지 않는다. 현재 상태는 전부 **APPROVED / UNVERIFIED**다. 이번 문서 작업에서는 코드·단위 시험·빌드·기기를 실행하지 않았다.

| ID | 사전 상태·동작 | 관찰 기준 |
|---|---|---|
| VE-AC-01 | 같은 검토 후보에서 C/U/N/A/B/X/P/R/E/F/O 중 하나만 호출 | 해당 단계와 명시적 검증 전제만 실행, 관련 없는 빌드/기기/사람 수집기를 시작하지 않음. 입력 없으면 정확한 선행/blocked 이유 |
| VE-AC-02 | 동일 후보·입력·환경에서 완결 receipt를 재검증 | 원본 test 실행 시점·candidate·명령·건수를 유지하고 재사용 검증을 별도 표시. 정해진 정책 내 무거운 stage 재실행 0회 |
| VE-AC-03 | source·test·script·schema·새 파일·삭제·mode·fixture·dependency·SDK·selector를 각각 바꿈 | stage input key와 해당 후손 무효화. 입력 범위가 불완전하면 reuse 거부. 변경표에 따른 관련 없는 노드는 무효화 사유를 잘못 만들지 않음 |
| VE-AC-04 | raw log/XML/xcresult/app/APK/FINAL/hash/receipt를 변조·누락·혼합하거나 schema/type/deep JSON을 깨뜨림 | 집계 비0·구체 이유, traceback만 남기거나 PASS하지 않음. 0 tests·skip·required 누락·exit와 result 모순·중복 receipt도 차단 |
| VE-AC-05 | observer raw packet이 0개지만 control 미관찰/drop/unknown PID/identity 불일치/FINAL 누락 | 기존 자격 기준대로 비0. 완결 control+flow+identity+capture로만 해당 window 통과. 다른 attempt의 capture/marks 혼합 차단 |
| VE-AC-06 | READY 대기 중 재빌드, 만료·죽은/이전 collector, 늦은 사람 응답, wall time 모순 | 관찰 시작 전 차단 또는 incomplete. 새 요청·새 READY 필요, TTL 조작으로 회피 불가. capture/FINAL 부분 쓰기에는 bounded wait 후 판정 |
| VE-AC-07 | stage 도중 취소·timeout·기기 종료·쓰기 중단, 두 runner가 같은 자원 요청 | partial PASS 없음, 원래 exit/signal/로그 보존. 소유 프로세스 종료 확인 전 재할당 없음. 독립 완료 receipt는 원래 후보에서 유지 |
| VE-AC-08 | 같은 기기에서 다른 APK/app/test bundle 설치, 다른 serial·fixture/namespace 사용 | 설치 identity 또는 env/input 불일치로 차단. baseline/real data를 fixture로 지우지 않음. offline 후 원래 상태 복구/실패 기록 |
| VE-AC-09 | 한 필수 stage FAIL/BLOCKED/NOT_RUN·검증 오류 또는 미해결 실패 후 단일 pass | 전체 비0, 각각 원래 결과·retry 계보 노출. 전체 green을 만들기 위한 가장 유리한 receipt 선택 금지 |
| VE-AC-10 | 과거 evidence를 import, evaluate/rejudge 요청 | 원본 파일/판정 overwrite 없음. 필수 provenance 없으면 LEGACY/UNVERIFIED; 기본값으로 성공 보충 금지. 새 derived verdict와 원본 hash 연결 |
| VE-AC-11 | 전체 wrapper와 독립 stage 결과를 동일 fixture/후보로 비교 | 필수 gate·test ID/coverage·exit 의미가 대응. wrapper에서 observer/Android 단계가 빠지면 비0. 기존 full run 결과와 aggregate 결과를 구분 |
| VE-AC-12 | candidate 또는 policy/validator/의존 규칙 version이 다름 | 적격성 없는 단계·다른 정책/규칙은 reuse 거부. 적격 단계의 같은 관련 입력·환경·fixture·artifact만 원본과 현재 동등성 기록으로 집계 수용. 근거 부족 시 영향 시험 실행 |
| VE-AC-13 | 각 재사용 대상 단계를 최초 도입하거나 관련 validator/의존 규칙을 바꿈 | 영향 변경과 비영향 변경·누락/변조/중단/환경·artifact 변경의 대표 matrix를 전체 재실행 결과와 비교해 coverage/exit/무효화가 일치. 독립 리뷰·QA 근거로 단계/version별 QUALIFIED 기록. 미실행·불명확 항목은 UNQUALIFIED로 reuse 차단 |
| VE-AC-14 | 일반 앱 변경 후 이미 적격한 규칙으로 검증 | 적격성 대조 전체를 반복하지 않고 현재 입력/환경/artifact/원본 증거를 자동 검사. 불변 단계는 재사용, 영향 단계는 실행. 실제 실행/재사용 횟수와 원래 실행 시점·현재 판정 이유를 보고 |

의미 있는 자동 검증은 dependency 계획/무효화 경계·schema validator·atomic receipt/overwrite 방지·집계 fail closed를 작은 fixture artifact로 시험하는 것이다. 특히 각 mutation이 “다른 입력인데도 통과”하는 결함을 잡도록 만든다. mock으로 항상 성공을 반환하는 build/test wrapper 시험만으로 부족하다. DR3-01처럼 polling 이전에 FINAL이 완성돼도 통과하는 시험을 피하고, parse 실패→실제 재시도→완결/만료를 직접 관찰한다.

native 검증은 review 통과한 구현 후보에서 고정 기기/fixture로 한 번의 완결 full run과 독립 stage 실행을 비교하고, 입력/설치 artifact 변경·collector wait 중 변경을 최소 사례로 시험한다. 신호/취소는 소유 dummy process·임시 경로부터 검증하고 사용자 기기/데이터에 destructive fault를 넣지 않는다. 권한 checkpoint는 준비 단계 완료 후 사람이 응답 가능한 시간에 수행한다. 이런 검증 없이 성능만 빨라졌다는 이유로 수용하지 않는다.

## 11. 단계적 도입과 과거 증거 이행

1. **Architecture 분석부터:** 승인된 범위·정책 ID를 확정하고 현재 모든 명령/입력/출력을 inventory한다. 공통 Gradle/KMP 출력·Xcode script phase·SQLCipher cache를 포함한 실제 의존·소유권을 확인한다. 현재 manifest 밖 identity 공백을 해결한다. 이 보고서의 DAG는 확정 설계가 아니다.
2. **독립 실행과 receipt 도입:** 실제 전체 실행 모드의 기존 gate/coverage를 유지하면서 isolated paths·명시 device·원본 로그/exit/test ID·전후 입력·seal을 구현한다. step failure 뒤 dependency 차단을 명시한다. 실행 축소 주장을 하지 않고 먼저 기존 gate와 동등한 coverage를 확인한다.
3. **검증기 shadow mode:** 같은 후보의 receipt를 검사하고 “재사용 가능/불가”를 보고만 한다. 실제 full-run PASS와 대조하고 변경·변조·중단 negative case를 통과시킨다. 기존 결과를 덮어쓰지 않는다. DR3-03을 포함한 binding 공백을 수용 경로에서 해소한다.
4. **동일 후보 집계 도입:** 승인 1에 따라 완결 stage의 독립 결과를 검증해 집계한다. full execution 옵션을 남기며 실행 횟수·재사용·무효화 이유를 보이게 한다. shadow 비교와 필수 검증이 미통과면 해당 재사용을 활성화하지 않는다.
5. **단계별 후보 간 적격성 검증:** 승인 2에 따라 VE-AC-13 matrix·native 대조 및 독립 리뷰/QA를 수행하고 통과한 단계/version만 활성화한다. 미적격 단계는 실제 실행한다. 이후 일반 변경에서는 VE-AC-14를 적용한다. 병렬화·원격 cache는 자동 후속 범위가 아니다.

**완료 판정:** 코드·자동 validator 시험과 Self-Check 완료는 `READY_FOR_REVIEW`이며 전체 적격성 완료가 아니다. 독립 Code Review·Basic QA가 최종 후보의 VE-AC 전체와 단계별 적격성 matrix를 확인한 뒤에만 요청한 구현·적격성 검증 완료를 보고한다. 단계별 `QUALIFIED / UNQUALIFIED / BLOCKED / NOT_RUN`과 원인·근거·잔여 native 사례를 따로 기록한다. 도구 자체가 안전하게 미적격 단계의 재사용을 거부해도, 필요한 native 대조나 사람 collector checkpoint가 미완료면 그 단계의 적격성은 완료가 아니다. 이를 잔여 native 검증으로 명시하고 전체 작업을 PASS로 축약하지 않는다. 환경 block과 제품/시험 결함도 구분한다. 이 재사용 도구 적격성 완료가 기존 오프라인 앱의 전체 QA나 배포 승인을 자동 충족하지는 않는다.

과거 report/Orca 기록·manifest·log는 그 당시 evidence로 보존한다. 경로에 PASS라는 말이 있거나 옛 QA report에서 AC-05가 PASS였다는 이유로 새 후보 key를 부여하지 않는다. import index는 `original task/candidate/time/report path/hash`, 확인된 artifact·누락 필드, `LEGACY_REFERENCE` 상태를 가진다. 필수 입력/provenance가 충분히 남은 경우에만 같은 당시 질문의 derived 검증을 만들 수 있다. 불완전한 환경·runner·원본을 추정해서 채우지 않는다.

repair-case8의 현재 focused 2개 시험 결과는 참조/부분 coverage로 연결한다. 전체 XCTest·계약·Android·새 관찰을 통과한 receipt로 확대하지 않는다. 이전 후보의 AC-05 PASS 기록과 현재 repair-case8 BLOCKED가 모순인 것은 아니다. 후보/attempt/검증 범위가 다르기 때문이다. 이전 수집기를 재사용하거나 오래된 결과 bundle만 이동해 “fresh”를 만들지 않는다.

## 12. 이번 Planning의 확인 범위와 다음 인계

확인한 것은 저장소 문서·스크립트의 정적 내용, 기존 report의 명시적 결과, 현재 `git status --short`다. 작업 시작 시 기존 수정·삭제와 대규모 미추적 앱/harness 트리가 확인됐으며 이를 보존했다. 새로 쓴 파일은 이 문서 하나다. 앱/시험/스크립트·기존 scope·review/QA 보고서는 변경하지 않았다.

실행하지 않은 것은 계약 검증·시험·빌드·lint·native 명령·manifest contents 재검증·xcresult 재파싱·네트워크 수집기·sudo·simulator/emulator 조작이다. 따라서 제품 AC나 기존 QA의 상태를 새로 PASS/FAIL로 판정하지 않는다. Planning attempt 2는 승인·범위·VE-AC 확정으로 `READY`다. 결과를 바꾸는 미결정은 없으며 부모는 이 문서를 Architecture 담당자에게 전달한다. 이번 Planning은 문서 갱신만 수행했으므로 구현·적격성 검증 결과를 주장하지 않는다.

## 근거

- **S1:** [기존 오프라인 Planning scope](../carefull-offline-storage-2026-10-10/scope.md), §0의 미추적/manifest 한계, §2 제외 범위, §3 AC-01/05/13/14/15, §5 승인 결정. 특히 95행의 단일 통합 명령과 99행의 AC-05 원형.
- **S2:** [기존 Architecture design](../../02-architecture/carefull-offline-storage-2026-10-10/design.md), §7 의존성·플랫폼 slice, §8 121–141행의 합성 fixture·전체 통합 시험·iOS 관찰 승인 기록. 과거 provider/Orca 배정은 현재 실행 지시로 쓰지 않음.
- **S3:** [verify-local.sh](../../../scripts/verify-local.sh), 20–47행 단계 결과/건수, 60–111행 본체, 131–153행 Android/전체 exit.
- **S4:** [ios_ac05_session.py](../../../scripts/ios_ac05_session.py), 170–290행 판정, 293–354행 READY/checkpoint, 391–407행 설치 identity, 429–610행 build/prepare/run, 613–671행 보존·evaluate. [ios_pktap_collector.py](../../../scripts/ios_pktap_collector.py) 126–194행 lifecycle/FINAL. [check-network-capability.sh](../../../scripts/check-network-capability.sh) 출력 shape·각 artifact 검사와 대조군.
- **S5:** [repair-case8 Implementation report](../../03-implementation/carefull-offline-storage-2026-10-10/repair-case8/report.md), 단일 test 수정·manifest·Self-Check 범위·종료 및 정리.
- **S6:** [repair-case8 독립 Code Review](../../04-code-review/carefull-offline-storage-2026-10-10/repair-case8/report.md), Identity and scope, Acceptance and checklist, scoped PASS·원인 UNKNOWN.
- **S7:** [repair-case8 focused Basic QA](../../05-basic-qa/carefull-offline-storage-2026-10-10/evidence/repair-case8/report.md), 두 test PASS와 전체 BLOCKED, 환경 오류·자원 반환·manifest 밖 identity 한계.
- **S8:** [delta-review-3](../../04-code-review/carefull-offline-storage-2026-10-10/delta-review-3.md), RR-01 binding/대기 중 변경 방어, DR3-01/02/03, QA handoff. [기존 qa-report](../../05-basic-qa/carefull-offline-storage-2026-10-10/qa-report.md) 319·339·372행의 AC-05-only PASS와 전체 AC-01 BLOCKED 구분.
- **S9:** [MVP 요구사항](../../../product/MVP-요구사항.md), §3/§7/§8/§9의 플랫폼·개인정보·보안·배포 경계. 이번 작업은 개인정보 수집·콘텐츠·참여자 연구 변경을 제안하지 않으므로 다른 연구 승인 문서는 추가 판정하지 않음.
- **S10:** [AGENTS.md](../../../AGENTS.md), [Codex 작업 운영](../../codex-workflow.md), [Planning SKILL](../SKILL.md), [.codex Planning agent 설정](../../../.codex/agents/carefull_planning.toml). 사용자 요청·기존 승인 우선, native 역할·소유권·중단·사람 checkpoint·부분 결과 비대체 규칙.
