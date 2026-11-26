---
name: carefull-planning
description: Use when defining a Carefull feature, selecting an MVP scope, or changing a user-facing requirement before architecture work.
---

# Planning — 제품 문제와 작업 범위

Carefull의 한 작업을 사용자가 확인할 수 있는 작은 수직 흐름으로 정의한다. 기본 모드는 `HOLD_SCOPE`다. 이미 정한 범위에서 필요한 오류 처리를 완성하고, 새로운 제품 기능은 별도 제안으로 남긴다.

## 파이프라인과 문서 지도

| 순서 | 역할 | 실행 문서 | 상세 참조 |
|---|---|---|---|
| 1. Planning | 문제·범위·수용 기준 | 이 문서 | 아래 기준 문서 표 |
| 2. Architecture | 경계·데이터 흐름·테스트 설계 | [Architecture](../02-architecture/SKILL.md) | [설계 검토 항목](../02-architecture/sections/review-sections.md) |
| 3. Implementation | 합의된 설계 구현·테스트 | [Implementation](../03-implementation/SKILL.md) | 작업별 계획·코드·검증 결과 |
| 4. Code Review | 실제 변경·누락·버그 검토 | [Code Review](../04-code-review/SKILL.md) | [코드 체크리스트](../04-code-review/checklist.md) |
| 5. Basic QA | 변경 흐름 실행·수정·재검증 | [Basic QA](../05-basic-qa/SKILL.md) | [QA 패턴](../05-basic-qa/sections/qa-patterns.md) |

제품 작업은 다섯 단계를 순서대로 진행하며 문서만 수정하는 작업에 전체 파이프라인을 자동 적용하지 않는다. 단계별 모델은 [AGENTS.md](../../AGENTS.md)의 표를 따르고 native 위임·중단·재개는 [공통 실행 절차](../codex-workflow.md)를 따른다. 부모가 단계 담당자와 필요한 보조자를 생성하며 작업자는 재위임이 필요하면 부모에게 요청한다.

