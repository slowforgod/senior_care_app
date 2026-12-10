---
name: carefull-architecture
description: Use when designing a Carefull change involving module boundaries, data contracts, storage, platform APIs, or test strategy after scope selection.
---

# Architecture — 설계와 구현 인계

선택된 범위를 구현 가능한 데이터 흐름과 테스트 계획으로 바꾼다. 개발자 1명이 유지할 수 있는 최소 구조를 선택하고, 변경하기 비싼 계약과 실패 경로에 검토를 집중한다.

## 입력과 참조

- Planning의 범위·`AC-*`·기존 결정 기록.
- [기준 문서 표](../01-planning/SKILL.md#기준-문서와-컨텍스트)에서 해당 주제의 문서, 현재 코드·테스트·빌드 설정.
- [설계 검토 항목](sections/review-sections.md)은 설계 검토 전에 읽는다. 기본 항목은 전부 확인하고 조건부 항목은 적용 사유 또는 `N/A` 이유를 남긴다.

현재 저장소에 제품 코드가 없으면 이를 명시한다. 설계 초안의 경로와 라이브러리를 이미 구현·검증된 사실처럼 보고하지 않는다. 미래 서버 계약과 현재 로컬 기능도 구분한다.

## 조건부 협업

단계 모델은 [AGENTS.md](../../AGENTS.md)의 표를 따르고 native 위임·중단·재개는 [공통 실행 절차](../codex-workflow.md)를 따른다. 작업자는 재위임이 필요하면 부모에게 요청한다.

계약·개인정보 감사자와 플랫폼·콘텐츠 검토자는 Planning 결과가 고정된 뒤 관련 범위에서만 병렬로 검토할 수 있다. 각 역할의 입력·권한·산출물은 [공통 역할 분담](../../AGENTS.md#조건부-subagent-구성)을 따른다. Architecture 담당자만 설계·계약·테스트 전략을 확정하고 위험 결정을 인계한다.

## 실행 순서

1. **설계 대상을 고정한다.** 작업 범위, 관련 기존 모듈, 변경 계약, 검증 플랫폼을 기록한다. 완료 기준: 이번 작업과 전체 MVP 요구사항을 구분할 수 있다.
2. **복잡도를 줄인다.** 기존 구조와 플랫폼 기본 기능으로 해결 가능한지 확인한다. 단일 사용처만을 위한 추상화·미래 기능을 위한 설정을 제안하면 현재 소비자와 필요성을 제시한다. 모듈·의존성·저장소를 추가하면 현재 요구사항으로 이유를 설명한다. 완료 기준: 더 작은 대안을 검토했고 선택 근거가 있다.
3. **경계와 흐름을 그린다.** 화면 event → ViewModel → domain → repository → 플랫폼 adapter를 작업에 맞게 표시한다. 시간 로직은 주입 가능한 Clock, 플랫폼 API는 플랫폼 adapter에 둔다. 완료 기준: 각 경계의 입력·출력·소유 책임이 정해져 있다.
4. **계약과 실패를 정한다.** 저장 상태·event·revision·삭제·승인 콘텐츠 상태 중 바뀌는 항목을 명시한다. unknown enum, transaction 실패, 암호화 실패 같은 실제 영향 경로를 설계한다. 완료 기준: 정상 결과와 실패 결과의 UI·데이터 처리가 대응돼 있다.
5. **설계 항목을 검토한다.** 상세 참조의 적용 항목을 검사해 문제·대안·권고를 기록한다. 버전·OS 제한·라이선스 등 외부 사실은 공식 근거 또는 실제 probe로 확인한다. 완료 기준: 추정과 확인된 사실이 구분돼 있다.
6. **테스트를 배치한다.** 각 `AC-*`를 unit, contract, integration 또는 native UI/실기기 검증에 연결한다. 실패 주입 방법과 fixture를 정하고 무거운 테스트는 실제 경계에만 둔다. 완료 기준: 모든 수용 기준에 검증 방법이 있다.
7. **Implementation에 인계한다.** 설계, 구현 순서, 변경 파일, 검증 방법을 기록한다. 완료 기준: 구현자가 새 제품 판단 없이 첫 task를 시작할 수 있다.

## 위험 결정과 승인

스키마·공개 계약·동기화 규칙·보안 경계·신규 외부 전송·배포 대상 변경을 위험 결정으로 분류한다. 승인된 범위의 routine 구현 선택은 진행한다. 기존 승인에서 벗어나는 위험 결정은 변경점과 대안을 제시해 결정받는다. 별도 Architecture Reviewer는 필수가 아니며 독립 검토가 요청되면 고정된 설계와 관련 근거만 전달한다.

## Implementation 인계

합의된 범위·설계·계약·테스트 계획과 미해결 사항을 [Implementation](../03-implementation/SKILL.md)에 전달한다. task 분해, 코드 작성, 테스트, Self-Check와 Code Reviewer 인계 절차는 해당 문서가 소유한다.

## 출력과 종료

```text
Task / Scope reference:
Architecture: <경계와 데이터 흐름>
Contracts / State transitions:
Failure handling / Data lifecycle:
Dependencies: <기존 또는 신규, 선택 근거>
Test matrix: <AC → 테스트·명령·플랫폼>
Implementation tasks: <의존 순서, 파일, 완료 조건>
Review items: <적용 결과 / N/A 이유>
Decisions / Remaining blockers:
Status: READY_FOR_IMPLEMENTATION | NEEDS_CHANGES | NEEDS_CONTEXT
```

`READY_FOR_IMPLEMENTATION`은 범위·변경 계약이 합의되고 필요한 결정이 해결되며 테스트 계획이 있을 때만 사용한다. 빌드와 실기기 동작 여부는 별도 실행 증거가 있어야 한다.

## 참고 원본

[gstack plan-eng-review/SKILL.md](https://github.com/garrytan/gstack/blob/main/plan-eng-review/SKILL.md), 확인일 2026-10-04. 설계 대상 고정과 구현 전 검토 흐름을 참고했다. 자동 외부 모델 리뷰·메모리 연동·gstack 설치 절차는 제외했다.
