# Code Review (delta round 3, RR-01/RR-02) — carefull-offline-storage-2026-10-10

Read-only review of the two-file repair delta. No product, Implementation, earlier review, Planning or Architecture file was changed. Only this report and `evidence/delta-review-3/` were written. One side effect is disclosed: `py_compile` refreshed the git-ignored bytecode cache `scripts/__pycache__/*.cpython-311.pyc`, which is not a candidate path.

## Review identity and decision

- Task: `carefull-offline-storage-2026-10-10`. Orca task/dispatch `task_3765df0430cc` / `ctx_ee93d5d92b66`. Run `run_c2861e351585`.
- **Designated model:** Codex GPT-5.6 Sol (Code Review).
- **Actual model:** Claude Opus 5.5 (`claude-opus-5-5`). This is a Claude subscription session (`claude auth status`: `authMethod: claude.ai`, no `ANTHROPIC_API_KEY`). It ran as the single stage owner with no subagents.
- **Substitution reason:** AGENTS.md "사용량 한도 시 모델 대체". Codex hit its usage limit until 2026-10-13 01:28 KST, which was more than 30 minutes away when this review started (00:31 KST). The user asked to start now, and the coordinator dispatched this substitute.
- **Residual risk: 구현과 같은 제공자의 모델로 검토함.** The delta was implemented by Claude Sonnet 5.5, so this review is not cross-provider. The implementer's claims and repros were treated as leads. Each conclusion below was re-derived with this review's own scripts.
- **Decision: PASS.**
  - RR-01 (P2) and RR-02 (P3) are closed.
  - The delta introduced no new exit-1 path, unbounded wait or false-PASS path.
  - Three P3 non-blocking findings are recorded: DR3-01, DR3-02 and DR3-03.
- **Next owner:** Basic QA (Claude Opus 5.5).

## Candidate identity (before/after)

| Item | Value | Evidence |
|---|---|---|
| HEAD / branch | `1dfb70f2fa446a392947d31b2fb445b20bdd8b4a` / `main`; uncommitted and untracked tree | `evidence/delta-review-3/identity-before.txt` |
| Before (incoming, frozen review-2) | `review-2-frozen-candidate/candidate/candidate-sha256.txt` SHA-256 `c854922637f3b45d5f11e6c7be09f5c2626779fc900967033a5c129bcb32aa31`. Source archive `review-2-source-snapshot.tar.gz` SHA-256 `649d2c6c…6bad50`, which matches `review-2-source-sha256.txt`. The extracted snapshot is 170/170 OK against the frozen manifest, and `review-2-frozen-sha256.txt` has 0 mismatches. | same |
| After (reviewed candidate) | `candidate/candidate-sha256.txt` SHA-256 `ebc4f4893b8377b33c52d09bd91116e2596995fee4ffc6a9fa4092cbd6e8f8d1`, 170 paths, `shasum -c` 170/170 OK (15:31:42Z) | same |
| Delta | Exactly two paths differ. `scripts/ios_ac05_session.py` changed from `9fae3d51…803eb` to `41cc3052…bdce7`, and `scripts/test_ac05_harness.py` changed from `8413e612…acdcac` to `2174e6b0…2547e8`. No paths were added or removed. | `identity-before.txt`, `delta-*.diff` |
| Unchanged callers | `scripts/ios_pktap_collector.py` `ea41e8e2…364ad`; `scripts/verify-local.sh` `161d510e…d405a` | `identity-before.txt` |
| Workspace status | `git status --short` outside `harness/` is identical to `candidate/status.txt`. | command in this report |
| Preservation | `AGENTS.md` was edited by the user after the freeze. That single mismatch is treated as outside the candidate scope, as the brief directs. | — |
| After all checks | See `identity-after.txt`. | — |
| Input docs | `re-review.md` SHA-256 `508c8bde…2d786`, matches the brief. | `identity-before.txt` |

## Delta read

Diff of the frozen snapshot against the working tree: `evidence/delta-review-3/delta-ios_ac05_session.diff` (134 lines) and `delta-test_ac05_harness.diff` (187 lines). Every changed hunk maps to RR-01 or RR-02, with no unrelated edits.

