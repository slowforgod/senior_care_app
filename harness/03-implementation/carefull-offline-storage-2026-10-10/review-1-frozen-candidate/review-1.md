# Code Review — carefull-offline-storage-2026-10-10

Candidate product files remained read-only. Both conditional child reviews completed under the same frozen candidate, were accepted/released by the coordinator, and are integrated below.

## Review identity and decision

- Task: `carefull-offline-storage-2026-10-10`; Orca task/dispatch `task_12c8d134ba20` / `ctx_24cb4224127b`; Run `run_c2861e351585`.
- Stage owner model: requested/effective `codex` / `gpt-5.6-sol`.
- Base: Planning `source-snapshot.tar.gz`, SHA-256 `dcbb6ad2a3efd4ba1329158a31ee0751b47f40770e688c0032b5bdd2f31c480f` (not HEAD-only). Repository HEAD at handoff: `1dfb70f2fa446a392947d31b2fb445b20bdd8b4a` on `main`.
- Frozen candidate: 165 paths, manifest SHA-256 `159cff84cc233e266c1ea74eb43ddd336e173f4bdf072163121a9298e21e9b32`; declared delta 26 modified / 42 added / 1 removed; 507 undeclared baseline paths preserved.
- Current decision: **NEEDS_CHANGES**. Confirmed P1 defects violate the single-store lifetime and pinned-dependency integrity contracts; the hydration order and mandatory network verifiers also require correction; AC-01 is not verified on the final frozen candidate.
- Next owner: Implementation, Claude Sonnet 5.5 through the approved Claude subscription path. Code Review makes no product fix.

## Findings

### CR-01 — P2 — Editing is enabled before the persisted draft is hydrated

**Code and trigger.** `MedicationUiState` has no opening/hydrated state and begins writable (`composeApp/src/commonMain/kotlin/carefull/feature/medication/MedicationFlowViewModel.kt:49-80`). The snapshot collector is asynchronous; any early edit sets `draftEdited`, after which the first persisted snapshot deliberately skips `hydrate` (`MedicationFlowViewModel.kt:87-115`). Every field and Save are enabled solely by `!storageUnavailable` (`composeApp/src/commonMain/kotlin/carefull/feature/medication/MedicationFlowScreen.kt:83-143`). The test at `composeApp/src/commonTest/kotlin/carefull/feature/medication/MedicationFlowHydrationTest.kt:100-109` codifies that a pre-snapshot edit wins. This directly contradicts Architecture's “hydrate once before edits are enabled” requirement (`design.md:46`). Reproduce with a repository whose first `observeSnapshot()` emission is delayed: construct the view model over a nonempty persisted schedule, edit a field before emission, then release the emission.

**Impact.** The user initially sees blank/default settings and may edit or save without seeing the persisted meal/alarm configuration. The first snapshot updates only the generation/projection while leaving the incomplete/default draft, so a subsequent save can add or revise schedule records from a draft that did not represent durable state, including conflicting alarm modes. The UI can also temporarily claim that today's schedule is empty when durable occurrences exist.

**Minimal fix.** Expose a hydration-ready state, keep all editor/result/delete handlers and controls disabled until the first snapshot has been applied, and replace the current “early edit is kept” test with delayed-emission tests proving no edit/save reaches the repository before hydration and the persisted draft appears first.

### CR-02 — P1 — Installed app lifetime can overlap independent SQL stores for the same database

**Code and trigger.** Architecture requires one open per app graph and an awaited close on owner disposal (`design.md:42`). `StorageHolder` is designed for that ownership (`composeApp/src/commonMain/kotlin/carefull/app/StorageHolder.kt:6-20`), but iOS opens directly for each `MainViewController` (`composeApp/src/iosMain/kotlin/carefull/MainViewController.kt:16-20`) and `App` discards `StorageOpenResult.Ready.close` (`composeApp/src/commonMain/kotlin/carefull/app/App.kt:47-50`). Recreate the Compose controller or create a second scene; the old native connection has no close path and a new connection opens the same DB. Android removes holders before its detached `GlobalScope` close completes (`composeApp/src/androidMain/kotlin/carefull/MainActivity.kt:38-45`, `composeApp/src/androidMain/kotlin/carefull/platform/AndroidStorage.kt:17-24`), so a new owner can reopen during close.

