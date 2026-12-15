# Implementation: "지난 대화" 화면 삭제 · "내 질환" 기능과 저장 자료 삭제 (2026-12-14)

- 결정: 현, 2026-12-14 (부모 세션 지시로 전달). 별도 Planning·Architecture 문서 없음: 범위가 "삭제"로 정해져 있고 새 계약을 만들지 않는다.
- 시작 기준: `voice-qa-m0` HEAD `c064b8e` (worktree 브랜치 `worktree-agent-a34b014297b142724`, 처음에 `aac9c18`(origin/main)로 만들어져 있어 `c064b8e`로 맞춤. `aac9c18`은 origin/main에 그대로 있다).
- 작업 위치: `.claude/worktrees/agent-a34b014297b142724` 한 곳. 메인 체크아웃·다른 worktree·원격 D1·배포는 건드리지 않았다.
- 제약: "다른 코드에 영향을 안 미치게" — 남는 기능의 동작은 바꾸지 않는다.

## 범위

### A. "지난 대화" — 화면만 삭제
- 삭제: `qa/ui/QaHistoryScreen.kt`, `qa/ui/QaHistoryViewModel.kt`, 건강 질문 화면의 "지난 대화" 버튼(`qa_history`), `Tab.QaHistory`, `QaFeature.history`, `QaViewModelTest.historyViewModelShowsCurrentNoticeWordingAndDeletes`.
- 유지(의도적): `QaHistoryStore`와 SQL Q&A 표(`qa_turn`, `qa_segment`, `qa_topic`, `qa_chunk`), 7일 보관, 삭제 API(`deleteTurn`/`deleteAllTurns`/`deleteTopic`/`deleteCitedChunk`/`clearProfile`), CloudSync 대화 복원·삭제 전송, 서버 `/v1/conversations`. 후속 질문 문맥(QaViewModel이 최근 대화를 읽음), 보관·삭제, 새 기기 복원, 응급 알림이 쓴다.
- `QaHistoryViewModel.startRetention()`(7일 보관 정리, 시작 시 1번 + 하루 1번)은 화면 밖 기능이라 `qa/history/QaHistoryRetention.kt`의 `startQaHistoryRetention(...)`으로 옮기고 `QaFeature` 생성 시 같은 순서로 시작한다(동작 동일). 새 테스트 `QaHistoryRetentionTest`.

### B. "내 질환" — 기능 전체와 저장 자료 삭제
- 앱 UI: `qa/ui/ConditionsScreen.kt`, `qa/ui/ConditionsViewModel.kt`(`RegisteredConditions`, `ConditionOption`, 메시지 문구 포함), "내 질환" 버튼(`qa_conditions`), `Tab.Conditions`, `QaFeature.conditions`, `QaPlatform.conditions`(+ `forgetUser`의 조건 초기화), iOS `IosQaPlatform`/Android `AndroidQaPlatform` 연결, `ConditionsViewModelTest`.
- 검색: `QaPipeline`의 `userConditions`/`knownConditions` 제거, `ChunkRetriever.search(question)` 한 인자. `QaPipelineFactory`는 `Retriever.search(q, emptyList())`를 부른다 = 지금 "등록 질환 없음"과 같은 검색. `Retriever` 자체(골든 테스트가 쓰는 `userConditions` 인자)는 그대로.
- 저장: `QaHistoryStore.conditions()/setConditions()`, `SqlQaCodec.conditions/setConditions`, `CloudLocalState.conditionsMarker/clearConditionsMarker/restoreConditions`, `SqlCloudCodec.markConditionsDirty`, "모든 기록 지우기"가 조건 push를 예약하던 것, `DeviceDataEraser`의 `conditions` 단계.
- 동기화: `CloudSync`의 조건 push·복원, `CloudBackend.putConditions`, `CloudRecords.conditions`, `CloudApi.putConditions`와 `GET /v1/sync/records`의 `conditions` 해석(이제 읽지 않음, 없어도 됨).
- `/v1/ask` 요청: `AskRequest.conditions`와 JSON `conditions` 키 제거(배포된 relay는 키가 없으면 빈 목록으로 본다: `o.conditions !== undefined`일 때만 검사).
- Relay: `GET /v1/me/conditions` 삭제(405), `CONDITIONS_PURPOSE`·`CONDITION_LIMITS`·`readConditions`·`parseConditions` 삭제, `USER_DATA_TABLES`에서 `user_conditions` 삭제, `AskRequest.conditions` 필드 삭제, `migrations/0005_drop_user_conditions.sql`.