The callers the delta touches were followed:

- **`verify-local.sh`.** Lines 107 and 109 call `prepare` and `run --pid-preflight --wait-ready ${CAREFULL_AC05_WAIT_SECONDS:-1800}`. The CLI did not change. `evaluate` is not called by the verifier.
- **Collector FINAL.** The collector creates FINAL with `write_new` and `O_CREAT|O_EXCL`, then writes it with a separate `os.write` (`ios_pktap_collector.py:48-54,194`). The file is owned by the invoking user, mode 0600, inside a 0700 user-owned session directory. FINAL is always a shallow `json.dumps` of a dict whose `stats` is a dict (`:157-161`). The worst case from STOP to FINAL is about 0.2 s poll + 10 s grace + 2×3 s joins ≈ 16 s.
- **`retain_evidence`, `judge`, `report`.** The only change is `v["built_identity"] = binding` in `report` (`ios_ac05_session.py:615`), which is hashed into `SHA256SUMS` through `ac05-verdict.json`.

## Finding dispositions

### RR-01 (P2): CLOSED

Each requirement was checked against the code and an independent repro.

1. **Built hashes are re-verified after READY, immediately before the controls, with INCOMPLETE (3) on a mismatch.**
   - `ios_ac05_session.py:570-572` (`if built_hashes() != prepared: … return 3`) runs after the collector-hash check (`:561`) and the clean-lifecycle check (`:567`).
   - Only `binding` and `listeners()` (`:573-575`) come between that check and the first `xcodebuild`.
   - The pre-wait check at `:531` is kept.
   - Repro, current driver: rebuild during the wait gives `rc=3 xcodebuild_calls=0 verdict=none`, with message "BLOCKED_ENV: built products changed after the audit/prepare (during the collector wait)". The frozen driver ran all three xcodebuild calls on the rebuilt bytes with `identity_ok=True` (`repro-new.log` / `repro-old.log`).
2. **`installed_identity` compares against the prepared, audited hashes.**
   - `:391-405`: `pairs[name] = {"installed": sha256(installed), "built": prepared[name]}`. A missing prepared hash leaves out the pair, and `len(pairs) >= 3` then fails closed.
   - Both callers pass `prepared` (`:589,599`). `APP` is no longer read by this function.
   - Repro: a rebuild **during control 1**, after the post-READY check, gives `identity_ok=False identity_pre_ok=False` and "INCOMPLETE installed application image identity is not proven equal to the audited build products", exit 3. The frozen driver gave `identity_ok=True` in the same situation. The minutes-long window covering the controls and the flow is therefore covered too.
3. **The prepared hashes and `audit_sha256` are bound into the verdict.**
   - `prepared_doc["audit_sha256"]` is read at `:527`. A missing value goes through the existing `except` and gives BLOCKED_ENV 3.
   - `binding = {prepared_hashes, prepared_audit_sha256, rerun_audit_sha256, audit_exit}` (`:573-574`) is passed to `report` (`:610`) and written into `verdict.json` and the durable `ac05-verdict.json`, whose hash is appended to `SHA256SUMS` (`:615,626-632`).
   - `audit_exit` is now the real re-run return code (`ar.returncode`, `:610`) instead of a literal `0`.
   - Repro, no rebuild: `built_identity_bound=True`, `prepared_hashes==audited:True`, `audit_exit=0`.
4. **No remaining `run` path reports an audit result that is not bound to the measured bytes.** Every `run` path that reaches `report` passes `binding`, and every installed-identity check uses `prepared`. Two pre-existing, manual-only paths outside `run` remain and are recorded as **DR3-03 (P3)**:
   - `evaluate`;
   - `--app` set to something other than `APP`.

   Neither is invoked by `verify-local.sh`.

### RR-02 (P3): CLOSED

