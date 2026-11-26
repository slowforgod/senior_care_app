# Carefull 저장 구조 작업 — 사용자 요청으로 중단

작업: `carefull-offline-storage-2026-10-10`  
Orca Run: `run_c2861e351585`  
중단: 2026-10-10 18:52 KST · 사용자가 “잠시 작업을 중단… 나중에 다시 이어서”라고 요청함

## 업무별 상태

| 업무 | 한 문장 요약 |
|---|---|
| Planning | 승인된 목표를 범위와 AC-01~15로 정리해 완료했습니다. |
| Architecture | iOS SQLCipher 연결 시험과 계약·플랫폼 검토 중에 중단했습니다. |
| Implementation | 시작하지 않았습니다. |
| Code Review·QA | 이번 작업의 코드 검토와 QA는 시작하지 않았습니다. |
| 기존 코드 보존 | 기준 소스 129개 파일이 작업 시작 원본과 모두 일치하며, 앱 코드는 변경하지 않았습니다. |

사용자 재개 요청 전에는 새 조사·빌드·편집·단계 인계를 시작하지 않습니다.

## 승인 범위와 재개 입력

- 목표: **클라우드와 오프라인 사용을 함께 고려한 저장 구조 확정 및 iOS·Android 휴대폰 내부 암호화 DB 저장 연결**.
- 이전 iOS 보류 결정 (c)는 이번 개발 요청으로 대체됐습니다.
- 실제 클라우드 전송·서버 배포·제공자 구매·로그인·실제 알림·참여자 배포는 이번 범위에서 제외합니다.
- Planning 산출물: [scope.md](../01-planning/carefull-offline-storage-2026-10-10/scope.md). 결과 READY, 새 제품 질문 없음. AC는 아직 실행 검증 전입니다.
- 원본 파일 비교 기준: 위 Planning의 `baseline/` 안에 workspace manifest·git status·원본 소스 archive가 있습니다. HEAD만으로 미추적 앱 코드를 복원할 수 없으므로 archive를 사용합니다.
- `source-snapshot.tar.gz` SHA-256: `dcbb6ad2a3efd4ba1329158a31ee0751b47f40770e688c0032b5bdd2f31c480f`.
- 중단 시 129개 원본 파일의 SHA-256 대조 결과 불일치 0건. 기존 수정·삭제·미추적 파일을 유지했으며 commit/reset/clean은 실행하지 않았습니다.

## Architecture 진행 상태와 남은 일

담당 모델 요청/실제 적용은 모두 일치했습니다. Planning은 `claude-opus-5-5`, Architecture와 두 독립 검토자는 `gpt-6.1-sol`입니다. 같은 호스트의 Claude 구독 인증(`claude.ai`)을 확인했습니다.

설계 담당자가 공식 SQLCipher.swift 4.10.0 Community 패키지를 격리된 기존 앱 사본에 연결해 시험했습니다. **연결 gate는 통과하지 않았습니다.** 마지막 기록에는 Kotlin cinterop의 `sqlite3`·`sqlite3_stmt` 참조 오류로 앱 빌드 및 XCTest가 취소됐습니다. 라이브러리 사용 불가가 확정된 것은 아니며, 재개 시 이 연결 오류부터 조사해야 합니다.

- 사본·probe: `harness/02-architecture/carefull-offline-storage-2026-10-10/probe/`
- 마지막 로그: `probe/evidence/cipher-link-build.log`
- 시험 결과: `probe/evidence/cipher-link-final.xcresult`
- 완료된 `design.md` 및 독립 검토 최종 보고서는 아직 없습니다. 중간 메시지를 최종 승인으로 사용하지 않습니다.

독립 검토 중간 결과(조정자가 설계 담당자에게 전달했으며, 재개 시 설계·테스트에 반영 여부를 확인):

1. Android는 키가 남은 기존 DB가 0바이트로 손상됐을 때 새 DB처럼 초기화할 수 있습니다. 기존 파일/새 파일 구분과 메타데이터 검증, 원본을 보존하는 실패 처리가 필요합니다. iOS에도 같은 경계를 적용합니다.
2. DB·실제 생성된 sidecar의 백업 제외를 쓰기·롤백·재오픈·삭제 후 확인해야 합니다. COMMIT 후 제외 검사 실패를 롤백된 것처럼 보고하면 안 됩니다.
3. 공통 SQL codec·증분 저장은 검토 중인 후보입니다. 삭제 시 이력/대기 목록 정리, outbox 순서, 전체 상태의 원자 커밋과 재오픈 후 receipt·fence 보존을 검증해야 합니다. 이 구조는 아직 확정되지 않았습니다.
4. 기존 단위/계약 시험만으로 충분하지 않습니다. 설치 앱의 재시작·키 분실·저장 실패·오프라인 흐름과 전체 논리 상태의 롤백을 새 후보에서 확인해야 합니다.

## Orca 중단 상태

