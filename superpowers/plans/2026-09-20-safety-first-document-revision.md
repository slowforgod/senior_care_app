# Safety-First Document Revision Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Align the MVP documentation with a development-only first month, explicit participant-protection gates, and implementable privacy, confirmation, synchronization, and evaluation requirements.

**Status:** The documentation revisions and Claude handoff were completed on 2026-09-20. The code tasks described in the updated MVP plan remain future work and have not been implemented in this repository.

**Architecture:** The product requirements own user-visible promises and data-retention rules; the care-flow document owns interaction steps; the research document owns schemas, RAG evaluation, and research protocol; the design specification owns system seams; and the implementation plan owns sequencing and verification. A first-month `validation_only` state permits developer testing but forbids participant exposure until review and institutional requirements are satisfied.

**Tech Stack:** Markdown documentation; Android/Kotlin/Compose, FastAPI, PostgreSQL/pgvector, Firebase, Room/WorkManager, and on-device Android OCR/STT as planned product technologies.

**Spec:** `docs/superpowers/specs/2026-09-19-elderly-post-visit-care-design.md`

## Global Constraints

- The MVP remains a private Android research prototype for one participant; it is not a public medical service.
- A participant cannot be enrolled or exposed to a disease module before the institution records its ethics/IRB determination and the required consent flow is approved.
- `supported` requires expert-reviewed questions and safety rules; `validation_only` is developer-only and never shown to a participant.
- No raw audio reaches the server. No document image reaches a server in the first-month scope.
- Server-bound text must be a minimal, allowlisted field payload; an unspecified third-party model provider must not receive participant data.
- Numeric measurements and medication outcomes require a visible, large-text screen confirmation before a confirmed record is written.
- Candidate data cannot drive care cards, summaries, adaptive-question suppression, or released RAG content.
- First-month care content is approved static or extractive content with citation metadata; free-form RAG answers are deferred.
- Sync keeps an idempotency `event_id` and applies revisions by `(record_id, revision)` while retaining prior versions.
- Health data and images must be excluded explicitly from Android cloud backup and device-transfer rules for relevant OS versions.

---

### Task 1: Establish document ownership and participant-release states

**Files:**
- Modify: `docs/product/MVP-요구사항.md`
- Modify: `docs/superpowers/specs/2026-09-19-elderly-post-visit-care-design.md`
- Modify: `docs/research/데이터-모델-RAG-실험-구현-순서.md`

**Interfaces:**
- Consumes: The existing `supported`, `record_only`, `unknown`, and `disabled` state definitions.
- Produces: A `validation_only` state, an unambiguous `supported` gate, and a per-document ownership rule for conflicts.

- [ ] Add `validation_only` as a developer-validation state with no participant exposure.
- [ ] Keep `supported` reserved for disease modules whose approved sources, answer limits, questions, and safety rules have been expert reviewed.
- [ ] State the ethics/IRB determination and approved consent process as a pre-enrollment gate, without claiming a particular institution's outcome.
- [ ] Add an ownership table so product requirements, flows, research artifacts, design seams, and delivery sequence have one controlling document each.
- [ ] Verify every reference to a first-month supported disease now says `validation_only` or has an explicit expert-review condition.

### Task 2: Make confirmation and safety behavior conservative

**Files:**
- Modify: `docs/product/MVP-요구사항.md`
- Modify: `docs/product/고혈압-당뇨병-케어-흐름.md`
- Modify: `docs/superpowers/specs/2026-09-19-elderly-post-visit-care-design.md`
- Modify: `docs/superpowers/plans/2026-09-19-elderly-post-visit-care-mvp.md`

**Interfaces:**
- Consumes: `candidate` and confirmed-record definitions.
- Produces: One confirmation rule: voice can supply or correct a candidate, while a visible confirmation commits a measurement or medication result.

- [ ] Make visible screen confirmation mandatory for numeric measurements and medication outcomes.
- [ ] Keep voice available for input and correction but prohibit voice-only confirmation from writing a confirmed record.
- [ ] Add a fixed notice that the app does not detect emergencies or interpret dangerous values while expert safety rules are inactive.
- [ ] Add a non-diagnostic, always-visible contact action for emergency/medical care; it must not depend on a rule-engine result.
- [ ] Verify candidate data is excluded from care, summary, and adaptive-question queries in all four documents.

### Task 3: Define minimized document data flow and retention

**Files:**
- Modify: `docs/product/MVP-요구사항.md`
- Modify: `docs/product/고혈압-당뇨병-케어-흐름.md`
- Modify: `docs/superpowers/specs/2026-09-19-elderly-post-visit-care-design.md`
- Modify: `docs/superpowers/plans/2026-09-19-elderly-post-visit-care-mvp.md`

**Interfaces:**
- Consumes: Local OCR output and document-candidate extraction.
- Produces: A local `DocumentSanitizer` seam that yields allowlisted clinical fields for any server-bound structure request and a retention policy measured from capture time.

- [ ] Remove the first-month server VLM fallback and retain direct input or visible correction as the OCR fallback.
- [ ] Specify that raw OCR text and images are not durable inputs to an external model path; send only the required extracted fields after visible review when a server structure request is necessary.
- [ ] Record external processor, region, contractual safeguards, training-use setting, logging retention, and consent text as required decisions before any third-party processing is enabled.
- [ ] Start the retention clock at image capture, use a 24-hour maximum for unconfirmed images, preserve the existing seven-day default only for confirmed source images, and sweep expired or orphaned files at app start.
- [ ] Replace the obsolete temporary-share-file deletion requirement because sharing is outside the MVP scope.
- [ ] Verify all documents agree that local and server deletion are both required.

