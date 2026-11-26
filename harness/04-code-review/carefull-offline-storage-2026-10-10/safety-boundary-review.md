# Safety / Boundary Code Review

- Task: `carefull-offline-storage-2026-10-10`
- Reviewer role: safety/boundary reviewer (read-only candidate)
- Review task/dispatch: `task_9c73adc35c0c` / `ctx_479a7695a050`
- Candidate: Planning archive `dcbb6ad2a3efd4ba1329158a31ee0751b47f40770e688c0032b5bdd2f31c480f` → frozen 165-file manifest `159cff84cc233e266c1ea74eb43ddd336e173f4bdf072163121a9298e21e9b32`
- Verdict: **NEEDS_CHANGES**

The storage transaction, fail-closed bootstrap, encrypted key/file, codec/state, delete/tombstone/outbox, UI error/cancellation, and bounded AC05 packet/audit paths were reviewed against Planning and Architecture. The candidate has one P1 product-boundary defect, one P2 AC05 false-PASS defect, and two P3 hardening/evidence defects. No P0 finding was identified.

## Findings

### SB-01 — P1 — The installed app does not preserve the one-store/one-connection lifetime contract

**Evidence.** Architecture requires opening once per app graph, owning the connection for that lifetime, and closing it when the composition owner is disposed (`harness/02-architecture/carefull-offline-storage-2026-10-10/design.md:42`). `StorageHolder` exists specifically to reuse one result across controller recreation and close it serially (`composeApp/src/commonMain/kotlin/carefull/app/StorageHolder.kt:6-20`). Android uses a holder, but removes all holders before an asynchronous `GlobalScope` close finishes (`composeApp/src/androidMain/kotlin/carefull/platform/AndroidStorage.kt:17-24`, `composeApp/src/androidMain/kotlin/carefull/MainActivity.kt:38-45`). iOS is stronger evidence of the defect: every `IosStorage.open` creates a new native store and returns a close callback (`composeApp/src/iosMain/kotlin/carefull/platform/IosStorage.kt:21-27`), while `App` discards that callback (`composeApp/src/commonMain/kotlin/carefull/app/App.kt:47-50`); neither `MainViewController` nor the Swift representable owns or closes it (`composeApp/src/iosMain/kotlin/carefull/MainViewController.kt:16-20`, `iosApp/iosApp/ContentView.swift:4-9`). Production searches found close calls only in tests/platform wrappers, not the installed iOS lifecycle.

**Trigger.** Recreate the iOS `ComposeView`/controller or create a second scene in the same process. The first SQLCipher handle has no disposal path, while the second `IosStorage.open` opens the same DB. On Android, finish an activity and recreate/open before the detached `GlobalScope` close completes.

**Impact.** Each `SqlCareStore` owns an independent cached `CareState` (`composeApp/src/commonMain/kotlin/carefull/data/sql/SqlCareStore.kt:51-60`). Its metadata write is an unconditional generation update rather than compare-and-swap (`composeApp/src/commonMain/kotlin/carefull/data/sql/SqlStateCodec.kt:453-455`). SQLite serializes transactions but does not refresh the other store's cache, so overlapping owners can derive a transition from stale state and overwrite/lossily supersede care records, history or outbox state. The iOS path also leaks the native SQLCipher handle and may leave journal/backup-exclusion lifecycle cleanup to process exit.

**Minimal fix.** Give iOS a process/scene-owned `StorageHolder`, pass its stable result into the composition, and invoke/await `holder.close()` from an explicit controller/scene disposal hook. On Android, do not remove the owner from the registry until its serialized close has completed (or otherwise prohibit reopen during close). Add a lifecycle test that creates/disposes/recreates the actual controller/activity owner and proves no overlapping handle and no stale-generation write.

### SB-02 — P2 — AC05 can accept an installed app whose audited `__preview.dylib` is not the installed image

