# 검증 증거 도구 — Implementation 기록

Task: `carefull-verification-evidence-2026-11-18` / Implementation / attempt 3. 담당: `/root/verification_implementation`, 요청 모델 `gpt-6.1-terra / medium`, 적용 근거는 부모의 native 역할 생성 기록. Planning `harness/01-planning/carefull-verification-evidence-2026-11-18/scope.md`, Architecture `harness/02-architecture/carefull-verification-evidence-2026-11-18/design.md`. 기존 attempt 2는 사용량 한도 오류로 중단됐으며 완료가 아니다. 당시 안내 재시도 5:46 AM, 시간대 미표기.

## Task와 상태

1. 후보 inventory/snapshot, 검증·receipt·집계 (VE-AC-02/03/04/09/10/12): **PARTIAL**. 경로·bytes·mode 목록, 원본 staged/unstaged diff 검사, 읽기 전용 snapshot, 변조 탐지, 제한된 probe receipt/seal, 중복 선택 거부와 진단 집계 구현. 실제 dependency/tool/environment closure, product/qualification receipt, 신뢰된 원본·실패 계보와 수용 집계는 미완성. `aggregate`는 무조건 BLOCKED다.
2. stage catalog·CLI·process ownership (VE-AC-01/07/11): **PARTIAL**. 15단계 목록, 부모 부재 차단, diagnostic run 및 partial full, lock/owned child cleanup은 구현. 다수 native producer/consumer, 정확한 artifact 경계, 중단 시 자원 해제 보장, full 성공 경로와 기존 wrapper 통합은 미완성. `full --fresh`는 진단용이며 전체 AC-01이 아니다. 원본 `verify-local.sh`는 변경하지 않았다.
3. native adapter·AC05 (VE-AC-05/06/08): **PARTIAL**. 명시 serial, APK identity, 비행기 상태 복구, iOS 준비 context 일부 및 legacy 재평가의 비수용 처리, FINAL JSON 중복/깊이/형식 거부를 추가. 실제 iOS observe의 새 checkpoint/collector binding, 전체 bundle/xcresult 검증, Android 기기 실행은 미완성. 기존 수동 collector 방식/권한을 변경하거나 sudo를 실행하지 않았다.
4. qualification (VE-AC-12/13/14): **MISSING/UNVERIFIED**. matrix 구조, 일부 변조 검사와 독립 보고서 연결 보조 코드는 존재하나 trusted product receipt, decision/legacy baseline validation과 실제 full/mutation parity가 없다. 어떤 stage도 QUALIFIED/활성화하지 않았다. 독립 Code Review와 Basic QA는 다음 단계에 남는다.

## 비교 기준과 고정 부분 후보

HEAD `1dfb70f2fa446a392947d31b2fb445b20bdd8b4a`. 시작 전 앱/스크립트 대부분은 이미 untracked였으며 기존 사용자 변경을 보존했다. 고정 snapshot ID `6ed98a9705d6fb5f119abcf35542b207e1ffdd4e9680ea6e8ecc331456008dd3`; `build/verification/candidates/<ID>/candidate.json` SHA-256 `9cfa62d63ee975f3ea4afe27e54d2cd159c302d731f631f39d30dea22e1f4a96`, inventory SHA-256 `0723c935fc9783774c88523db61a36bbfecf07bd8b80c50f8e8f946d1efb5783`. snapshot 검증 및 workspace inventory 대조 일치, closure_complete=false. 이 manifest는 전체 사용자 변경을 포함한 고정 부분 후보이며 구현 완료나 독립 리뷰 요청 판정이 아니다.

변경 범위: `scripts/verification/{__init__,evidence,stages,cli,qualification}.py`, `scripts/{verify,qualify-verification,test_verification,test_qualify_verification,test_android_verification_adapter,ios_ac05_session,android_installed_flow}.py`, `scripts/check-backup-rules.sh`; `check-network-capability.sh`와 `verify-local.sh`는 시작 hash 그대로다. 기존 scripts는 untracked여서 Git diff만으로 변경 전후를 식별할 수 없다.

