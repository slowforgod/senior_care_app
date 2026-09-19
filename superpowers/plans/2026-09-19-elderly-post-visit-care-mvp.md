# Elderly Post-Visit Care MVP Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 한 달 안에 Galaxy S24에서 음성·문서 입력부터 화면 확인, 오프라인 기록, 출처 표시 케어 카드, 질문 실험 로그, 진료 준비 요약까지 이어지는 개발자 검증용 Android 수직 흐름을 완성한다.

**Architecture:** Android 앱은 온디바이스 STT/OCR, 확인 UI, Room 기반 암호화 로컬 저장과 멱등 동기화를 담당한다. Python FastAPI 서버는 Firebase 인증, 교체 가능한 구조화 모델, 승인 문서 RAG, 질문 선택, 요약 생성을 담당한다. 모든 모델 출력은 JSON Schema 검증과 사용자 확인을 거쳐야 확정 기록이 된다.

**Tech Stack:** Kotlin, Jetpack Compose, Android Credential Manager, Firebase Auth, Room, WorkManager, Android SpeechRecognizer, ML Kit Text Recognition v2, FastAPI, Pydantic, PostgreSQL, pgvector 또는 동등한 로컬 벡터 저장소, pytest, JUnit, Compose UI Test, JSON Schema, Python 기반 LoRA fine-tuning 도구.

**Spec:** `docs/superpowers/specs/2026-09-19-elderly-post-visit-care-design.md`

## Global Constraints

- AI는 진단, 완치·악화 확정, 처방 변경을 하지 않는다.
- 구조화 후보는 사용자 확인 전 건강 기록으로 저장하지 않는다.
- 제품 의료 지식은 승인 RAG에서만 제공하고 검색 실패 시 답변을 생성하지 않는다.
- 음성 원본은 서버로 보내거나 영구 저장하지 않는다.
- 첫 달에는 실제 참여자의 문서 원본과 OCR 전문을 서버 또는 외부 모델 제공자에게 전송하지 않는다. 서버 VLM 폴백은 구현하지 않는다.
- 첫 달 고혈압·당뇨병 모듈은 합성 데이터에서 `validation_only`로 검증한다. `supported`는 연구윤리·IRB 판단, 적용 동의, 전문가 검토, 질병별 출시 게이트를 모두 충족할 때만 가능하다.
- 숫자 측정값과 복약 결과는 큰 글자 화면의 확정 버튼 없이는 기록으로 저장하지 않는다.
- 자유 RAG 질의와 생성형 쉬운말 변환은 질병별 정책·검색·grounding 출시 게이트 전까지 구현하지 않는다.
- 클라우드 STT, 약 낱알 식별, 의료 지식 SLM, PDF 공유는 구현하지 않는다.

---

## Proposed Repository Layout

```text
android/
  app/src/main/java/com/graduation/aftercare/
    core/{auth,data,network,notifications,ocr,speech,security}/
    domain/model/
    feature/{onboarding,assistant,documents,records,care,summary,settings}/
  app/src/test/
  app/src/androidTest/
server/
  app/{api,auth,domain,repositories,services}/
  tests/
ml/
  schemas/
  data/
  training/
  evaluation/
rag/
  registry/
  documents/
  evaluation/
docs/
  product/
  research/
  superpowers/{specs,plans}/
```

## Week 0 — 외부 의존성과 개발 환경 확인

### Task 0: 연구 참여 전제조건과 실기기 개발 환경을 확인한다

**Files:**

- Create: `docs/research/연구윤리-및-동의-절차.md`
- Create: `docs/testing/week-zero-environment-checklist.md`