1. **An empty, partial or syntactically malformed FINAL never raises.**
   - `read_final` (`:454-460`) catches `OSError` and `ValueError`. That covers `JSONDecodeError` and `UnicodeDecodeError`, and anything that is not a dict maps to `None`.
   - `cmd_run` (`:605`) and `cmd_evaluate` (`:668`) both use `wait_for_final`.
   - Repro on the current driver, `evaluate` with good capture and marks: `{`, zero bytes, a truncated half, `null` and invalid UTF-8 each give `rc=3`, with `ac05-capture.txt`, `ac05-marks.json`, `ac05-verdict.json` and `SHA256SUMS` retained. The frozen driver gave an exception (exit 1) with nothing retained for `{`, zero bytes, half and invalid UTF-8.
   - A good FINAL control still gives rc 0 on both drivers.
2. **Polling is bounded.**
   - The deadline is `time.time() + FINAL_WAIT_S` (40 s) and is checked on every iteration (`:463-476`). This is about the same as the old 80 × 0.5 s, and above the collector's worst case of about 16 s.
   - `evaluate` returns immediately when FINAL is missing (`wait_missing=False`) and gives a half-written file a 5 s grace.
   - Probe: a persistently empty FINAL with `timeout=2` returns `None` after 2.01 s.
   - Probe: a zero-byte FINAL completed by a writer 0.6 s later returns a dict after 0.63 s, following 6 unparsed polls. This is the real `O_EXCL`-then-write window.
3. **`retain_evidence` and `judge` always run; exit 3 retains the capture and marks.**
   - With `final=None`, `cmd_run` continues to `retain_evidence` (`:608`) and `report` (`:610`).
   - `judge` adds "no FINAL.json from the collector" and, when the file is retained, "retained collector FINAL differs".
   - Repro and tests: the verdict has exit 3 with the capture and marks retained.
4. **No false PASS and no new exit-1 path from FINAL handling.** `final=None` can only add INCOMPLETE reasons. Schema-malformed FINAL objects and a deeply nested FINAL still raise. That behaviour pre-exists, the collector cannot produce such a file, and it is recorded as **DR3-02 (P3)**.

## Regression checks on the delta

| Check | Result |
|---|---|
| Exit-code contract (0 complete / 1 real flow failure or app traffic / 3 incomplete) | OK. The new returns are all `3` (`:570-572`). `final=None` adds only INCOMPLETE. `audit_exit` is the real return code, always 0 when reached (non-zero returns earlier at `:521-523`). No new `return 1`. |
| New exception sources after READY | OK, with one note. The post-READY `built_hashes()` and `sha256_file(audit.json)` can only raise if a file disappears between `exists` and `open` (a rebuild caught mid-unlink) or if `audit.json` is deleted during the wait. The pre-wait `built_hashes()` already had the same exposure. This is low likelihood and not counted as a finding. |
| Timeouts / unbounded waits | OK. FINAL wait ≤ 40 s (`run`) or ≤ 5 s (`evaluate`). The checkpoint wait (`wait_for_fresh_ready`) is unchanged and bounded by `--wait-ready`. |
| 15-minute collector bound | OK. Collector unchanged (`DEADLINE_SECONDS = 15*60`). The delta adds only one hash pass (well under 1 s) between READY and the first control. |
| ≥ 10 minutes remaining at READY | OK. `MIN_REMAINING_SECONDS` and `find_ready` are unchanged. |
| BLOCKED_ENV after READY does not write STOP | Pre-existing pattern, shared with the collector-hash and stale-app returns. The armed collector runs until its own 15-minute watchdog. This is bounded and not a regression. QA note 3 covers it. |

## Findings (all P3, non-blocking)

### DR3-01 — P3 — `test_final_completed_while_polling_is_used` does not exercise polling and passes on the unfixed driver

- **Code:** `scripts/test_ac05_harness.py:803-821`. The patched `sleeper` writes the complete FINAL once more than 3 sleeps have happened. `cmd_run` already sleeps at least 4 times before STOP: the pre-wait terminate, the post-READY terminate, and two control sleeps. The Poller thread also sleeps through the same patch.
- **Evidence:**
  - `probe-polling-test.log`: when `wait_for_final` is entered, FINAL is already 185 bytes and parses on the first read (0 unparsed polls).
  - `red-check-frozen.log`: of the 8 new tests, this is the only one that passes against the frozen `9fae3d51` driver.
  - The test also never asserts `rc`.