도입 이전 runner와 네 검사기의 정확한 원본 bytes를 `baseline/`에 보존했다. verify-local `161d510e5c5970d57986e7b9ec0a60b8c1199ceb898f152bf696c0cbd72d405a`, network `fad2c12868409693632fb6b5b9d6502769d5ac33b4f44986ad47c9270d52e698`, backup `73c1fc313cdb0a2989f11918141b3701c896df39005466902214ba70ca3f43b1`, iOS session `41cc3052bd5c92c574947bdbfb79fa06645d14fc131c81d89db27008c08bdce7`, Android flow `1b002c3c092447704ace07ba57ab1ede5902fb540af6d91af7886d45d2317a24`. 후자의 네 원본은 과거 source-diff에서 복원하고 attempt 1의 시작 hash와 일치시켰다. 이는 전체 원본 후보/환경 보존 및 parity 실행을 대신하지 않는다.

## 실행과 공백

- `python3 -I scripts/test_verification.py`: 25 tests, exit 0; snapshot/변조, duplicate/deep JSON, stage profile, owned subprocess, fail-closed receipt/집계, FINAL retry/형식, legacy 경계. probe이며 qualification 증거가 아니다.
- `python3 -I scripts/test_qualify_verification.py`: 4 tests, exit 0. fixture/negative만 확인.
- `python3 -I scripts/test_android_verification_adapter.py`: 3 tests, exit 0. serial, split 거부, mock offline 초기 on/off 중단 복원. 실제 ADB 실행이 아니다.
- `python3 -I scripts/test_ac05_harness.py`: 68 tests, exit 0, 54.060s, 로그 `/private/tmp/carefull-ac05-attempt3-final3.log`. fake lifecycle 검사는 실제 패킷 관찰이 아니다.
- `bash -n scripts/check-network-capability.sh scripts/check-backup-rules.sh scripts/verify-local.sh`: exit 0. `git diff --check`: exit 0.
- 고정 snapshot의 `verify.py run contracts --attempt 3`: exit 3 BLOCKED. 기존 pinned `jsonschema==4.19.2`를 별도 `/private/tmp/carefull-verification-venv3`에 설치한 뒤 fixture 검사 자체는 `schemas=1 valid=14 invalid=45 failures=0`, clock 및 capture 시 원본 diff gate PASS. 기록 `build/verification/runs/708f9586b0ec4e388bcfe154240a0948/contracts/3/`; 환경/의존성 closure 및 trusted receipt가 없어 단계 PASS/qualification이 아니다. 기본 Python은 jsonschema 부재; sandbox 내 pip는 실패했고 허용된 격상으로 임시 venv에만 설치했다.
- iOS 26.5 Simulator `CEB78CCC-1804-44BB-83EB-3436F44A5E8A`는 조회 시 Shutdown; Android `adb devices -l`은 연결된 기기 없음. sandbox 내 조회 실패 후 격상 조회로 확인했고 조회 중 새로 시작한 ADB server를 종료했다. 빌드/기기 시험/collector, 원본 full/new full parity, 실제 mutation 비교, 설치 bytes/observer 및 필수 native QA는 NOT_RUN. 사람 collector checkpoint는 열리지 않았다.

Self-Check는 독립 리뷰가 아니다. 전체 승인 AC와 필수 Build/Lint/native 검증을 충족하지 않아 **NEEDS_CHANGES**. 관련 위험: 완성되지 않은 CLI를 제품 수용 근거로 사용하면 안 된다. 다음 Implementation 담당자는 product receipt/closure/실패 계보, stage artifact·device bindings, full wrapper 및 qualification의 실제 parity를 완성한 뒤 새 후보로 Self-Check → 독립 Code Review → Basic QA를 진행해야 한다.

## 재시작 부분 작업 — 2026-11-20