**Impact.** Each `SqlCareStore` has an independent cached `CareState` (`SqlCareStore.kt:51-60`), while the generation metadata update is not compare-and-swap (`SqlStateCodec.kt:453-455`). SQLite serializes transactions but does not refresh the other store's cache; overlapping owners can derive writes from stale state and lose or supersede records, history, receipts, or outbox entries. iOS also leaks the native handle until process exit.

**Minimal fix.** Give iOS an explicit process/scene owner backed by one `StorageHolder` and await its serialized close from controller/scene disposal. Keep Android's holder registered (or block reopen) until close completes. Test real owner create/dispose/recreate and prove that handles never overlap and stale-generation writes cannot commit.

### CR-03 — P1 — SQLCipher setup fast path does not verify the framework bytes consumed by builds

**Code and trigger.** `scripts/setup-sqlcipher-ios.sh:18-20` returns success when a marker contains the expected archive SHA and one header exists. The archive SHA check and clean extraction occur only after that return (`setup-sqlcipher-ios.sh:25-44`); no manifest/hash covers the extracted framework executable or headers. Gradle/Xcode consume that ignored extracted directory directly. Reproduce by completing one normal setup, changing `build/third-party/SQLCipher.swift-4.10.0/.../SQLCipher.framework/SQLCipher` while leaving the marker and header intact, then rerunning setup: it exits 0 without reading the pinned archive or detecting the changed linked input.

**Impact.** A damaged or replaced local cache can be linked and embedded while the mandatory provenance gate claims the official pinned archive is verified. This breaks Architecture's requirement that the build consume the same hash-verified artifact and can substitute the encryption implementation beneath otherwise passing cipher/version tests. AC-15 is PARTIAL.

**Minimal fix.** On every use, verify the pinned archive and atomically re-extract it, or validate a complete hash manifest derived from that archive for every consumed framework/header/license input before taking the fast path. Add normal-cache and marker/header-preserving framework-tamper negative controls to the integrated gate.

### CR-04 — P2 — Mandatory network audit/checks treat inspection-tool failure as “no capability”

**Code and trigger.** `ios_network_audit.py` ignores return codes from `nm`, `otool`, `strings`, `lipo`, and `codesign`; empty output is then classified as zero imports/libraries/entitlements (`scripts/ios_network_audit.py:71-72,104-121,141-170,278-282`). `check-network-capability.sh` similarly has no `-e`; dependency collection can continue after Gradle failure (`scripts/check-network-capability.sh:3,18-25`) and each audited image's failed `nm` becomes an empty symbol set (`check-network-capability.sh:45-64`). The positive control proves the matcher on a new control binary, not that inspection succeeded for each target image. Force a target-specific `nm`/`otool` failure (unsupported/corrupt image or a PATH wrapper returning nonzero for the app path): both paths can report no network capability.

**Impact.** AC-05/15 verification can silently produce PASS when a required installed image or dependency graph was never inspected. The current 35/35 harness passes but has no inspection-command-failure regression, so it does not close this path. AC-05 is PARTIAL even though this review independently confirmed that the saved run-2 outputs were populated.

**Minimal fix.** Require rc=0 and expected parseable/nonempty structural output for every target command; map any failure to UNKNOWN/exit 3. In the shell checker, explicitly guard Gradle and each `nm` invocation. Add injected per-tool and per-image failure tests.

### CR-05 — P3 — Android accepts authenticated database secrets of the wrong length

`AndroidSecureKeyProvider` creates 32-byte secrets but returns the authenticated plaintext from `Cipher.doFinal` without checking length (`composeApp/src/androidMain/kotlin/carefull/platform/AndroidSecureKeyProvider.kt:53-65,68-88,125`). A valid-tag legacy/test envelope containing a short or long plaintext passes the key boundary and fails later or initializes with non-contract key material. Require exactly 32 bytes, zero wrong-length plaintext, return `UnwrapFailed`, and test valid-tag short/long envelopes without reset or file replacement.

### CR-06 — P3 — Decisive AC-05 raw capture is not retained and hash-bound to the verdict

The driver reads the privileged session's `capture.txt` and writes derived marks/verdict only (`scripts/ios_ac05_session.py:397-416`). Durable Implementation evidence retains a line count/path, not the raw capture or its hash. The safety reviewer found and preserved the still-present 22-record input at `safety-boundary-evidence/ac05-run2-capture.txt` (SHA-256 `56a5069bc99fc95bebe8aa9c1171cd610086e4d41be8ebadc2f6f3b1a8324607`), so this review could recheck it; later cleanup would prevent independent replay. Copy the target-filtered capture and collector FINAL into durable run evidence, bind both hashes into the verdict, and fail incomplete on mismatch.