- [ ] 소속 기관에 연구윤리·IRB 심의 또는 심의면제 해당 여부를 문의하고 회신을 기록한다. 회신 전에는 실제 참여자 데이터를 수집하지 않는다.
- [ ] 서비스 이용·연구 참여·모델 학습·외부 처리업체 전송의 동의 문구와 철회·삭제 경로를 구분해 초안으로 기록한다. 외부 처리업체가 미정이면 실제 참여자 데이터 전송 경로를 비활성으로 기록한다.
- [ ] 질병별 질문·안전 규칙 검토 전문가 섭외와 승인 문서의 라이선스 문의를 시작하고, 응답 대기 상태를 기록한다.
- [ ] Galaxy S24에서 한국어 `RecognitionSupport`를 확인하고 지원·미지원·오류 결과와 텍스트 폴백을 기록한다.
- [ ] Firebase 프로젝트와 `google-services.json`을 준비하고, HTTPS 개발 서버·PostgreSQL/pgvector·실기기 `/health` 연결을 확인한다. 비밀값과 `google-services.json`은 저장소에 커밋하지 않는다.

## Week 1 — Contracts, Authentication, and Local Recording

### Task 1: Bootstrap the Android and server projects

**Files:**

- Create: `android/settings.gradle.kts`
- Create: `android/build.gradle.kts`
- Create: `android/app/build.gradle.kts`
- Create: `android/app/src/main/AndroidManifest.xml`
- Create: `android/app/src/main/res/xml/backup_rules.xml`
- Create: `android/app/src/main/res/xml/data_extraction_rules.xml`
- Create: `server/pyproject.toml`
- Create: `server/app/main.py`
- Create: `server/app/core/clock.py`
- Create: `android/app/src/main/java/com/graduation/aftercare/core/time/Clock.kt`
- Create: `server/tests/test_health.py`

- [ ] Write `server/tests/test_health.py` expecting `GET /health` to return `{"status":"ok"}`.
- [ ] Run `cd server && pytest tests/test_health.py -q` and confirm it fails because the app is absent.
- [ ] Add the smallest FastAPI app and health route.
- [ ] Run the test again and confirm it passes.
- [ ] Introduce injectable Android and server clocks before adding retention, schedule, and study-phase logic; add unit tests that advance a fake clock without changing device time.
- [ ] Configure a minimal Compose application with JVM and Android versions fixed in Gradle.
- [ ] Exclude health databases, document images, OCR files, and transcript files from Android 11 이하 backup rules and Android 12 이상 cloud-backup/device-transfer extraction rules. Do not rely on `allowBackup` alone.
- [ ] Add a Compose smoke test that renders the locked landing screen.
- [ ] Run `cd android && ./gradlew testDebugUnitTest connectedDebugAndroidTest` on the official test device.

### Task 2: Freeze shared JSON contracts

**Files:**

- Create: `ml/schemas/utterance-candidate.schema.json`
- Create: `ml/schemas/document-candidate.schema.json`
- Create: `ml/schemas/sync-event.schema.json`
- Create: `server/app/domain/schemas.py`
- Create: `server/tests/domain/test_schema_examples.py`
- Create: `android/app/src/main/java/com/graduation/aftercare/domain/model/Candidates.kt`

- [ ] Add failing schema tests for valid BP, glucose, medication status, ambiguous time, prohibited prescription requests, document candidates, sync update revisions, and deletion tombstones.
- [ ] Define fields with explicit nullable/unknown values; do not encode missing values as empty strings.
- [ ] Use `Measurement.values.systolic` and `Measurement.values.diastolic` as the canonical blood-pressure representation. Accept glucose contexts `fasting`, `before_meal`, `after_meal`, `bedtime`, `unknown`; accept only `unknown` for blood pressure in the first MVP.
- [ ] Define `sync-event` with retry idempotency `event_id`, immutable `record_id`, monotonic `revision`, `operation`, and deletion tombstone semantics.
- [ ] Reject unknown enum values while accepting a newer `schema_version` only through an explicit migration.
- [ ] Add golden JSON fixtures used by both Python and Kotlin tests.
- [ ] Run `cd server && pytest tests/domain/test_schema_examples.py -q`.
- [ ] Run `cd android && ./gradlew testDebugUnitTest`.

### Task 3: Implement Google login, app lock, and internal identity

**Files:**

