# Code Review (repair round) — carefull-offline-storage-2026-10-10

Read-only re-review of the fixed candidate. No product, Implementation, review-1, Planning or Architecture file was changed. Only this report and `evidence/re-review/` were written.

## Review identity and decision

- Task: `carefull-offline-storage-2026-10-10`. Orca task/dispatch `task_9a4ac90ed544` / `ctx_ee4726df2d97`. Run `run_c2861e351585`.
- **Model:** designated Codex GPT-5.6 Sol (Dispatch `ctx_e35dfd153a10`). It stopped on a usage limit ("…try again at Oct 13th, 2026 1:28 AM", more than 30 minutes away). The coordinator reassigned the stage under AGENTS.md "사용량 한도 시 모델 대체" at the user's request (coordinator msg `msg_d1d50b59fe9f`, `re-review-handoff.md`). **Actual model: Claude Opus 5.5 (`claude-opus-5-5`)**, Claude subscription session, single owner, no subagents.
- **Residual risk: 구현과 같은 제공자의 모델로 검토함.** The candidate was implemented by Claude Sonnet 5.5, so this review is not cross-provider. Codex's partial progress, listed in the handoff, was treated as leads only and was re-derived independently below.
- Base: Planning `source-snapshot.tar.gz` SHA-256 `dcbb6ad2a3efd4ba1329158a31ee0751b47f40770e688c0032b5bdd2f31c480f`. Comparison: the immutable review-1 candidate (`review-1-source-snapshot.tar.gz` SHA-256 `4ba430f32f427b49d61235e0583e5b72b0baf1e76a602f36fe761f32324e9e9b`, manifest `159cff84…e9b32`). HEAD `1dfb70f2fa446a392947d31b2fb445b20bdd8b4a` on `main`. The review used the uncommitted and untracked working tree, not HEAD.
- Reviewed candidate: 170 paths. `candidate-sha256.txt` SHA-256 `c854922637f3b45d5f11e6c7be09f5c2626779fc900967033a5c129bcb32aa31`.
- Authoritative first review: `review.md` SHA-256 `84b9c7852f79c0478ce7ab78d7774f62ceb37025c6f0684fcf40e1f0a32cfa8d`, verified unchanged.
- **Decision: NEEDS_CHANGES.**
  - CR-01 through CR-06 are closed in product code, scripts and tests.
  - The new R7 collector checkpoint introduced one P2 evidence-integrity regression (RR-01).
  - The CR-06 retention contract has one P3 gap (RR-02).
  - Both are in the AC-05 harness only. No product, storage or crypto code needs changes.
- Next owner: Implementation (Claude Sonnet 5.5) for RR-01/RR-02. After that, Code Review of the delta only, then Basic QA (Claude Opus 5.5).

## Candidate identity (before/after)

| Check | Result | Evidence |
|---|---|---|
| HEAD / branch | `1dfb70f2…` / `main` | `evidence/re-review/identity-before.txt` |
| Fixed manifest vs working tree | 170/170 OK, 0 mismatches (14:35:59Z) | same |
| Hashes of the review.md, review-1 snapshot, review-1 manifest and baseline archive | all equal to the values in the brief | same |
| Review-1 snapshot vs review-1 manifest | 165/165, 0 mismatches | `repair-comparison-independent.txt` |
| Review-1 → fixed comparison (computed independently) | **23 changed / 5 added / 0 removed / 142 unchanged**, identical to the Implementation `repair-comparison.txt` | same |
| Preservation (Implementation rule: the 534-entry workspace manifest minus 74 declared M/A/D) | 507 checked, **1 mismatch: `AGENTS.md`** | `preservation-independent.txt` |
| After all checks (end of review) | manifest re-checked, see the end of this report | `identity-after.txt` |

The `AGENTS.md` mismatch is not a candidate defect. The file's mtime is 2026-10-12 23:32 KST, after the candidate's `preservation.txt` (22:07 KST). The handoff records that the user added the usage-limit substitution section that day. It is a governance file outside the candidate, and the root's earlier 507/0 check predates the edit. All 506 other preserved files are byte-identical.

