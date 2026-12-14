# Basic QA (native 흐름) - remove-conditions-history-2026-12-14
Candidate 964f0ea (worktree-agent-a34b014297b142724, 상태 clean). Mode REPORT_ONLY.
Environment: Intel Mac (x86_64), Xcode 26.5 (17F42), Simulator "Carefull SE3 senior-ui" iOS 26.5, Debug, -CAREFULL_TEST_SESSION 1 (가짜 로그인 세션, 실제 카카오 없음). Relay는 Secrets.xcconfig(메인 저장소 복사, 종료 후 삭제)로 실제 호출.
| # | 사례 | 결과 | 분류 | 증거 |
|---|---|---|---|---|
| 1 | iosX64Test --tests '*IosSqlQaHistoryTest*' | PASS | N/A | exit 0, 22건 중 실패 0/skip 0 (conditionsLeftByAnOlderBuildAreRemovedAtOpenKeepingEverythingElse 포함) |
| 2 | 옛 빌드 c064b8e 설치 -> 후보 덮어 설치 | PASS | N/A | 옛 빌드: 내 질환·지난 대화 버튼, 고혈압 저장, Q&A 1턴, 알람 23:50 저장. 후보: 정상 기동, 두 버튼 없음, 복약 23:50 유지, 대화 유지, 종료 후 재실행 정상 |
| 3 | 대화 기록 모두 지우기 | PASS(일부) | N/A | 대화 있을 때 표시, 확인문구 일치, 취소 유지, 지우기 후 "대화 기록을 모두 지웠어요." 및 버튼 사라짐. 첫 질문 처리 중엔 버튼 숨김(소스상 hasConversation 조건), 답 후 표시. 2번째 턴 처리 중 비활성/읽어주기 중 비활성은 NOT_RUN |
| 4 | 인접: 복약·탈퇴 | PASS | N/A | 복약 화면과 알람 3/3의 "모든 기록 지우기" 렌더, 탈퇴 확인문구에 '등록한 질병' 없음(서버: 계정·동의 기록, 질문과 답변 기록(7일), 복약 일정·기록). 탈퇴 실행 안 함 |
| 5 | XCUITest testQaSymptomFollowUp, testWithdrawConfirmation... | PASS | N/A | xcodebuild test exit 0, 2건 0 실패 |
Not tested: 서버 DELETE 호출 확인, 실패 문구, 2번째 턴 중 비활성, 실기기, 새 Worker 조합, 다른 계정/복원.
Cleanup: base worktree 제거, scratch DerivedData 삭제, 후보 worktree의 Secrets.xcconfig 삭제.
Status: PASS (위 NOT_RUN 항목은 미검증 잔여)
