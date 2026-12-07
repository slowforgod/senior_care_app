# HANDOFF — carefull-cloud-history-2026-12-06 (Implementation attempt 4 = fix round 3 done, 2026-12-07)

Resumed after 현's "다시 실행". Release simulator build BUILD SUCCEEDED (no `CAREFULL_*` launch keys in the binary),
Android compile exit 0, `round3.md` written (harness/03-implementation/carefull-cloud-history-2026-12-06/round3.md).
Code unchanged since 13826aa. Status READY_FOR_REVIEW → next: a new Code Review session on b2d937c..<this commit>.
The "STOPPED" section below is the state at the stop; its "NOT done" list is now done.

# HANDOFF — carefull-cloud-history-2026-12-06 (Implementation attempt 4 = fix round 3, STOPPED 2026-12-07 02:42Z on 현's "중단")

Branch cloud-history, worktree /Users/user/Desktop/harness/carefull-auth. Start HEAD b2d937c (Code Review attempt 2,
NEEDS_CHANGES F9/F10/F11). Stopped at a safe point: all code for F9/F10/F11 is written and tested and is in the commit
that adds this section ("클라우드 기록: Code Review 2차 finding 수정 (라운드 3, 중단 시점)"). Nothing uncommitted.

Done (tests below pass on this tree):
- F9: durable erase marker `cloud_state` `erase/pending`. `CloudLocalState.beginErase()` = one SQLite transaction that
  drops the outbox + every cloud_state row (owner, restore, turn deletes, conditions) and sets the marker; it is the
  eraser's first step (fails → nothing erased, `cloud_mark`). `forgetCloud()` now atomic (outbox + rows, keeps marker);
  `eraseDone()` only when every step succeeded. `CloudSync.runOnce` stops with `skip=erase_unfinished` while set (no
  request, no binding). `DeviceData.eraseUnfinished()`; `PhasedDeviceData.claim` finishes an unfinished erase before
  binding (any account); App bind refuses a half-erased store; `AuthViewModel.restore` finishes it at start (failure →
  NeedsConsent + new `AuthMessage.EraseResumeDeviceDataLeft`, session cleared).
  Kill test: `SqlQaHistorySuite.anEraseKilledAfterTheMedicationStepSendsNothingOfTheOldAccountAndIsFinishedAtItsNextLogin`
  (real encrypted SQLite, reopen = kill, A signs in → only me/records/conversations, no delete/tombstone).
- F10: `WITHDRAW_CONFIRM_TEXT` server line = 계정·동의 기록, 질문과 답변 기록(7일), 복약 일정·기록, 등록한 질병; device line
  uses 등록한 질병; "서버 백업에서는 30일 안에 완전히 지워져요." (matches consent item 2). Withdrawal result messages
  now say "서버와 이 기기의 기록". AuthViewModelTest + UI test `testWithdrawConfirmation…` updated.
- F11: claim fails closed when the store did not open; AES key = HKDF(secret, info `carefull:v1:encryption`) (fingerprint
  label unchanged, version field kept, nothing deployed so no migration — local dev D1 rows from before must be
  recreated); data routes answer 409 `consent_version_outdated` unless `users.consent_version` is accepted (DELETE routes
  exempt so users can always delete; /v1/ask not changed); a refused turn delete stays queued while the restore is
  pending and the restore skips those turns (also delete-all cutoff). Emergency flag/time left as designed.

Last checks (this tree): relay `npm test` 145 / 143 pass / 0 fail / 2 skipped; `npx tsc --noEmit` exit 0;
`./gradlew :composeApp:iosX64Test` 498 tests, 0 failed, 0 skipped; network sources check + its test exit 0;
`git diff --check` clean; Debug `build-for-testing` (iPhone 17 D381E8EA) TEST BUILD SUCCEEDED; UI tests
testConsentThenNextShowsKakaoLoginScreen, testWithdrawConfirmationListsWhatIsDeletedAndOfflineDeletesNothing,
testQaAnswerIsReadAloudByCloudVoice 3/3 passed.

NOT done:
- Release simulator build: first run exited 137 (process killed, cause not determined), the retry was stopped by the
  "중단". Run: `xcodebuild build -project iosApp/iosApp.xcodeproj -scheme iosApp -configuration Release -destination
  'generic/platform=iOS Simulator' -derivedDataPath <scratch>`.
- Android compile (`ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:compileDebugKotlinAndroid`) not run.
- `harness/03-implementation/carefull-cloud-history-2026-12-06/round3.md` not written (content = this section).
- Then: new Code Review session on the delta b2d937c..<this commit>.

# HANDOFF — carefull-cloud-history-2026-12-06 (Implementation attempt 3 = fix round 2 done, 2026-12-07)

Branch `cloud-history`, worktree `/Users/user/Desktop/harness/carefull-auth`. Round 2 fixes Code Review round 1
(`176592f`, NEEDS_CHANGES): F1 HMAC fingerprint, F2 other-account screen, F3 restore merge, F4 key-version wording +
skip unreadable rows, cheap P3s. Nothing pushed or deployed; no remote wrangler/D1; Secrets.xcconfig untouched.

**Status: READY_FOR_REVIEW.** Record: `harness/03-implementation/carefull-cloud-history-2026-12-06/round2.md`.
Review base `b7fb223`, round-2 delta `176592f..<branch tip>`. Next: a new Opus 5.5 session does Code Review.
`0002_cloud_history.sql` changed in place (nothing deployed, no data migration); a local dev D1 that applied the old
0002 must be recreated before QA. Integration steps below are unchanged.

---

# HANDOFF — carefull-cloud-history-2026-12-06 (Implementation attempt 2 done, 2026-12-07)

Branch `cloud-history`, worktree `/Users/user/Desktop/harness/carefull-auth`, rebased onto `voice-qa-m0` `b7fb223`.
Commits: `4896227` docs, `3f06bdb` relay, `581e659` relay consent bump, then the app commit that adds this section.
Nothing pushed or deployed; no remote wrangler/D1; `iosApp/iosApp/Secrets.xcconfig` untouched and git-ignored.

**Status: READY_FOR_REVIEW.** Round record with changed files, tests, Self-Check, AC table, deviations, risks and QA
targets: `harness/03-implementation/carefull-cloud-history-2026-12-06/round1.md`. Review base `b7fb223`, candidate =
branch tip. Next: a fresh Opus 5.5 session does Code Review, then Basic QA (local `wrangler dev` with a test key).

## For the integration thread (only on 현's go)
1. `cd relay && npx wrangler d1 migrations apply carefull --remote` → applies `migrations/0002_cloud_history.sql`
   (six tables: conversation_turns, care_records, care_record_history, care_event_receipts, care_tombstones,
   user_conditions).
2. `npx wrangler secret put HEALTH_DATA_KEY` (base64 of 32 random bytes, kept offline by 현).
3. Deploy with the `wrangler.toml` diff vs voice-qa-m0: `HEALTH_DATA_KEY_VERSION = "1"` in `[vars]`,
   `[[ratelimits]] DATA_RATE_LIMITER` (namespace 1005, 60/60 s), `[triggers] crons = ["0 18 * * *"]`, comments.
4. The relay then accepts only consent `2026-12-06-draft` at login; ship the app build with it at the same time.

---

# HANDOFF — carefull-cloud-history-2026-12-06 (stopped 2026-12-06 12:10Z on 현's "현재 작업들을 일단 중지")

Branch `cloud-history`, worktree `/Users/user/Desktop/harness/carefull-auth`, now rebased onto `voice-qa-m0` `43a1593`
(kakao-auth-followup merged there). Commits: `129534a` docs, `30122f3` relay, then this commit (relay consent bump +
condition-code regex + this file). Nothing pushed or deployed; no remote wrangler/D1.