- Create: `android/app/src/main/java/com/graduation/aftercare/core/auth/GoogleAuthRepository.kt`
- Create: `android/app/src/main/java/com/graduation/aftercare/core/security/AppLockManager.kt`
- Create: `android/app/src/main/java/com/graduation/aftercare/feature/onboarding/OnboardingScreen.kt`
- Create: `server/app/auth/firebase.py`
- Create: `server/app/repositories/users.py`
- Create: `server/tests/auth/test_firebase_identity.py`

- [ ] Write server tests that reject missing/invalid tokens and map a valid Firebase subject to one internal UUID.
- [ ] Implement Firebase Admin token verification behind an interface so tests use a fake verifier.
- [ ] Write Android tests for locked, authenticated-unlocked, and fallback-PIN states.
- [ ] Implement Credential Manager Google sign-in and Firebase token exchange.
- [ ] Persist only the internal UUID mapping in the health-data path; assert email/name are absent from repository models.
- [ ] Verify the pre-auth screen exposes no health data.

### Task 4: Add encrypted local records and idempotent sync queue

**Files:**

- Create: `android/app/src/main/java/com/graduation/aftercare/core/data/AfterCareDatabase.kt`
- Create: `android/app/src/main/java/com/graduation/aftercare/core/data/entity/Entities.kt`
- Create: `android/app/src/main/java/com/graduation/aftercare/core/data/dao/RecordDao.kt`
- Create: `android/app/src/main/java/com/graduation/aftercare/core/data/sync/SyncWorker.kt`
- Create: `server/app/api/sync.py`
- Create: `server/tests/api/test_sync_idempotency.py`

- [ ] Write tests proving the same `event_id` is stored once when posted twice, a next valid revision updates one `record_id` while retaining history, and a tombstone rejects late events.
- [ ] Define first-slice entities for care episode, source document, extraction candidate, confirmed measurement, medication event, daily observation, sync event, and deletion tombstone. Add later-domain entities only when their owning task needs them.
- [ ] Store candidate and confirmed domain records separately. Ensure care, summaries, and question selection query confirmed records only.
- [ ] Add encryption key handling through Android Keystore; never hard-code a key.
- [ ] Implement WorkManager retry with exponential backoff and server-side idempotency.
- [ ] Test airplane-mode creation, app restart, network recovery, no duplicate server record, update after offline correction, local-first episode deletion, and late-event rejection after tombstone.

## Week 2 — Voice, OCR, Confirmation, and Medication Flow

### Task 5: Implement runtime-checked on-device Korean speech input

**Files:**

- Create: `android/app/src/main/java/com/graduation/aftercare/core/speech/OnDeviceSpeechRecognizer.kt`
- Create: `android/app/src/main/java/com/graduation/aftercare/core/speech/KoreanTextSpeaker.kt`
- Create: `android/app/src/main/java/com/graduation/aftercare/feature/assistant/AssistantViewModel.kt`
- Create: `android/app/src/main/java/com/graduation/aftercare/feature/assistant/AssistantScreen.kt`
- Create: `android/app/src/test/java/com/graduation/aftercare/core/speech/SpeechSupportTest.kt`

- [ ] Add tests for supported, unsupported, and runtime-error states.
- [ ] Query `RecognitionSupport` before enabling Korean voice input.
- [ ] Request on-device recognition only; never fall back silently to network recognition.
- [ ] When unsupported, show text and manual controls with the same functions.
- [ ] Add Korean `TextToSpeech` with an explicit on/off control; test unavailable-language and disabled-output states.
- [ ] Discard audio buffers immediately after transcript delivery and verify no audio path is persisted.
- [ ] Record only device model, Android version, recognizer availability, locale support, and latency as non-audio diagnostics.

### Task 6: Build the replaceable structure-model API

**Files:**

- Create: `server/app/api/structure.py`
- Create: `server/app/services/structure/base.py`
- Create: `server/app/services/structure/prompt_model.py`
- Create: `server/app/services/structure/validator.py`
- Create: `server/tests/services/test_structure_service.py`