기존 untracked 작업과 HEAD `1dfb70f2fa446a392947d31b2fb445b20bdd8b4a`를 유지했다. 진단 attempt와 probe receipt의 metadata/seal 파일을 읽을 때 symlink를 거부하도록 `scripts/verification/evidence.py`를 보강하고 `scripts/test_verification.py`에 회귀 사례를 추가했다. 기존 receipt metadata symlink 사례는 수정 전 34건 중 1건 실패(exit 1, `/private/tmp/carefull-verification-restart-red.log`), 수정 후 34건 통과(exit 0, `/private/tmp/carefull-verification-restart-green.log`). `git diff --check` exit 0이나 untracked 파일은 이 검사 대상이 아니다.

이는 첫 작업의 일부일 뿐이다. trusted product receipt, closure, 실패 계보 및 집계, native 연결, full/parity와 qualification은 미완성이다. 기존 고정 snapshot은 새 변경을 포함하지 않아 현재 후보가 아니다. 전체 Self-Check 및 독립 리뷰 준비는 완료되지 않았다. 지정 iOS Simulator는 조회 시 Shutdown; Android adb는 PATH에 없으며 device/collector 소유권은 확인되지 않았다. native 시험은 실행하지 않았다. 상태: **NEEDS_CHANGES**, 새 후보 고정 및 Code Review 이관 불가.

## 재시작 추가 부분 작업 — 2026-11-20

진단 attempt validator가 재봉인된 잘못된 stage와 bool/0 attempt를 거부하도록 identity 검증을 추가했다. 회귀 시험은 수정 전 35개 중 해당 3개 subcase 실패(exit 1, `/private/tmp/carefull-attempt-identity-red.log`), 수정 후 35개 통과(exit 0, `/private/tmp/carefull-attempt-identity-green.log`). `git diff --check` exit 0. 변경 파일은 `scripts/verification/evidence.py`, `scripts/test_verification.py`, 이 기록이다. 이는 진단 evidence의 방어만 강화하며 product receipt나 qualification을 제공하지 않는다.

이전 기록의 trusted receipt/closure, failure lineage, native producer/consumer, full/parity 및 qualification 공백은 여전히 미완성이다. Android device 및 사람 collector의 가용성/소유권이 확인되지 않아 실제 native 및 parity 검증은 실행하지 않았다. 새 후보는 고정하지 않았으며 전체 Build/Lint/native Self-Check도 실행하지 않았다. 상태 **NEEDS_CHANGES**, Code Review 인계 불가.

## 재개 시 설계·수정 경계 충돌 — 2026-11-20

Architecture §6.1은 `check-network-capability.sh`에 명시 merged manifest 등 artifact 경로를 받아 `ios-release`에서 재빌드 없이 두 build를 검사하도록 요구한다. 재시작 인계의 승인된 결정은 같은 파일을 수정하지 못하게 한다. 현재 스크립트의 `android-manifest`는 `find ... | head -1`로 경로를 선택하고, `ios-release`는 고정 derived 경로를 삭제·재빌드한다. 따라서 현 스크립트를 그대로 호출하면 승인된 artifact binding과 재빌드 금지 요구를 만족하지 않는다. 별도 adapter로 원본 gate의 실행·동등성을 어떻게 보장할지 Architecture 결정이 필요하다. 임의로 원본 스크립트를 수정하거나 대체 gate를 승인된 것으로 간주하지 않았다.

이번 재개에서는 코드 변경 없음. simulator 조회는 sandbox에서 CoreSimulatorService 연결/로그 권한 오류로 실패했으며 실행 자원 소유권을 확인하지 못했다. Android `adb`는 PATH에 없고 collector 예약도 확인되지 않았다. 이전 부분 구현·35개 테스트 결과와 미완료 상태는 그대로이며 새 후보나 전체 Self-Check는 없다. 상태 **BLOCKED**: adapter 계약 결정 및 native 자원 확인 필요. 단계 1 product receipt/closure/실패 계보도 아직 완성되지 않았다.

## 독립 closure·진단 계보 보강 — 2026-11-20