역할은 책임 단위다. 조건부 subagent의 선택·권한·산출물은 [공통 역할 분담](../../AGENTS.md#조건부-subagent-구성)을 따른다. Planning에서는 제품 범위·AC 매퍼와 연구 전제 조사자만 필요할 때 병렬로 쓴다. 담당자가 범위와 사용자 질문을 확정한다.

이 문서들은 프로젝트용 운영 지침이다. 이 위치에 파일을 두는 것만으로 자동 실행·스킬 등록·CI 연결이 되지는 않는다. 해당 단계에서 실행 문서를 명시적으로 읽고 사용한다.

작업 산출물은 필요할 때만 각 단계의 `<task-id>/` 아래 만든다. Planning의 `scope.md`, Architecture의 `design.md`, Implementation의 `plan.md`, Code Review의 `review.md`, Basic QA의 `qa.md`가 권장 이름이다. 기존에 지정된 작업 문서가 있으면 그 파일을 갱신하고 복사본을 늘리지 않는다. 제품 코드는 승인된 앱 구조에 두며 `03-implementation/`은 구현 계획과 검증 결과를 위한 위치다.

## 기준 문서와 컨텍스트

경로는 저장소 루트 기준이다. 각 단계는 이 표에서 작업에 해당하는 문서와 관련 코드만 읽는다.

| 주제 | 기준 문서 | 읽는 조건 |
|---|---|---|
| 제품 범위·개인정보·수용 기준 | [MVP 요구사항](../../product/MVP-요구사항.md) | 모든 제품 작업 |
| 데이터 계약·정보 전달·연구 이벤트 | [데이터 구현 순서](../../research/데이터-모델-RAG-실험-구현-순서.md) | 데이터·동기화·콘텐츠·연구 변경 |
| 출처·라이선스·콘텐츠 승인 | [정보 출처 레지스트리](../../research/정보-출처-레지스트리.md) | 콘텐츠 수집·가공·출력 변경 |
| 동의·참여자·철회 | [연구윤리 절차](../../research/연구윤리-및-동의-절차.md) | 외부 전송·동의·삭제·참여자 배포 변경 |

사용자의 현재 요청과 기존 승인을 우선 적용한다. 이 harness는 위 제품 요구사항을 임의 변경하지 않는다. 이전 케어 흐름 문서(`docs/archive/고혈압-당뇨병-케어-흐름.md`, 2026-11-23 보관)는 현재 요구사항에 없는 기능의 구현 근거로 삼지 않는다. `orca_plan/`은 2026-11-23에 삭제됐다.

기준 문서끼리 충돌하면 영향받는 요구사항과 근거 위치를 기록한다. 현재 문서의 Android 시제품 표기와 iOS 연구 플랫폼, 상태 enum 등은 작업 시작 시 관련 여부를 확인한다. 승인된 해결 기록이 없고 작업 결과가 달라지는 충돌이면 그 결정만 확인하고, 영향 없는 조사·문서 작업은 계속한다.

## 실행 순서

1. **작업을 식별한다.** 사용자 요청, 현재 코드·테스트 유무, 관련 문서, 기존 변경을 확인한다. 요청에 명시된 사실과 작업을 위해 둔 가정을 구분한다. 완료 기준: 요청한 행동과 현재 상태를 각각 한 문장으로 설명할 수 있고, 결과를 바꿀 가정이 드러나 있다.
2. **문제를 검토한다.** 누가 어떤 상황에서 불편을 겪는지, 이 변경이 어떤 결과를 만드는지 적는다. 목적이 이미 주어졌다면 다시 묻지 않는다. 완료 기준: 기능 이름 대신 사용자의 성공 장면이 명시돼 있다.
3. **범위를 선택한다.** `HOLD_SCOPE`를 기본으로 사용한다. 더 작은 완결 흐름이 유리하면 `REDUCE_SCOPE`를 제안한다. `EXPAND_SCOPE`는 사용자가 요청한 확장에만 적용한다. 결과가 달라지는 해석이 둘 이상이면 선택지와 영향을 보여주고 결정을 확인한다. 대안이 필요하면 기존 접근과 가장 작은 대안을 비교한다. 완료 기준: 포함·제외·후속 작업의 경계가 구분돼 있다.
4. **수용 기준을 만든다.** `AC-01`처럼 식별자를 붙이고 사전 상태·동작·관찰 결과로 쓴다. 정상 흐름과 관련 오류·빈 상태·오프라인 경계를 포함한다. 완료 기준: 각 기준을 실행 또는 테스트로 판정할 수 있다.
5. **작업 전제를 확인한다.** 새 데이터 수집, 외부 전송, 전문가 승인, 참여자 배포 여부를 해당 기준 문서와 대조한다. 전체 MVP와 이번 작업의 완료 범위를 구분한다. 완료 기준: 미결정값과 이번 단계에 필요한 결정이 분리돼 있다.
6. **Architecture에 인계한다.** 합의된 범위와 미해결 사항을 한 작업 문서에 기록한다. 기존 승인은 재사용하고 새로 바뀌는 제품 방향·데이터 경계만 확인한다. 완료 기준: Architecture가 제품 범위를 다시 추측하지 않고 시작할 수 있다.

## 출력 형식

```text
Task: <task-id>
Mode: HOLD_SCOPE | REDUCE_SCOPE | EXPAND_SCOPE
Goal / User:
In scope / Out of scope:
Acceptance criteria: AC-01 ...
Constraints / Dependencies:
Decisions: <결정, 근거, 승인 여부>
Open questions: <결과를 바꾸는 미결정 사항만>
Next: Architecture | NEEDS_CONTEXT
```

정보 부족을 해결한 것처럼 채우지 않는다. 새 승인 없이는 진행할 수 없는 제품 결정이 남았으면 `NEEDS_CONTEXT`와 정확한 질문을 남긴다. 단순 구현 선택은 Architecture로 넘긴다.

## 참고 원본

[gstack plan-ceo-review/SKILL.md](https://github.com/garrytan/gstack/blob/main/plan-ceo-review/SKILL.md), 확인일 2026-10-04. 문제 재검토와 범위 선택을 참고했고, CEO식 확장·텔레메트리·외부 메모리·gstack 전용 명령은 가져오지 않았다. [Karpathy Guidelines](https://github.com/multica-ai/andrej-karpathy-skills/blob/main/skills/karpathy-guidelines/SKILL.md)의 명시적 가정·작은 범위·검증 가능한 목표 원칙은 각 단계의 책임에 맞춰 반영했다.