## 기기 저장 자료 삭제 방식 (스키마 버전을 올리지 않음)

부모 지시는 "drop 또는 clear하는 기기 스키마 migration"이었다. **스키마 v7을 만들지 않고 "열 때 비우기"로 구현했다.** 이유:
- `multi-schedule` 브랜치(미병합, 8fd52b9 + 미커밋 수정)가 이미 `SQL_SCHEMA_VERSION = 7`과 `migrateV6ToV7`을 쓴다. 여기서도 v7을 만들면 두 브랜치가 같은 번호에 다른 표 구성을 갖게 되고, 한쪽 빌드를 설치했던 기기(현의 테스트 폰)가 다른 쪽 빌드를 열면 `verifyExistingSchema`가 `UnsupportedSchema`로 저장소 전체를 막는다.
- 구현: `SqlStoreBootstrap.open`이 기존 저장소를 열 때(마이그레이션·검증·load·secure_delete 적용 뒤) `retireConditions`를 부른다. `qa_condition` 행과 `cloud_state`의 `conditions` 표지 수를 세어 0이면 아무것도 쓰지 않고, 있으면 한 transaction으로 `DELETE FROM qa_condition`, `DELETE FROM cloud_state WHERE kind = 'conditions'`. secure_delete가 켜진 뒤라 지운 페이지가 덮어써진다. 실패하면 rollback하고 저장소는 그대로 쓰며(이 행을 읽는 코드가 없다) 다음 열 때 다시 한다.
- `qa_condition` 표 자체는 v3–v6 스키마 모양(`EXPECTED_COLUMNS_V3`, `CREATE_V3`)에 남겨 둔다(항상 비어 있음). **표 DROP은 다음 스키마 버전(예: multi-schedule의 v7을 합친 뒤 v8)에서 함께 하도록 남긴다.**

## Relay migration

- `relay/migrations/0005_drop_user_conditions.sql`: `DROP TABLE IF EXISTS user_conditions;`
- 번호 0005: 0004는 아직 합쳐지지 않은 가족 공유 브랜치(`claude/loving-hopper-38528b`, `0004_family_sharing.sql`)가 쓴다. wrangler 4.168.0은 적용 안 된 파일을 이름으로 골라 모두 적용하므로(`getUnappliedMigrationNames`) 0005가 먼저 적용돼도 0004는 나중에 적용된다. 두 파일은 다른 표만 다룬다.
- **배포 순서(현 승인 후):** ① 이 Worker 먼저 배포 ② 그다음 `wrangler d1 migrations apply carefull --remote`. 옛 Worker는 복원(`GET /v1/sync/records`)과 탈퇴(USER_DATA_TABLES 일괄 삭제)에서 이 표를 읽거나 지우므로 표가 먼저 사라지면 실패한다. 새 Worker가 표가 남아 있는 동안 탈퇴를 처리해도 `user_conditions`는 `users(id) ON DELETE CASCADE`라 함께 지워진다. relay/README.md에 같은 순서를 적었다.

## 옛 앱 빌드 호환 (설치된 이전 빌드가 깨지지 않게)

| 옛 빌드 동작 | 서버 처리 | 이유 |
|---|---|---|
| `PUT /v1/me/conditions` (조건을 바꾼 적이 있거나 "모든 기록 지우기" 뒤) | **204, 본문 읽지 않고 저장하지 않음.** 로그인·동의 버전·rate limit·키 검사는 다른 data route와 같다. | 404를 주면 옛 앱은 `NOT_FOUND`를 재시도 대상으로 보고, 조건 push가 outbox 앞에 있어 **복약 결과가 영영 안 올라간다.** |
| `GET /v1/sync/records`에서 `conditions` 배열을 필수로 읽음 | **`"conditions": []`를 항상 넣음** | 없으면 옛 앱 `CloudApi.records`가 PROTOCOL 오류 → 복원이 끝나지 않고 아무것도 보내지 않는다. |
| `/v1/ask`에 `conditions` 키를 보냄 | **허용 키로 유지, 모양만 검사하고 버림** (`AskRequest`에서 필드 삭제) | 키를 거부하면 옛 빌드의 모든 질문이 400. 모양 검사는 기존 그대로 둬 다른 동작이 바뀌지 않게 했다. |
| `GET /v1/me/conditions` | 405 | 앱 어느 빌드도 부르지 않는다(앱은 PUT만 썼다). |

