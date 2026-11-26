---
name: carefull-basic-qa
description: Use when checking a Carefull changed flow in a runnable app, reproducing a defect, or verifying a repair after Code Review.
---

# Basic QA — Test → Fix → Verify

선택한 작업의 실제 동작을 확인한다. 기본 범위는 변경 흐름과 바로 인접한 정상 흐름이다. 기본 모드는 `REPORT_ONLY`다. 승인된 수정 권한 범위의 `FIX`는 부모가 Implementation 담당자에게 반환해 처리한다. QA 담당자는 제품 코드를 직접 수정하지 않는다. QA 실행이 merge·게시·참여자 배포 권한을 새로 부여하지 않는다.

## 입력과 시작 조건

- Planning의 `AC-*`, Architecture의 테스트 계획, Code Review의 최종 후보·잔여 위험.
- 대상 앱·OS·Simulator 또는 실기기, 합성 fixture, 실제 실행 명령.
- 시작 전 [QA 패턴](sections/qa-patterns.md)을 읽고 필요한 사례를 고른다.

앱·기기·필수 도구가 없으면 가능한 자동 검증을 수행하고 native 흐름의 미검증을 남긴다. 제품 코드나 실행 증거가 없으면 QA 문서 작성·소스 검토만으로 런타임 PASS를 선언하지 않는다.

## 조건부 협업

단계 모델은 [AGENTS.md](../../AGENTS.md)의 표를 따르고 native 위임·실행 자원·사람 확인 절차는 [공통 실행 절차](../codex-workflow.md)를 따른다. 작업자는 재위임이 필요하면 부모에게 요청한다. 공유 출력 경로의 build와 Simulator/ADB 작업은 직렬 실행하며 격리가 확인된 경우에만 병렬 실행한다. XCTest/xcodebuild/simctl 및 Gradle/adb를 우선 사용하고 Orca 조정·terminal·UI 자동화는 사용하지 않는다.