## Finding dispositions (review-1)

| ID | Disposition | Basis (this review) |
|---|---|---|
| CR-01 | **CLOSED** | See CR-01 below. |
| CR-02 | **CLOSED** (one QA coverage gap) | See CR-02 below. |
| CR-03 | **CLOSED** | See CR-03 below. |
| CR-04 | **CLOSED** | See CR-04 below. |
| CR-05 | **CLOSED** | See CR-05 below. |
| CR-06 | **CLOSED for retention/hash-binding**, with residual RR-02 | See CR-06 below. |
| SB-02 (preview image) | **Not promoted; disposition preserved** | See SB-02 below. |

**CR-01.**
- `MedicationUiState.hydrated` is set only inside the first-snapshot collector (`MedicationFlowViewModel.kt:96-101`).
- `isWritable() = hydrated && !storageUnavailable` (`:135`) guards every mutating handler: `editDraft`, `openOccurrence`, `save`, `selectResult`, `requestDeleteAll` and `confirmDeleteAll` (`:111-183`). `closeOccurrence` and `cancelDeleteAll` touch no repository.
- The screen enables every control only when `hydrated && !storageUnavailable` (`MedicationFlowScreen.kt:87`). It shows a loading line and does not claim `empty_today` before hydration (`:95,152`).
- The new delayed-emission test drives every handler before release and asserts an unchanged state and 0 repository writes. It then asserts that the persisted draft shows first and editing works afterwards (`MedicationFlowHydrationTest.kt`).
- I re-ran the test: 6/6 passed.

**CR-02.**
- One `StorageHolder` per namespace for the whole process (`StorageRegistry` never removes one). Open, close and lease accounting run under one mutex. The store closes only when the last ACTIVE lease is released (`StorageHolder.kt:31-83`).
- `Ready.close` runs `runBlocking { store.close() }` under the store mutex, so it is serialized against an in-flight transaction (`IosEncryptedPersistence.kt:14`, `EncryptedPersistence.kt:16`, `SqlCareStore.kt:76-86`). A closed store throws `StorageUnavailableException` on every write.
- iOS: `ContentView.swift:6` → `MainViewController` takes a remembered lease per controller and releases it on composition disposal (`MainViewController.kt:18-21`, `App.kt:48`). The only production caller of `IosStorage.open` is the owner. Hosted tests use it directly in their own namespace.
- Android: each activity instance leases in `onCreate` and releases in `onDestroy`, with no `GlobalScope` (`MainActivity.kt:28-43`). Both orders of a racing release and a new `get` are safe: either active goes to 2 and the store is shared, or the close completes before the reopen.
- Tests: the real `MainViewController` in the hosted XCTest checks overlap, dispose and recreate, with peak open stores = 1. `StorageOwnerLifecycleSuite` runs on real SQLCipher for iOS native and on Android with Keystore. It covers a stale old-store write failing closed, and a racing async dispose over 8 rounds.
- **Coverage gap, not a defect:** no automated test drives a real Android `MainActivity` configuration change. The suite exercises `StorageOwners`, not the activity, and the installed flows use force-stop. The native/owner tests are GREEN-only, as disclosed. QA must rotate or recreate the activity on the AVD (see QA handoff).

**CR-03.**
- `setup-sqlcipher-ios.sh:22-36`: the archive hash is checked on every use.
- `:40-113`: every slice member and `LICENSE.md` is compared with the archive members by sha256, type, executable bit, and missing or extra entries. No marker or manifest is trusted.
- `:125-135`: a mismatch triggers an atomic re-extraction followed by a re-verification.
- Gradle `setupSqlcipherIos` has `upToDateWhen { false }` and every cinterop task `dependsOn` it.
- The Xcode "Fetch and verify SQLCipher" phase is `alwaysOutOfDate = 1` and runs before the Kotlin build and Embed Frameworks.
- I re-ran `scripts/test_setup_sqlcipher.sh`: **12/12, rc 0** (`evidence/re-review/test_setup_sqlcipher.log`).