명시 dependency root의 파일 bytes·경로·mode를 지문 처리하고 재검사하는 `scripts/verification/closure.py`를 추가했다. 숨김/`__pycache__`도 포함하며 선택 root 밖의 소비까지 입증하지 못하므로 항상 `closure_complete=false`다. host executable fingerprint에 연결했다. 진단 집계는 선택된 나중 시도가 이전 FAIL을 숨기지 않도록 unresolved 목록을 보존한다. 이는 product retry 증명이나 product receipt가 아니다.

검증: `python3 -I scripts/test_verification.py` 38 tests exit 0 (`/private/tmp/carefull-closure-tests.log`), `python3 -I scripts/test_qualify_verification.py` 4 tests exit 0 (`/private/tmp/carefull-qualification-tests.log`), `python3 -I scripts/test_android_verification_adapter.py` 3 tests exit 0 (`/private/tmp/carefull-android-adapter-tests.log`); `git diff --check` exit 0. 이 시도 변경: `scripts/verification/closure.py`, `scripts/verification/evidence.py`, `scripts/verification/cli.py`, `scripts/test_verification.py`, 본 기록. Trusted product receipt, stage별 consumed dependency closure와 실패 해소 증명, 수용 집계는 미완성이다. 전체 Self-Check와 새 후보 고정은 없다.

충돌의 정확한 근거: Architecture `design.md:145,217`은 `check-network-capability.sh`를 명시 경로·재빌드 분리 방식으로 변경하도록 명시하고 `design.md:52`는 `verify-local.sh`를 호환 wrapper로 변경한다. 반면 재시작 `handoff.md:9`는 두 원본을 수정하지 않는다고 정한다. 원본 유지 대안은 별도 static adapter와 별도 wrapper를 만들고 기존 검사의 gate·양성 대조·실제 원본 전체 실행과의 parity를 검증하는 것이다. 이 대안은 Architecture의 파일 계약을 바꾸므로 승인된 수정 금지 하에서 임의로 확정할 수 없다. 다른 대안은 수정 금지 철회 후 두 원본을 설계대로 고치되 도입 baseline을 사전에 동결하는 것이다. 어느 쪽도 실제 parity/native 자원 문제를 자동 해결하지 않는다.

## 환경 재검사·JVM 원문 결과 — 2026-11-20

진단 실행은 lease 안에서 host 실행 파일과 명시 SQLCipher archive를 실행 전후 비교한다. 변경·재검사 실패는 진단 수용을 차단하며 기존 FAIL은 유지한다. dependency 사전검사 실패 때 독립 단계는 계속한다. 이는 일부 선택 root 검사이지 실제 전체 consumed dependency closure를 입증하지 않으며 `closure_complete=false`다.

JVM XML 원문에서 각 test ID·total/skip/failure/error를 재계산하고 음수·누락·불일치 count, ID 누락·중복, 모순 outcome을 거부한다. 실패 exit 후에도 cleanup이 확인된 경우 raw XML을 읽고 실제 실패와 원문을 보존한다. 현재 결과는 진단뿐이며 discovery·trusted product receipt 수용 경로는 아직 없다. XML validator 회귀 추가 전에는 해당 함수 부재로 exit 1 (`/private/tmp/carefull-junit-red.log`), 실패 결과 보존 수정 전에는 BLOCKED 대 FAIL 회귀 실패 exit 1 (`/private/tmp/carefull-jvm-failure-red.log`). 마지막 `python3 -I scripts/test_verification.py`: 42 tests exit 0 (`/private/tmp/carefull-jvm-failure-green.log`); qualification 4 tests exit 0 (`/private/tmp/carefull-latest-qualification.log`), Android adapter 3 tests exit 0 (`/private/tmp/carefull-latest-android.log`); `git diff --check` exit 0. 이번 시도 파일: `scripts/verification/cli.py`, `scripts/verification/stages.py`, `scripts/test_verification.py`, 이 기록.

