---
name: carefull-implementation
description: Use when implementing a Carefull feature or repairing code under an approved architecture and defined acceptance criteria.
---

# Implementation — 구현·테스트·인계

승인된 범위와 Architecture를 실제 코드와 검증 결과로 완성한다. 한 구현자가 작은 task를 순차 진행하는 방식을 기본으로 한다. 아래 6단계를 사용하며 각 task에서 Implementation → Test 작성 → Self-Check를 반복한다.

## 입력과 산출물

- 입력: Planning의 `AC-*`, 승인된 [Architecture](../02-architecture/SKILL.md)의 설계·계약·테스트 전략, 기존 코드·테스트·빌드 설정.
- 기준 문서: [Planning의 기준 문서 표](../01-planning/SKILL.md#기준-문서와-컨텍스트)에서 작업에 해당하는 문서만 읽는다.
- 산출물: 실제 source tree의 코드·테스트, 작업 계획, 변경 목록, 최신 검증 결과, Code Reviewer에게 전달할 요약.

작업별 계획과 결과는 기존 지정 문서를 갱신한다. 새 문서가 필요하면 이 폴더의 `<task-id>/plan.md`에 함께 기록한다. 제품 코드를 harness 폴더에 넣지 않는다.

## 조건부 협업

단계 모델은 [AGENTS.md](../../AGENTS.md)의 표를 따르고 native 위임·중단·재개 및 실행 자원 소유권은 [공통 실행 절차](../codex-workflow.md)를 따른다. 작업자는 재위임이 필요하면 부모에게 요청한다. 공유 출력 경로의 build와 Simulator/ADB 작업은 직렬 실행하며 격리가 확인된 경우에만 병렬 실행한다.

병렬 구현은 도메인·계약 작업자와 adapter·UI 작업자의 파일 소유권, 공유 계약, 병합 순서를 작업 계획에 기록한 경우에만 사용한다. 각 역할의 수정 경계와 인계 내용은 [공통 역할 분담](../../AGENTS.md#조건부-subagent-구성)을 따른다. Implementation 담당자가 통합 후보와 Self-Check 결과를 책임진다.

## 1. Plan 확인

사용자 요청과 기존 승인 기록, Architecture의 범위·모듈 경계·데이터 계약, 관련 요구사항을 읽는다. 명시된 결정과 구현을 위해 둔 가정을 구분한다. 같은 요구사항에 결과가 다른 해석이 있으면 그 차이와 더 작은 대안을 드러내고 필요한 결정을 확인한다. 검토용 초안이 있다는 사실만으로 구현 승인을 가정하지 않는다. 이미 받은 승인은 재사용한다.

`git status --short`로 기존 변경을 확인하고 구현 시작 시점의 HEAD와 작업 범위를 기록한다. 관련 코드·호출부·테스트를 읽어 재사용할 경계와 아직 없는 구성요소를 구분한다.

이번 작업의 포함·제외 범위와 `AC-*`를 확인한다. 미결정 사항이 결과를 바꾸면 해당 결정을 해결하고, 영향 없는 준비 작업은 계속한다.

완료 기준: 구현 대상, 적용 설계, 수용 기준, 기존 변경, 필요한 선행 결정이 식별됐다.

## 2. Task 분해

설계의 의존 순서대로 작은 task를 만든다. 각 task는 한 동작이나 계약을 완성하고 별도로 검증할 수 있어야 한다.

각 task에 식별자, 연결된 `AC-*`, 선행 task, 변경 파일, 구현할 동작, 필요한 테스트, 검증 명령과 완료 조건을 기록한다. 작은 변경은 같은 계획 안의 짧은 목록으로 충분하다.

설계가 허용한 범위에서 계약·도메인 → adapter → 화면 연결 순서를 적용한다. 병렬 구현이 요청되면 공유 계약을 먼저 정하고 파일별 소유자를 지정한다.

완료 기준: 모든 수용 기준이 task에 연결되고 첫 task를 실행하는 데 필요한 입력이 있다.

## 3. Implementation

현재 task의 코드만 작성·수정하고 주변 코드의 명명·형식·패턴을 따른다. 각 변경 줄은 요청된 동작·수용 기준·필요한 실패 처리와 연결돼야 한다. 관련 없는 주변 코드·주석·형식 정리는 변경하지 않고, 발견한 별개 문제는 인계 때 알린다. 이번 변경으로 사용되지 않게 된 import·변수·함수는 함께 정리한다. 코드·설정·migration은 같은 동작을 완성하는 범위에서 함께 처리한다.

Carefull의 시간 계산은 주입 가능한 Clock을 사용하고, 플랫폼 API는 플랫폼 adapter에 둔다. 변경되는 데이터 계약·저장·콘텐츠 출력의 불변식은 Architecture에서 인계받은 정의를 유지한다. 변경 범위 밖의 추상화나 기능은 후속 작업으로 기록한다.

기존 사용자 변경을 보존하고, 계약이나 구조를 바꿔야 하면 이유와 영향받는 `AC-*`를 Architecture에 전달한다. 제품 범위·수집 데이터·외부 전송의 변화는 Planning 결정도 확인한다.

버그 수정은 4단계의 회귀 테스트로 원래 실패를 확인한 뒤 제품 코드를 수정한다. 신규 기능은 이 문서의 기본 순서를 적용하되 승인된 계획이 test-first를 요구하면 그 순서를 따른다.

완료 기준: 현재 task의 실제 호출 경로가 연결되고 정상·실패 결과가 설계대로 구현됐다.

## 4. Test 작성

기능에 필요한 Unit Test를 기존 테스트 관례에 맞춰 작성한다. 입력과 관찰 가능한 출력·상태를 검증하고, 정상값·경계값·관련 오류 사례를 포함한다. 이미 같은 동작을 검증하는 테스트가 있으면 사례를 추가한다.

시간 계산은 고정 Clock, 데이터는 합성 fixture를 사용한다. mock 호출 횟수나 구현과 동일한 계산을 복사한 기대값만으로 동작을 증명하지 않는다.

Unit Test로 증명할 수 없는 저장 transaction, serialization 계약, 실제 암호화 adapter, 플랫폼 동작은 승인된 테스트 전략에 따라 contract·integration·native 검증으로 연결한다. Unit Test 성공을 해당 경계의 성공으로 확대하지 않는다.

버그의 회귀 테스트는 수정 전 RED와 수정 후 GREEN을 확인한다. 리팩터링은 같은 관련 테스트를 변경 전후에 실행해 기존 동작이 유지됐는지 확인한다. import·fixture·환경 오류로 인한 실패는 원래 결함의 증거가 아니다. 문서·단순 설정 변경에 동작 테스트가 필요하지 않으면 이유와 적절한 정적 검사 결과를 남긴다.

완료 기준: 각 task의 기능을 보호하는 테스트와 실행 결과가 있고, 자동 테스트로 확인하지 못하는 경계가 명시됐다.

Self-Check는 구현자의 자체 검증이며 독립 Code Review를 대체하지 않는다.

## 5. Self-Check

프로젝트의 실제 build 설정·script에서 실행 명령을 확인한다. 존재하지 않는 Gradle task나 `verify-local.sh`를 가정하지 않는다. 구성 초기 작업은 필요한 검증 명령을 실제 구성과 함께 확정한다.

Build, Lint, Test를 실행하고 변경 범위의 format·계약 검사도 수행한다. iOS와 Android의 필수 검증 수준은 승인된 작업 계획을 따른다. 도구가 없는 경우에는 실제 오류와 미실행 항목을 남긴다.

실패하면 제품 결함·테스트 결함·환경 문제를 구분해 수정하고 영향받는 검증을 다시 실행한다. 테스트 제외나 기대값 완화로 성공을 만들지 않는다. 마지막 변경 이후 관련 검증이 성공해야 완료로 판정한다.

검증 명령, 종료 코드, 테스트 건수·skip, 실행 환경, 로그 위치와 후보 코드 상태를 [증거 최신성 규칙](../04-code-review/SKILL.md#검증-증거와-최신성)에 따라 기록한다. 미커밋 변경은 HEAD만으로 식별하지 않는다.

`git diff --check`, 실제 변경 내용, untracked 새 파일을 확인하고 `AC-*`의 완료·미완료·미검증을 대조한다. 한 플랫폼의 성공과 다른 플랫폼의 미실행은 별개 결과로 남긴다.

완료 기준: 필수 Build·Lint·Test가 마지막 후보에서 통과하고 범위·검증 결과가 일치한다. 필수 검증 실패나 미실행은 성공으로 인계하지 않는다.

## 6. Handoff

[Code Review](../04-code-review/SKILL.md)에 계획·설계 위치, 비교 기준, 후보 코드 상태, 변경 파일과 의도, 추가·수정한 테스트와 결과를 전달한다. 변경된 계약과 남은 위험, Basic QA가 확인할 실제 흐름도 적는다.

사용자의 기존 변경과 이번 구현 변경을 구분하고 committed·staged·unstaged·untracked 중 리뷰할 범위를 명시한다. Reviewer는 구현자의 완료 주장을 실제 diff·테스트와 대조할 수 있어야 한다.

```text
Task / Approved plan / Architecture:
Review base / Candidate:
Acceptance: <AC별 DONE | PARTIAL | MISSING | UNVERIFIED와 근거>
Changed files: <경로와 변경 목적, 기존 변경과의 관계>
Tests: <추가·수정 사례, 명령, 결과, 건수·skip>
Self-Check: <Build / Lint / Test, 환경, 로그 위치>
Contract changes / Remaining risks:
Basic QA targets: <변경 흐름과 인접 흐름>
Status: READY_FOR_REVIEW | NEEDS_CHANGES | BLOCKED
```

`READY_FOR_REVIEW`는 이번 작업의 구현과 필수 Self-Check가 완료됐을 때 사용한다. 결함이나 필수 구현 누락은 `NEEDS_CHANGES`, 필수 입력·환경 부족은 `BLOCKED`다. 어느 상태에서도 현재 결과와 증거는 전달할 수 있지만 미완료를 완료로 표시하지 않는다.

Code Review의 수정 요청은 같은 task로 돌아와 필요한 테스트와 Self-Check를 갱신한 뒤 다시 인계한다. 코드 리뷰·Basic QA·참여자 배포의 완료 여부는 각 단계가 판정한다.

## 작성 근거

사용자가 지정한 Plan 확인 → Task 분해 → Implementation → Test 작성 → Self-Check → Handoff의 6단계를 기준으로 작성했다. Carefull의 기존 Planning·Architecture·Code Review 문서와 연결되는 프로젝트 자체 지침이며 별도의 gstack Implementation 원본을 전제로 하지 않는다.