**CR-04.** Command errors cannot produce an absence claim in either the audit or the shell checker.

- `ios_network_audit.py`:
  - `run_tool` turns a nonzero rc, an OSError or a timeout into `InspectionFailure`.
  - lipo requires an x86_64 slice.
  - `nm -m -u` lines must parse, and their count must equal `LC_DYSYMTAB nundefsym` from an independent `otool -l`. A legitimate zero-symbol image therefore passes (0 == 0).
  - `otool -L` needs the image header line plus at least one library line.
  - `strings -a` must contain the longest C-string literal parsed directly from the Mach-O `S_CSTRING_LITERALS` sections. Fat and thin handling, cputype and load-command bounds were checked.
  - Any image failure demotes all image-derived NONE/DISPOSITIONED classes to UNKNOWN (exit 3). Unexpected exceptions also exit 3 (`main`).
  - `codesign -dv` must show `Identifier=`. Empty entitlements output with a readable signature is the legitimate "no entitlements" case. Non-plist or unparsable output is UNKNOWN.
- `check-network-capability.sh`:
  - `inspect` turns rc≠0 or empty output into exit 3.
  - Gradle output must look like the `debugRuntimeClasspath` tree.
  - Each target image needs its own `nm -u`, and a missing image is UNKNOWN.
  - Each APK must show the app's own package in its dex strings.
  - `count()` subshell failures propagate as exit 3.
- The 60/60 harness includes per-tool, per-image and per-mode (rc, empty, garbage) PATH-wrapper negatives. I re-ran it: 60/60.
- Residual limits, not findings:
  - The shell `ios-symbols` mode would report UNKNOWN (fail-safe, not a pass) for a legitimately zero-undefined-symbol image. All three target images import symbols.
  - `macho_files` ignores `FAT_MAGIC_64` and 32-bit magics. The bound target images are 64-bit thin or fat Simulator images.
  - The repository source greps treat a missing source directory as zero hits. These are repository trees, not tool output.

**CR-05.**
- `AndroidSecureKeyProvider.exactSecret` (`:91-96`) accepts exactly `SECRET_BYTES = 32` and otherwise zero-fills the plaintext and returns `UnwrapFailed`. It is applied to the authenticated `doFinal` output (`:83`).
- Instrumented tests forge valid-tag envelopes with the real Keystore key at 0, 16, 33 and 64 bytes. They assert `UnwrapFailed`, a DB that is byte-identical, and an envelope that is kept as found. A unit-level wipe test covers 0, 1, 31, 33 and 64 bytes plus the exact-32 control.
- The RED log `cr05-android-red.log` exists, and the GREEN run is in Android 160/160.

**CR-06.**
- `retain_evidence` (`ios_ac05_session.py:82-146`) copies only `capture.txt` and `FINAL.json`. It refuses (INCOMPLETE) a capture containing payload hexdump lines or any record not attributed to the exact `iosApp` name, and never copies such content.
- Copies are written with `O_EXCL|O_NOFOLLOW` plus fsync, then read back for a hash check. An existing copy with a different hash is a problem. `SHA256SUMS` is written.
- `judge` (`:174-204`) is INCOMPLETE when:
  - no evidence was retained;
  - the retained capture or FINAL hash differs from what was judged;
  - the capture line or record counts disagree with the FINAL counters.
- The verdict notes bind both hashes. `report` appends the verdict and marks hashes.
- Residual: **RR-02** (a malformed or partially written FINAL crashes before retention and judgement).

**SB-02 (preview image).**
- No new evidence shows a real app load of `__preview.dylib`.
- `installed_identity` still binds the launcher, the debug dylib and SQLCipher (`:398-404`). `built_hashes` additionally hashes the preview image.
- The no-universal-failed-API and no-host-network-disable criteria were not invented.

### Handoff leads