여전히 product receipt/closure와 원인·retry 해소의 신뢰 검증, 제품 수용 집계, 모든 stage raw 검증 및 full/parity가 남아 있다. 새 후보 고정과 전체 Build/Lint/native Self-Check는 없다. 이 작업은 독립 리뷰가 아니다.

마지막 추가: candidate를 resource lease를 획득한 뒤 각 진단 stage 직전에도 검증한다(기존 종료 후 재검사는 유지). 이후 동일 42 tests exit 0 및 `git diff --check` exit 0을 재확인했다.

## 진단 ledger·contracts 원문 보강 — 2026-11-20

기존 3개 verifier 모듈 경계를 유지하도록 앞서 추가했던 root 지문 기능을 `evidence.py`로 통합하고 별도 `closure.py`를 제거했다. 충돌·검토 없이 새 모듈을 늘리지 않도록 ledger 구현도 `cli.py`에 두었다. Full 진단은 lease 아래 순번·이전 digest 연결 event와 head를 기록하며, event 추가/선택의 중복·무연결 retry, 파일 변조·누락·중간 기록·외부 head 불일치를 거부한다. 외부에서 보관한 head가 있어야 전체 ledger 교체·잘림을 탐지할 수 있다. 연결된 retry는 원인 해결을 증명하지 않으며 예전 FAIL은 계속 unresolved다. `aggregate --ledger-head`는 해당 head에 결속된 진단 chain을 읽지만 product receipt/수용 기능을 활성화하지 않는다.

Contracts raw stdout의 단일 summary, 실제 fixture/schema 목록과 count, 실패 항목 수와 exit의 일관성을 검사하고 비0 exit의 실제 실패를 보존한다. 파서 추가 전 회귀는 미구현 함수 ImportError exit 1 (`/private/tmp/carefull-contract-report-red.log`); 마지막 `python3 -I scripts/test_verification.py` 49 tests exit 0 (`/private/tmp/carefull-ledger-tests.log`). 원본 AC05 host harness 68 tests exit 0 (`/private/tmp/carefull-ledger-ac05.log`); 이는 실제 packet 관찰이 아니다. Qualification 4개 및 Android adapter 3개는 직전 실행에서 exit 0. 단계 전제·product receipt·전체 dependency closure·실패 해소 증거 및 전체 수용 집계는 계속 미완성이다.

실제 host 계약 검사는 기존 `/private/tmp/carefull-verification-venv3` Python으로 exit 0, schema 1·valid 14·invalid 45·failure 0이며 raw 파서도 59 fixture ID를 확인했다 (`/private/tmp/carefull-contracts-live.log`). 이것은 진단일 뿐 고정 후보의 product receipt가 아니다. AC05 unittest verbose 원문에서 ID·총수·0 skip을 추출하는 방어 검사를 추가했고 이전 실행 원문에서 68 ID를 확인했다. discovery 완결성 및 실제 packet 관찰은 여전히 미증명이다. JVM XML 중복 outcome도 거부한다(회귀 RED `/private/tmp/carefull-junit-duplicate-red.log`). host fingerprint에 supervisor Python 실행 bytes와 버전을 추가했다. 마지막 `scripts/test_verification.py` 50 tests exit 0 (`/private/tmp/carefull-unittest-report-green.log`); 원문 파서 RED는 `/private/tmp/carefull-unittest-report-red.log`이다.

AC05 host 결과는 현재 source에 선언된 `unittest.TestCase`의 test 메서드 ID와도 비교하며 예상치 못한 선언 형식·누락/추가·중복은 차단한다. 기존 host 실행 원문에서 source 68개와 결과 68개가 일치했다. 동적 discovery와 native 관찰을 입증했다는 뜻은 아니다. 회귀 RED `/private/tmp/carefull-unittest-discovery-red.log`, GREEN `/private/tmp/carefull-unittest-discovery-green.log`. candidate metadata·git diff·snapshot 경계의 symlink도 거부하도록 보강했다(수정 전 2 subcase 실패 `/private/tmp/carefull-candidate-symlink-red.log`, 수정 후 52 tests exit 0 `/private/tmp/carefull-candidate-symlink-green.log`).

