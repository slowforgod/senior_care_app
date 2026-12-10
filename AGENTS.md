# Carefull 작업 지침

이 파일은 Codex의 프로젝트 진입점이다. 부모 Codex가 조정하고 Codex native sub-agent가 단계별 작업을 수행한다. 사용자의 현재 요청과 승인된 결정이 우선하며, 저장소의 기존 변경은 보존한다.

운영 전환: 2026-11-07. 새 작업의 조정·위임·terminal·UI 자동화는 Orca에 의존하지 않는다. 과거 작업의 Claude·Orca 모델명, Run·Dispatch·완료 기록은 당시 증거로 보존하고 현재 실행 지시로 사용하지 않는다.

## 작업 범위와 문서 선택

- 기능 개발은 Planning → Architecture → Implementation → Code Review → Basic QA 순서로 진행한다. 질문 답변·문서만 수정하는 작업에 전체 파이프라인을 자동 적용하지 않는다.
- 시작할 때 현재 작업의 단계와 승인 상태를 확인하고, 해당 단계의 실행 문서만 읽는다. 상세 참조 파일은 실행 문서가 지정할 때 읽는다. 모든 harness 문서를 매번 읽지 않는다. 이 파일은 자동으로 로드되므로 다시 읽지 않는다. 요청 횟수·출력 크기·세션 단위는 [토큰 사용 규칙](harness/codex-workflow.md#토큰-사용-규칙)을 따른다.
- 제품 범위와 개인정보 기준은 `product/MVP-요구사항.md` 및 현재 단계 문서가 가리키는 관련 기준 문서에서 확인한다.
- UI 디자인 작업이 요청되면 Planning 담당 Codex sub-agent에 배정한다. 기존 초안은 `harness/UI_degin/design-draft.md`이며, 모델 연결만으로 디자인 작업을 시작하지 않는다.
- 위임·재개·단계 인계 또는 native 검증을 시작할 때 [Codex 작업 운영](harness/codex-workflow.md)을 읽는다. 문서에 모델명을 쓰는 것만으로 현재 세션의 모델이 전환되지는 않는다.

| 단계 | 모델 | 추론 수준 | Codex agent | 실행 문서 | 다음 단계로 넘길 핵심 결과 |
|---|---|---|---|---|---|
| Planning | `gpt-6.1-sol` | `high` | `carefull_planning` | `harness/01-planning/SKILL.md` | 범위, 제외 범위, `AC-*`, 미결정 사항 |
| Architecture | `gpt-6.1-sol` | `high` | `carefull_architecture` | `harness/02-architecture/SKILL.md` | 설계·계약, 데이터 흐름, 작업 순서, 테스트 전략 |
| Implementation | `gpt-6.1-terra` | `medium` | `carefull_implementation` | `harness/03-implementation/SKILL.md` | 코드·단위 테스트, 변경 요약, Self-Check 결과 |
| Code Review | `gpt-6.1-terra` | `high` | `carefull_review` | `harness/04-code-review/SKILL.md` | 대상 diff에 대한 findings, `AC-*` 검토 결과, 잔여 위험 |
| Basic QA | `gpt-6.1-terra` | `high` | `carefull_qa` | `harness/05-basic-qa/SKILL.md` | 실행 사례·결과, 결함·재검증 증거 |

이 표는 사용자가 지정한 단계별 기본 배정이다. `High`는 `high`, `Mid`는 `medium`으로 정규화했다. 부모 조정자의 기본값은 `gpt-6.1-sol / high`다. 사용자 표에 별도 대체 모델이 없으므로 자동 대체는 설정하지 않는다.

## 사용량 한도·중단·재개

- 실제 한도 오류와 안내된 재시도 시각을 기록하고 해당 단계를 `BLOCKED_LIMIT`로 둔다. 다른 모델·제공자로 자동 전환하지 않는다. 의존하지 않는 준비는 계속할 수 있다.
- 중단 요청 후 agent의 정지와 해당 agent가 시작한 빌드·테스트 프로세스의 종료를 확인하고 파일·기기 소유권을 회수한다. 확인 전에는 같은 자원을 새 작업자에게 넘기지 않는다.
- 재개할 때 같은 `task-id`와 단계를 유지하고 attempt를 늘린다. 승인·비교 기준·후보 manifest·변경 파일·마지막 시험·미해결 finding·중단 원인을 전달한다. 부분 결과는 완료 판정으로 쓰지 않는다.
- 같은 단계 안에서 기존 agent를 안전하게 이어갈 수 있으면 native 메시지/재개 도구를 사용한다. 단계가 바뀌면 인계 기록을 남기고 새 부모 세션에서 시작한다([토큰 사용 규칙](harness/codex-workflow.md#토큰-사용-규칙)). 새 agent가 필요하면 같은 단계 모델로 생성하고 이전 agent ID와 인계 위치를 기록한다. 세션 문맥이나 과거 Orca 실행 상태의 자동 복원을 가정하지 않는다.

## 구현·검토의 분리

- Code Review는 구현에 참여하지 않은 별도 Codex agent의 새 컨텍스트에서 수행한다. `gpt-6.1-terra / medium` 구현과 `gpt-6.1-terra / high` 리뷰를 허용하며, 모델명이 같다는 이유로 리뷰를 막지 않는다.
- 구현자의 Self-Check를 독립 리뷰로 표시하지 않는다. 같은 제공자·모델 계열의 검토라는 한계를 기록하며, 리뷰어는 고정 후보를 수정하지 않는다.
- QA도 별도 agent가 검토 통과 후보를 실행한다. 결함 수정은 부모가 Implementation 담당자에게 반환하고 수정 후보에 대해 Code Review → 필요한 QA를 다시 수행한다.

## 조건부 subagent 구성

부모 Codex는 기능 개발의 각 단계를 표의 담당 sub-agent에 위임한다. 담당자는 단계 결과에 최종 책임을 진다. 문서만 고치는 작은 작업은 부모가 직접 처리할 수 있다. 독립 작업이 필요한 단계에서는 부모가 아래 역할 중 관련된 보조 agent를 최대 두 개 추가한다. 기본 동시 child는 한 개이며, 파일을 쓰지 않는 읽기 전용 검토·분석에 한해 동시 두 개까지 허용한다. 보조 agent는 순서대로 실행해도 되며 런타임 한도가 더 작으면 순차 실행한다. 보조 agent도 소속 단계의 모델·추론 수준을 따른다. 작업자는 재위임이 필요하면 부모에게 요청하고 손자 agent를 만들지 않는다.

| 단계 | 조건부 subagent | 맡는 일 | 경계와 산출물 |
|---|---|---|---|
| Planning | 제품 범위·AC 매퍼 | MVP 요구사항과 현재 요청을 대조해 포함·제외, `AC-*`, 충돌 후보를 추출한다. 이전 케어 흐름은 현재 범위 밖 기능을 식별하는 데만 쓴다. | 제품 방향을 결정하지 않는다. 범위 대조표와 미결정 질문을 담당자에게 준다. |
| Planning | 연구 전제 조사자 | 데이터·실험, 출처, 윤리 문서에서 이번 작업에 필요한 승인·근거·중단 조건을 추적한다. | IRB·전문가·라이선스 승인을 판정하지 않는다. 근거 위치와 사람의 확인이 필요한 항목을 준다. |
| Architecture | 계약·개인정보 감사자 | 스키마, `sync-event`, revision·tombstone, 삭제, 암호화, 외부 전송 경계를 설계·`AC-*`·검증 방법에 대조한다. | 새 제품 결정을 내리지 않는다. 계약 충돌, 실패 경로, 필요한 결정과 테스트를 준다. |
| Architecture | 플랫폼·콘텐츠 검토자 | iOS/Android 알림·백업·접근성 또는 콘텐츠 수집·출처·출력 gate 중 이번 범위를 검토한다. | 공식 근거 또는 probe와 추정을 구분한다. 적용 항목, `N/A` 사유, 검증 방법을 준다. |
| Implementation | 도메인·계약 작업자 | 승인된 domain, 저장, 동기화 계약과 해당 단위·계약 테스트를 구현한다. | 지정 파일만 수정한다. 공유 계약을 바꾸려면 담당자에게 반환하고 변경 파일·테스트·결과를 보고한다. |
| Implementation | adapter·UI 작업자 | 고정된 계약 위에서 플랫폼 adapter, 화면 연결, UI 테스트를 구현한다. | 지정 파일만 수정한다. domain 계약을 임의 변경하지 않고 변경 파일·테스트·결과를 보고한다. |
| Code Review | 요구사항·AC 검토자 | 후보 diff를 `AC-*`, 설계, 테스트 증거와 대조해 누락과 범위 이탈을 찾는다. | 읽기 전용이다. `DONE / PARTIAL / MISSING / UNVERIFIED` 표와 재현 가능한 finding을 준다. |
| Code Review | 안전·경계 검토자 | 개인정보, 삭제·동기화, 콘텐츠 승인·표현, 보안 경계의 결함을 검토한다. | 읽기 전용이다. 실제 코드 근거·영향·최소 수정안을 준다. |
| Basic QA | 자동·정책 시나리오 실행자 | 변경된 계약·오류·회귀와 콘텐츠/안전 gate의 자동 사례를 실행한다. | 후보를 수정하지 않는다. 사례별 expected/actual, 명령, 환경, 증거를 준다. 참여자 배포 작업에서는 코퍼스 평가·승인 증거의 누락도 보고한다. |
| Basic QA | native 흐름 실행자 | 선택한 iOS/Android 기기·Simulator에서 변경 흐름과 인접 흐름을 실행한다. | 후보를 수정하지 않는다. 기기·OS·fixture, 화면/로그 증거, `PASS / FAIL / BLOCKED / NOT_RUN`을 준다. |

### 단계별 운영 규칙

- **Planning:** 범위·AC 매퍼와 연구 전제 조사자는 독립적으로 병렬 실행할 수 있다. 담당자만 `HOLD_SCOPE`/`REDUCE_SCOPE` 제안과 사용자 질문을 확정한다.
- **Architecture:** 두 검토자는 Planning 결과가 고정된 뒤 병렬 실행할 수 있다. 담당자만 모듈 경계·계약·테스트 전략을 확정하고 위험 결정을 사용자에게 올린다.
- **Implementation:** 기본은 담당자 한 명이 도메인·계약 → adapter·UI 순서로 직접 구현한다. 보조 작업자는 변경 파일이 많고 사용자가 병렬 실행을 요청한 경우에만 쓴다. 그때는 담당자가 task, 공유 계약, 파일 소유자, 병합 순서를 먼저 기록하고, 도메인·계약 작업이 공유 인터페이스를 확정한 뒤 adapter·UI 작업을 시작한다. 한 작업자가 다른 작업자의 파일을 수정해야 하면 담당자에게 먼저 반환한다.
- **Code Review:** 두 검토자는 같은 고정 후보와 같은 비교 기준을 읽는다. 담당자가 finding을 중복 제거하고 중요도를 판정한다. 수정은 Implementation에만 배정한다.
- **Basic QA:** 두 실행자는 같은 후보 상태를 확인한 뒤 서로 다른 사례를 시험한다. `FAIL`은 담당자가 재현 근거를 묶어 Implementation에 보낸다. `FIX` 권한으로 수정된 후보는 Code Review부터 다시 통과시킨다.

부모는 역할, agent ID, 모델·추론 수준, 파일·실행 자원 소유권을 기록한다. 보조 역할을 생략하면 범위·비용·위험에 따른 이유를 남긴다. 같은 파일·빌드 출력·Simulator·에뮬레이터를 쓰는 작업은 직렬 실행하고, 분리된 경로·기기·fixture를 확인한 작업만 병렬 실행한다.

## 완료 기준

각 단계의 `READY`, `PASS`, `BLOCKED`, `NEEDS_CHANGES` 등 판정은 해당 `SKILL.md`의 정의를 따른다. 전체 파이프라인 완료는 승인된 범위의 `AC-*`가 최종 코드 후보에 대해 검증되고, Code Review와 Basic QA의 미해결 필수 결함이 없을 때만 보고한다. 리뷰·QA 통과는 공개 배포 또는 연구 참여자 배포 승인과 별개다.