- **Impact:**
  - The empty-then-complete race behind RR-02 has no regression test.
  - A future change that returned `None` on the first unparsed read would still pass the suite.
  - The behaviour itself is correct, as verified independently in `repro-new.log` ("6 unparsed polls before success").
- **Minimal fix:**
  1. Write the empty FINAL in the flow stub.
  2. Complete it from a `wait_for_final`-scoped hook only after at least one unparsed `read_final`, or unit-test `wait_for_final` directly with a delayed writer.
  3. Assert `rc`, the polls that happened, and that the retained `ac05-collector-FINAL.json` equals the judged FINAL.

### DR3-02 — P3 — A FINAL with wrong field types, or deeply nested, still raises (exit 1) instead of INCOMPLETE

- **Code:**
  - `judge` uses `st = final.get("stats", {})`, then `st.get(...)` (`ios_ac05_session.py:218-219`).
  - It also compares `final["started_epoch"] > …` (`:225`).
  - `read_final` (`:458`) and `retain_evidence` (`:107`) catch `ValueError` but not `RecursionError`.
- **Repro (`repro-new.log`, identical on the frozen driver):**
  - `{"stats": []}` → `AttributeError`.
  - `started_epoch: "x"` → `TypeError`.
  - `[`×200000 → `RecursionError`.
  - In each case the exit is 1 with a traceback. The capture and FINAL were retained for the first two, but no verdict or marks were written.
- **Impact:**
  - The collector cannot produce these files: its FINAL is a fixed shallow schema.
  - Only a buggy or foreign writer could, inside the user-owned 0700 session directory.
  - There is no false PASS. The cost is a mislabelled exit 1 and a lost verdict.
  - This pre-dates the delta and is outside RR-02's partial-write trigger, which is closed.
- **Minimal fix:** in `read_final`, also catch `RecursionError` and return `None` unless `stats` is a dict and the epoch/count fields are numbers or null. Catch `RecursionError` in `retain_evidence` the same way.

### DR3-03 — P3 — Manual-only paths still yield an audit verdict that is not bound to the measured bytes

- **Code:**
  - `cmd_evaluate` (`:664-671`) calls `report` without `binding`, so `built_identity: null`. It takes `audit_exit` (default 0) and identity from CLI flags.
  - Its default destination, `DURABLE_ROOT/ac05-session-<id>`, is the same directory `run` uses.
  - `report` rewrites `ac05-verdict.json` in place (`:626-632`), and `retain_evidence` rewrites `SHA256SUMS`.
  - Separately, `prepare` and `run` audit `--app` (`:501,518`) while `built_hashes()` and the measurement use the fixed `APP`.
- **Repro (`probe-evaluate-binding.log`):**
  - A run-style `report(..., binding)` gives rc 0 with `built_identity` bound.
  - `evaluate` on the same session and destination then gives rc 0 and replaces the durable `ac05-verdict.json` with `built_identity=None`, with `SHA256SUMS` rewritten to match.
- **Impact:**
  - The verifier never calls `evaluate` and never passes `--app` (`verify-local.sh:107,109`), so the integrated run is unaffected.
  - A manual re-evaluation of the QA session, or `--app <other>`, could replace or produce an exit-0 verdict whose audit is not bound to the measured bytes.
- **Minimal fix:**
  1. `evaluate` writes to a distinct name (for example `ac05-reverdict.json`), never above exit 3 when no binding is supplied, or loads the binding from the run's `verdict.json`.
  2. `run` and `prepare` reject `--app` values that differ from `APP`, or hash `a.app`.
- **Until fixed:** QA must not run `evaluate` on its session's evidence directory (note 4).

## Test quality (checklist §3)