- **Codex candidate A** ("exact installed-byte identity missing before announcing") is **rejected as stated**:
  - Before the announcement, `cmd_run` verifies the audit (`:489-494`), built bytes equal to the prepared audited identity (`:500`), and the two-launch PID preflight (`:506-510`).
  - Installed identity cannot be meaningful before the in-window install: `test-without-building` installs the built products. Installed identity is checked before the flow and after it, and a mismatch is INCOMPLETE (`:553,562-566`, `judge` `:208-209`). No false PASS results from a stale install.
  - Investigating this lead exposed a different, real defect: **RR-01**.
- **Codex candidate B** is **confirmed** as **RR-02**.

## Findings

### RR-01 — P2 — Built products are not re-verified after the collector checkpoint wait, so unaudited bytes can be measured and PASS

**Code and trigger.**
- `cmd_run` compares `built_hashes()` with the audited `built-identity.json` once, before the PID preflight and announcement (`scripts/ios_ac05_session.py:500`).
- It then waits up to `--wait-ready` seconds for the human-started collector (`:512-513`; `verify-local.sh` default 1800 s, R7).
- After READY it re-checks only the collector script hash (`:530`). It then runs `xcodebuild test-without-building` on whatever products and xctestrun are on disk (`:545,556`).
- `installed_identity` compares the installed images with the **current** files under `APP` (`:400`), not with the prepared and audited hashes.
- `report` is called with `audit_exit` hard-coded to `0` (`:578`).

If `build/ios-derived` is rebuilt during the wait (by an IDE or a second build or verifier invocation), the following happens:
- the new bytes are installed and measured;
- both identity checks compare installed bytes with the new bytes and pass;
- the verdict can be exit 0 for bytes the capability audit never inspected.

Before R7 the gap between the check and the measurement was seconds. R7 widened it to as much as 30 minutes.

**Reproduction.** `evidence/re-review/repro-built-bytes-after-wait.log` instruments `cmd_run` with stubbed external effects: no xcodebuild, simctl or sudo, and scratch output. It shows:
- the audited identity is checked once before `announce_wait`;
- the products change during the wait;
- `installed_identity` compares against the changed bytes (`ok`);
- `report(audit_exit=0, identity_ok=True)` is reached with no further built-identity check.

**Impact.** The AC-05 iOS runtime PASS that QA will collect would no longer be bound to the audited bytes. This breaks the contract that the audited bytes are the measured bytes (`prepare` docstring and plan §8.2 R7) and the Architecture follow-up requirement that installed images be bound to the candidate products (`ac05-observation-followup.md:80`). The trigger is limited, so this is P2 and not P1.

**Minimal fix.**
1. After READY and immediately before the controls, require `built_hashes() == prepared`. Otherwise return INCOMPLETE (3).
2. Make `installed_identity` compare against the prepared (audited) hashes instead of the live `APP` files.
3. Bind the prepared hashes and the `audit_sha256` into the verdict.
4. Add a `CollectorCheckpoint` test that changes the built hashes during the wait and expects exit 3.

### RR-02 — P3 — A malformed or partially written collector FINAL crashes the driver (exit 1) before retention and judgement, instead of INCOMPLETE (3)

**Code and trigger.**
- `cmd_evaluate` runs `final = json.load(open(fp))` unguarded (`scripts/ios_ac05_session.py:636`).
- `cmd_run` polls for the existence of `FINAL.json` and then loads it unguarded (`:570-573`).
- The collector creates FINAL with `O_CREAT|O_EXCL` and a separate `os.write` (`scripts/ios_pktap_collector.py:48-54,194`). An exists-then-load can therefore read an empty or partial file.
- `retain_evidence` already classifies invalid FINAL JSON as a problem (`:105-109`), but neither caller reaches it.

**Reproduction.** `evidence/re-review/repro-final-json-malformed.log`:
- `FINAL.json` = `{` → `JSONDecodeError`, rc 1, nothing retained;
- a zero-byte FINAL (the window between create and write) → rc 1, nothing retained.

**Impact.**
- This violates the CR-06 contract "missing/tampered inputs are INCOMPLETE" and the driver's exit contract, where exit 1 means a real flow failure or app traffic.
- The capture, marks and verdict are lost. A human sudo collector run would have to be repeated.
- There is no false PASS.