**Evidence.** The prepared identity explicitly includes four app images, including `__preview.dylib` (`scripts/ios_ac05_session.py:296-303`), and the run-2 audit classifies that image as app-owned with SHA-256 `4f1f6795…e421`. The installed identity function, however, hard-codes only `iosApp`, `iosApp.debug.dylib`, and SQLCipher and declares success when those three match (`scripts/ios_ac05_session.py:240-255`). `judge` receives only this boolean (`scripts/ios_ac05_session.py:99-109`), so it cannot detect the omitted audited image. Actual `evidence/ac05-run2/identity.json` contains exactly those three images while the audit contains the fourth.

**Trigger.** Install an app where `__preview.dylib` is absent or differs from the prepared/audited product while the three hard-coded images match, then run the existing AC05 driver. `installed_identity().ok` remains true and the identity gate can pass.

**Impact.** The runtime packet evidence still establishes 0 non-control app-attributed packet records for the observed PIDs, but the static capability audit is no longer proven to describe every installed app-owned image. This creates a false-PASS path in the combined AC05 method for precisely the pre-packet/dynamic-call paths the audit is meant to bound. Consequently AC-05 is `PARTIAL`, not `DONE`, despite otherwise sound full-window attribution and controls.

**Minimal fix.** Derive the installed comparison set from the exact audited app-owned image set and require exact set equality plus per-image hash equality. If an image is intentionally non-loadable, prove and encode that exclusion from a runtime-loaded-image inventory instead of silently omitting it. Add regressions for a missing and a mismatched `__preview.dylib`.

### SB-03 — P3 — Android accepts authenticated DB secrets of any length

**Evidence.** The provider creates a 32-byte secret (`composeApp/src/androidMain/kotlin/carefull/platform/AndroidSecureKeyProvider.kt:53`, `:125`), but unwrap returns `KeyResult.Secret(cipher.doFinal(ciphertext))` without checking its length (`composeApp/src/androidMain/kotlin/carefull/platform/AndroidSecureKeyProvider.kt:68-87`). Existing tests cover missing/tampered/wrong envelopes but not a valid-GCM envelope containing a non-32-byte plaintext. iOS performs the corresponding stored-length validation.

**Trigger.** Place an authenticated envelope made under the app's Keystore alias whose plaintext is not 32 bytes (for example a legacy/internal writer or same-app instrumentation fixture), with the DB/envelope presence combination otherwise valid.

**Impact.** Invalid key material escapes the key boundary and fails later as a database/cipher error, or could initialize a fresh database using a non-contract key. This weakens strict key validation and makes failure classification less deterministic; ordinary external tampering still fails AEAD, so severity is limited.

**Minimal fix.** After decrypt, require exactly 32 bytes; zero any wrong-length plaintext and return `UnwrapFailed` before SQLCipher open. Add a valid-tag short/long envelope test and assert the envelope/DB are preserved without reset.

### SB-04 — P3 — The AC05 driver does not retain or hash-bind its decisive raw capture in durable stage evidence

**Evidence.** The run driver reads `capture.txt` from the privileged session directory and passes its text to `judge`, but writes only marks/verdict under its normal output directory (`scripts/ios_ac05_session.py:397-416`). Implementation evidence keeps only `capture-line-count.txt:1`, which points back to `build/evidence/.../capture.txt`; it does not retain or hash that raw input. The raw file was still present during this review and was copied verbatim to `safety-boundary-evidence/ac05-run2-capture.txt`; its SHA-256 is `56a5069b…4607`.

**Trigger.** Clean or replace the build evidence directory after the verdict has been copied to the stage report.

**Impact.** A later reviewer cannot independently reparse PID attribution, ports, timestamps, or outside-control records from durable Implementation evidence. The JSON verdict remains a derived assertion rather than a hash-bound reviewable input. This did not invalidate this review because the original was available and inspected.

**Minimal fix.** Copy the target-filtered capture and collector `FINAL.json` into the durable run evidence directory, record both hashes in the verdict/run manifest, and have the verifier fail incomplete when its judged input does not match those hashes.

## Confirmed-safe boundaries