## 사용자에게 보이는 문구 변경 (현 확인 필요)

1. 건강 질문 화면: "내 질환", "지난 대화" 버튼 2개가 사라짐(화면 제목 아래 줄 전체).
2. `AuthScreens.kt` `WITHDRAW_CONFIRM_TEXT`(탈퇴 확인):
   - 전: `• 서버: 계정·동의 기록, 질문과 답변 기록(7일), 복약 일정·기록, 등록한 질병` / `• 이 기기: 등록한 질병, 복약 일정·기록, 질문과 답변 기록, 복약 알림`
   - 후: `• 서버: 계정·동의 기록, 질문과 답변 기록(7일), 복약 일정·기록` / `• 이 기기: 복약 일정·기록, 질문과 답변 기록, 복약 알림`
3. `AuthScreens.kt` `OTHER_ACCOUNT_TEXT`(다른 계정 기록이 남아 있을 때):
   - 전: `다른 카카오 계정으로 쓰던 복약 일정·기록, 질문 기록, 내 질환이 이 휴대폰에 남아 있어요.`
   - 후: `다른 카카오 계정으로 쓰던 복약 일정·기록, 질문 기록이 이 휴대폰에 남아 있어요.`
4. (라운드 2) 건강 질문 화면에 `대화 기록 모두 지우기` 버튼, 확인 문구 `건강 질문 대화 기록을 모두 지울까요? 지운 기록은 되돌릴 수 없어요.`와 `지우기`/`취소`, 결과 `대화 기록을 모두 지웠어요.` / `지우지 못했어요. 다시 눌러 주세요.`
5. **바꾸지 않음 — 현 결정 필요:** 동의 항목 2 `ConsentItem.HEALTH_DATA` 설명 "직접 알려 주신 질병, … 우리 서버에 저장해요. 질병 정보는 더 알맞은 건강 정보를 드리는 데만 써요." 문구를 바꾸면 `CONSENT_VERSION`을 올려야 하고(모든 사용자 재동의, relay `ACCEPTED_CONSENT_VERSIONS`), 기관 승인 대상 초안이다. 이제 저장하지 않는 것을 저장한다고 말하는 과다 고지 상태다.

## 라운드 2: 건강 질문 화면의 "대화 기록 모두 지우기" (현 2026-12-14 추가 결정)