## AC-01 through AC-15

| AC | Review status | Actual code/test/evidence assessment |
|---|---|---|
| AC-01 | **UNVERIFIED** | Run 2 passed host 87/87, iosX64 141/141, Android 144/144, Xcode 22/22 with zero skips, but it predates the corrected AC-05 scripts/test-only control/project regeneration. Later affected Xcode 22/22 and harness 35/35 are useful delta evidence, not the required final single integrated `verify-local.sh --with-emulator` execution. Runs 3/4/5 were aborted. |
| AC-02 | **DONE** | Default installed paths select `EncryptedDevice`; platform key/DB creation and nonempty cipher markers are evidenced; no memory/plaintext fallback is present. |
| AC-03 | **PARTIAL** | Installed save/result/force-stop/relaunch flows passed on both platforms, but CR-01 violates the required persisted-draft startup behavior and CR-02 leaves real owner recreation unsafe. |
| AC-04 | **DONE** | Native/contract evidence covers revision+1, history and ordered outbox persistence across reopen. |
| AC-05 | **PARTIAL** | Android airplane-mode flow passed. iOS run 2 has clean full-window PID/control/loss evidence within the approved packet-observation + capability-audit method, but CR-04 lets target inspection-tool failures false-PASS. No universal failed-API interception is newly required. |
| AC-06 | **DONE** | Memory/Android/iOS contract suites repeat idempotence/conflict/stale/gap/fence decisions after reopen. |
| AC-07 | **DONE** | Per-table rollback, commit uncertainty, postcommit committed-unavailable and full-state reopen cases are covered; transaction code matches the disposition contract. |
| AC-08 | **DONE** | Debug-only installed failure paths suppress success and preserve old durable state; Release exclusion evidence exists. |
| AC-09 | **DONE** | Same/wrong/missing key, envelope tamper and damaged-store paths fail closed without reset/fallback; CR-05 is a strict key-boundary hardening defect. |
| AC-10 | **DONE** | Cipher version/wrong-key proof accompanies marker/raw-secret scans across actual inventories, subject to the documented device-remanence limit. |
| AC-11 | **DONE** | Matching version reopens; future/old/mismatched witnesses and missing metadata fail closed without mutation. |
| AC-12 | **DONE** | Delete cancel/confirm/restart, durable tombstone anti-resurrection, retained fences/receipts and purge evidence are covered. |
| AC-13 | **DONE (restore NOT_RUN)** | iOS directory/DB/active journal exclusion and Keychain attributes were read back. Physical restore remains outside approved runtime scope. |
| AC-14 | **DONE (restore NOT_RUN)** | Both Android rule formats and generated DB/journal/envelope inventory are covered. Real restore remains NOT_RUN. |
| AC-15 | **PARTIAL** | Base/candidate/preservation, declared files, no forbidden data/network dependency/external transfer, notices and no commit are evidenced, but CR-03 breaks the hash binding between the pinned SQLCipher archive and the extracted framework bytes actually consumed by Gradle/Xcode. |

## Checklist

| Section | Result | Assessment |
|---|---|---|
| 1. Requirements / architecture | **FINDING** | CR-01/02 contradict startup/lifetime contracts; CR-03 breaks the pinned-artifact contract; CR-04 weakens the approved AC-05 method. |
| 2. Core flow / state | **FINDING** | Per-store transitions are coherent, but early edits use an unhydrated draft and overlapping store owners can write stale state. |
| 3. Failure / edge / regression | **FINDING** | Storage fault matrix is strong; missing regressions correspond to CR-01 through CR-05, and final integrated evidence is absent. |
| 4. Storage / deletion / sync | **FINDING** | SQL transactions, receipt/fence/outbox and delete semantics are supported; one-owner enforcement is not. No cloud transport/ack/server work was added. |
| 5. Security / privacy | **FINDING** | Runtime encryption, no fallback/reset and backup rules are supported; CR-03–06 are dependency, key and evidence-boundary defects. No forbidden personal data or external transfer was found. |
| 6. Content / model safety | **N/A** | No content collection, model output, TTS or participant-output change. |
| 7. Time / notification / platform state | **OK** | Existing injected-clock semantics remain; actual notification scheduling is excluded. |
| 8. UI / accessibility / errors | **FINDING** | Fail-closed error and cancellation/delete guards are present, but CR-01 leaves the initial editor unsafe. Prior small-screen/accessibility findings stay separate. |
| 9. Tests / operations / evidence | **UNKNOWN** | Focused AC-05 harness is current at 35/35; final integrated command is not. CR-03/04/06 show evidence false-PASS/replay gaps. |