- **Transaction disposition:** next state and diff are validated before `BEGIN`; confirmed pre-commit failures roll back and remain retryable; rollback failure and COMMIT error become `Unknown` and block further access until reopen; a post-commit file-security failure publishes committed state but disables writes without a success result (`SqlCareStore.kt:90-158`). The native matrix covers each table, cancellation-before-BEGIN, rollback failure, commit-before/after ambiguity, postcommit committed-unavailable, and reopen reconciliation.
- **Strict open/codec:** existing DBs are not silently recreated; required tables/columns, schema version, typed rows, graph invariants, receipt/fence/outbox consistency, PRAGMA policy and real page reads are checked. Corrupt/wrong-key/missing-key paths preserve evidence and do not fall back to plaintext or memory.
- **Key and file boundaries:** iOS Keychain attributes/32-byte length are read back; Android uses an app-private no-backup AES-GCM envelope and a non-exportable Keystore key, with no reset path. Generated secrets are wiped on write failure and caller-held secrets are wiped after open. SQL statements/finalization and native connection closure use scoped/finally paths.
- **Backup/journal:** iOS checks the actual directory/DB/active `-journal` inventory using fresh URL read-back; Android excludes the database domain and envelope/file paths in both legacy and cloud/device-transfer rules. Actual restore remains explicitly `NOT_RUN`.
- **UI/domain:** first-snapshot hydration preserves subsequent edits, unavailable/committed-unknown failures suppress success and disable writes, cancellation is not converted to success, and delete clears drafts while durable logic retains receipts/fences and emits payload-free tombstone outbox entries.
- **AC05 observation:** run 2 used fixed PKTAP `proc/eproc=iosApp` capture over the full control/install/flow window; two native controls exercised UDP4/UDP6/TCP4 from exact PIDs 65298/65519; the clean flow identified three exact installed-app PIDs 65877/66429/66751; 22 packet records were attributed, 0 unattributed, 0 outside the control endpoints, 0 kernel drops, and stop reason was the verifier's `stop_file`. The 9,257 metadata-filter drops are not kernel loss. The capability audit bounded linked imports, dependencies, XPC/selector classes and direct dynamic-lookup callers, and it names the dlsym-string/indirect-reference limitation. No universal failed-API interception criterion was imposed; unresolved relevant capability would remain incomplete.

## Checklist

| Review area | Result | Evidence / reason |
|---|---|---|
| 1. Requirement and architecture consistency | **FINDING** | SB-01 violates the explicit app-lifetime/one-connection contract; SB-02 makes AC05 identity weaker than the approved combined method. Other reviewed boundaries match the design. |
| 2. Core flow and state consistency | **FINDING** | Transaction disposition and UI mutation paths are coherent, but overlapping lifecycle owners can write from stale state (SB-01). |
| 3. Failure, edge and regression coverage | **UNKNOWN** | Focused AC05 harness is current at 35/35 and storage suites cover the fault matrix, but the final corrected integrated verifier was not rerun. SB-01/02/03 regressions are missing. |
| 4. Storage/sync contracts | **FINDING** | Per-store mutex/transaction/receipt/fence/outbox rules are OK; process-wide single-owner enforcement is not. No transport/ack/server implementation was added. |
| 5. Security and privacy boundaries | **FINDING** | Encryption/no-fallback/backup checks are strong; wrong-length Android secret validation is missing (SB-03), and AC05 installed/audited image binding is incomplete (SB-02). No forbidden data or external transmission path was found. |
| 6. Content/model safety | **N/A** | No intervention-content/model-output change is in this candidate. |
| 7. Time, notification and platform state | **OK** | Time parsing/ordering and platform persistence paths reviewed; notification scheduling is explicitly out of scope. |
| 8. UI accessibility/error boundary | **FINDING** | Error/success guards, hydration, cancellation and delete draft clearing are supported; owner disposal/reopen is not. Prior small-screen/accessibility findings are separate from this task. |
| 9. Evidence quality and latestness | **UNKNOWN** | Run-2 product/storage evidence remains relevant because those sources did not change; affected iOS 22/22 and current harness 35/35 cover later boundary changes. The final all-platform integrated command was not rerun, raw capture was not durably retained by Implementation (SB-04), and backup restore/physical/arm64/signing/deployment remain `NOT_RUN`. |

