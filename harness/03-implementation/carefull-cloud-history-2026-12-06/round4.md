# carefull-cloud-history-2026-12-06 — Implementation 라운드 4 (attempt 5, Sonnet 5.5)

범위: 리뷰 라운드 3의 P3 F12(`/v1/ask` 동의 버전 미확인)와 F13(중단된 지우기 완료 안내 없음)만. 암호화 키 처리·삭제 순서는 건드리지 않았다.
기준: review.md 라운드 3 (F12·F13), qa.md. 시작 HEAD f1b41d3.

## F12 — `/v1/ask`가 동의 버전을 확인하고, 앱이 409에서 동의 화면으로 돌아간다

- 릴레이: `consentAccepted`를 `data.ts`에서 `auth.ts`로 옮겨 export(동작 동일). `ask.ts`는 인증 직후, 속도 제한·본문 읽기·임베딩·upstream 호출 **전에** 세션 계정의 동의 버전을 확인한다. 거절이면 409 `{"error":{"code":"consent_version_outdated"}}`, 로그 outcome `consent_version_outdated`(기존 값). 질문은 읽지도 upstream으로 보내지도 저장하지도 않는다. 레거시 설치 토큰(계정 없음)은 대상 아님. D1 오류는 503.
- 앱: `LlmFailureReason.CONSENT_OUTDATED`, `RelayConfig.onConsentOutdated`(세션 토큰으로 보낸 요청에만). `/v1/ask`의 409 `consent_version_outdated` → 콜백 → `SessionRejections.consentOutdated` → `AuthViewModel.consentChanged`: 저장된 세션이 그 토큰일 때만(새 로그인은 건드리지 않음, 탈퇴 진행 중이면 무시) 서버 세션 종료 시도 → 로컬 세션 삭제 → 동의 화면 + `ConsentUpdated`(시작 시 `restore()`와 같은 흐름). 기기 기록은 지우지 않는다.
- 데이터 경로(동기화): 리뷰의 수정안대로 `CloudSync`가 `CONSENT_OUTDATED`를 받으면 `onConsentOutdated`(같은 신호)를 부르고 멈춘다(이전에는 재시도만). 기본값 `{}`라 다른 호출부는 그대로.

## F13 — 중단된 지우기를 마저 지웠을 때 안내

`AuthMessage.EraseFinished` = "이전 계정 기록을 마저 지웠어요." 시작 시(`restore`) 지우기를 마쳤으면 다음 화면(동의 또는 로그인된 화면)에, 로그인에서 `claim` 전에 `eraseUnfinished()`였으면 로그인 후 화면에 표시한다. 다른 메시지(동의 변경 등)가 뜨는 경로에서는 그 메시지가 우선한다.

## 테스트

| 확인 | 결과 |
|---|---|
| `cd relay && npm test` | 146 tests(릴레이 +1: `ask consent …`), 0 fail, 2 skipped |
| `npx tsc --noEmit` | exit 0 |
| `./gradlew :composeApp:iosX64Test --rerun` | exit 0, 502 tests, 0 failed, 0 skipped (498 → +4) |
| `scripts/check-network-capability.sh sources`; `scripts/test_check_network_sources.sh` | exit 0 / exit 0 |
| `git diff --check` | clean |
| Debug 시뮬레이터 빌드 | `** BUILD SUCCEEDED **` |
| Release 시뮬레이터 빌드 | `** BUILD SUCCEEDED **` |

Status: READY_FOR_REVIEW (독립 Code Review 필요, 자체 리뷰 없음)

신규 테스트: 릴레이 `ask consent`(옛 버전·null → 409, upstream·임베딩 호출 0, 저장 0, 로그 outcome; 서버 목록이 바뀌면 통과, 현재 동의는 영향 없음), 앱 `RelayAuthorizationTest`(409 → 콜백·CONSENT_OUTDATED, 본문 없는 409·설치 토큰은 보고 없음), `AuthViewModelTest`(실행 중 409 → 동의 화면·세션 삭제·서버 로그아웃, 오래된 토큰 신호는 무시; F13: 시작·로그인 안내, 안내 없는 시작).

## 남은 위험 / 인계

- `CloudSync`의 `CONSENT_OUTDATED` 경로는 새 단위 테스트 없음(수정 범위가 작고 `AuthFailure` 분기 한 줄; 동기화는 `AuthViewModelTest`의 신호 처리와 같은 콜백을 쓴다).
- 이월 P3(F6, 키 변경 후 읽을 수 없는 행, 설계 승인된 메타데이터)는 그대로. 배포·push·원격 D1 없음.
- Basic QA 대상: 로컬 릴레이에서 동의 버전을 좁힌 뒤 앱 질문 → 동의 화면; 중단된 지우기 뒤 로그인 안내.