- [ ] Write failing tests for exact BP/glucose numbers, three medication states, relative time, multi-fact input, ambiguity, and prescription-change request.
- [ ] Define a `StructureModel` protocol returning a candidate, model ID, prompt version, and latency.
- [ ] Implement the prompt baseline adapter without coupling API routes to one provider.
- [ ] Reject actual participant traffic to an external adapter until its provider, region, retention, training-use setting, contractual safeguards, and consent gate are configured. Use synthetic fixtures for development before then.
- [ ] Validate every output against Pydantic/JSON Schema; convert invalid output to a typed failure, never a partial record.
- [ ] Ensure all candidates set `needs_confirmation=true`.
- [ ] Run the full server test suite.

### Task 7: Add screen confirmation and allowlisted actions

**Files:**

- Create: `android/app/src/main/java/com/graduation/aftercare/feature/assistant/AssistantAction.kt`
- Create: `android/app/src/main/java/com/graduation/aftercare/feature/assistant/ConfirmationCard.kt`
- Create: `android/app/src/test/java/com/graduation/aftercare/feature/assistant/AssistantReducerTest.kt`

- [ ] Write reducer tests for read-now, screen-confirm-before-write, voice-correction-only, and destructive-screen-only actions.
- [ ] Render multi-fact candidates on one screen with per-field correction.
- [ ] Accept “응/아니/수정” only while a candidate is pending as input for correction; do not treat any speech as final confirmation for measurements or medication outcomes.
- [ ] Require a large-text screen button to persist a numeric measurement or medication result.
- [ ] Block account deletion, episode deletion, and prescription changes from voice-only execution.
- [ ] Add large-text and talk-back semantics to every confirmation control.

### Task 8: Implement on-device OCR and document confirmation

**Files:**

- Create: `android/app/src/main/java/com/graduation/aftercare/core/ocr/DocumentOcr.kt`
- Create: `android/app/src/main/java/com/graduation/aftercare/feature/documents/DocumentReviewScreen.kt`

- [ ] Create synthetic medicine-bag and note fixtures with no real personal data.
- [ ] Test extraction of diagnosis raw text, medicine name, dose, timing, frequency, duration, PRN, maximum count, and physician instruction.
- [ ] Integrate bundled Korean ML Kit text recognition.
- [ ] Display OCR text beside per-field candidates and confidence warnings.
- [ ] Do not create a server VLM or actual-participant document-parser path in the first-month scope. OCR failure falls back to visible correction or direct input.
- [ ] Keep an OCR full-text result only in memory for the confirmation UI; persist only required candidate·confirmed fields in encrypted storage. Test that no server request or durable local record contains an image or OCR full text. If a future document structure adapter is approved, feed it only documented allowlisted field payloads.
- [ ] Save confirmed fields only after the large-text confirmation step.

### Task 9: Implement medication scheduling and result states

**Files:**

- Create: `android/app/src/main/java/com/graduation/aftercare/core/notifications/MedicationScheduler.kt`
- Create: `android/app/src/main/java/com/graduation/aftercare/feature/records/MedicationRecordScreen.kt`
- Create: `android/app/src/test/java/com/graduation/aftercare/core/notifications/MedicationSchedulerTest.kt`

- [ ] Write tests for exact prescription time, meal-relative time, PRN, maximum-count display, missed response, and notification failure.
- [ ] Make exact confirmed instructions override meal-derived defaults.
- [ ] Propose 30 minutes before/after user-entered meal time only when instructions contain just `식전/식후`; require confirmation.
- [ ] Do not schedule recurring PRN notifications.
- [ ] Keep user result and notification system state in separate fields.
- [ ] Use generic lock-screen text without disease or drug names.
- [ ] Request `POST_NOTIFICATIONS` at the feature-appropriate point and test denied-permission fallback.
- [ ] Check exact-alarm availability before scheduling; when unavailable, use a clearly documented inexact fallback rather than silently failing.

## Week 3 — Measurements, Approved RAG, and Care Questions

### Task 10: Implement BP, glucose, and daily observation records

**Files:**

- Create: `android/app/src/main/java/com/graduation/aftercare/feature/records/MeasurementScreen.kt`
- Create: `android/app/src/main/java/com/graduation/aftercare/feature/records/DailyObservationScreen.kt`
- Create: `android/app/src/test/java/com/graduation/aftercare/feature/records/MeasurementViewModelTest.kt`

