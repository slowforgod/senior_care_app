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