Candidate schema 2에는 해당 task Planning/Architecture 문서와 verifier 규칙 파일 inventory의 digest를 추가했다. 해당 파일 집합이 빠지면 digest는 null이며 closure는 여전히 false다. 새 verifier source가 생기면 rule digest가 바뀐다. 기존 schema 1 진단 후보는 계속 읽을 수 있으며 보존된 이전 후보도 schema 1·closure false로 검증됐다 (`/private/tmp/carefull-old-candidate-check.log`). 규칙 변경·필수 파일 누락 회귀 RED `/private/tmp/carefull-candidate-bindings-red.log`; 이후 53 tests exit 0 `/private/tmp/carefull-candidate-bindings-green.log`. 이는 환경·dependency closure나 수용 영수증 완성이 아니다.

진단 stage 입력에 후보 policy/rule, stage projection, 실행환경 지문, 명령·필수 suite의 예비 digest를 결속했다. 이는 parent/실제 consumed dependency를 포함하지 않으므로 `closure_complete=false`다. 실행 전후 현재 verifier 파일의 rule digest와 snapshot 후보의 rule digest를 비교하며 다르면 차단한다. 기존 schema 1 후보는 읽을 수 있으나 rule digest가 없어 새 실행에 사용할 수 없다. 영향 테스트 55개 exit 0 (`/private/tmp/carefull-rule-binding-tests.log`).

Contracts 진단은 선택된 Python `jsonschema`, `referencing`, `jsonschema_specifications`, `rpds`, `attrs` package root를 현재 실행기에서 조회하고 실제 bytes/mode를 실행 전후 비교한다. 외부 stdlib·timezone·동적 라이브러리 등 전체 소비 범위는 증명하지 않아 여전히 closure false다. 모듈 누락/변경은 차단한다. 회귀 RED `/private/tmp/carefull-python-deps-red.log`, GREEN 56 tests exit 0 `/private/tmp/carefull-python-deps-green.log`.

통합 진단 snapshot `e87b6809263c745bd29f25d4813b59b493b8d26eedaf93fd22127d2e8cb504a4`에서 `contracts`를 명시 venv로 실행했다. 총 59 fixture, 5 package root, 각 preflight/fixture/raw/clock/diff gate는 PASS였으나 closure·trusted receipt 미완성으로 전체 status BLOCKED, exit 3 (`/private/tmp/carefull-run-integration.log`). 이후 코드가 변경되어 이 snapshot은 현재 후보가 아니며 그 결과를 새 후보의 증거로 재사용하지 않는다.

소유 command의 UTC 시작·종료와 monotonic duration을 진단에 보존하고 supervisor의 raw process status도 seal·재검증한다. 원문 PID/exit/cleanup과 기록이 다르면 차단한다. PID birth identity는 아직 수집하지 않아 `process_provenance_complete=false`다. status 누락 RED `/private/tmp/carefull-supervisor-status-red.log`, 원문/요약 모순 RED `/private/tmp/carefull-supervisor-contradiction-red.log`, 이후 59 tests exit 0 `/private/tmp/carefull-supervisor-contradiction-green.log`. 이 결과 역시 제품 영수증을 활성화하지 않는다.

추가 strict 입력 보강: JSON의 지수 overflow(`1e999`)도 non-finite로 거부하고 candidate git-diff exit에 bool을 허용하지 않는다. 각각 수정 전 RED `/private/tmp/carefull-json-infinity-red.log`, `/private/tmp/carefull-candidate-bool-red.log`; 수정 후 60 tests exit 0 `/private/tmp/carefull-json-infinity-green.log`. Sandbox의 `ps`는 PID 시작시각 조회가 `operation not permitted`였고 제한된 단일 조회의 격상 실행은 성공했다. 개별 verifier 자식의 birth identity는 아직 수집하지 않았으며 외부 권한을 암묵적으로 요구하지 않는다.