- [ ] Test numeric-only BP/glucose validation and glucose context defaulting to `unknown`.
- [ ] Confirm every voice-derived value with a visible large-text screen action before save.
- [ ] Permit offline writes and recent local trend display.
- [ ] Display dates and recent frequency without “improved/worsened” labels.
- [ ] Store one daily observation per prompt cycle while allowing user-initiated corrections with an audit trail.

### Task 11: Create the RAG source approval registry and ingestion pipeline

**Files:**

- Create: `rag/registry/sources.yaml`
- Create: `rag/registry/schema.json`
- Create: `rag/ingest.py`
- Create: `rag/evaluation/questions.jsonl`
- Create: `server/app/services/rag/retriever.py`
- Create: `server/tests/services/rag/test_registry.py`

- [ ] Add schema tests requiring institution, disease, age target, dates, license, allowed topics, forbidden topics, review status, version, and next review date. Allow absent reviewer and approval date only for `validation_only`; reject a `supported` entry without them.
- [ ] Register only documents whose exact license and version have been checked.
- [ ] Keep source documents or extracted text out of Git when redistribution is not permitted; store a retrieval recipe and checksum instead.
- [ ] Chunk by semantic sections and attach disease/topic/version filters.
- [ ] Build representative, prohibited, and no-evidence evaluation questions separately for hypertension and diabetes.
- [ ] Fail the `supported` disease release gate if any required registry field, expert approval, or participation precondition is missing. Permit `validation_only` registry checks only with synthetic data and no participant exposure.

### Task 12: Add extractive care cards and prepare guarded RAG policy

**Files:**

- Create: `server/app/services/rag/policy.py`
- Create: `server/app/services/care_plan.py`
- Create: `server/tests/services/rag/test_policy.py`
- Create: `android/app/src/main/java/com/graduation/aftercare/feature/care/CarePlanScreen.kt`

- [ ] Write tests that block diagnosis, prescription change/stop/double-dose, unsupported disease care, and missing-evidence answers before any future RAG endpoint is enabled.
- [ ] Build cards from approved static or extractive source segments only; return source title, institution, version/date, and cited chunks for every card.
- [ ] Define `insufficient_approved_evidence` and a pseudonymous coverage gap for the future query endpoint, but do not expose free questions in the first month.
- [ ] Generate structured care cards for hypertension and diabetes only as `validation_only` developer checks until their participant release gates pass.
- [ ] Display source and revision information in the large-text card.

### Task 13: Implement fixed and adaptive question selection

**Files:**

- Create: `server/app/services/questions/fixed.py`
- Create: `server/app/services/questions/adaptive.py`
- Create: `server/app/services/questions/safety_rules.py`
- Create: `server/tests/services/questions/test_question_selection.py`

- [ ] Encode expert-approved questions as versioned data, not model-generated free text.
- [ ] Test that both variants always contain identical mandatory safety questions.
- [ ] Test that adaptive selection may reorder or suppress optional **confirmed** answered items but never mandatory items; a candidate-only item must still be asked.
- [ ] Test two-active-disease merging, semantic duplicate removal, a shared expert-approved question cap, and preservation of mandatory safety questions in both variants.
- [ ] Store source module, question version, variant, shown time, response, skip, and latency.
- [ ] Keep safety rules disabled until reviewer and approval date are present.

## Week 4 — Summary, Research Logging, Privacy, and End-to-End Verification

### Task 14: Generate two visit-summary views from the same records

**Files:**

- Create: `server/app/api/summaries.py`
- Create: `server/app/services/summary.py`
- Create: `server/tests/services/test_summary.py`
- Create: `android/app/src/main/java/com/graduation/aftercare/feature/summary/SummaryTab.kt`
- Create: `android/app/src/main/java/com/graduation/aftercare/feature/summary/ClinicianSummaryScreen.kt`