사용자 요청으로 다음 세 Dispatch를 `worker-stop`하고 `worker-release`했습니다. 모두 PTY 종료 및 fleet `exited`를 확인했습니다. 관련 xcodebuild/probe 프로세스는 중단 확인 시 발견되지 않았습니다. Orca의 `failed/stopped` 표시는 **사용자 요청에 따른 실행 중단**이며 제품 단계의 최종 실패 판정이 아닙니다.

| 역할 | Task | 중단 Dispatch |
|---|---|---|
| Architecture 담당 | `task_bddf645ae37e` | `ctx_06e855284147` |
| 계약·개인정보 검토 | `task_d3932b7be03d` | `ctx_8555b2dced40` |
| 플랫폼·보안 검토 | `task_e58ddf7c6d79` | `ctx_be40604c4c09` |

Planning `task_69d4a12063f3` / `ctx_f87aa0dd4510`은 성공 완료·release 상태입니다. 중단된 작업자의 transcript archive는 release 수신증상 unavailable이므로, 재개 근거는 이 기록·Planning·probe 파일·Run 메시지를 함께 사용합니다.

재개 순서: 사용자 재개 요청 확인 → 같은 Run 상태와 미처리 메시지 확인 → 모델·필요 시 인증 확인 → 중단된 Architecture Task를 `--retry-of ctx_06e855284147`로 새 담당자에게 재배정 → 필요한 독립 검토 재개·결과 대조 → Architecture 완료 후 Implementation → Code Review → Basic QA. 조정자만 worker-start 권한이 있으므로 검토자 배정은 조정자가 수행합니다. 이전 사이클의 PASS를 이번 후보에 재사용하지 않습니다.

## 재개 기록 — 2026-10-11

사용자가 “다시 재개해줘”라고 요청해 중단을 해제했습니다. 같은 Orca Run에서 중단된 Task를 각각 `--retry-of`로 재개했고, 요청/실제 모델 `gpt-6.1-sol` 일치를 확인했습니다.

- Architecture: `ctx_f21397614319` (`task_bddf645ae37e` 유지)
- 계약·개인정보 검토: `ctx_c5fd0510128b` (`task_d3932b7be03d` 유지)
- 플랫폼·보안 검토: `ctx_c9751f354f34` (`task_e58ddf7c6d79` 유지)

Planning은 다시 실행하지 않습니다. 보존된 probe와 중간 검토 결과를 재사용해 연결 gate 및 설계를 마친 뒤 후속 단계를 진행합니다. 이 절은 재개 사실이며 Architecture 통과나 전체 완료를 뜻하지 않습니다.

## Orca 재시작 후 구현 재개 — 2026-10-11 19:12 KST

사용자의 “작업재개해줘” 요청을 확인했습니다. Planning READY와 Architecture READY_FOR_IMPLEMENTATION 및 두 검토 결과는 완료·release 상태입니다. 구현은 시작됐으나 완료 보고 전 Orca 런타임이 재시작됐습니다. Orca 복구 기록이 기존 구현 Dispatch `ctx_0799cb64e617`을 `failed/terminal_missing`으로 확정했고, 기존 담당 프로세스가 더 이상 live가 아니라는 기록과 terminal 없음 상태를 확인했습니다. 조정자는 이 중단 결과를 수용하고 잔여 자원을 release했습니다.

복구 후 Task가 ready로 돌아와 첫 retry가 거절됐으므로, 같은 Task `task_6dae6e41ee92`에 중단 사유를 failed로 기록한 뒤 `--retry-of ctx_0799cb64e617`으로 재배정했습니다. 새 Dispatch는 `ctx_b74de930bdb1`이며 요청/실제 모델 모두 Claude Sonnet 5.5입니다. 새 런타임에서 Claude 구독 인증(firstParty/claude.ai/pro)과 API 결제 경로 환경변수 미설정을 다시 확인했습니다.

기존 코드와 시험 증거를 보존하고 T9 설치 앱 시험·T10 전체 검증·T11 후보 고정부터 이어갑니다. 이전 Android native 55건, 공통 host 87건, iOS native 135건, hosted 12건 등의 통과는 중간 증거입니다. iOS 화면 시험 첫 실행은 10건 중 4건 실패(exit 65)했으므로 원인 수정과 재검증이 필요합니다. 전체 구현·Code Review·Basic QA 완료로 보고하지 않습니다. iOS 네트워크 관찰 도구의 짧은 연결 누락 가능성은 AC-05의 증거 한계로 명시하고, 설계에서 요구한 신뢰할 수 있는 관찰 또는 격리를 충족하지 못하면 BLOCKED_ENV로 남깁니다.

추가 확인: 이후 보존된 `t9-ios-ui-second.log`에서 앞서 실패한 4건의 선택 재시험이 모두 통과(exit 0)한 것을 확인했습니다. 첫 실행 실패만으로 현재 결함이 남았다고 판정하지 않습니다. `t9-android-flow-restart4.log`는 restart PASS이나 실제 생성 파일 `files/profileInstalled`의 백업 제외 범위 검사 FAIL입니다. 새 담당자가 이 후속 증거를 확인하고 최종 전체 검증을 진행합니다.