## AC status for this review

| AC | Status | Safety/boundary assessment |
|---|---|---|
| AC-01 | **UNVERIFIED** | Last full run passed host 87/iOS 141/Android 144/Xcode 22 on the pre-AC05-harness candidate; affected iOS 22 and harness 35 passed later, but final corrected `verify-local.sh --with-emulator` was not rerun. |
| AC-02 | **DONE** | Both installed graphs select encrypted device storage; no memory/plaintext fallback; key/DB location evidence exists. |
| AC-03 | **PARTIAL** | Installed persistence flow evidence passed, but SB-01 leaves controller/activity-owner recreation capable of overlapping stores. |
| AC-04 | **DONE** | Revision/history and ordered durable outbox paths/tests align with the contract. |
| AC-05 | **PARTIAL** | Runtime observation/control/loss/PID evidence is otherwise sufficient within the approved bounded method, but SB-02 leaves installed/audited image identity incomplete. Host network was not disabled and no such claim is made. |
| AC-06 | **DONE** | Shared/native contract and reopen receipt/fence tests cover the specified cases. |
| AC-07 | **DONE** | Per-table precommit rollback, unknown outcome, reopened durable truth and partial-write prevention are covered. |
| AC-08 | **DONE** | UI suppresses success and preserves old state on retryable failure; committed-unavailable is distinguished. |
| AC-09 | **DONE** | Wrong/missing key, envelope tamper, corrupt DB and no reset/fallback behavior are covered; SB-03 is a strict-length hardening gap. |
| AC-10 | **DONE** | Cipher version/wrong-key plus raw-marker/key negative checks are recorded with stated remanence limits. |
| AC-11 | **DONE** | Same version opens; higher/invalid schema and strict state/codec validation fail closed without mutation. |
| AC-12 | **DONE** | Cancel/confirm delete, reopen-empty state, tombstone anti-resurrection and logical/raw purge checks are covered. |
| AC-13 | **DONE (restore NOT_RUN)** | iOS directory/DB/active journal exclusion and Keychain attributes are read back; real restore is outside scope. |
| AC-14 | **DONE (restore NOT_RUN)** | Both Android backup-rule formats and actual generated path inventory are checked; real restore is outside scope. |
| AC-15 | **DONE** | Candidate/preservation hashes, declared diff, no new transport/dependency leakage and license pin are recorded; candidate bytes were rechecked before and after this review. |

## Residual risks / precise missing evidence

- Repair and test SB-01 and SB-02 before accepting the candidate; return fixes through Implementation and repeat Code Review on the new frozen manifest.
- Run the corrected integrated verifier on that final candidate or explicitly obtain the stage owner's acceptance of AC-01 as `UNVERIFIED`; old run-2 PASS cannot by itself cover the changed verifier/project boundary.
- Preserve a hash-bound raw AC05 capture with the verdict. The review copy is evidence only, not a product fix.
- No evidence was produced for real backup/restore, physical iPhone/Android device, arm64 execution, signing or deployment. These remain stated out-of-scope `NOT_RUN`, not silent PASS.
- The bounded dynamic-caller audit does not decode every dlsym string argument or indirect reference; this named limitation is acceptable only together with a complete installed-image identity and the observed packet window. Relevant future UNKNOWN paths must fail incomplete.

## Verification performed

- Read-only hash verification: baseline archive and all 165 candidate paths matched the frozen manifest before report creation.
- `python3 -I scripts/test_ac05_harness.py`: exit 0, 35/35.
- Reparsed `marks.json`, `verdict.json`, `identity.json`, `built-identity.json`, `audit.json`, `READY.json`, `FINAL.json`, control/flow logs and the raw 22-record capture for session `20261012T124642-4c87e88d`.
- Did not run the full suite/build, native capture, installs, settings changes or device flows. Detailed hashes and the review-time raw capture are under `safety-boundary-evidence/`.
