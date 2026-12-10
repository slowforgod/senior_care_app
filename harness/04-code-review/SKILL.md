---
name: carefull-code-review
description: Use when reviewing a Carefull implementation diff, checking acceptance criteria, or rechecking changes after a repair before Basic QA.
---

# Code Review — 변경 결과와 버그 검토

승인된 요구사항과 실제 변경을 대조한다. 구현자와 별도의 새로운 컨텍스트에서 수행하는 읽기 전용 리뷰다. 구현자의 Self-Check는 독립 리뷰가 아니다. 동일 Terra 모델이라도 지정된 서로 다른 effort로 별도 실행할 수 있다. 수정은 Implementation으로 인계하며, 리뷰와 수정이 함께 요청됐다면 먼저 findings를 확정한 뒤 수정·재검토한다.

## 입력

Planning의 `AC-*`, Architecture의 변경 계약·테스트 계획, 구현자가 지정한 diff, 관련 테스트와 실행 결과. [기준 문서 표](../01-planning/SKILL.md#기준-문서와-컨텍스트)에서 변경 영역의 문서만 더 읽는다. 검토 전에 [체크리스트](checklist.md)를 읽는다.

## 조건부 협업

단계 모델은 [AGENTS.md](../../AGENTS.md)의 표를 따르고 native 위임·중단·재개는 [공통 실행 절차](../codex-workflow.md)를 따른다. 작업자는 재위임이 필요하면 부모에게 요청한다.

요구사항·AC 검토자와 안전·경계 검토자는 같은 고정 후보를 읽기 전용으로 병렬 검토할 수 있다. 각 역할의 범위와 산출물은 [공통 역할 분담](../../AGENTS.md#조건부-subagent-구성)을 따른다. Code Review 담당자가 finding을 합치고 중요도를 판정하며, 수정은 Implementation에 인계한다.

## 실행 순서

1. **대상 코드 상태를 고정한다.** `git status --short`, 현재 HEAD와 branch, 요청된 비교 기준을 확인한다. 사용자가 지정한 기준이 있으면 사용하고, branch 리뷰는 확인된 base ref와 merge-base를 사용한다. remote가 없으면 로컬 작업 시작 commit 또는 명시된 기준을 사용한다. 기준을 알 수 없으면 추측 대신 필요한 정보를 요청한다.
2. **대상 변경을 빠짐없이 읽는다.** 선택된 범위의 committed·staged·unstaged 변경과 untracked 새 파일을 포함한다. 현재 branch가 `main`이어도 로컬 변경은 리뷰할 수 있다. 사용자 기존 변경과 이번 구현자의 변경을 구분하고, 관련 호출부·저장 경계·테스트만 따라간다. 완료 기준: 대상 파일 목록과 누락 여부가 확인됐다.
3. **범위와 완료를 대조한다.** 각 `AC-*`에 구현 위치·테스트·실행 증거를 연결한다. `DONE / PARTIAL / MISSING / UNVERIFIED`로 분류하고 범위 밖 변경은 별도 기록한다. 파일 존재나 checkbox만으로 `DONE`을 주지 않는다. 완료 기준: 모든 수용 기준의 결과가 있다.
4. **버그를 검토한다.** 체크리스트의 필수 항목과 변경에 해당하는 조건부 항목을 적용한다. 먼저 데이터 손실·개인정보·콘텐츠 승인·계약 오류, 다음 논리·동시성·UI 상태를 본다. 완료 기준: 적용 항목별 근거 또는 `N/A` 이유가 있다.
5. **findings를 정리한다.** 재현 조건, 실제 코드 근거, 사용자 영향, 최소 수정안을 적는다. 같은 원인을 합치고 검증되지 않은 추정은 조사 항목으로 표시한다. 스타일 취향과 과한 구조는 버그와 구분한다.
6. **수정과 재검토를 연결한다.** 수정이 필요하면 해당 finding을 구현자에게 넘긴다. 수정 후 영향받는 체크리스트·회귀 테스트·관련 호출부를 재검토한다. 별도 컨텍스트의 Reviewer가 동일한 후보 diff를 검토하고 읽기 중인 후보를 수정하지 않는다.
7. **Basic QA에 인계한다.** 최종 코드 상태, 미해결 findings, `AC-*` 결과, 실행한 검증과 QA에서 확인할 흐름을 전달한다. 완료 기준: 검토 대상과 QA 대상이 일치한다.

## 중요도

- `P0`: 참여자 건강정보 노출·데이터 손실·금지 의료 출력 등 즉각 중단이 필요한 결함.
- `P1`: 핵심 흐름 실패·삭제 데이터 복원·암호화 우회·계약 위반처럼 다음 단계 전에 수정해야 하는 결함.
- `P2`: 제한된 조건의 기능 오류 또는 의미 있는 유지보수 문제.
- `P3`: 비차단 개선 제안.

우선순위는 확신 정도가 아니라 영향과 발생 조건으로 정한다. finding에 실제 근거가 없으면 P0/P1이라고 단정하지 않는다. 체크리스트 검색에서 키워드가 나왔다는 이유만으로 결함으로 판정하지 않는다.

## 검증 증거와 최신성

깨끗한 작업 트리는 commit SHA에 결과를 연결한다. 미커밋 변경이 있으면 HEAD만으로 최신성을 판단할 수 없다. 대상 source·tests·fixture·build/config 파일과 관련 untracked 파일의 경로·내용 hash manifest 또는 보존된 snapshot을 함께 기록한다. 실행 전후 동일한 대상인지 확인한다.

검증 명령, 종료 코드, 플랫폼·toolchain, 실행 시각, 로그 위치를 남긴다. 관련 코드·테스트·fixture·설정이 바뀌면 영향받는 결과는 재실행한다. fingerprint 기록이나 자동 CI가 없으면 그 한계를 적고 현재 후보에서 검증을 다시 수행한다. 이 문서가 그 기록 시스템을 구현한 것은 아니다.

## 출력과 종료

```text
Task / Base / Reviewed candidate:
Scope: <범위 밖 변경 / 누락>
Acceptance: <AC별 결과와 근거>
Findings:
  <P0-P3> <file:line> <재현 조건 → 결함 → 영향>
  Evidence: <코드·테스트·로그>
  Fix: <최소 수정>
Checks / Coverage gaps:
QA handoff: <변경 흐름, 인접 흐름, 잔여 위험>
Status: PASS | NEEDS_CHANGES | BLOCKED
```

`PASS`는 해당 리뷰 범위의 필수 검토가 완료되고 수정이 필요한 결함이 해결됐을 때 사용한다. 실행하지 않은 QA·실기기 검증은 coverage gap으로 남기며 리뷰 PASS가 런타임 성공이나 배포 승인을 뜻하지 않는다. 필수 입력·체크리스트가 없으면 `BLOCKED`, 확인된 결함이나 필수 구현 누락이 있으면 `NEEDS_CHANGES`다.

## 참고 원본

[gstack review/SKILL.md](https://github.com/garrytan/gstack/blob/main/review/SKILL.md), 확인일 2026-10-04. diff·scope·완료 근거·수정 후 재검토를 참고했다. Review Army·상시 외부 모델·Greptile·자동 Git 게시 작업은 제외했다.