- 위치: 건강 질문 화면 제목 바로 아래, 화면 너비의 큰 빨간 테두리 버튼 `대화 기록 모두 지우기`(`qa_delete_all`). 보이는 대화(이전 대화나 끝난 현재 질문)가 있을 때만 나온다. 작은 화면에서 글자를 입력하는 동안은 접힌다(옛 상단 버튼과 같은 규칙).
- 확인: 앱의 기존 방식(지침 9, 복약 "모든 기록 지우기"·탈퇴와 같은 화면 안 확인 상자; 앱에 팝업 대화상자 컴포넌트는 없다)으로 버튼 자리에 빨간 바탕 상자를 띄운다. 문구 `건강 질문 대화 기록을 모두 지울까요? 지운 기록은 되돌릴 수 없어요.`(`qa_delete_all_text`), 버튼 `지우기`(채운 빨강, `qa_delete_all_confirm`) · `취소`(`qa_delete_all_cancel`).
- 결과 문구(`qa_delete_all_message`): 성공 `대화 기록을 모두 지웠어요.`(초록), 실패 `지우지 못했어요. 다시 눌러 주세요.`(빨강). 다음 질문을 시작하면 사라진다.
- 동작: c064b8e의 `QaHistoryViewModel.confirmDeleteAll`과 같다 — `history.deleteAllTurns(clock.now())` 한 번. SQL 저장소가 같은 transaction에서 서버 삭제 `*:<now ms>`를 예약하고, `SyncingQaHistoryStore`가 CloudSync를 깨워 `DELETE /v1/conversations?before=<now>&sent_at=<보낸 시각>`을 보낸다(서버는 이 범위의 체크인 요약도 지운다, 기존 동작). 옛 화면처럼 **관심 주제·자주 본 자료(프로필)는 지우지 않고**, 복약 기록도 건드리지 않는다. 지운 뒤 `refresh()`로 화면의 대화와 다음 질문의 문맥에서 빠진다.
- 진행 중 보호: 녹음·글자 변환·확인·검색·답변 중이거나 답을 읽어 주는 동안(`busy || speaking`)은 버튼과 `지우기`가 꺼지고, view model도 요청을 무시한다. 확인 상자가 떠 있는 동안 새 질문을 시작하면 상자는 닫힌다.
- 파일: `qa/ui/QaViewModel.kt`(상태 `confirmingDeleteAll`·`deleteAllResult`·`canDeleteAll`, `askDeleteAll`/`cancelDeleteAll`/`confirmDeleteAll`), `qa/ui/QaScreen.kt`(`DeleteAllControls`, 문구 상수), `commonTest/.../QaViewModelTest.kt`(5건 추가), iOS UI 테스트에 버튼 존재 확인 1줄.
- 테스트: 확인 → 저장소 삭제 1회(시각 = Clock now) + 동기화 요청 1회 + 화면·문맥 비움; 취소 → 아무것도 안 지움(취소 뒤 `confirmDeleteAll`도 무시); 녹음 중·읽는 중에는 확인 상자가 안 열림; 삭제 실패 → 실패 문구, 대화 유지; 문구 고정.
- 검증: `./gradlew :composeApp:testDebugUnitTest` exit 0, 504 tests(+5), 0 fail, 0 skip. `compileKotlinIosX64`·`compileTestKotlinIosX64` exit 0. Relay는 바꾸지 않아 다시 돌리지 않음. Xcode UI 테스트는 실행·컴파일 안 함.

## 대화 삭제 수단 (보고 사항)

> 라운드 2에서 "대화 기록 모두 지우기"가 건강 질문 화면에 생겼다. 아래 중 한 건 삭제와 프로필 삭제가 없는 점은 그대로다.

- 화면 삭제로 **사용자가 대화 한 건 삭제, 대화 전체 삭제, 관심 주제·인용 자료(프로필) 항목 삭제·전체 비우기를 할 수 있는 곳이 사라졌다.** 이 기능들은 "지난 대화" 화면에서만 열렸다. 새 UI는 만들지 않았다.
- 남는 삭제 수단: ① 복약 설정 3단계 "모든 기록 지우기"(`delete_all`)가 복약 기록과 함께 대화·프로필을 지우고 서버 대화 삭제를 예약한다(복약 기록 없이 대화만 지울 수는 없다). ② 탈퇴(`DeviceDataEraser`의 `qa_history`, `qa_profile` 단계 + 서버 `DELETE /v1/me`). ③ 7일 자동 삭제(기기·서버).
- 현 결정 필요: 대화만 지우는 수단이 없어도 되는지(동의 문구·MVP의 "수동 삭제" 기술과 맞는지).

## 변경 파일

- 앱 삭제: `qa/ui/{QaHistoryScreen,QaHistoryViewModel,ConditionsScreen,ConditionsViewModel}.kt`, `commonTest/.../qa/ui/ConditionsViewModelTest.kt`
- 앱 추가: `qa/history/QaHistoryRetention.kt`, `commonTest/.../qa/history/QaHistoryRetentionTest.kt`
- 앱 수정: `app/App.kt`, `qa/ui/QaScreen.kt`, `qa/integration/QaFeature.kt`, `iosMain/.../IosQaPlatform.kt`, `androidMain/.../AndroidQaPlatform.kt`, `qa/pipeline/{QaPipeline,QaPipelineFactory,RelayQaPipeline}.kt`, `qa/llm/RelayClient.kt`, `qa/history/{QaHistory,QaHistoryStores}.kt`, `sync/{CloudSync,CloudLocalState,SyncingQaHistoryStore}.kt`, `auth/{AuthApi,AuthScreens,DeviceData}.kt`, `app/{DeviceDataEraser,PhasedDeviceData}.kt`, `data/sql/{SqlCareStore,SqlQaCodec,SqlCloudCodec,SqlStoreBootstrap}.kt`
- 앱 테스트 수정: `DeviceDataEraserTest`, `AuthApiTest`, `AuthViewModelTest`, `RelayAuthorizationTest`, `SqlQaHistorySuite`(iOS 전용 suite), `QaPlatformForgetUserTest`, `FakeAskServer`, `QaPipelineTest`, `RelayQaPipelineTest`, `QaViewModelTest`, `CloudSyncTest`; iOS UI 테스트 `iosApp/iosAppUITests/CarefullFlowUITests.swift`(`testQaConditionsAndSymptomFollowUp` → `testQaSymptomFollowUp`, 두 버튼이 없음을 확인; 스크린샷 흐름의 탭 표지 `qa_conditions` → `qa_answer_area`)
- Relay: `src/{data,auth,ask}.ts`, `test/{cloud-history,ask}.test.ts`, `migrations/0005_drop_user_conditions.sql`, `README.md`