- [ ] Test chronological inclusion of measurements, medication results, observations, discomfort, and questions.
- [ ] Generate user-friendly and clinician-condensed projections from identical source record IDs.
- [ ] Allow exclusion flags and user notes without mutating source records.
- [ ] Persist model/template version and generated-at time.
- [ ] Offer generation the day before an optional visit date and allow manual generation anytime.
- [ ] Persist the last generated care card and each summary projection locally with its source version; in airplane mode show the last stored projection read-only and label new generation as online-only.

### Task 15: Add exploratory crossover experiment logging

**Files:**

- Create: `server/app/api/experiments.py`
- Create: `server/app/domain/experiment.py`
- Create: `server/tests/api/test_experiment_events.py`
- Create: `docs/research/단일-참여자-교차-연구-프로토콜.md`

- [ ] Define fixed 7-day then adaptive 7-day phases without randomization claims.
- [ ] Before participant enrollment, record the approved burden instrument, its questions, collection method, and collection time in the protocol.
- [ ] Record shown, answered, skipped, and response-latency counts; define missingness as planned daily-question nonresponse and report measurement record counts separately.
- [ ] Exclude transcript text and direct health values from analytics events.
- [ ] Add protocol wording that prohibits general superiority claims and explains that the fixed-then-adaptive order is confounded by time, adaptation, and fatigue.
- [ ] Add an optional mock-scenario usability test section for outside users.

### Task 16: Implement retention, deletion, and audit behavior

**Files:**

- Create: `android/app/src/main/java/com/graduation/aftercare/core/data/retention/RetentionWorker.kt`
- Create: `server/app/services/deletion.py`
- Create: `server/tests/services/test_episode_deletion.py`
- Create: `android/app/src/androidTest/java/com/graduation/aftercare/DeletionFlowTest.kt`

- [ ] Test unconfirmed image deletion 24 hours after capture, confirmed image deletion seven days after capture, and an app-start sweep of expired or orphaned files using a fake clock.
- [ ] Test immediate deletion and user-requested extension.
- [ ] Test cascading episode deletion across local and server source documents, OCR/transcripts, candidates, confirmed records, measurements, medication/life records, and summaries; cancel pending events and persist a deletion tombstone.
- [ ] Require re-authentication and screen confirmation; prove voice-only deletion cannot call the endpoint.
- [ ] Report partial deletion as a retryable failure, not success.

### Task 17: Run the official-device vertical-slice acceptance test

**Files:**

- Create: `docs/testing/month-one-acceptance-checklist.md`
- Create: `server/tests/e2e/test_vertical_slice.py`
- Create: `android/app/src/androidTest/java/com/graduation/aftercare/VerticalSliceTest.kt`

- [ ] Test Google sign-in and app lock on the Galaxy S24.
- [ ] Record the runtime result for Korean on-device recognition and verify manual fallback.
- [ ] Test voice and document input → candidate → correction → visible screen confirmation → local/server record, and assert voice-only confirmation cannot persist a measurement or medication result.
- [ ] Test hypertension and diabetes `validation_only` gates independently; assert neither can be exposed to a participant before `supported` prerequisites are recorded.
- [ ] Test offline BP/glucose, medication result, daily observation, schedule view, and existing summary/care plan.
- [ ] Test reconnection synchronization without duplicates, offline corrections with revision history, and tombstone rejection of late events.
- [ ] Test static/extractive care-card citations and policy regression fixtures. Defer allowed free-RAG query acceptance until the Month 2 release-gate work.
- [ ] Test both summary views and fixed/adaptive event capture.
- [ ] Run `cd server && pytest -q` and `cd android && ./gradlew testDebugUnitTest connectedDebugAndroidTest lintDebug`.
- [ ] Record device model, OS, app build, test counts, failures, and unresolved limitations in the checklist.

## Month 2 — Fine-Tuning the Structure Model

### Task 18: Build the labeled utterance dataset

**Files:**

- Create: `ml/data/labeling-guideline.md`
- Create: `ml/data/scenario-catalog.yaml`
- Create: `ml/data/build_dataset.py`
- Create: `ml/evaluation/held-out.jsonl`
- Create: `ml/evaluation/test_dataset_leakage.py`