## Evidence latestness and limits

- Accepted delta coverage: product/storage/domain/Android source did not change after full run 2; later affected iOS XCTest 22/22, AC-05 harness 35/35, static/audit checks and run-2 packet observation cover the changed iOS observation boundary in part.
- Not accepted as a substitute: those checks do not satisfy AC-01's required single integrated command on the final candidate, and they do not test the cache-tamper/tool-failure paths in CR-03/04.
- AC-05 run 2 is bounded evidence: collector `STOPPED_CLEAN` by `stop_file`, zero kernel drops, 22 retained records, zero unattributed, two exact control PIDs exercising UDP4/UDP6/TCP4, three exact clean-flow app PIDs, and zero non-control app packets. Host networking was not disabled. Immediate API failures, dlsym string arguments and indirect references remain named limits; no broader interception criterion is invented here.
- Actual backup/restore, physical device, arm64 execution, signing and deployment are `NOT_RUN` / outside this approved review scope. Prior small-screen 2, accessibility and old-Android 3 findings remain separate.

## Required return path and Basic QA targets

1. Return CR-01 through CR-05 to Implementation; update the frozen candidate and add focused regressions. Preserve/hash-bind AC-05 raw inputs per CR-06 while regenerating evidence.
2. Re-enter Code Review on the new fixed manifest. Do not reuse a PASS from an older candidate for changed boundaries.
3. Basic QA then runs the final `scripts/verify-local.sh --with-emulator` and repeats installed iOS/Android restart, early-hydration guard, owner disposal/recreation, offline, failure, lost-key and delete flows. QA must run the dependency-cache tamper and inspection-command-failure negative controls, and record the existing out-of-scope `NOT_RUN` items without expanding scope.

## Review verification

- Closing verification repeated after both child reports and final integration: baseline archive SHA-256 `dcbb6ad2a3efd4ba1329158a31ee0751b47f40770e688c0032b5bdd2f31c480f`; frozen manifest SHA-256 `159cff84cc233e266c1ea74eb43ddd336e173f4bdf072163121a9298e21e9b32`; candidate 165/165 OK; undeclared baseline preservation 507/507 OK.
- `python3 -I scripts/test_ac05_harness.py`: 35/35, exit 0 (ResourceWarnings only).
- `git diff --check` and `git diff --cached --check`: exit 0.
- Integrated report trailing-whitespace scan: 0 findings.
- Full suite/build/native capture was not run by Code Review, per stage boundary.
- Safety/boundary child `task_9c73adc35c0c` / `ctx_479a7695a050`: requested/effective GPT-5.6 Sol, settled succeeded with review verdict NEEDS_CHANGES; report SHA-256 `acedc7c9898c4c1c48eea2e10c087b703e4414bcbd1ab3f576a3cddec63b9ed0`, verification SHA-256 `8d554025c4c517877372d656b243be170335682d2ec353688ac430e5b05b82a8`; artifact accepted and resource released by the coordinator.
- Requirements/AC child `task_fb398fa83a31` / `ctx_6b2ea7700953`: requested/effective GPT-5.6 Sol, settled succeeded with review verdict NEEDS_CHANGES; report SHA-256 `b17f04e74f9068a0041ce95770a7d8f6041d9ebc812c60f53d57870e98da40c9`, verification SHA-256 `9cd55d5e349cef175fd014f655397077aa30f5a469f6a66e492f4d2e18ddc288`; artifact accepted and resource released by the coordinator.

## Child finding dispositions

- Requirements RA-01 and safety SB-01 were deduplicated into CR-02. Requirements RA-03 was retained as CR-01 with P2 severity. Requirements RA-02 was independently verified and retained as CR-03.
- Safety SB-03 and SB-04 were retained as CR-05/06. Safety SB-02 was not promoted: the approved task identity explicitly binds the installed launcher, debug dylib and SQLCipher; current load commands show the launcher loads `iosApp.debug.dylib`, which loads SQLCipher, while neither references `__preview.dylib`. The preview image was conservatively scanned but was not shown to be an app-triggered runtime path. A future relevant/dynamically loaded image without a bound identity remains UNKNOWN, as required.