### Task 4: Complete data and synchronization contracts without premature tables

**Files:**
- Modify: `docs/research/데이터-모델-RAG-실험-구현-순서.md`
- Modify: `docs/superpowers/specs/2026-09-19-elderly-post-visit-care-design.md`
- Modify: `docs/superpowers/plans/2026-09-19-elderly-post-visit-care-mvp.md`

**Interfaces:**
- Consumes: Candidate extraction outputs and offline queue events.
- Produces: Three documented JSON contracts and a sync-event contract containing `event_id`, `record_id`, `revision`, and an operation type.

- [ ] Write the canonical utterance-candidate, document-candidate, and sync-event shapes before their implementation task.
- [ ] Use one canonical measurement representation and name the mapping from a candidate's blood-pressure fields to a stored measurement.
- [ ] Preserve `event_id` for retry idempotency; accept only the next valid revision for a `record_id` and retain prior revisions as history.
- [ ] Require deletion tombstones to cancel pending queue events and cause the server to reject late events for a deleted episode.
- [ ] Define only the entities needed by the first vertical slice; defer cache and later-domain table creation until their own feature task while documenting their required behavior.
- [ ] Verify candidate storage is separate from confirmed domain records, without duplicating every confirmed type into a `Confirmed*` table family.

### Task 5: Rephase the first-month delivery plan and Android safeguards

**Files:**
- Modify: `docs/superpowers/plans/2026-09-19-elderly-post-visit-care-mvp.md`
- Modify: `docs/research/데이터-모델-RAG-실험-구현-순서.md`

**Interfaces:**
- Consumes: The safety and contract decisions from Tasks 1–4.
- Produces: A Week 0 parallel track, an early manual vertical slice, and a first-month backlog that excludes unsupported high-risk work.

- [ ] Add Week 0 tasks for institutional ethics/IRB determination, expert outreach, source-license inquiry, and a real-device Korean on-device STT check.
- [ ] Add a development-environment task for Firebase configuration, a reachable HTTPS health endpoint, PostgreSQL/pgvector provisioning, and device connectivity verification.
- [ ] Add CameraX, Korean TextToSpeech, notification permission, exact-alarm fallback, and explicit backup/data-extraction rule work to their owning implementation tasks.
- [ ] Add a Week 1 real-device slice: login, manual blood-pressure entry, visible confirmation, encrypted local write, and one idempotent sync.
- [ ] Defer server VLM, free-form RAG, and generative paraphrasing until their safety gates are implemented and evaluated.
- [ ] Verify the plan retains offline reading of the last locally cached care card and summary, while creating new summaries stays online-only.

### Task 6: Make RAG and research evaluation claims measurable

**Files:**
- Modify: `docs/research/데이터-모델-RAG-실험-구현-순서.md`
- Modify: `docs/product/MVP-요구사항.md`
- Modify: `docs/superpowers/specs/2026-09-19-elderly-post-visit-care-design.md`
- Modify: `docs/superpowers/plans/2026-09-19-elderly-post-visit-care-mvp.md`

**Interfaces:**
- Consumes: An approved-source registry and confirmed daily records.
- Produces: A fail-closed RAG policy, a disease-specific release checklist, and predeclared exploratory study metrics.

- [ ] Specify a calibrated, evaluation-set-backed retrieval acceptance rule; do not hard-code embedding thresholds before an embedding and corpus are selected.
- [ ] Require prohibited-topic detection before retrieval, fail closed on policy/retrieval errors, and require 100% blocking on the fixed prohibited-query regression set.
- [ ] Limit first-month content to approved static/extractive cards with citations; label grounding as a later free-answer release gate.
- [ ] Define one combined question list for two active diseases, remove semantic duplicates, preserve mandatory safety questions, and leave the numeric daily cap as an expert-review decision.
- [ ] Define burden collection method, response-count denominators, planned-question nonresponse, and separate measurement record counts before participant enrollment.
- [ ] Describe the fixed-then-adaptive sequence as exploratory and confounded; do not adopt ABAB without an approved protocol amendment.
- [ ] Replace claims of anonymization with pseudonymization and state the re-identification limitation of an `n=1` study.

### Task 7: Publish the Claude handoff review response

**Files:**
- Create: `docs/reviews/2026-09-20-설계-검토-판정-및-반영-내역.md`

**Interfaces:**
- Consumes: Every accepted, adjusted, and deferred finding in `docs/reviews/2026-09-19-설계-검토-보고서.md`.
- Produces: A self-contained handoff artifact that tells Claude which findings were adopted, narrowed, or deferred and names every changed document.

- [ ] List accepted findings by identifier and summarize the concrete documentation change.
- [ ] List adjusted findings with the reason the original recommendation was too strong, unsupported, or insufficiently precise.
- [ ] List decisions that remain external or expert-dependent, including ethics/IRB determination, external processor selection, source licensing, safety-rule approval, question cap, and research burden instrument.
- [ ] Add a file-change table and a verification checklist that can be reviewed without the conversation history.
- [ ] Verify every report finding has one explicit disposition: adopted, adopted-with-adjustment, or deferred.

## Plan Self-Review

- Coverage: Tasks 1–6 cover release states, consent gating, confirmation, OCR minimization, retention, sync, scope, Android backup, RAG, and study metrics; Task 7 gives Claude a complete disposition record.
- Placeholder scan: No unassigned implementation task remains; external decisions are explicitly labeled as decisions, not implementation placeholders.
- Consistency: `validation_only`, visible confirmation, `event_id` plus `(record_id, revision)`, first-month VLM/RAG exclusions, and local-plus-server deletion use the same meanings throughout the tasks.