- [ ] Define labels for intent, observations, values, time, medication status, context, ambiguity, confirmation, and prohibited request.
- [ ] Create mock utterances covering elderly phrasing, corrections, omissions, multiple facts, and ambiguous numbers.
- [ ] Split by base scenario and speaker so paraphrases do not cross train/evaluation boundaries.
- [ ] Add automated JSON Schema, duplicate, and leakage checks.
- [ ] Keep actual participant data out unless separate training consent is recorded.

### Task 19: Fine-tune and compare behind the model interface

**Files:**

- Create: `ml/training/train_lora.py`
- Create: `ml/training/config.yaml`
- Create: `ml/evaluation/evaluate.py`
- Create: `server/app/services/structure/fine_tuned_model.py`
- Create: `docs/research/구조화-모델-평가보고서.md`

- [ ] Measure the prompt baseline on the locked held-out set before training.
- [ ] Fine-tune the selected small model for structure extraction only.
- [ ] Measure JSON validity, BP/glucose numeric accuracy, medication-state accuracy, time accuracy, ambiguity overcommit rate, field-level disagreement count, and latency. Report actual user correction count only as a separate product-use metric.
- [ ] Compare both models on exactly the same examples and hardware class.
- [ ] Fix acceptance thresholds after a pilot and before the final evaluation.
- [ ] Switch the production adapter only if all required thresholds pass; otherwise retain the baseline and document failure modes.

### Task 20: Implement and release-gate free RAG questions

**Files:**

- Create: `server/app/api/rag.py`
- Create: `server/tests/services/rag/test_release_gate.py`
- Update: `server/app/services/rag/policy.py`
- Update: `rag/evaluation/questions.jsonl`

- [ ] Add failing tests for prohibited prescription requests, indirect prohibited phrasings, unsupported diseases, retrieval miss, weak retrieval, policy timeout, and retrieval timeout.
- [ ] Implement deterministic prohibited-pattern matching plus a conservative classifier. Block when either classifies a request as prohibited or either fails.
- [ ] Calibrate retrieval acceptance criteria with the selected embedding model, source corpus, and locked evaluation set; document the selected criteria and rerun them for source-version changes.
- [ ] Return only cited extractive answers until a separate sentence-level grounding check and extractive fallback pass their own tests.
- [ ] Enable each disease module's free question endpoint only after its source, expert approval, participation precondition, and 100% prohibited-query regression gate pass.

## Month 3 — Reviewed Pilot and Final Evaluation

### Task 21: Freeze the study build and execute the case study

**Files:**

- Update: `docs/research/단일-참여자-교차-연구-프로토콜.md`
- Create: `docs/research/최종-평가-체크리스트.md`
- Create: `docs/research/한계와-위험.md`

- [ ] Confirm the institution's research ethics/IRB determination and approved consent process, then obtain and record disease-module expert approvals before actual use.
- [ ] Freeze app, prompt/model, RAG source, question, and safety-rule versions.
- [ ] Run the 14-day fixed-then-adaptive study with identical schedules and safety items.
- [ ] Conduct visit-summary usefulness interviews with the participant and a medical professional if available.
- [ ] Analyze within-participant differences without population-level claims.
- [ ] Report missing expert review, small sample, device dependence, STT support, and synthetic-data limitations explicitly.

## Definition of Done

- [ ] Every requirement in `docs/product/MVP-요구사항.md` maps to a passing automated test or a recorded manual check.
- [ ] Both disease modules satisfy their own documented release gate before participant exposure.
- [ ] No raw audio reaches the server and no actual-participant original image or OCR full text is uploaded in the first-month scope.
- [ ] Candidate records cannot appear in summaries or care logic before confirmation.
- [ ] Offline events synchronize idempotently, retain valid revision history, and cannot resurrect deleted episodes after tombstoning.
- [ ] First-month cards use only approved extractive content with citations. Free RAG refuses unsupported, prohibited, insufficient-evidence, and internal-error queries before it is enabled.
- [ ] The official-device acceptance checklist contains fresh test evidence.
- [ ] Model and user-study conclusions stay within the declared evaluation limits.