- The 8 new tests run the real `cmd_run`, `wait_for_final`, `read_final`, `retain_evidence`, `judge`, `report` and (test 3) `installed_identity` on real files. Only external effects are stubbed: `sh`, `xcodebuild`, `app_pids`, `listeners`, `announce_wait`, `wait_for_fresh_ready`, and `built_hashes` as a dict.
  - The asserted logic is not mocked, with one exception: `installed_identity` is stubbed in tests 1–2 and 4–7, where those tests assert its arguments. Its real behaviour is covered by test 3 and by this review's repro, which uses the real `built_hashes` and `installed_identity` on scratch files.
- RED was independently confirmed: 7 of the 8 tests fail or error on the frozen driver (`red-check-frozen.log`). Test 3's RED is a `TypeError` from the new signature, as the implementer disclosed. The eighth is DR3-01.
- `test_ac05_harness.py`: **68 tests OK, 0 skipped**, rc 0. That is 60 previous tests plus 8 new ones (`test_ac05_harness.log`).

## Checklist

| Section | Result | Assessment |
|---|---|---|
| 1. Scope / contract | **OK** | Two files, every hunk maps to RR-01/RR-02. The collector, the verifier and the CLI are unchanged, and the new verdict key is additive. DR3-03 is a pre-existing contract gap on manual paths only. |
| 2. Logic / errors | **OK** (DR3-02 noted) | Bounded polling, fail-closed identity, no swallowed failure presented as success. Schema-malformed FINAL still raises (P3, not producible by the collector). |
| 3. Test quality | **FINDING** (P3, DR3-01) | 7/8 new tests are behavioural REDs on the frozen driver. One test is vacuous. 68 tests OK, 0 skipped. |
| 4. Storage / delete / sync | **N/A** | No storage code changed. |
| 5. Security / privacy | **OK** | Retention filtering is unchanged. The binding adds only hashes. No sudo, no new transfer, no secrets. |
| 6. Content / model | **N/A** | Not changed. |
| 7. Time / notification | **N/A** | Not changed. Wall-clock use in the harness is unchanged in kind. |
| 8. UI / accessibility | **N/A** | Not changed. |
| 9. Build / config | **OK** | `bash -n verify-local.sh` passes. `py_compile` passes on 3.11.7, and the driver also compiles under `/usr/bin/python3` 3.9.6. `git diff --check` is clean. |

## AC-01 through AC-15 (changes from `re-review.md` only)

The delta touches only the AC-05 verification harness.

| AC | Status | Note |
|---|---|---|
| AC-01 | **UNVERIFIED** (unchanged) | The whole `verify-local.sh --with-emulator` run on candidate `ebc4f489…` is for QA. |
| AC-05 | **PARTIAL** (unchanged) | The harness preconditions for the fresh iOS observation are now met: RR-01 and RR-02 are closed. The privileged packet observation of the final bytes is still NOT_RUN and goes to QA. |
| AC-02..04, AC-06..15 | Unchanged from `re-review.md` | No affected code. AC-15 still holds: two harness scripts changed, the workspace status matches the candidate, and the only preservation mismatch is the out-of-scope `AGENTS.md`. |

## Commands run by this review

All times are UTC on 2026-10-12, which is 2026-10-13 KST (+9 h). Logs are in `evidence/delta-review-3/`.