## 테스트

추가·수정한 사례:
- `QaHistoryRetentionTest`: 시작 시 정리, 하루 뒤 다시, 실패한 회차 뒤에도 계속(고정 Clock, 가상 시간).
- `SqlQaHistorySuite.conditionsLeftByAnOlderBuildAreRemovedAtOpenKeepingEverythingElse`: 옛 빌드가 남긴 `qa_condition` 행·`conditions` 표지를 열 때 지우고 대화·owner·restore·대기 중 삭제는 그대로; 커밋 실패 주입 시 열기는 성공하고 다음 열기에서 지움. v3 저장소(현 iPhone 버전) 마이그레이션 테스트에 등록 질환 1건을 넣고 열린 뒤 0건 확인.
- `AuthApiTest`: `conditions` 없는 `/v1/sync/records` 응답도 복원됨.
- `RelayQaPipelineTest`/`FakeAskServer`: `/v1/ask` 본문에 `conditions` 키 없음.
- `CloudSyncTest`: 조건 push 없음, 거절된 삭제만 보류(parked=1).
- relay `cloud-history.test.ts`: 표 없음, PUT 204·무저장(이상한 본문·큰 본문 포함), GET 405, records의 `conditions: []`; `ask.test.ts`: `conditions`는 받아도 결과에 없고 없을 때와 같음; 스키마-USER_DATA_TABLES 비교 테스트는 0005 적용 후 스키마로 그대로 통과.

실행 결과: 아래 Self-Check.

## Self-Check

환경: macOS(Darwin 25.6), 이 worktree, 커밋 직전 작업 트리(아래 커밋과 같은 내용). relay `node_modules`는 메인 체크아웃 것을 읽기 전용 symlink로 잠시 써서 실행했고 커밋 전에 지웠다.

| 검사 | 명령 | 결과 |
|---|---|---|
| Relay 테스트 | `cd relay && npm test` | exit 0 · 182 tests, pass 174, fail 0, skip 8 (skip은 모두 `build/app-assets` 없음: 이번 변경과 무관한 기존 환경 skip) |
| Relay 타입 | `cd relay && npx tsc --noEmit` | exit 0 |
| 앱 단위 테스트(Android JVM, commonTest 전체) | `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:testDebugUnitTest` | exit 0 · BUILD SUCCESSFUL · 499 tests, 0 fail, 0 error, 0 skip (`build/test-results/testDebugUnitTest`) |
| iOS 컴파일(main + test, 실행 안 함) | `./gradlew :composeApp:compileKotlinIosX64 :composeApp:compileTestKotlinIosX64` | exit 0 · BUILD SUCCESSFUL |
| 공백 | `git diff --check` | exit 0 |

미실행(NOT_RUN): iOS Simulator 테스트(`iosX64Test`: `SqlQaHistorySuite`는 iOS에서만 돈다 — 컴파일만 확인), Xcode UI 테스트 실행(컴파일 결과는 라운드 3 참조), Android instrumented 테스트, lint. 실제 기기에서 옛 빌드 → 새 빌드 업그레이드 시 등록 질환 삭제(현 iPhone, 스키마 v3/v6)는 Basic QA 대상.

## 라운드 3: Code Review NEEDS_CHANGES 수정 (review.md, 2026-12-14)