**Minimal fix.**
1. In `cmd_run`, poll until FINAL parses (bounded). On timeout or a persistent parse failure, set `final=None`.
2. In `cmd_evaluate`, guard the load the same way, so that `retain_evidence` and `judge` always run and yield exit 3.
3. Optionally, have the collector write FINAL through a temp file plus `rename`. That changes the collector hash shown in the human command.
4. Add harness tests for an empty and a malformed FINAL that expect exit 3 and a retained capture.

## AC-01 through AC-15

Legend: Impl = implementation evidence reviewed on this candidate. QA = what remains for Basic QA.

| AC | Status | Implementation vs QA |
|---|---|---|
| AC-01 | **UNVERIFIED** | Impl: the affected suites are green on the final tree (host 96, iosX64 153, Android 160, Xcode 23, all 0 skips, counts confirmed from JUnit/xcresult and the step table, fresh after the last product edit). `verify-local.sh` wires the new suites and the CR-03 controls. QA: the one whole `scripts/verify-local.sh --with-emulator` has not been run on this candidate. |
| AC-02 | **DONE** | The open paths are unchanged apart from owner wrapping. The installed flows and hosted/instrumented suites are green. |
| AC-03 | **DONE** (implementation) | CR-01/02 closed. XCUITest restart flow and Android force-stop flows rc 0. QA repeats the flows in the integrated run. |
| AC-04 | **DONE** | Contract/native suites green, storage code unchanged. |
| AC-05 | **PARTIAL** | Android airplane-mode flows rc 0. The iOS audit with inspection integrity has exit 0 on the final bytes. **The fresh iOS packet observation of the rebuilt bytes is NOT_RUN**, and the old run-2 observation is not reused. RR-01/RR-02 must be fixed before that observation is collected. |
| AC-06 | **DONE** | Same contract suites on memory, Android SQL and iOS SQL, green. |
| AC-07 | **DONE** | Unchanged transaction code, suites green. |
| AC-08 | **DONE** | Installed failure flows green. Release exclusion checks (`net-ios-release`, `release-apk`) rc 0. |
| AC-09 | **DONE** | CR-05 closed, with wrong-length secrets as `UnwrapFailed` and the DB/envelope preserved. The other fail-closed paths are unchanged. |
| AC-10 | **DONE** | Unchanged. The cipher-version/marker evidence stands. |
| AC-11 | **DONE** | Unchanged. |
| AC-12 | **DONE** | Unchanged delete/tombstone paths. The installed delete flows are green. |
| AC-13 | **DONE (restore NOT_RUN)** | Unchanged. |
| AC-14 | **DONE (restore NOT_RUN)** | Unchanged. |
| AC-15 | **DONE** | CR-03 closed. Preservation is 506/507, with the only mismatch the user-authorized `AGENTS.md` governance edit after the freeze. No forbidden data or network dependency was found, schema/wire v1 is unchanged, and there is no commit. |

## Checklist

| Section | Result | Assessment |
|---|---|---|
| 1. Scope / contract | **FINDING** | All 28 changed files map to CR-01..06 and R7. No cloud, sync, notification, deploy or UI redesign was added, and the schema is unchanged. RR-01 breaks the audited-bytes = measured-bytes contract of R7. |
| 2. Logic / errors | **FINDING** | Hydration guards, the lease state machine and the key length are correct. RR-02 lets an exception escape as exit 1 instead of INCOMPLETE. |
| 3. Test quality | **OK** (gaps noted) | RED→GREEN exists for CR-01, CR-02 (common), CR-03, CR-04, CR-05 and CR-06. The CR-02 native and hosted tests are GREEN-only, as disclosed. There is no Android activity-recreate test (QA). No 0-run or skip counted as a pass. |
| 4. Storage / delete / sync | **OK** | One open store per namespace; close serialized under the store mutex; a closed store fails closed. No new SQL, and delete/tombstone are unchanged. |
| 5. Security / privacy | **OK** | Exact 32-byte key with wipe. The SQLCipher consumed inputs are verified on every use. The AC-05 retention excludes non-target traffic and payloads. No secrets in logs and no new external transfer. Sudo is only printed for the human. |
| 6. Content / model | **N/A** | No content or model path changed. |
| 7. Time / notification | **N/A** | Not changed. |
| 8. UI / accessibility | **OK** | Controls are disabled with a loading text before hydration, and there is no false empty-state claim. Prior small-screen and accessibility findings remain separate. |
| 9. Build / config | **FINDING** | Gradle and Xcode always verify SQLCipher, and Release excludes the debug injection. RR-01 and RR-02 are in the verifier harness. |

