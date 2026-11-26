# Implementation 재시작 인계

Task: `carefull-verification-evidence-2026-11-18` / Implementation 재시작. 이전 agent는 재개하지 않는다.

## 승인된 결정

- Architecture `design.md`의 `carefull-verification-v1`: 같은 후보의 유효한 독립 결과만 집계 가능하며, 후보 간 재사용은 실제 적격성 시험과 독립 Code Review·Basic QA를 통과한 규칙에 한한다. 초기 활성 qualification은 0이다.
- 15개 stage는 설계 순서를 따르며, 각 입력·parent·산출물·자원 경계를 명시한다. 후보 snapshot은 workspace 입력 inventory와 diff를 보존·검증한다.
- 기존 `verify-local.sh`와 `check-network-capability.sh`는 수정하지 않는다. sudo/사람 collector 권한을 임의 변경하지 않는다.

## 완료된 것

- 기존 attempt 3 구현은 PARTIAL/NEEDS_CHANGES이며 완료 승인 아님. inventory/snapshot, receipt 일부, stage catalog/diagnostic CLI, Android/iOS 일부 adapter 및 qualification 보조 코드가 있다.
- 테스트: `python3 -I scripts/test_verification.py` — 34 tests, exit 0 (로그 `/private/tmp/carefull-restart-20261120.log`).
- 기타 과거 검증은 plan.md의 실행·공백 절 참조. 이전 후보는 closure 미완성이며 새 구현 결과로 간주하지 않는다.

## 남은 작업 순서

1. trusted product receipt, dependency/tool/environment closure, 실패 계보 및 수용 집계를 fail-closed로 완성한다.
2. stage artifact 경계·native producer/consumer 및 iOS/Android 실제 기기 binding·중단 cleanup을 완성한다.
3. full 성공 경로와 기존 wrapper 통합을 설계대로 완성한다.
4. qualification decision/legacy baseline 및 실제 full·mutation parity를 검증하고 새 후보에서 Self-Check를 수행한다.
5. 후보를 고정해 부모에게 handoff한다. 이후 Code Review는 별도 지시 전 시작하지 않는다.

## 알려진 문제

- 이전 재시작에서 symlink 거부 변경이 남아 있으며 이전 snapshot에는 포함되지 않는다. `aggregate`는 현재 항상 BLOCKED. full은 진단 경로이며 전체 AC 완료가 아니다. qualification은 활성화되지 않았다.
- Android 기기 없음, iOS Simulator `CEB78CCC-1804-44BB-83EB-3436F44A5E8A`는 마지막 기록에서 Shutdown. 실제 device/collector/native QA, 전체 parity·mutation 검증은 미실행.
- scripts/와 본 작업 디렉터리는 시작 시 untracked였음. 기존 사용자 변경 보존.

## 수정 허용 경로 및 자원

- 수정 허용: `scripts/verification/`, 관련 `scripts/` 검증 도구·테스트, `harness/03-implementation/carefull-verification-evidence-2026-11-18/`의 작업 기록. Architecture 계약 변경은 부모에게 반환.
- 자원: host Python 검증. iOS Simulator `CEB78CCC-1804-44BB-83EB-3436F44A5E8A`, Android emulator/device 및 사람 collector는 예약·가용성 미확인; 실행 전 확인하고 다른 작업과 공유 자원 동시 사용 금지. sudo 없음.