자동·정책 시나리오 실행자와 native 흐름 실행자는 같은 고정 후보에서 서로 다른 사례를 병렬로 확인할 수 있다. 각 역할의 범위와 증거 형식은 [공통 역할 분담](../../AGENTS.md#조건부-subagent-구성)을 따른다. Basic QA 담당자가 결과를 합치고 `FIX` 필요 여부를 판정한다. 수정된 후보는 Code Review부터 다시 검증한다.

## 실행 순서

1. **대상을 고정한다.** task, 후보 코드 상태, build variant, 기기·OS, 모드, fixture, 검증 범위를 기록한다. [증거 최신성 규칙](../04-code-review/SKILL.md#검증-증거와-최신성)을 사용한다. 완료 기준: 어떤 빌드와 데이터를 시험하는지 재현할 수 있다.
2. **기본 실행을 확인한다.** 프로젝트에 존재하는 명령으로 build·launch·관련 자동 테스트를 실행한다. toolchain·실행 환경 실패와 앱의 결함을 구분한다. 완료 기준: 사용할 surface가 실행되거나 구체적인 blocker가 확인됐다.
3. **변경 흐름을 시험한다.** `AC-*`의 정상·오류·경계 사례와 인접 흐름을 실행한다. 사례별 expected/actual과 증거를 기록한다. 완료 기준: 선택한 모든 사례가 `PASS / FAIL / BLOCKED / NOT_RUN` 중 하나로 판정됐다.
4. **실패를 재현한다.** 가장 작은 입력·동작·환경으로 재현하고 원래 로그·화면 결과를 보존한다. 화면 열기와 저장, 알림 예약과 실제 도착처럼 서로 다른 사실을 구분한다. 완료 기준: 정확한 재현 절차와 실패 원인을 조사할 근거가 있다.
5. **수정 권한에 따라 처리한다.** `REPORT_ONLY`는 결함과 회귀 사례를 제안한다. `FIX`는 부모가 승인된 범위에서 Implementation 담당자에게 반환한다. 구현자는 원인을 확인하고 기존 테스트·fixture에 사례를 추가해 원래 결함에서 RED를 확인한다. 환경 오류 때문에 실패한 테스트는 RED 증거가 아니다.
6. **수정 후보의 리뷰를 갱신한다.** Implementation 담당자가 최소 수정과 Self-Check를 마치면 부모가 새 후보를 고정하고 변경된 제품 코드·테스트·설정의 영향 부분을 Code Review에 반환한다. 바뀐 결과를 이전 리뷰 PASS로 덮지 않는다. 완료 기준: 수정 후보의 Self-Check와 필요한 Code Review가 완료됐다.
7. **리뷰 통과 후 Verify한다.** QA 담당자가 같은 수정 후보에서 회귀 GREEN, 원래 실패 경로, 인접 정상 흐름을 재검증한다. 테스트로 표현하기 어려운 시각·[실기기 결함은 원래 동작과 수정 후 동작의 증거를 남기고 자동 회귀의 한계를 표시한다. 완료 기준: 세 검증의 결과와 현재 후보가 기록되고 최종 리뷰·QA 대상이 일치한다.
8. **결과를 인계한다.** 완료된 사례, 미해결 결함, 미실행 범위, 실행 명령·환경·증거 위치를 보고한다. 참여자 배포가 scope라면 아래 별도 조건을 검사한다.

사람의 기기·권한·행동이 필요한 경우 사전에 준비 상태를 확인하고 요청 ID, 후보, 마감 및 수집기 READY를 검증한다. 늦은 응답은 이전 요청에 재사용하지 않는다. 상세 절차는 [공통 실행 절차](../codex-workflow.md)를 따른다.

각 사례의 `PASS / FAIL / BLOCKED / NOT_RUN`과 별도로 원인을 `PRODUCT_DEFECT / TEST_DEFECT / TOOL_ERROR / BLOCKED_ENV / INTERRUPTED`로 기록한다. `FAIL`·`BLOCKED`의 원인을 확인하지 못했으면 `UNKNOWN`을 쓴다. `PASS`와 원인 분류가 적용되지 않는 `NOT_RUN`에는 `N/A`를 쓰며, `NOT_RUN` 사유는 따로 기록한다. 기기 종료나 환경 실패는 제품 결함의 RED 증거가 아니다.

세 번의 수정 시도에서 원인을 해결하지 못하면 시도별 가설과 결과를 정리하고 진단을 재설계한다. 실패를 숨기기 위해 테스트를 삭제하거나 기대값을 낮추지 않는다.

## 플랫폼별 범위

앱 기반 작업은 해당 작업에서 선택한 iOS Simulator·Android build/자동 테스트로 판정한다. 알림 도착·백업 복원·생체 인증·서명·참여자 설치는 필요한 native 환경에서 확인한다. Simulator 성공을 실기기 증거로 대체하지 않는다.

Android는 build/자동 테스트 대상, 실제 연구 실행은 iPhone이라는 현행 요구사항을 적용한다. 다른 플랫폼 수준이 요청되면 이번 작업의 범위를 기록한다. 존재하지 않는 서버·인증·알림을 테스트하기 위해 새 기능을 추가하지 않는다.

## 참여자 배포가 scope인 경우

이 절은 개발 task마다 반복하지 않는다. [MVP 요구사항](../../product/MVP-요구사항.md)의 해당 완료 조건과 [연구윤리 절차](../../research/연구윤리-및-동의-절차.md)를 대조한다.

- 실제 iPhone에 설치된 동일 후보에서 핵심 흐름과 안전 고지·연락 동작을 확인한다. 연락 동작은 발신 화면 진입까지만 검증하며 실제 전화는 걸지 않는다.
- 실제 참여자 경로에 `validation_only`·미승인 콘텐츠가 없는지 확인한다. 라이선스·전문가 검토·기관 판단·동의 상태는 사람의 확인 기록에 연결한다.
- 이번 배포 범위의 알림·오프라인·삭제·백업 제외 증거와 앱·코퍼스·동의 버전을 확인한다.
- 필요한 사람의 판단 또는 기기 증거가 없으면 참여자 배포는 `BLOCKED`로 보고한다. 개발 검증에서 완료된 항목과 구분한다.

## 출력과 종료

```text
Task / Mode / Candidate / Build:
Environment: <OS, device, toolchain, fixture>
Cases: <AC, steps, expected, actual, outcome, 분류, evidence>
Defects / Repairs: <원인, RED, 변경, GREEN>
Original flow / Adjacent flow:
Review after repair:
Not tested / Blockers:
Status: PASS | NEEDS_CHANGES | BLOCKED
Participant release: NOT_IN_SCOPE | BLOCKED | READY_FOR_HUMAN_DECISION
```

`PASS`는 이번 작업의 필수 사례가 모두 실제 통과하고 수정 후 필요한 리뷰가 완료된 경우에만 사용한다. 필수 사례가 실패하면 `NEEDS_CHANGES`, 도구·환경·입력 부족으로 필수 사례를 수행하지 못하면 `BLOCKED`다. 범위 밖 사례는 이유와 함께 `NOT_RUN`으로 남긴다. QA PASS는 전체 MVP·공개 배포·기관 승인 완료를 뜻하지 않는다.

## 참고 원본

[gstack qa/SKILL.md](https://github.com/garrytan/gstack/blob/main/qa/SKILL.md), 확인일 2026-10-04. 재현·회귀 RED·수정·GREEN·원래 흐름 재검증을 참고했고 브라우저 daemon·쿠키·자동 commit 절차는 제외했다.
