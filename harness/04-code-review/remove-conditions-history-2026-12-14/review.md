# Code Review — '지난 대화' 화면·'내 질환' 삭제, 대화 기록 모두 지우기 버튼

```text
Task / Base / Candidate: remove-conditions-history-2026-12-14 / c064b8e / worktree-agent-a34b014297b142724 @ c3cf670
Reviewer: Claude Opus 5.5, 새 컨텍스트, 읽기 전용 (구현과 같은 제공자 계열이라는 한계)
Status: NEEDS_CHANGES
```

## 요구사항 대조

| 항목 | 판정 |
|---|---|
| A. '지난 대화' 화면만 삭제 | DONE. 7일 보관 작업을 `QaHistoryRetention.kt`로 옮겼고 시작 순서가 같다. |
| B. '내 질환' 전체 삭제와 저장 자료 삭제 | DONE. 열 때 지우는 처리가 들어 있다. 다만 iOS 전용 `SqlQaHistorySuite`를 실행하지 않아 실행 증거는 UNVERIFIED다. |
| 대화 기록 모두 지우기 버튼 | DONE. 옛 화면의 `confirmDeleteAll`과 같은 동작이다. 질문 처리 중이거나 읽어 주는 중에는 꺼진다. |
| 옛 빌드 호환 | DONE. PUT conditions는 204, sync records는 `conditions: []`를 돌려준다. ask는 `conditions`를 받아서 버린다. |

## Findings

### P2-1 `iosApp/iosAppUITests/CarefullFlowUITests.swift:802`

- 결함: 탈퇴 확인 테스트가 지운 문구("등록한 질병")를 아직 찾는다.
- 영향: 이 iOS UI 테스트는 반드시 실패한다.
- 수정: 기대 문구를 지금 `WITHDRAW_CONFIRM_TEXT`의 문구로 바꾼다.

### P2-2 가족 공유 브랜치와 병합할 때

- 재현: `claude/loving-hopper-38528b`와 미리 병합한 트리에서 relay `npm test`를 돌리면 exit 1이다.
- 원인: `family.test.ts:329-330`은 GET conditions에 403을 기대하지만 이제 405가 나온다. `:355`는 이미 지운 `user_conditions`의 행 수를 센다.
- 수정: 병합 메모를 남긴다. README의 "어느 순서든 된다"에 이 조건을 붙인다.

### P3-1 `DeviceDataEraserTest.kt`

- multi-schedule 브랜치와 텍스트 충돌이 난다(테스트 파일만).

### 조사 항목

- 답 읽기가 꺼져 있으면 `saveTurn`이 끝나기 전에 삭제를 누를 수 있다.
- store mutex와 dispatch 순서 때문에 실제로 문제가 될 가능성은 낮다. 이 순서를 고정하는 테스트는 없다.

## Checks

- relay `npm test`: exit 0. 182건 중 pass 174, skip 8(기존 golden).
- relay `tsc`: exit 0.
- Android `testDebugUnitTest`: exit 0. 504건.
- iOS: `compileKotlinIosX64` exit 0.
- 미리 병합한 트리의 relay 테스트: exit 1(P2-2).

## Coverage gaps

- iOS 테스트(`SqlQaHistorySuite`)를 실행하지 않았다.
- Xcode UI 테스트, Android instrumented 테스트, 실기기 검증을 하지 않았다.
- 새 Worker 배포 뒤 0005 적용 전에 탈퇴하는 경우(CASCADE에 기댐)는 테스트가 없다.

## 현 결정 대기

- `Consent.kt:18-19` 동의 항목 2의 "직접 알려 주신 질병" 문구
- `product/MVP-요구사항.md:51`
- `docs/voice-qa-pipeline-spec.md`에 남은 '내 질환'·'지난 대화' 언급

## Basic QA handoff

1. 현의 iPhone에 덮어 설치한다. 정상으로 열리는지, 복약 기록과 대화가 남아 있는지, 복약 결과가 서버로 올라가는지, 다시 열어도 괜찮은지 확인한다.
2. iOS에서 `IosSqlQaHistoryTest`를 실행한다.
3. 버튼 흐름을 확인한다. 대화가 없으면 안 보이는지, 확인과 취소, 실패 문구, 질문 처리 중 꺼짐, 지운 뒤 다음 질문의 문맥, 서버 DELETE 호출을 본다.
4. 인접 흐름을 확인한다. 탈퇴, 다른 계정 지우기, 복원, 복약 '모든 기록 지우기'를 본다.
5. 옛 빌드와 새 Worker 조합을 확인한다.
6. 배포 순서는 현 승인 뒤 Worker 배포 → migration 적용이다.

## 재검토 (2026-12-14, 후보 964f0ea)

- **검토자:** Sonnet 5.5. 새 컨텍스트, 읽기 전용이다. 이번 델타가 테스트 문구와 문서뿐이라 Sonnet에 맡겼다.
- **Status:** PASS. 새 finding은 없다.
- **델타:** c3cf670..964f0ea는 4개 파일이다. 앱·relay 소스는 바뀌지 않았다.
- **P2-1:** 탈퇴 테스트의 기대 문구가 `WITHDRAW_CONFIRM_TEXT`와 글자 단위로 일치한다. 남은 언급은 주석과 부재 확인뿐이다.
- **P2-2:** 가족 공유 브랜치와 미리 합친 트리에서 확인했다.
  - README대로 고치기 전에는 relay 테스트에서 실패 1건이 났다.
  - README대로 고친 뒤에는 pass 207, fail 0, skip 8이었고 tsc는 exit 0이었다.
- **P3-1:** multi-schedule 브랜치와는 `DeviceDataEraserTest.kt` 한 파일에서만 충돌한다.
- **한계:** Swift UI 테스트와 iOS `SqlQaHistorySuite`는 실행하지 않았다. 실기기 업그레이드는 Basic QA에서 확인한다.