## Commands run by this review (all exit codes recorded in the logs)

| UTC | Command | Result | Log |
|---|---|---|---|
| 14:35:59 | sha256 identity + `shasum -c` of the fixed manifest | 170/170 OK | `identity-before.txt` |
| 14:36 | independent review-1 vs fixed comparison; preservation (two rules) | 23/5/0/142; 506 ok + AGENTS.md | `repair-comparison-independent.txt`, `preservation-independent.txt` |
| 14:38:21–14:38:46 | `bash scripts/test_setup_sqlcipher.sh` | 12/12, rc 0 | `test_setup_sqlcipher.log` |
| 14:39:29–14:40:17 | `python3 -I scripts/test_ac05_harness.py` | 60/60 OK, rc 0 | `test_ac05_harness.log` |
| 14:41:22 | repro RR-02 (`evaluate` with a malformed or empty FINAL) | rc 1 + traceback, nothing retained | `repro-final-json-malformed.log` |
| 14:41:42 | repro RR-01 (instrumented `cmd_run`, stubbed externals, scratch output) | reaches `report(audit_exit=0, identity_ok=True)` on rebuilt bytes | `repro-built-bytes-after-wait.log` |
| 14:42:26–14:42:49 | `./gradlew --no-daemon :composeApp:testDebugUnitTest --tests` Hydration/StorageOwnership/StorageState | 6+8+8 = 22 passed, 0 skipped, rc 0 | `host-targeted-tests.log` |
| — | freshness: mtimes of the 28 changed files vs the self-check; JUnit counts | all product sources ≤ 12:09Z < 12:23Z start; the three late scripts (12:32Z) were re-tested 13:05Z and 13:07Z | `freshness.txt` |

Environment (`env.txt`): x86_64, macOS 26.6.2, Xcode 26.5 (17F42), Java 21.0.12.1, `python3` = anaconda 3.11.7 (`/usr/bin/python3` 3.9.6 is the collector's interpreter), bash 5.3.12.

Not run by Code Review, per the stage boundary: the whole verifier, full native/Xcode/Android builds and tests, installed flows, and any privileged collection.

## QA handoff (after RR-01/RR-02 are fixed and their delta is reviewed)

1. Run one whole `scripts/verify-local.sh --with-emulator` on the final manifest, with the bounded collector checkpoint. Use one coordinator `ask` at `AC05_AWAITING_COLLECTOR`. Never start sudo automatically, and never reuse a stale or ended session or run-2. Record that the new built-identity re-check passes after READY.
2. iOS: installed restart flow, early-hydration guard (loading line, controls disabled), controller/scene recreate (hosted test), offline, failure, lost-key and delete flows.
3. Android: **rotate or recreate `MainActivity` during and after a save on the AVD.** Confirm one open store and no stale write. Also run force-stop restart, airplane mode, failure, lost-key and delete.
4. Negative controls: SQLCipher cache tamper (12) and inspection-tool failure (harness).
5. Note that the default `DURABLE_ROOT` writes retained AC-05 inputs under the Implementation evidence folder. QA should pass `--evidence-dir` or record that location.
6. Keep `NOT_RUN`: real backup/restore, physical device, arm64, signing/deploy. The prior small-screen, accessibility and old-Android findings remain separate.

## Status

**NEEDS_CHANGES**: RR-01 (P2) and RR-02 (P3) go to Implementation. CR-01..06 are closed. The review PASS is not a runtime or deploy approval. AC-01 is UNVERIFIED and AC-05 is PARTIAL pending QA.