- **P2-1** `CarefullFlowUITests.swift` `testWithdrawConfirmationListsWhatIsDeletedAndOfflineDeletesNothing`가 지운 문구("…복약 일정·기록, 등록한 질병", "이 기기: 등록한 질병")를 기다리고 있었다. 현재 `WITHDRAW_CONFIRM_TEXT`의 두 줄("서버: 계정·동의 기록, 질문과 답변 기록(7일), 복약 일정·기록", "이 기기: 복약 일정·기록, 질문과 답변 기록, 복약 알림")로 바꿨다. Swift UI 테스트에서 지운 문구·태그(내 질환, 지난 대화, qa_history, qa_conditions, history_back, conditions_back, 등록한 질병, 질병)를 다시 찾았다. 남은 것은 `testQaSymptomFollowUp`의 주석과 "없어야 한다"는 확인(`qa_conditions`, `qa_history`)뿐이다.
- UI 테스트 컴파일 확인:
  - 명령: `xcodebuild build-for-testing -project iosApp/iosApp.xcodeproj -scheme iosApp -destination 'generic/platform=iOS Simulator' -only-testing:iosAppUITests`
  - 결과: exit 0, `** TEST BUILD SUCCEEDED **`. `CarefullFlowUITests.swift`와 `CheckinFlowUITests.swift`가 컴파일된다.
  - DerivedData(637MB)는 임시 폴더에 두었고 확인 뒤 지웠다.
  - UI 테스트 실행은 하지 않았다(NOT_RUN).
- **P2-2 가족 공유 브랜치와 합칠 때** (`claude/loving-hopper-38528b`, d90aab2): git 병합은 충돌 없이 된다. 하지만 relay `test/family.test.ts` AC-03이 깨진다. 그 브랜치는 고치지 않았다. 합친 뒤 아래처럼 테스트를 고쳐야 한다(`relay/README.md`에도 적음).
  - 329행 `["GET", "/v1/me/conditions"]`를 `memberRoutes`에서 뺀다. 라우트가 없어져 403이 아니라 405가 나온다.
  - 355행 "nothing was written" 표 목록에서 `"user_conditions"`를 뺀다. 0005가 표를 지운다.
  - 330행 `PUT /v1/me/conditions`는 그대로 둔다. 역할 확인이 먼저라 가족 계정은 여전히 403 `wrong_role`이다.
  - 확인: 병합 트리(`git merge-tree`)를 임시 폴더에 풀어 확인했다.
    - 고치기 전: 215 중 1 fail (AC-03, actual 405, expected 403).
    - 고친 뒤: 207 pass, 0 fail, 8 skipped. `tsc --noEmit` exit 0.
  - D1 migration은 0004(가족)와 0005(이번) 순서와 관계없이 적용된다.
- **P3-1 multi-schedule 브랜치와 합칠 때**: `composeApp/src/commonTest/kotlin/carefull/app/DeviceDataEraserTest.kt`에서 텍스트 충돌이 난다(`git merge-tree`로 확인; 다른 파일은 자동 병합). 테스트 파일에서만 난다.
  - multi-schedule 쪽: `alarms`를 `allAlarms`로, `period`를 `firstPeriod`로 바꾸고 import 두 줄을 더했다.
  - 이쪽: `conditions` 관련 줄과 Fake의 conditions 메서드를 지웠고 테스트 이름을 바꿨다.
  - 해결: 양쪽을 다 반영한다. multi-schedule의 이름을 쓰고, conditions 줄은 지운 채로 둔다.

## 남은 위험·후속

- 동의 문구(항목 2)와 `product/MVP-요구사항.md` 51행("기존 복수 질병 선택·저장 요구는 유지")이 이번 결정과 어긋난다. Planning/현이 고칠 문서로 남김(이번 변경에서 손대지 않음).
- 기기 `qa_condition` 표 DROP은 다음 스키마 버전에서. multi-schedule(v7)과 합칠 때 순서를 정해야 한다.
- Relay 배포·D1 migration은 하지 않았다(현 승인 후, 위 순서).
- 대화 개별 삭제 수단이 없어짐(위 "대화 삭제 수단").
- Code Review는 개인정보·삭제·동기화가 걸린 diff이므로 CLAUDE.md 기준 Opus 5.5 독립 리뷰 대상.