Receipt·candidate·attempt·ledger metadata를 읽기 전에 4 MiB 상한을 적용해 지나치게 큰 파일을 전부 메모리에 올리지 않도록 했다. raw artifact는 streaming hash를 유지한다. 마지막 host 계약 시험 61개 exit 0 (`/private/tmp/carefull-bounded-metadata.log`).

Contracts 진단 원문을 후보·seal·두 command argv/cwd·supervisor raw·고정 fixture/schema·현재 package bytes·clock source에 대조하는 재검사 함수를 추가했다. 원문·dependency 변조는 거부하지만 전체 closure와 PID birth가 없어 결과의 `acceptable=false`는 유지한다. 실제 진단 원문 재검사에서 raw PASS/59 fixture이나 수용 불가를 확인했다 (`/private/tmp/carefull-raw-revalidation.log`); 이후 코드 변경으로 그 snapshot은 현재 후보가 아니다. Raw contracts/AC05 로그는 metadata 크기 제한을 적용하지 않고 순차 검사하며, 5 MiB 초과 raw 계약 로그의 RED `/private/tmp/carefull-large-raw-red.log` → GREEN 63 tests exit 0 `/private/tmp/carefull-large-raw-green.log`. git diff 원문 검증도 streaming hash로 변경했다.

재현 가능한 부분 후보: `/private/tmp/carefull-implementation-integration-20261120/candidates/95581dea28e9e4601f227c563769fb4bc4c738a27add4d50b08e59a17f3ddc1c/candidate.json`, candidate JSON SHA-256 `e8181af97633d48d0e8cb00d731b7b63b2f968d1257aec56831769686619b25e`. schema 2·snapshot 검증 및 현재 workspace inventory 일치, closure false다. 고정 완료 후보나 리뷰 준비 판정이 아니다. 이 후보에서 contracts 진단 exit 3 BLOCKED; schema 1·valid 14·invalid 45·0 failures의 raw 재검사 PASS 및 6개 Python package/timezone 지문 일치지만 product 수용은 false (`/private/tmp/carefull-run-integration.log`, `/private/tmp/carefull-raw-revalidation.log`). 상기 구형 부분 후보 결과는 재사용하지 않는다.

현재 점검: `scripts/test_verification.py` 63 tests exit 0 (`/private/tmp/carefull-current-rules-tests.log` 실행 이후 동일 코드와 추가 timezone 변경에서 `/private/tmp/carefull-timezone-binding.log` 63 tests exit 0); qualification 4 tests exit 0 (`/private/tmp/carefull-final-qualification.log`), Android adapter 3 tests exit 0 (`/private/tmp/carefull-final-android.log`); `git diff --check` exit 0. 현재 작업 파일 `scripts/verification/evidence.py`, `scripts/verification/stages.py`, `scripts/verification/cli.py`, `scripts/test_verification.py`, 이 기록이다. AC05 host 68 tests는 실행 이후 verifier가 바뀌었으므로 그 원문을 최종 후보 전체 QA로 사용하지 않는다.

실제 차단 경계: PID birth identity 검증은 Receipt v1에 필수인데 sandbox 내 `ps`는 `operation not permitted`로 실패한다. 격상 허용된 것은 단일 PID 1 조회뿐이며 소유 child에 대한 지속 조회나 verifier 전체 격상 권한은 없다. 사용자/부모가 승인할 실행 환경 또는 해당 플랫폼에서 허용되는 검증된 process identity 경로가 필요하다. `ps lstart`는 초 단위이므로 그것만으로 고유한 birth identity를 주장하지 않는다. 이 차단은 독립 구현 전부의 완료를 뜻하지 않는다: product receipt·전체 consumed dependency closure·FAIL 해결 증명과 수용 집계는 여전히 미구현이며, 원본 스크립트 변경 금지와 Architecture §3/§6.1 충돌도 남는다. 현 상태는 **BLOCKED / 미완성**, 독립 Code Review 및 전체 Self-Check 미수행이다.