| UTC | Command | Result | Log |
|---|---|---|---|
| 15:31:42 | HEAD, hashes, `shasum -a 256 -c` of the new manifest, diff of the frozen and new manifests, `shasum -c review-2-frozen-sha256.txt` | 170/170 OK; 2 paths differ; frozen set 0 mismatches | `identity-before.txt` |
| 15:32 | `tar -xzf review-2-source-snapshot.tar.gz` into scratch, `shasum -c` against the frozen manifest, `diff -u` of the two scripts | 170 OK; diffs saved | `delta-*.diff` |
| 15:35:00–15:35:28 | `python3 -I repro_delta3.py` with the frozen driver, then the current driver | old: RR-01 measured rebuilt bytes, RR-02 exit 1 / nothing retained. new: RR-01 rc 3 / 0 xcodebuild, and a rebuild during controls gives identity fail (3); RR-02 rc 3 with capture and marks retained. Schema-malformed raises on both. Script rc 0. | `repro-old.log`, `repro-new.log` |
| 15:35:51–15:35:58 | New `RunBindsAuditedBytes` tests against the frozen driver (scratch layout) | 2 FAIL + 6 ERROR rows (7 tests RED; the polling test passes) | `red-check-frozen.log` |
| 15:36:08 | `probe_polling_test.py` | 0 unparsed polls → DR3-01 | `probe-polling-test.log` |
| 15:36:25–15:36:36 | Cross-check with the Implementation's recreated repros (`evidence/repair2/repro-rr01-run.py`, `repro-rr02-evaluate.sh`) on scratch copies | old: rc 1 / JSONDecodeError. new: RR-01 `rc=3 xcodebuild_calls=0`, RR-02 rc 3 retained. The first new RR-02 attempt failed only because the scratch copy lacked `build/evidence/ac05`, which `evaluate` never creates (pre-existing); the rerun with that directory present gave rc 3. | `repro-implementation-scripts.log` |
| 15:37:06–15:37:56 | `python3 -I scripts/test_ac05_harness.py` | 68 OK, 0 skipped, rc 0, 50.1 s | `test_ac05_harness.log` |
| 15:37:56 | `py_compile` (3 scripts), `bash -n verify-local.sh`, `/usr/bin/python3` compile of the driver, `git diff --check` | all rc 0 | `static-checks.log` |
| 15:38:35 | `probe_evaluate_binding.py` | rc 0; `evaluate` replaces the bound verdict → DR3-03 | `probe-evaluate-binding.log` |

The `re-review.md` evidence folder holds only the logs of the two RR repros, not the scripts. This review therefore wrote its own equivalent and wider repros, and also ran the Implementation's recreations as a cross-check.

Environment: macOS 26.6.2 x86_64, `python3` = anaconda 3.11.7, `/usr/bin/python3` 3.9.6.

**Not run (stage boundary):** full build, native/Xcode/Android suites, the whole verifier, privileged collection, sudo.

## QA handoff

1. Run one whole `scripts/verify-local.sh --with-emulator` on candidate `ebc4f4893b8377b33c52d09bd91116e2596995fee4ffc6a9fa4092cbd6e8f8d1`. Re-check the manifest first.
   - Use one coordinator `ask` at `AC05_AWAITING_COLLECTOR`. Never auto-start sudo, and never reuse a stale or ended session or run 2.
   - **Do not rebuild or open Xcode builds on `build/ios-derived` during the wait.** If you do, the run correctly stops with "built products changed … re-run prepare" (exit 3).
2. From the run, record:
   - that no BLOCKED_ENV built-identity line appeared after `collector READY`;
   - `identity.json` `ok` and `pre_flow_ok`;
   - `verdict.json` `built_identity`: `prepared_hashes` equal to `built-identity.json` `hashes`, `prepared_audit_sha256`, and `audit_exit` 0;
   - the retained `SHA256SUMS`.
3. If the run returns BLOCKED_ENV after READY, the human collector keeps running until its 15-minute watchdog. Stop it (Ctrl-C in its window) or let it expire. Start a fresh collector for the retry.
4. Do not run `ios_ac05_session.py evaluate` on the QA session's evidence directory (DR3-03). Pass `--evidence-dir` to the run or record the default `DURABLE_ROOT` location.
5. The other items from `re-review.md` QA handoff 2–6 are unchanged:
   - iOS flows;
   - Android rotate/recreate during and after a save, force-stop, airplane mode, failure, lost-key and delete;
   - negative controls;
   - `NOT_RUN` for restore, physical device, arm64 and signing.
6. DR3-01, DR3-02 and DR3-03 are P3 follow-ups for Implementation whenever the harness is next touched. They do not block QA.

## Status

**PASS.**
- RR-01 and RR-02 are closed on candidate `ebc4f489…8f8d1`. The delta has no blocking regression. DR3-01..03 are P3 non-blocking.
- **Next owner: Basic QA (Claude Opus 5.5).**
- This review PASS is not a runtime result or a deploy approval. AC-01 stays UNVERIFIED and AC-05 stays PARTIAL until QA's integrated run and fresh iOS observation.
- Residual risk: 구현과 같은 제공자의 모델로 검토함.