**현's decisions (card 2026-12-06 11:56Z, "Yes, all recommended"):** one key 현 keeps (HEALTH_DATA_KEY); the device
shows history; one device per account; medication records kept until withdrawal; consent text gains
"삭제한 기록은 백업에서 30일 안에 완전히 지워져요"; consent version bumped to `2026-12-06-draft` on both sides, old
consenters are asked to re-consent (not locked out).

## Committed in this commit (relay, tests pass: npm test 139 / 137 pass / 0 fail / 2 skipped)
- `relay/src/auth.ts`: `ACCEPTED_CONSENT_VERSIONS = ["2026-12-06-draft"]`; test asserts the old `2026-12-04-draft` gets 409.
- `relay/src/data.ts`: condition codes `^[a-z_]{1,40}$` (same as the app's SqlQaCodec).

## NOT committed — app side (compiles: `./gradlew :composeApp:compileKotlinIosX64` clean; NO tests run yet)
- turn_id plumbing: QaViewModel (`ids.newId()` → `finish(turnId…)`), QaPorts/QaAdapters/QaPipeline/RelayQaPipeline/
  RelayClient (`turn_id` after `request_id` in the body). Tests edited: QaViewModelTest, RelayQaPipelineTest (not run).
- `data/engine/CareEngine.kt`: `acknowledge(state, ids)`, `restoreSnapshot(state, records, fences)` (empty state only,
  rebuilds logical keys/occ links, history, receipts, fences).
- `data/CareRepository.kt` (SyncEventStore + acknowledge/restoreSnapshot), `InMemoryCareStore`.
- `data/sql/SqlCloudCodec.kt` (new, table `cloud_state(kind,item)`), `SqlStateCodec` schema v5 + `migrateV4ToV5`,
  `SqlStoreBootstrap`, `SqlCareStore` (implements CloudLocalState; delete queue, conditions marker, owner, forgetCloud;
  delete_all queues `*`).
- `sync/CloudLocalState.kt`, `sync/CloudSync.kt` (single-flight, backoff 1s/5s/30s/5m/30m+jitter, owner binding by
  `account_ref`, restore on empty store, delete queue → conditions → outbox batches of 50), `sync/SyncingQaHistoryStore.kt`.
- `auth/AuthApi.kt`: shared `relayJsonCall`, new `CloudApi : CloudBackend`, `AuthFailure.NOT_FOUND`.
- `auth/AuthViewModel.kt`: re-consent on restore when consent version is old (`AuthMessage.ConsentUpdated`).
- `auth/Consent.kt`: backup sentence + `CONSENT_VERSION = "2026-12-06-draft"`.
- `app/App.kt` (`CloudWiring`, sync triggers), `app/DeviceDataEraser.kt` (cloud step), iosMain `MainViewController.kt`.

## Next steps
1. Tests: SqlQaHistorySuite tamper lists (+`DROP TABLE cloud_state`), v4→v5 migration test, SqlNativeSuite version;
   new tests for CareEngine acknowledge/restore, CloudSync (ack/drop/retry/backoff/blocked/401/mismatch/restore/delete
   queue/conditions), turnFromServer, SqlCareStore cloud_state, AuthViewModel re-consent, DeviceDataEraser cloud step,
   Kotlin canonical vector vs TS fixture-13.
2. Run `iosX64Test`, Android compile (`ANDROID_HOME=~/Library/Android/sdk`), network-capability scripts, auth UI tests
   (consent text changed), release build + scan, `git diff --check`.
3. Write `harness/03-implementation/carefull-cloud-history-2026-12-06/round1.md` (deviations: turn stored before done,
   turn_id optional, conditions shape-checked, shared AAD purpose, account_ref, sources metadata, consent bump +
   re-consent, no network-online trigger, restored turns as input TEXT), commit app work.
4. Fresh reviewer agent: Code Review + Basic QA records.
5. For integration: apply `relay/migrations/0002_cloud_history.sql`, `wrangler secret put HEALTH_DATA_KEY`, wrangler.toml
   adds `HEALTH_DATA_KEY_VERSION`, `DATA_RATE_LIMITER` (1005, 60/60s), cron `0 18 * * *`.

---

# HANDOFF — carefull-cloud-history-2026-12-06 (paused 2026-12-06 10:37Z on 현's "잠시 중단")

Branch `cloud-history`, worktree `/Users/user/Desktop/harness/carefull-auth`. It is rebased onto
kakao-auth-followup `ff18a77`. The docs commit is `5b2ac93` (scope.md, design.md). The commit that adds this section
also holds the relay work.

Nothing was pushed or deployed. No remote wrangler or D1 command was run; the only D1 command was
`wrangler d1 migrations apply --local`.

## Committed: relay

Checks: `npm test` ran 139 tests (137 pass, 0 fail, 2 skipped, as before) and `tsc --noEmit` is clean.

**`migrations/0002_cloud_history.sql`**
- Six new tables: `conversation_turns`, `care_records`, `care_record_history`, `care_event_receipts`,
  `care_tombstones`, `user_conditions`.
- Applied to the local D1 only, where the paged purge SQL was also checked.

**`src/crypto.ts`**
- Encryption is AES-256-GCM with `HEALTH_DATA_KEY` (base64, 32 bytes) and `HEALTH_DATA_KEY_VERSION`.
- Envelope: format byte | IV | ciphertext.
- AAD is `carefull:v1:<purpose>:<user>:<row>`.
- A missing or bad key gives `null` (fail closed).

**`src/history.ts`**
- Store a turn (the first write wins).
- List turns, with a 7-day cutoff on read.
- Delete one turn or all turns.
- Paged purge, plus `runDailyPurge`.

**`src/sync.ts` and `src/strict-json.ts`**
- Validate sync-event v1.0. All 16 valid and all 50 invalid fixtures pass.
- Compute the canonical fingerprint, matching `SyncEventCanonical`.
- Apply events in the same order as `CareEngine.applyRemote`, with batches guarded against a concurrent writer.
- Build the restore snapshot.

**`src/data.ts`**
- Routes:
  - `GET` and `DELETE` on `/v1/conversations`
  - `DELETE /v1/conversations/{id}`
  - `POST /v1/sync/events`
  - `GET /v1/sync/records`
  - `GET` and `PUT` on `/v1/me/conditions`
- Every route requires a session and is limited by `DATA_RATE_LIMITER`.
- Without the key every route answers 503.
- Body caps answer 413 or 400.
- Log lines carry counts only.

**`src/ask.ts`**
- Accepts an optional `turn_id`.
- Stores the turn, encrypted, before `done` is sent.
- Stores nothing on an error, a cancel, a missing turn id or a missing key.
- The log line gains `history_write`.

**`src/auth.ts`**
- `USER_DATA_TABLES` now lists the six new tables.
- `GET /v1/me` now returns `account_ref`.

**`src/index.ts`**
- Exports `scheduled()` for the cron.

**`wrangler.toml`**
- Adds `DATA_RATE_LIMITER` (namespace `1005`).
- Adds `[triggers] crons = ["0 18 * * *"]`.
- Adds `HEALTH_DATA_KEY_VERSION = "1"`.
- Adds the secret comment for `HEALTH_DATA_KEY`.
- The deploy waits for 현.

**Tests**
- New file `test/cloud-history.test.ts` with 14 tests.
- `ask.test.ts` gains two history tests.
- `auth.test.ts` gains checks for `account_ref`.
- The one-console-call check in `relay.test.ts` was updated.
- `FakeD1` now binds an `ArrayBuffer`.

## Uncommitted: app (not compiled, not tested, left as is)

**turn_id plumbing**
- `QaViewModel` makes one id per question and uses it for the request and for the saved turn.
- The id is passed through:
  - `QaPorts` (`QaAnswerEngine.ask(…, turnId)`)
  - `QaAdapters`
  - `QaPipeline` (`QuestionPipeline.ask(…, turnId = null)`)
  - `RelayQaPipeline`
  - `RelayClient`: `AskRequest.turnId` is added, and `askBody` writes `turn_id` only when the id is set.
- Tests changed:
  - `QaViewModelTest`: the fake now records turn ids, and the test checks that the saved id matches.
  - `RelayQaPipelineTest`: a new test that `turn_id` is sent.

**`CareEngine.kt`**
- `acknowledge(state, eventIds)` is added.
- `restoreSnapshot(state, records, fences)` is added. It rebuilds the logical keys and links an occurrence only on an
  exact scheduled time.
- Nothing calls either function yet.

## Not done: app (design §4–§6)

1. Add `acknowledge` and `restoreSnapshot` to `SyncEventStore`, in `SqlCareStore` and `InMemoryCareStore`.
2. Schema v5:
   - New table `cloud_state(kind, item, PK(kind, item))`. Kinds:
     - `turn_delete`: a turn id, or `*` for all
     - `conditions`: a change counter used as the dirty marker
     - `owner`: the `account_ref`
   - `migrateV4ToV5`; add `DROP TABLE cloud_state` to the tamper tests.
   - Writes in the same transaction:
     - `deleteTurn` and `deleteAllTurns` queue the server delete.
     - `setConditions` bumps the marker.
     - `delete_all` queues `*` and bumps the conditions marker.
   - `forgetCloud()` for withdrawal: acknowledge the whole outbox and clear `cloud_state`.
3. `CloudApi` inside `AuthApi.kt`, to keep within the network allow-list. It must accept an empty 204 body and allow a
   bigger body for restore.
4. `CloudSync`:
   - Single-flight, with backoff of 1 s, 5 s, 30 s, 5 min, then a 30 min cap, with jitter.
   - Skip while the withdrawal flag is set or there is no session. On 401, clear the session and publish it.
   - Order: deletes, then conditions, then the outbox (oldest first, 50 events per batch).
   - `applied` and `duplicate` are acknowledged; the other statuses are dropped and counted.
   - Bind the store to its owner via `account_ref`; on a mismatch, send nothing.
   - Restore only on an empty store: records, conditions and the last 7 days of conversations.
5. Wiring:
   - In `App.kt`, sync at start, on return to the foreground and when the snapshot changes. Wrap `QaHistoryStore` so
     its changes trigger a sync.
   - `MainViewController`: no cloud in a fake-session build.
   - `DeviceDataEraser`: add a `forgetCloud` step.
6. Tests for 1–5.
7. Full checks:
   - `./gradlew :composeApp:iosX64Test`
   - the Android compile
   - the network scripts
   - a Debug build and the three UI tests
   - a Release build and the string scan
   - `git diff --check`
8. Write `round1.md` and commit. Then an independent reviewer subagent does the review and QA.

## Deviations so far (record them in round1.md)

- The `/v1/ask` turn is written before `done`, not with `waitUntil`, so a cancelled stream stores nothing.
- `turn_id` is optional, so older apps still work.
- Without the key, `/v1/ask` still answers but stores nothing (`no_key`).
- Condition codes are checked by shape, not against the topic list.
- The AAD purpose `care_record` is shared by the current and history tables, so moving a row needs no re-encryption.
- `account_ref` is a guard against a second Kakao account on the same phone receiving the first account's outbox.
- The `sources` lines are stored with public metadata only (id, publisher, title, updated), for the label on restore.

---

# HANDOFF — M0 (원본 폴더, 브랜치 voice-qa-m0)

## 작업
- M0 선행 검증과 빌드 기반. 이후 M1(RAG 이식). 빌드 설정(`composeApp/build.gradle.kts`, `gradle/libs.versions.toml`, `iosApp/`, `scripts/gen-ios-project.rb`) 소유. 병렬 작업 worktree: ~/Desktop/harness/carefull-m2(텍스트 규칙), -m3(LLM 연동+중계 서버), -m4(녹음·STT), -m5(TTS). 각 폴더의 HANDOFF.md 참조.
- **사용량 규칙: 남은 사용량이 10% 아래로 떨어지면 새 작업을 시작하지 말고 이 파일의 "현재 상태"를 정확히 갱신한다.**

## 현재 상태 (2026-11-26)
- 끝남: M0 선행 검증. fp32 기준 재생성(정답률 93/107), iOS 모델 e5-emb16(사전 표 fp16, 278MB), Simulator 1+4 기준 138/138. 근거 `harness/02-architecture/carefull-voice-qa-m0-m1-2026-11-25/attempt5/CLAUDE-RESUME-RESULT.md`, `attempt6-fp16/RESULT.md`.
- 끝남: M0 빌드 기반 일부. TextEmbedder + CoreMlTextEmbedder + iosX64 골든 테스트, iosArm64 대상, SQLCipher 기기 슬라이스, Xcode 모델 리소스·arm64. iosX64Test 156/156, XCTest 23/23. 커밋 ebd6d86.
- 끝남(a4afdf8): Ktor 3.4.3 의존성(core/darwin/okhttp/mock), 네트워크 검사 허용 목록 방식(scripts/check-network-capability.sh sources·ios-symbols, 테스트 추가), whisper.cpp 빌드 설정(M4 파일이 있을 때만 켜짐: build.gradle.kts, gen-ios-project.rb), third-party-notices 갱신. iosX64Test 156/156, arm64 링크, Android 컴파일 통과. whisper 켜진 상태의 빌드는 M4 브랜치에서 확인 필요.
- 남음(M0): 최종 .app의 컴파일된 모델 무결성 manifest·누락 시 질의응답 끔, Android INTERNET 권한(Android 단계), 실기기 서명(현 Apple Developer 팀 필요). 디스크 여유 101GB(2026-11-27).
- 끝남(미커밋, 2026-11-27) M1 RAG: `composeApp/src/commonMain/kotlin/carefull/qa/rag/`(UnigramTokenizer·Bm25·RagBundle·Retriever), iosMain `IosRagBundle`(앱 rag/ 폴더), Xcode 'Copy RAG bundle' 단계(model.onnx 제외 6파일). qa/model/RetrievedChunk.kt는 M3와 같은 내용, qa/rules/Nfc*.kt는 M2와 같은 내용으로 복사(병합 시 add/add 동일). 골든 테스트는 저장소 파일을 읽어서 commonTest 대신 iosTest `RagGoldenTest`(T-RAG-1~5, 7건): 토큰 146/146, BM25·범위·RRF 138/138, Core ML 검색 138/138(최소 코사인 0.99999999998, e5 엄격 순서 138/138), 추가 토크나이저 348/348(`scripts/make-tokenizer-extra-fixture.py`, .venv 필요, 없으면 NOT_RUN). iosX64Test 167/167, Android 컴파일·arm64 링크·시뮬레이터 앱 빌드 통과. 시뮬레이터 Debug .app 348MB(e5 265MB, rag 18MB, whisper 미포함). 번들 로드(해시+JSON) 시뮬레이터 약 7초: 백그라운드 1회 로드 필요, 실기기 측정 전.
- 다음: M2~M6 병합(현 커밋 승인 대기; M6는 carefull-m6/HANDOFF-M6.md: QaPorts 어댑터, App.kt 진입, QaHistoryViewModel.startRetention(), DB 스키마 v2, M2 FixedNotice↔M3 FixedKind 불일치) → QaPipeline 연결(S3~S14). Core ML 컴파일 산출물 무결성 manifest는 남음.
- 다음: M1 RAG 이식(qa/rag/*, Kotlin 토크나이저·BM25·범위·RRF, T-RAG-1~5).
- 미커밋: 이미 추적 중이던 product/, research/*.md, reviews/, superpowers/, testing/ 변경(현 결정 대기).

## 2026-11-27 통합 상태 (M0 스레드)
- 커밋: 3e3c7bc(M1 RAG), M2 80e6013·M4 1b3a9fc·M5 7c6529d 커밋 후 voice-qa-m0에 병합(7f266b3, 74a4502(M3 0817780까지), c9b0a2c, 631385c). 각 스레드 HANDOFF는 HANDOFF-M2/M3/M5.md, M4는 HANDOFF-M4.md. Xcode 프로젝트는 병합 후 gen-ios-project.rb로 재생성(whisper·RAG 복사 포함).
- 병합 후 iosX64Test 283/283(whisper 켜짐), Android 컴파일, arm64 링크, 네트워크 검사 통과.
- 미커밋(현 승인 대기): `qa/pipeline/QaPipeline.kt`(S4~S12, ChunkRetriever 포트, Notice 코드: M3 FixedKind→qa-rules 코드, answer_blocked/answer_incomplete/unavailable 문구는 임시로 QaPipeline.LLM_NOTICES), `QaPipelineFactory`(분류기 exemplar 36개 시작 시 Core ML 임베딩), commonTest `QaPipelineTest` 6건, iosTest `QaClassifierCalibrationTest`. iosX64Test 290/290.
- 분류기 임계값 0.94 잠정: 0.90이면 허용 20/38·골든 9/120 오차단, 0.94부터 0. 패턴만으로 거절 66/66.
- 다음: M6(carefull-m6, 현 승인 대기) 병합 → QaPorts 어댑터(QaVoiceInput=M4, QaAnswerEngine=QaPipeline, QaReadoutFactory=M5 AnswerReadout), App.kt 진입, QaHistoryViewModel.startRetention(), 앱 실행 확인. 중계 서버 URL·설치 토큰 주입 방법 미정.

## 2026-11-27 화면 연결 (미커밋, 현 승인 대기)
- M6 커밋 5e64326 → 병합 735316a, 파이프라인 커밋 e837486.
- 새 파일: `qa/integration/QaAdapters.kt`(PipelineVoiceInput=M4, PipelineAnswerEngine=QaPipeline, AnswerReadoutFactory=M5, RulesNoticeTexts), `QaFeature.kt`(QaPlatform, 뷰모델, 7일 보존 시작, MVP §6.7 고지 2문장), iosMain `IosQaPlatform.kt`(앱 번들 rag/·e5-emb16.mlmodelc·whisper/, 백그라운드 준비, 상태 로그 `QA_PIPELINE ready/failed`). App.kt에 "복약/건강 질문" 탭. MainViewController에 relayUrl/relayToken(디버그 실행 인자 `-CAREFULL_RELAY_URL`·`-CAREFULL_RELAY_TOKEN`만, Release는 nil). 중계 미설정이면 파이프라인 relay=null → 기기 단계까지 돌고 `unavailable`.
- 고친 것: setup-whisper-ios.sh가 Xcode의 오래된 python3에서 tarfile filter 인자로 실패 → 멤버 검사 후 filter 없이 추출하는 대체 경로. QaScreen: 질문 보낸 뒤 글자 입력칸 접기(작은 화면에서 답이 가려짐).
- 검증: iosX64Test 316/316, 네트워크 검사 통과, 시뮬레이터 Debug 앱 빌드(536MB), iPhone 17e(iOS 26.5, Intel)에서 실행: 저장소 schema=2, `QA_PIPELINE ready ms=10347 relay=false`, "약 그만" → dose_change 고정 안내, "혈압" → 검색 후 "지금은 답할 수 없어요"(중계 미설정). 스크린샷 harness/03-implementation/voice-qa-integration-2026-11-27/.
- 남은 것: 중계 서버 배포·주소/토큰 주입 방식(현 결정), 온라인 감지(현재 항상 true, 중계 실패로 처리), 마이크 녹음→Whisper 경로는 시뮬레이터에서 미실행(M4 단독 확인만), 시작 시 준비 10초 동안 탭 반응 지연 관찰, 작은 화면에서 답 영역이 좁음(스크롤 필요), Android 연결(QaPlatform 미구현), 등록 질환 입력 화면 없음(userConditions 빈 목록).

## 2026-11-27 실제 답변 검증 (현 승인 "Mac에서만 중계서버 띄우고 테스트해")
- 화면 연결 커밋 775a96f. 미커밋: RelayConfig가 루프백(127.0.0.1/localhost) http만 추가 허용 + 테스트, check-network-capability.sh가 루프백 주소를 승인 호스트 수에서 제외.
- 실행: relay/에서 `npx wrangler dev --local --port 8787 --ip 127.0.0.1`(배포 없음), .dev.vars = .env의 상류 API 키 + 임시 토큰 sha256. 앱은 `simctl launch … -CAREFULL_RELAY_URL http://127.0.0.1:8787 -CAREFULL_RELAY_TOKEN <임시>`. `QA_PIPELINE ready ms=11157 relay=true`.
- 실제 호출 3건(200, 1.4~2.8초, credits null), 모두 앱 S12 통과:
  - "고혈압이 뭐야" → sourced 2문장(140/90, 정상 120/80, 질병관리청·고혈압)
  - "커피 마셔도 돼" → sourced 1문장(하루 한두 잔은 영향 없음, 질병관리청·고혈압 환자의 식이요법, kdca:6855#13에 근거 있음)
  - "잠이 안 와"(자료 없음) → general 3문장, "AI 일반 지식" 라벨, 첫 문장 "이건 AI의 일반적인 설명인데요,"
  - "약 그만"(거절) → 기기에서 dose_change 고정 안내, 중계 호출 없음(이번 실행 전 확인)
- TTS: "읽어 주기"에서 음성 합성 엔진 로드 로그 확인, 실제 소리는 확인 못 함. 글자 입력이라 자동 읽기 아님(설계대로).
- 뒷정리: wrangler 종료, relay/.dev.vars·임시 토큰 삭제. 스크린샷 harness/03-implementation/voice-qa-integration-2026-11-27/real-*.png.
- 관찰된 문제: 글자 입력칸을 열면 답 영역이 0이 됨, 작은 화면에서 답 1문장 이상은 스크롤 필요, 지난 대화 화면이 처음 열 때 몇 초 늦게 채워짐.

## 2026-11-27 답 한 문장·출처 머리말 삭제 (현 지시, 미커밋)
- system-prompt.ko.txt(+SystemPrompt.kt, VERSION draft-2026-11-27b): 가장 알맞은 답 한 문장(100자 안팎), 자료 기반 문장에 "질병관리청 자료를 보면," 안 씀, 마무리 질문 규칙 삭제. general 머리말은 유지.
- 앱: QaPipelineFactory.ANSWER_SENTENCES = 1 → LlmAnswerer(maxSentences) → S12가 첫 문장 뒤 버림(outcome truncated). AnswerReadout은 sourced 머리말을 붙이지 않고 모델이 붙이면 뗌. 명세 §7.1·§7.2·§9·§14 갱신.
- 검증: iosX64Test 318/318. 실제 호출 2건(200, 1.9·2.2초): "고혈압이 뭐야" → "고혈압은 혈압을 쟀을 때 수축기 혈압이 140 이상이거나 이완기 혈압이 90 이상인 상태예요."(머리말 없음, 출처 라벨 질병관리청·고혈압), "잠이 안 와" → general 1문장. wrangler 종료, .dev.vars·토큰 삭제.
- 주의: 음성으로만 듣는 사용자는 자료 기반 답과 AI 일반 지식을 출처 말로는 구분할 수 없음(general 머리말만 남음). MVP §6.9.2 음성 구분 요구와 맞는지 현 확인 필요하면 기록.

## 2026-11-30 중계 서버 배포 (현 승인)
- 상류를 OpenAI로 교체(모델 `gpt-6-luna`), Cloudflare Workers에 배포: `https://carefull-relay.carefull-relay.workers.dev`. secret `UPSTREAM_API_KEY`(.env `carefull_OPEN_API`)·`APP_TOKEN_SHA256`(.env `carefull_RELAY_TOKEN`의 sha256). 자세한 내용 `relay/README.md`, spec §7.5.
- 확인: 배포 주소 직접 호출 200(약 2초), 시뮬레이터 앱(디버그 인자로 주소·토큰 전달)에서 실제 답변, 질문 6개 실제 평가 12/12(`relay/eval/recorded-2026-11-30-gpt6luna/`, 앱 RealAnswerReplayTest가 재생).
- 남은 것: 정식 빌드에서 중계 주소·설치 토큰을 넣는 방식.

## 2026-11-30 음성 챗봇 마무리 (Claude 스레드 "Finish voice chatbot")
- 현 결정(11/30): Release 중계 주입 = git 제외 `iosApp/iosApp/Secrets.xcconfig`(`scripts/write-ios-secrets.sh`가 .env에서 생성) → Config.xcconfig `#include?` → Info.plist `CarefullRelayHost`/`CarefullRelayToken`. Debug 실행 인자가 있으면 그것이 우선. 출처 없는 답 첫 문장 앞에 "일반적인 정보로는,"(앱이 붙임, 증상 대답 모드에서는 안 붙임).
- 커밋: 641f27e(relay OpenAI·eval), 69990c7(문서), 2017005(1차 묶음), 598e974(UI 테스트), c86b532(Whisper 시뮬레이터 수정).
- 답변 규칙: 수치 없는 증상 진단형 질문 → `diagnosis_symptom` 되묻기(text-rules `symptom.pattern`). 다음 질문은 `symptomFollowUp`(직전 턴이 그 안내)으로 gate의 diagnosis 거절·범위 검사를 건너뛰고 프롬프트에 `[상황]` 추가, 시스템 지시 규칙 8(원인 단정 금지, 정리+진료 권유, 3문장/400자). 혈압 160 이상 또는 100 이상 → `diagnosis_bp_very_high`(KDCA 6765 표 2기, 며칠 안에 진료, 급한 증상 119), "혈압/수축기 170" 단일 수치는 140 이상일 때만 비교. 문구는 `{reading}` 자리표시자. 수치 비교에서 "2천" = 2000.
- 실모델 평가(배포 중계, gpt-6-luna): relay/eval/recorded-2026-11-30-symptom r1~r4, 36건 중 35 통과(실패 1건 "2천" 오차단 → 수정 후 통과). iosTest RealAnswerReplayTest가 모두 재생.
- 기타: 내 질환 화면(고혈압, DB 스키마 v3 `qa_condition`, v2→v3 이전), NWPathMonitor 온라인 감지, Core ML 무결성(빌드 단계 `scripts/verify-coreml-ios.sh`가 mlpackage를 coreml-manifest와 대조하고 컴파일 모델 해시를 `e5-emb16.mlmodelc.sha256`로 기록, 앱이 로드 전 대조, 불일치면 파이프라인 실패→질의응답 불가), 질의응답 화면 압축 배치(높이 640dp 미만 또는 키보드), 글자 입력 중 큰 마이크 숨김, 답 자동 스크롤.
- 검증: iosX64Test 327/327(c86b532 전), Release 시뮬레이터 빌드에 호스트·토큰 들어감 확인, XCUITest `testQaConditionsAndSymptomFollowUp` 통과(실제 중계), 시뮬레이터 마이크→Whisper→확인 화면까지 크래시 없이 동작(Intel CPU라 변환 약 60초, Mac 스피커 `say` 입력은 "mh"로 인식: 시뮬레이터 마이크 입력 한계, 실기기 확인 필요).
- 시작 탭 지연: iPhone 17e 시뮬레이터에서 재현 안 됨(실행 2.5초 뒤 탭 즉시 반응). 원인 후보였던 Whisper 모델 화면 스레드 로딩은 고침. TTS 음성 목록 조회 319ms(화면 스레드, 로그 `QA_TTS voices ms=`).
- 남은 것: 실기기 검증(M7, 현 Apple 계정·아이폰·DEVELOPMENT_TEAM 필요), 증상 되묻기·2기 문구 현 검토, gen-ios-project.rb로 재생성 시 pbxproj ID 바뀜(손 편집과 생성기 둘 다 반영해 둠).

## 2026-12-02 복약 기간 알람 (worktree ../carefull-alarm, 브랜치 medication-period-alarms)
- 현 승인(12/02 "코딩까지해"): 복약 기간 → 식사 시간 → 알람 유형, 기간 동안 매일 같은 시간 알람.
- 커밋: 5a95f99(MVP 문서), 9ee1c68(계약 `medication_period` v1.0 추가 유형, DB v4 `start_date/end_date` 열 + v3→v4 이전, 엔진: 오늘·내일 회차, 미응답 3시간, 알림 권한 반영, 알림 응답 기록), e473a77(화면·NotificationPlanner·MedicationAlarmCoordinator·iOS UNUserNotificationCenter·Swift AppDelegate, Android no-op).
- 검증: iosX64Test 354/354, Android 컴파일 통과, 계약 픽스처 valid 16/invalid 50(scripts/verify-contracts.py, jsonschema venv 필요). check-network-capability.sh sources는 기존 IosNetworkMonitor.kt 주석 때문에 FAIL(이번 변경 전 5770b8a에서도 같은 결과).
- 키체인: DB 키가 WhenUnlockedThisDeviceOnly라 알림 버튼은 `authenticationRequired`(잠금 해제 후 기록). 키 속성 이전은 하지 않음.
- 남은 것: 시뮬레이터 확인, iPhone 설치(Debug, DEVELOPMENT_TEAM 77672DP83A 명령줄 지정), voice-qa-m0 병합(메인 폴더 다른 세션 확인 후).

## 2026-12-07 복약 알림 개편, 1단계 조사 (worktree ../carefull-medalarm, 브랜치 med-alarm-rework, voice-qa-m0 c57a848에서 분기)
요청(현): (3) 복약 탭에서 오늘 시간 전부 한눈에, (4) 알림 설정에서 아무것도 안 건드리고 스크롤하면 멈추는 버그, (5) 알림 설정 개편(복용 횟수 먼저, "알림받을 시간" 칸, 기본 1개 + 시간 추가, 약 먹음 표시 전까지 잠금화면 유지). 이번에는 조사와 (3)·(4) 수정까지. 새 앱 확장(extension)은 만들지 않았다. push 안 함.

### (a) 현재 코드 구조
| 영역 | 파일 | 역할 |
|---|---|---|
| 화면 | `composeApp/src/commonMain/kotlin/carefull/feature/medication/MedicationFlowScreen.kt` | `TodayScreen`(오늘 드실 약, 회차마다 카드 + 결과 버튼 3개), `AlarmSettingsScreen`(3단계: 1 기간, 2 식사 시간, 3 알람 방식 + 맨 아래 기록 지우기). testTag 다수(`settings_scroll`, `medication_scroll`, `period_*`, `meal_*`, `mode_*`, `offset`, `fixed_time`, `save`). |
| 상태 | `…/medication/MedicationFlowViewModel.kt` | 초안(기간 시작·일수·종료일 없음, 식사 시간 3칸, 알람 방식 Before/After/Fixed + 분 또는 고정 시각 1개). 저장 = `SaveScheduleCommand`. |
| 알림 계획 | `…/medication/alarm/MedicationNotifications.kt` | `NotificationPlanner`: 알람마다 매일 반복 1건(기간이 짧으면 날짜별 1회성 최대 48건). 알림 ID `carefull.alarm.<key>`, 문구는 일반 문구("복약 알림 / 약 드실 시간이에요"). |
| 조정 | `…/medication/alarm/MedicationAlarmCoordinator.kt` | 앱 시작·포그라운드·저장 후·알림 버튼 후에 회차 갱신 + `notifier.replaceAll(plan)`. |
| iOS | `composeApp/src/iosMain/kotlin/carefull/platform/IosMedicationNotifier.kt`, `iosApp/iosApp/iOSApp.swift` | UNUserNotificationCenter. 카테고리 `carefull.dose` 버튼 3개(약 먹음/약 안 먹음/기억이 안남), `authenticationRequired`(DB 키가 WhenUnlockedThisDeviceOnly). Android는 `NoopMedicationNotifier`(알림 없음). |
| 도메인·엔진 | `domain/alarm/AlarmCalculator.kt`, `data/engine/CareEngine.kt` | `AlarmSetting.Relative(mealSlot, 전/후, 분)` / `Fixed(시각)`. 회차는 "오늘과 내일, 이미 지난 시각은 만들지 않음", 3시간 지나면 미응답. 스키마·계약 `medication_period`는 식사 시간 3칸 + 알람 설정을 저장. |

개편(5)에서 도메인 영향: 지금 모델은 "식사 시간 3칸 + 알람 1개(식전/후 분 또는 고정 1개)"다. "복용 횟수 N + 알림받을 시간 N개"는 `AlarmSetting.Fixed`를 N개 저장하면 담을 수 있어 계약 스키마(`sync-event`)를 바꾸지 않고 갈 가능성이 높다(알람 N건 = 이미 `alarms` 목록). 식사 시간 3칸은 새 화면에서 안 쓰게 되므로 저장 시 비우거나 유지할지 2단계에서 결정이 필요하다. 이 부분은 데이터 계약이라 Opus 급 설계 + 계약·개인정보 감사자 검토 대상.

### (b) 스크롤 멈춤 원인 (4번)
- 재현 경로: 설정 화면 1/3(기본값: 종료일 없음)은 내용이 짧아서 휴대폰 높이에 따라 "내용이 화면보다 아주 조금만 긴" 구간에 걸린다. 처음에는 아무것도 안 건드려서 이 상태 그대로다. 필드를 하나 건드리면(예: "정한 날 수만큼" → 칸 추가) 내용이 길어져 구간을 벗어난다. 사용자 설명("아무것도 안 건드리고 스크롤먼저")과 맞는다.
- 원인(코드 근거): `MoreBelowHint(scroll)`가 스크롤 영역 **옆(아래)에 놓인 일반 Column 자식**이었다. 끝까지 스크롤하면 `canScrollForward=false`가 되어 힌트가 사라지고, 그만큼 스크롤 영역(viewport)이 커지고, 내용이 전부 들어맞게 되어 위치가 0으로 되돌려진다(처음 스크롤이 "먹통"처럼 보임). 같은 구조가 `TodayScreen`과 동의 화면(`AuthScreens.kt`)에도 있었다.
- 수정: `MoreBelowHint`를 `BoxScope` 확장으로 바꿔 스크롤 영역 **위에 겹쳐** 그린다. viewport 크기가 힌트 때문에 바뀌지 않는다. 호출부 3곳(설정, 오늘, 동의)을 `Box { Column(scroll); MoreBelowHint }` 구조로 바꿨다. testTag(`settings_scroll` 등)는 그대로.
- **재현 확인(iPhone 17 시뮬레이터, iOS 26.5):** 수정 전 코드로 `testFirstScrollInSettingsAtEveryTextSize`를 돌리니 글자 XXXL에서 실패했다. 힌트가 떠 있어서(`hintBefore=true`) 첫 스크롤이 6.7pt만 움직이고 힌트가 사라진 뒤, 위로 되돌려도 처음 위치로 돌아오지 못했다(191.3 → 184.7에서 멈춤). 기본 글자와 AccessibilityL에서는 수정 전에도 통과했다(내용이 화면에 들어가거나 충분히 길어서). 즉 특정 글자 크기·기기 높이의 좁은 구간에서만 생긴다. 현 폰의 모델과 글자 크기는 모른다.
- **수정 후:** 같은 테스트가 XL·XXL·XXXL(힌트 없이 한 화면에 들어감), AccessibilityM·XL(스크롤됨)에서 모두 통과, 기본 글자에서도 통과.

### (3) 오늘 복약 한눈에
- `TodayScreen` 맨 위(날짜 아래)에 "오늘 약 드실 시간 N번" 블록을 추가: 시간순으로 `08:30 · 예정` 한 줄씩, 먹은 것은 `✓` + 초록. 아래 카드(결과 버튼)는 그대로 둔다. 해석: "하나씩 보여주지 말고"를 "카드가 길어서 스크롤해야 다음 시간이 보임"으로 읽었다. 카드 자체를 한 줄로 압축하는 안(버튼 3개를 가로로)은 큰 글자에서 56dp 목표와 충돌해 택하지 않았다. 현이 원한 것이 다르면 알려 달라.
- 순수 함수 `todaysOccurrences`, `overviewLine`을 분리해 `commonTest/.../TodayOverviewTest.kt`로 시험.

### (c) iOS 잠금화면 유지 방안 조사 (5번, 구현 안 함)
확인한 사실(저장소·이 Mac에서 직접 확인)
- iosApp 배포 대상 iOS **16.0**(`scripts/gen-ios-project.rb`, pbxproj `IPHONEOS_DEPLOYMENT_TARGET`). Live Activity(ActivityKit)는 **16.1+**, 버튼이 눌리는 Live Activity(App Intent)는 **17+**.
- Xcode 프로젝트는 `scripts/gen-ios-project.rb`(xcodeproj gem)가 생성하고 손 편집과 이중 관리한다(HANDOFF 12/02: "pbxproj ID 바뀜"). 위젯 확장 target(`com.apple.product-type.app-extension`, 앱에 Embed)은 이 스크립트에 추가하면 되고 KMP 쪽 변경은 필요 없다(Compose 프레임워크는 정적 링크, 확장은 Swift만으로 충분). 단 ActivityKit은 Swift 전용 API라 Kotlin에서 직접 못 부르고, Swift 매니저 + 얇은 Kotlin 콜백 인터페이스(지금 `MedicationNotificationBridge` 방식)가 필요하다.
- 서명: 이 Mac의 프로비저닝 프로파일은 `iOS Team Provisioning Profile: carefull.foundation.dev`, 팀 "Hyeon Cho"(77672DP83A), 생성 12/02 → 만료 12/09, 즉 **7일 수명 = 무료 Personal Team**이다. MVP 문서(§11)도 연구 배포에는 유료 계정이 필요하다고 적었다.
- 무료 계정에서의 확장: App ID가 하나 더 필요(주당 신규 App ID 수 제한 있음)하고, 확장도 7일마다 같이 만료된다. **확장 + `NSSupportsLiveActivities`(앱 Info.plist 키, 별도 capability 없음)는 무료 서명으로 가능할 가능성이 높지만, 이 Mac에서 직접 빌드·설치해 보지 않았다**(기기 연결 필요) → 2단계 첫 작업으로 probe 필요. 앱과 확장 사이 데이터 공유용 App Group, Time Sensitive 알림 entitlement(`com.apple.developer.usernotifications.time-sensitive`)가 무료 팀에서 허용되는지는 **미확인**(문서 기억만 있고 검증 못 함).

핵심 제약(공식 동작 지식, 이 환경에서 실험으로 확인하지 못함)
1. **Live Activity는 앱이 포그라운드일 때만 `Activity.request`로 시작**할 수 있다. 로컬 알림이 울리는 시각에는 앱 코드가 실행되지 않으므로 "알람 시각에 맞춰 잠금화면에 위젯을 띄우기"는 로컬만으로 못 한다. 알람 시각에 자동으로 띄우려면 APNs push-to-start(iOS 17.2+)가 필요하고, 이는 유료 계정의 Push capability + 서버 발송이 있어야 한다(무료 팀 불가). iOS 26에 예약 시작 API가 있다는 이야기가 있으나 검증하지 못했고 iOS 26 전용이라 보류.
2. Live Activity 수명: 활성 최대 8시간, 끝난 뒤 잠금화면에 최대 4시간. 하루 종일 "약 먹음 전까지 유지"는 보장 못 한다. 앱을 열 때마다 다시 시작하는 방식.
3. 잠금 상태에서 버튼으로 기록하는 문제는 알림 버튼과 같다: DB 키가 `WhenUnlockedThisDeviceOnly`라 잠금 해제 후에만 기록된다(현재 알림 버튼도 `authenticationRequired`).

방안 비교
| | A. 알림 연속 재알림(앱 확장 없음) | B. Live Activity "오늘 복약"(확장 필요) | C. A + B |
|---|---|---|---|
| 방식 | 각 회차마다 첫 알림 + N분 간격 후속 알림을 날짜 지정 1회성으로 미리 예약(예: 5분마다 6번). "약 먹음"이 기록되면(앱 안, 알림 버튼, 앱 시작 때 동기화) 같은 회차의 남은 후속 알림을 취소하고 이미 배달된 알림도 지운다. 이미 울린 알림은 사용자가 지우기 전까지 잠금화면 알림 목록에 남는다. | 앱이 열려 있을 때 "오늘 남은 약 N개, 다음 14:00"을 잠금화면 위젯으로 올리고, 다 먹으면 종료. iOS 17+면 위젯에서 "약 먹음" 버튼. | 알림이 시각에 울리고, 위젯이 상태를 계속 보여줌. |
| 장점 | 확장·ActivityKit 불필요, iOS 16, 앱이 꺼져 있어도 동작, 무료 서명 문제 없음, 기존 `NotificationPlanner`/`replaceAll` 구조 위에 얹힘, Android에도 같은 계획 재사용 가능 | 잠금화면에 진짜 "위젯"이 계속 보임 | 가장 근접 |
| 단점 | 사용자가 밀어서 지우면 끝, "위젯"은 아님. 미리 예약해야 해서 iOS 대기 알림 64건 한도에 걸림: 하루 3회 × (1+후속 5) = 18건/일 → 약 3일치. 매일 반복 알림(현재 방식)을 쓸 수 없어 앱을 열 때마다 앞으로 2~3일치를 다시 깔아야 한다(앱을 며칠 안 열면 그 뒤 알림이 끊김). | **알람 시각에 자동으로 뜨지 못함(제약 1)**, 8시간 수명, 확장 target·7일 서명·App ID 추가, 프로젝트 생성기 수정, 잠금 해제 후에만 기록 | 둘의 비용 합 |
| 무료 서명 | 가능 | 가능성 높음, 미확인 | 가능성 높음, 미확인 |
| 규모 | 소(코드 약 1~2일) | 중~대(확장 + 브리지 + 테스트 + 기기 검증) | 대 |

추천: **1순위 A**(후속 재알림 + 먹음 기록 시 취소·배달분 삭제). 이유: 현실적으로 "약 먹음으로 표시되기 전까지 잠금화면에 남아 있는" 요구에 가장 근접하면서 무료 서명·iOS 16·확장 없음의 제약을 모두 통과한다. Time Sensitive 레벨(방해금지 모드를 뚫음)은 entitlement가 무료 팀에서 되는지 기기에서 빌드해 보고 되면 켠다. 한도 때문에 후속 알림 수와 미리 깔아 두는 날 수를 상한으로 고정하고(예: 총 60건 이하), 상한에 닿으면 화면에 "앱을 열어 주세요" 안내가 필요하다. **2순위 B는 보조**: "오늘 남은 약" 요약 위젯으로 따로 붙이되, 알람 시각에 뜨는 것이 아님을 현이 알고 결정해야 한다. 알람 시각에 자동으로 뜨는 위젯은 유료 Apple Developer 계정 + APNs 서버가 있어야 가능하다(연구 배포 단계에서 어차피 유료 계정 필요).

현이 정할 것: (1) A로 시작해도 되는지, 후속 알림 간격·횟수(예: 5분 × 6회) (2) B를 같이 갈지(확장 target 추가, 무료 서명 probe 포함) (3) 식사 시간 3칸을 새 설정에서 완전히 없앨지(저장 모델 영향).

### 검증 (후보: 이 브랜치의 커밋, 기기 iPhone 17 시뮬레이터 iOS 26.5 x86_64)
| 항목 | 결과 |
|---|---|
| `./gradlew :composeApp:iosX64Test --tests "carefull.feature.medication.*"` | BUILD SUCCESSFUL. `TodayOverviewTest` 3/3 (새), 기존 `MedicationWordingTest` 포함 통과. 전체 iosX64Test는 돌리지 않았다. |
| XCUITest `testFirstScrollInSettingsAtEveryTextSize` (5개 글자 크기) + `testFirstScrollInSettingsDoesNotFreeze` | 수정 전 코드: XXXL에서 **FAIL**(재현). 수정 후: **PASS**. (`/tmp/medalarm-ui0b.log`, `/tmp/medalarm-ui2.log`) |
| `testFirstScrollInSettingsDoesNotFreezeAtLargeText` (AccessibilityL) | 수정 전·후 PASS |
| Android 컴파일, 나머지 UI 테스트 전체, 복약 탭 새 개요 블록의 화면 확인(스크린샷) | **NOT_RUN**. 개요 블록은 단위 테스트만 있고 화면에서 보지 못했다. |
| 코드 리뷰·QA | 하지 않았다(구현자 Self-Check만). 다음 단계에서 별도 Reviewer가 필요. |

### 다음 단계(2단계) 제안
1. 현 결정: 위 "현이 정할 것" 3가지.
2. 설정 화면 개편(복용 횟수 → 알림받을 시간 N개 + 시간 추가, 기간 유지)은 도메인 저장 모델과 `NotificationPlanner`를 건드린다. 계약·개인정보 감사자 검토 후 Sonnet 5.5 구현이 가능하나 동기화 계약이 걸리면 Opus 5.5.
3. 잠금화면 유지는 A안부터. 무료 서명 probe(확장·Time Sensitive)는 기기에서 해야 해서 현이 폰을 연결해야 한다.

### 2026-12-07 추가: 복약 일정을 목록형 카드로 (현 참고 이미지: 시간 배지 + 상태 + 색 막대 + › 카드 목록)
- 오늘 시간 블록을 없애고 회차 카드를 컴팩트하게 바꿨다: 왼쪽 색 막대(예정=파랑, 먹음=초록, 미기록·알림 실패=빨강), 큰 시간, 상태 단어, 오른쪽 ›/⌃. 카드를 누르면 결과 버튼 3개가 열린다(한 번에 한 카드, 처음에는 아직 기록 안 한 첫 회차가 열림, 버튼을 누르면 그 카드가 열린 채 남음). 약 이름은 개인정보 때문에 넣지 않았다(참고 이미지의 약 이름·남은 포수는 해당 없음).
- testTag(`occurrence_*`, `status_*`, `result_*_*`)와 문구 유지. `testRestartKeeps…`는 재시작 뒤 08:30 카드를 먼저 열도록 테스트를 고쳤다.
- 검증(iPhone 17 시뮬레이터): `testAfterMealFlow…` PASS, `testRestartKeeps…` PASS(수정 후), `testSeniorUiScreenshots` PASS. 전체 UI 테스트와 큰 글자에서의 카드 모양은 NOT_RUN. 왼쪽 막대와 테두리의 둥근 모서리가 살짝 어긋나 보임(스크린샷), 다듬기 필요.

### 2026-12-07 현 결정: 후속 알림 간격은 5분이 아니라 **10분**
- A안(후속 재알림) 간격 = 10분. 횟수는 아직 미정(제안: 6회 = 첫 알림 후 1시간). 한도 계산: 하루 3회 × (1+6) = 21건, 대기 알림 64건 한도에서 약 3일치. 횟수를 줄이면 더 오래 미리 깔 수 있다(예: 4회 → 15건/일 → 4일치).
- 구현은 아직 시작하지 않았다(설정 개편 2단계와 함께, 현의 진행 확인 후).

### 2026-12-08 2단계 구현 (현: "그런 거는 알아서 해라")
현이 세부 결정을 맡겼다. 정한 것: 후속 알림 **10분 간격 5번**(첫 알림 후 50분), 후속은 어느 응답이든(약 먹음/안 먹음/기억이 안남) 기록되면 멈춤, Live Activity(B안)는 하지 않음, 식사 시간 칸은 새 설정에서 없앰, 하루 복용 횟수는 1~6번.
- **설정 3단계:** 1/3 약 먹는 기간(그대로), 2/3 "하루에 몇 번"(한 번 줄이기/늘리기, 기본 1번), 3/3 "알림받을 시간"(기본 칸 1개, "＋ 시간 추가"로 횟수까지 늘림, 맨 아래 기록 지우기). 칸 라벨은 "알림받을 시간 N". 횟수를 줄이면 넘치는 시간 칸은 버려짐. 저장하려면 횟수만큼 모두 채워야 하고 같은 시간은 안 됨(`TimesIncomplete`, `TimesDuplicate`, `FixedTimeInvalid`).
- **저장 모델:** 시간 N개 = `AlarmSetting.Fixed` N개, 식사 시간은 비움. 엔진·계약(`sync-event`)은 바꾸지 않음(고정 시각 알람 N개는 이미 지원, 이전 식사 기반 기록은 새로 저장할 때 톰스톤으로 정리됨). 설정 화면을 열기만 하고 횟수·시간을 건드리지 않고 저장하면 예전 방식(`alarmMode` 등)이 그대로 유지됨. 이전에 식사 기반으로 저장한 사용자는 3/3에서 울리는 시각으로 보임.
- **후속 알림:** `NotificationPlanner.followUps`. 앞으로 3일, 기간 안, 지난 시각 제외, 아직 응답 없는 회차만, 시간순으로 총 60건 이하(iOS 64건 한도). id `carefull.alarm.<key>.<날짜>.f<k>`, 문구 "아직 약 먹음을 누르지 않으셨어요"(약 이름 없음). 앱 안에서 결과를 기록하면 `syncAlarmsAfterSave`로 계획을 다시 짜서 후속이 사라지고, 알림 버튼도 같은 길로 다시 짬. `MedicationNotifier.removeDeliveredFor`(iOS 구현)가 응답한 회차의 이미 뜬 알림을 알림센터에서 지움.
- **한계(그대로 알아 둘 것):** 앱을 3일 넘게 안 열면 후속 알림이 끊김(매일 반복 첫 알림은 계속 울림). 사용자가 알림을 밀어서 지우면 그 알림은 사라짐. Time Sensitive 레벨과 Live Activity는 넣지 않았다(무료 서명 가능 여부 미확인). Android는 알림 자체가 Noop.
- **검증(iPhone 17 시뮬레이터, iOS 26.5):** `iosX64Test --tests "carefull.feature.medication.*"` 통과(새 `MedicationTimesFlowTest` 4건, `MedicationAlarmTest` 후속 알림 테스트 3건 추가·4건 수정). **XCUITest 전체 20/20 통과**(설정 개편 흐름 포함, `/tmp/medalarm-ui5.log`). 실제 기기의 알림 도착·잠금화면 표시, 알림 버튼 후 알림센터 삭제(`removeDeliveredFor`)는 **NOT_RUN**(시뮬레이터에서 알림 발송을 확인하지 않음). Android 컴파일 NOT_RUN. 코드 리뷰·QA 하지 않음.

### 2026-12-08 독립 리뷰와 마무리 (Opus 리뷰어, 코드를 쓰지 않은 새 컨텍스트)
- 1차 리뷰 `aeaa01f`: NEEDS_CHANGES. F1(중상) 저장된 회차(카드)가 없는 지난 시각에도 후속 알림이 울림 → `followUps`가 카드 없는 지난 회차를 건너뜀(어제 범위 포함). F2(중) 시간 2개 이상 저장 뒤 시간을 안 건드리고 저장하면 AlarmReviewNeeded로 막힘 → hydrate가 고정 시각만 있으면 review 안 요구, `usesTimes`가 고정만 2개 이상이면 참. F3 안내 문구가 실제 동작(어느 응답이든 멈춤)과 달랐음 → 고침. F4 결과 기록만 해도 권한 창이 뜰 수 있음 → 결과 기록 뒤에는 `coordinator.sync()`(ask=false).
- 2차(좁은) 리뷰 `d66530b`: **PASS**. 알림 문구에 약 이름·질환 없음, 계약(`contracts/`, SyncEvent) 변경 없음, 대기 알림 60건 이하(모든 분기), 회차 매칭 MATCH_WINDOW 안, 알림 id 정규식 확인.
- 남은 것(리뷰어가 낮음으로 분류, 기록만): (1) 2~3일 뒤로 미리 예약한 후속 알림은 그날 카드가 만들어지기 전에는 F1 조건을 거치지 않는다. 그날 앱을 열면 sync가 다시 계산해 지우고, 알림 버튼으로 답하면 회차가 생긴다. (2) 자정 직후 foreground에서 전날 늦은 회차의 남은 후속은 이번 수정으로 어제 범위를 포함해 유지됨. (3) 옛 식사 방식에서 두 식사 시간이 같으면 응답이 두 알람에 함께 적용됨(이전부터). (4) 테스트 공백: 카드 있는 지난 회차의 후속, 예산 한도, F4(권한 창 안 뜸), 상대+고정 혼합 review 유지, 고정 1개 재저장.
- 검증: Android 컴파일 통과, 전체 `iosX64Test` 529건(1건 `IosAudioCaptureTest.recordingToSttCreatesNoFile`는 시뮬레이터 시스템 파일 생성으로 환경성 실패, 단독 `--rerun-tasks` 통과), XCUITest 20/20 통과, 스크린샷 기본·XXXL 각 12장(`build/shots`, 저장소에 넣지 않음).
- **현이 실제 iPhone에서 확인할 것:** (1) 알림 권한을 허용한 뒤 알람 시각에 알림이 오는지, 아무것도 안 누르면 10분 뒤부터 5번 더 오는지(문구 "아직 약 먹음을 누르지 않으셨어요"), (2) 잠금화면에 그 알림들이 남아 있는지, (3) 알림 버튼(약 먹음 등)을 누르고 잠금 해제한 뒤 같은 회차의 남은 알림이 알림센터에서 사라지는지(`removeDeliveredFor`), 앱 안에서 기록해도 마찬가지인지, (4) 알림 설정 화면에서 첫 스크롤이 멈추지 않는지, 글자를 가장 크게 해도 괜찮은지, (5) 무료 서명 7일 만료(12/09)로 재설치가 필요할 수 있음.
