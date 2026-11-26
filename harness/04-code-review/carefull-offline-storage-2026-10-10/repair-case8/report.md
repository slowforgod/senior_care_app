# Case 8 repair — independent Code Review

Task `carefull-offline-storage-2026-10-10`; Code Review repair-case8 attempt 1; agent `/root/review_repair`. Requested `carefull_review` gpt-6.1-terra / high; effective configuration evidence is held by parent. Fresh independent context, no implementation participation, no helper; candidate read-only. Same model family/provider as implementer limits independence. No simulator or build resource assigned; no native execution.

## Identity and scope

HEAD `1dfb70f2fa446a392947d31b2fb445b20bdd8b4a`, branch `main`, untracked application tree and unrelated existing changes. Fixed comparison base is the 170-path manifest `harness/03-implementation/carefull-offline-storage-2026-10-10/candidate/candidate-sha256.txt` SHA-256 `ebc4f4893b8377b33c52d09bd91116e2596995fee4ffc6a9fa4092cbd6e8f8d1`. Repair manifest SHA-256 `779f257e30982fb1cd3d9dc55084a897eb1ea9547bdffd82e165c8f5dae1a12f`. Manifest diff lists exactly one changed path, no additions/deletions; `shasum -a 256 -c` displayed 170 OK entries. This identifies only the listed files, not all workspace inputs. Original test backup `/private/tmp/carefull-case8-original.swift` matches original manifest hash `965e0ec7d207922ff6b1fabab7ff22eea81fcdbfd647fb1128912465da69f281`; full diff from that fixed base is one line: `waitForStableFrame(open)` after `scrollTo` and before the only `open.tap()` in `iosApp/iosAppUITests/CarefullFlowUITests.swift:225`. Candidate test hash `c410faf3709b81473b69acb61ca167c98affd71f5a32887adef119519568e860`. All assertions and product code are unchanged. This is a delta review, not a fresh review of the entire original implementation; prior review evidence and open P3s remain applicable only within their stated scope.

## Findings

No confirmed new P0–P3 finding in this delta. The original failed tap's physical cause remains **UNKNOWN**; a test synchronization change is plausible, not proof of a test defect or proof that a product defect is absent.

`waitForStableFrame` (`:59–69`) checks two equal frame readings 0.4 seconds apart, up to about 10 seconds; on timeout it prints `FRAME_NEVER_STABLE` and proceeds to the tap. It does not assert stability, and equal readings do not prove future stability. This cannot by itself guarantee a reliable tap. It does not remove assertions: missing result choices, recording success and the selected/other occurrence state still fail the existing test. A timeout followed by a successful tap can pass; QA must inspect the log rather than interpret a pass as proof of stable-frame attainment. No retry is added and the test still taps once.

Case 8's old candidate failed at missing `result_taken` (exit 65); the hierarchy retained the save message. The diagnosis probe saw an initial failed selection and a later successful tap; its stable-first single-tap control passed, and its frame moved from approximately y=478.67 to y=498. Those observations support a timing hypothesis but cannot establish the event's physical cause, nor distinguish elapsed time from stable frame effects. Implementation's candidate self-check logged one test passing, zero failures, exit 0, with open target y=498; it is not independent QA or a general reliability demonstration. The changed flow does not itself test restart.

## Acceptance and checklist

| AC | Review status | Evidence / limitation |
|---|---|---|
| AC-01 | UNVERIFIED | Full integrated verifier not run on this candidate. |
| AC-03 | PARTIAL | Single candidate self-check exercises save, one opening tap and result choice; independent QA and required terminate/relaunch persistence remain outstanding. Prior failed QA and older candidate passes cannot establish this candidate's result. |
| AC-05 | PARTIAL | Earlier review records iOS observation pending; this delta does not address it. |
| AC-02, AC-04, AC-06–AC-14 | UNVERIFIED for this delta review | No affected product code; historical `re-review.md` records implementation-level DONE, but this review did not independently revalidate full criteria or runtime evidence on the new candidate. AC-13/14 restore remains NOT_RUN. |
| AC-15 | UNVERIFIED for this delta review | One listed test changed; full baseline preservation and all workspace files not independently reassessed. |

Checklist: scope/contract OK for one-line test change; logic/errors OK with timeout limitation above; test quality OK for preserved assertions, but no repeatability or causation proof; storage/delete/sync, security/privacy, content/model, time/notifications, UI/accessibility and build/config N/A to this test-only delta. Their existing candidate risks are not newly cleared.

## Checks and QA handoff

Read fixed manifests, original test, complete one-line diff, surrounding helper and assertions, implementation report, self-check log/exit, diagnosis and prior Case 8 QA report. Read Planning ACs and prior review dispositions. `git status --short`, HEAD and branch checked; manifest SHA-256 and its 170 listed file contents checked; original backup hash checked. No builds, tests, device or simulator commands run. The candidate manifest only covers enumerated paths. No product or test files modified by reviewer.

Basic QA must confirm candidate manifest identity before/after, run the affected single-tap flow independently, check for `FRAME_NEVER_STABLE` and preserve logs/results, then run required restart persistence and remaining mandatory cases/integrated verifier on the same candidate. Preserve failed outcomes without attributing product/test cause absent evidence; follow parent resource and human collector protocol. Any new failure or candidate edit returns to implementation and re-review as required. Prior P3 harness findings and AC-05 evidence caveats remain recorded in `delta-review-3.md`.

**Status: PASS for the scoped repair delta only.** Not a Basic QA pass, an AC-03 completion, a causal diagnosis, or release approval. Next owner: parent assigns Basic QA and resources.
