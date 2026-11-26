# Codex native 작업 구조 전환

Task: `codex-native-workflow-2026-11-07` · 적용일: 2026-11-07  
범위: 운영 문서·프로젝트 agent 설정 · 결과: 문서 독립 검토 PASS

## 승인과 결정

- 사용자 요청에 따라 Orca 조정을 종료하고 부모 Codex가 native sub-agent의 생성·메시지·대기·중단·인계를 관리한다.
- 사용자 모델 표를 단계별 기본 배정으로 적용했다. Planning/Architecture는 `gpt-6.1-sol / high`, Implementation은 `gpt-6.1-terra / medium`, Code Review/Basic QA는 `gpt-6.1-terra / high`다. `Mid`를 `medium`으로 정규화했다.
- 별도 대체 모델이 제시되지 않아 자동 제공자·모델 전환은 제거했다. 한도는 `BLOCKED_LIMIT`와 재시도 시각으로 기록한다.
- 부모의 신규 실행 기본값과 요청된 UI 디자인의 Planning 담당은 Sol/high로 설정했다. 현재 부모 세션의 모델을 문서 편집으로 전환한 것은 아니다.
- 구현자·리뷰어·QA를 별도 컨텍스트로 분리한다. 같은 Terra 모델을 허용하며 구현자의 Self-Check는 독립 리뷰로 표시하지 않는다.
- 작업 기록은 같은 task-id의 단계·attempt·agent ID로 연결한다. 과거 Claude·Orca 실행 사실과 승인·제품 요구사항은 보존한다.

## 변경 파일

- [AGENTS.md](../../AGENTS.md): 모델표, Codex 인증/한도/재개, 부모와 단계 담당자의 역할, 리뷰 독립성.
- [Codex 작업 운영](../codex-workflow.md): 위임 계약, native 도구, 상태·증거 수용, 실행 자원, 사람 checkpoint, 결과 분류, 기존 작업 재개.
- [.codex/config.toml](../../.codex/config.toml): 부모 기본 모델과 native agent 사용·동시 child 3개 제한.
- `.codex/agents/carefull_{planning,architecture,implementation,review,qa}.toml`: 단계별 모델·추론 수준·역할 지침. 인증·provider·권한은 부모 설정을 상속한다.
- `harness/01-planning/SKILL.md`부터 `05-basic-qa/SKILL.md`: 공통 절차 연결, native 위임, 별도 리뷰, 수정 반환과 리뷰 후 QA.
- [QA 패턴](../05-basic-qa/sections/qa-patterns.md): 사례 결과와 원인 분류를 분리한 증거 카드.

## 위임과 검토

| 역할 / native agent ID | 요청·적용 설정의 근거 | 결과 |
|---|---|---|
| baseline `/root/workflow_baseline` | native 생성에 `model=gpt-6.1-terra`, `reasoning_effort=high`, `fork_turns=none` 명시·정상 생성 | 기존 6개 문서에서 Orca 의존, 모델표 충돌, checkpoint·자원 소유권 누락 확인 |
| 문서 구현 `/root/migrate_stage_guides` | native 생성에 `model=gpt-6.1-terra`, `reasoning_effort=medium`, `fork_turns=none` 명시·정상 생성 | 소유권을 배정한 단계 문서 6개 수정·정적 확인 |
| 독립 리뷰 `/root/workflow_review` | native 생성에 `model=gpt-6.1-terra`, `reasoning_effort=high`, `fork_turns=none` 명시·정상 생성 | 구현에 미참여한 컨텍스트에서 8개 운영 시나리오 검토, 변경분 재검토 PASS |

부모가 `AGENTS.md`, 공통 운영 문서와 프로젝트 설정을 작성·통합했다. 문서 변경에는 제품 개발의 전체 5단계를 실행하지 않았다. 모든 검토는 제품 QA와 구분한다.

baseline에서 확인한 충돌은 기존 단계 모델·Claude 인증/대체, Orca 완료 신호·재배정, 동일 모델 계열 리뷰 제한, 사람 요청 만료와 공유 빌드/기기 직렬화 누락이었다.

독립 리뷰는 승인 설계 이후 구현→리뷰→QA, 한도/모델 미지원, 같은 Terra의 독립 리뷰, 과거 작업 재개, 만료된 수집기 요청, 공유 빌드/기기 병렬 요청, QA FIX 반환, custom agent 선택 기능이 없는 생성 도구의 명시 모델/effort 경로를 검토했다.

리뷰에서 발견한 QA의 수정후 Verify/Code Review 순서 충돌, 현재 제품 코드가 없다는 오래된 단정, `BLOCKED` 원인에 `N/A`가 들어갈 수 있는 문구를 수정하고 재검토로 종결했다. 최종 판정은 문서 PASS다.

## 검증과 한계

| 검증 | 결과 |
|---|---|
| Codex CLI 버전 | `codex-cli 0.160.1` |
| TOML 문법·필수 필드·단계별 모델/effort | 설정 6개 파일 정상, agent 5개 배정 일치 |
| `codex features list` | 종료 0, native `multi_agent` 활성 |
| `codex debug models` 최신 목록 | 종료 0, Sol·Terra 및 각 지정 medium/high 지원 확인. bundled 목록에는 Terra가 없어 최신 목록으로 재확인 |
| `codex doctor --json` | 종료 0, `config.load=ok`, 인증 설정·provider 연결 확인. 전체 doctor는 desktop security/MCP/state inventory 경고가 있어 전체 환경 PASS로 표시하지 않음 |
| `codex debug prompt-input` | 종료 0, 새 AGENTS 지침과 다섯 역할 이름이 model-visible context에 포함됨 |
| 로컬 링크·공백 검사 | 운영 문서/설정 14개 파일, 끊긴 로컬 경로·trailing whitespace 0건 |
| 기존 문서 보존 | 시작 시 고정한 과거·제품·참조 markdown 51개 불변 |
| 기존 앱 후보 보존 | `carefull-offline-storage-2026-10-10` 후보 170/170 hash 일치 |
| `git diff --check` | 종료 0. 미추적 운영 파일은 별도 문법·링크·공백 검사로 보완 |

설정 형식은 [OpenAI 공식 sub-agent 문서](https://learn.chatgpt.com/docs/agent-configuration/subagents)와 대조했다. 문서와 설정의 정적·운영 시나리오 검증이며 앱 빌드·XCTest·Android 계측·수집기·실기기 시험은 실행하지 않았다. 기존 제품 QA의 미완료 상태를 이 전환으로 변경하지 않는다.

프로젝트 설정은 새 실행의 기본값이다. 각 실제 단계에서는 활성 모델·추론 수준·권한·custom role 선택 지원 여부를 공통 절차에 따라 확인한다. 현재 런타임처럼 역할 선택 인자가 없으면 같은 모델·effort와 지침을 명시한 native 생성 경로를 사용한다. custom profile의 5단계 전체 제품 실행을 완료했다고 주장하지 않는다.

정적 검사 요약과 진단 출력은 `build/codex-workflow-migration/`에 두었다. 앱 코드·제품/연구 요구사항·기존 보고서·전역 Codex 인증/권한/신뢰 설정·Orca 설치/기존 실행 상태는 변경하지 않았다. commit·push는 실행하지 않았다.

다음 담당자: 새 제품 작업을 받을 부모 Codex. 해당 단계의 승인과 현재 후보를 확인한 뒤 이 구조로 배정한다.
