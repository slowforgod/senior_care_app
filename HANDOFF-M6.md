# HANDOFF — M6 화면·저장 (worktree carefull-m6, 브랜치 voice-qa-m6, voice-qa-m0에서 분기)

## 현재 상태 (2026-11-27)
- 끝남(미커밋, 현 승인 대기): 저장·화면·상태 머신·테스트. iosX64Test 179 통과 + CoreMlTextEmbedderTest 3 실패(이 worktree에 `build/app-assets/coreml` 생성물이 없어서. 원본 폴더에는 있음, M6 무관). Android `compileDebugKotlinAndroid` 통과(`ANDROID_HOME=~/Library/Android/sdk`).
- 빌드 설정(gradle, iosApp)은 건드리지 않음.

## 바뀐 것
- 저장: 스키마 v2. `SqlQaCodec`(qa_turn, qa_segment, qa_topic, qa_chunk). 정확한 v1 저장소만 표를 더해 v2로 이전(`SqlStateCodec.migrateV1ToV2`, 부트스트랩에서 user_version=1일 때). `SqlCareStore`가 `QaHistoryStore`도 구현(같은 핸들·뮤텍스·트랜잭션 규칙). `delete_all`은 같은 트랜잭션에서 Q&A 전부 삭제. sync-event에 안 들어감.
- `StorageOpenResult.Ready.qaHistory`(기본값: repository가 QaHistoryStore면 그것).
- 모델: `carefull.qa.history`(QaTurn, StoredSegment, QaProfile, 7일 보존·출처 청크 상위 20). 고정 안내는 문구가 아니라 qa-rules 코드만 저장, 표시할 때 `QaNoticeTexts`로 현재 문구를 꺼냄.
- 화면: `carefull.qa.ui` — `QaPorts.kt`(통합용 연결 인터페이스), `QaViewModel`(§11 상태 머신), `QaHistoryViewModel`(기록·프로필, `startRetention()`이 앱 시작 시와 하루 1회 7일 지난 대화 삭제), `QaScreen`, `QaHistoryScreen`.
- 테스트: `commonTest/.../qa/ui/QaViewModelTest.kt`(17), `commonTest/.../data/sql/SqlQaHistorySuite.kt`(T-STO-1, 9; iOS 바인딩 `IosSqlQaHistoryTest`). `SqlNativeSuite`의 "meta schema mismatch" 사례를 v2 기준으로 수정.

## 통합 작업에 넘길 것
- 어댑터 4개: `QaVoiceInput`(M4 AudioCapture + transcribeAndWipe), `QaAnswerEngine`(M2 TextRuleGate + M1 Retriever + M3 LlmAnswerer → QaEvent; `Retrieved.topics`는 각 청크의 `field`, 없으면 문서), `QaReadoutFactory`(M5 AnswerReadout — "이건 AI의 일반적인 설명인데요," 머리말을 앱이 붙이는 곳), `QaNoticeTexts`(M2 refusal-messages.json).
- M2 `FixedNotice` 코드와 M3 `FixedKind`가 다름(응급·혈압 비교 안내는 M2에만). 저장은 코드 문자열이라 둘 다 수용.
- App.kt에 질의응답 화면 진입 연결, `QaHistoryViewModel.startRetention()` 호출.
- Android: androidTest에 `SqlQaHistorySuite` 바인딩 추가 필요(Android 단계).

## 사람 확인 필요
- 질의응답 화면 고정 고지 두 문장(MVP §6.7 언급) 문구가 문서에 없음. `QaScreen(disclaimer = …)` 인자로 받게 해 둠.
