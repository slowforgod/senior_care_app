# Basic QA — carefull-offline-storage-2026-10-10

## 이후 실행에서 확인된 필수 검증 항목 — 2026-11-07

아래는 보존된 Codex 실행 로그를 2026-11-17에 목록에 연결한 기록이다. 아래의 실패는 10월 실행의 결과를 소급 변경하지 않는다. 이후 실행의 전체 최종 QA 판정은 별도 담당자가 확인해야 한다.

| 사례 / 수용 기준 | 막으려는 문제 | 실행 방법과 환경 | 기대 결과 | 실제 결과 / 판정 / 증거 | 다음 담당자 / 남은 일 / 재개 조건 |
|---|---|---|---|---|---|
| Case 7 복약 결과 표시 / AC-03 | 복약 결과가 표시되지 않거나 유지되지 않음 | iPhone 17 Pro Simulator에서 `testAfterMealFlowSavesScheduleAndRecordsResult` 실행. 대상 후보 manifest `ebc4f489…8f8d1`의 경로는 실행 전후 확인 기록에 보존됨 | 복용 결과가 표시되고 재시작 후 유지 | 전체 실행 중 `result_taken missing`으로 해당 테스트 FAIL. 단일 테스트 재실행도 같은 assertion에서 FAIL, 종료 65. 원인 `UNKNOWN`. [전체 실행](evidence/case7-codex-resume/verify-local.log), [재실행](evidence/case7-codex-resume/targeted-replay.log), [재실행 종료 코드](evidence/case7-codex-resume/targeted-replay.times) | 부모 Codex가 QA 담당자를 배정해 후보·실행 상태를 확인하고 같은 사례의 실패 원인을 조사한다. 수정이 필요하면 Implementation → Code Review → 영향 QA로 인계한다. 재시작 후 유지까지 확인하지 못한 범위를 별도 기록한다. 담당 agent 미배정. |

10월 보고서의 AC-01 `BLOCKED`와 AC-05 `PASS`는 당시 실행의 판정이다. 11월 실행의 실패를 포함한 최신 판정과 후보 일치는 이 기록만으로 확정하지 않는다.

Basic QA of the candidate frozen after delta review 3. Mode `REPORT_ONLY`: no product code, test, script or config was changed. This QA wrote only under this folder (`qa-report.md`, `evidence/`) plus the `build/` outputs that the project scripts produce.

**Retry update (dispatch `ctx_8a19feb0831f`, 2026-10-13).** The user chose a WHOLE-RERUN (coordinator `msg_4aa715d23ad7`).
- One more whole `verify-local.sh --with-emulator` was run on the same frozen candidate. See **QA-01R** below; its evidence is in `evidence/case1-rerun/`.
- The first run (QA-01, `evidence/case1/`, rc 3) and the QA-02..04 results are kept unchanged. The candidate identity did not change, so QA-02..04 were not repeated.
- Final AC-01 and AC-05 are taken from QA-01R.

**Follow-up update (task `task_81883dcde3a8`, dispatch `ctx_da0013d1760e`, 2026-10-13).** The user chose **ac05-only** at 2026-10-13 16:02 KST.
- One AC-05-only re-observation was run on the same frozen candidate. See **QA-05A** below; its evidence is in `evidence/case5-ac05-only/`.
- **AC-05 is now taken from QA-05A: PASS.** The fresh iOS packet observation gave exit 0 with `built_identity` bound.
- **AC-01 stays BLOCKED.** An ac05-only run cannot produce a whole-run exit 0, so AC-01 is still taken from QA-01R.
- All earlier sections are kept unchanged except the AC table, Not tested / Blockers, Status, Commands and Open decision, which add QA-05A.

## Task / Mode / Candidate / Build

| Item | Value |
|---|---|
| Task | `carefull-offline-storage-2026-10-10`. Orca task `task_77dd63590d6f`, run `run_c2861e351585`. Dispatch `ctx_868cfcfabdb0` ran QA-01..04, and the retry dispatch `ctx_8a19feb0831f` ran QA-01R. |
| Stage owner | Basic QA. Designated and actual model: Claude Opus 5.5 (`claude-opus-5-5`). Claude subscription session: `claude auth status` gives `authMethod: claude.ai`, and `ANTHROPIC_API_KEY` is unset. This was re-checked on the retry. No subagents. |
| Mode | `REPORT_ONLY` |
| Candidate | `harness/03-implementation/carefull-offline-storage-2026-10-10/candidate/candidate-sha256.txt`, SHA-256 `ebc4f4893b8377b33c52d09bd91116e2596995fee4ffc6a9fa4092cbd6e8f8d1`, 170 paths. `shasum -a 256 -c` gave **170/170 OK** at every check: <br>• first dispatch start, 2026-10-12T15:42:41Z; <br>• first dispatch end, 2026-10-13T02:05:56Z (`evidence/identity-after.txt`); <br>• retry start, 2026-10-13T02:34:44Z (`evidence/case1-rerun/identity-before.txt`); <br>• retry end, 2026-10-13T03:38:46Z (`evidence/case1-rerun/identity-after.txt`). <br>Each check also gave `STATUS_MATCH` with HEAD unchanged. |
| Workspace | HEAD `1dfb70f2fa446a392947d31b2fb445b20bdd8b4a` (`main`, 1 commit, no new commit). `git status --short --untracked-files=all` outside `harness/` is identical to `candidate/status.txt` (`STATUS_MATCH`). The user's `AGENTS.md` edit after the freeze is out of candidate scope, as the brief says. |
| Pinned inputs | `scripts/ios_pktap_collector.py` `ea41e8e2…5364ad` (matches the brief). `scripts/verify-local.sh` `161d510e…d405a`. `scripts/ios_ac05_session.py` `41cc3052…bdce7`. `delta-review-3.md` `2e66c908…848841` (matches the brief). |
| Build | Debug and Release built by `verify-local.sh` from this candidate: Gradle Android APKs, Kotlin/Native iosX64, Xcode Debug Simulator build plus `build-for-testing`. Audited built identity in `evidence/case1/built-identity.json`: `iosApp be06691094b0cc1e…`, `iosApp.debug.dylib d697c3d73033d35e…`, `__preview.dylib 4f1f6795be490b35…`, `SQLCipher 9cc510870b9b5ddb…`, `xctestrun d2862699983365ea…`. |

## Environment

- Host: macOS 26.6.2, x86_64. Xcode 26.5. Java 21.0.12.1. Gradle 8.14.5 (wrapper). `python3` is anaconda 3.11.7, and the collector uses `/usr/bin/python3` (Xcode Python 3.9).
- iOS: Simulator iPhone 17 Pro `CEB78CCC-1804-44BB-83EB-3436F44A5E8A`, iOS 26.5. It was already booted at start and left booted.
- Android: AVD `Medium_Phone_API_36` (`emulator-5554`), Android 16, API 36. **It was already running before this QA (pid 82121), was not started by this QA, and is left running as found.** No emulator was started by QA, so none was shut down.
- Fixtures: synthetic only. The Android flows use debug storage namespaces such as `and-<hex>`. The rotation probe used namespace `and-e7c4367ecb41`. The iOS UI tests use their own `xct-` namespaces.
- **Host sleep during the run:** `pmset -g log` shows the Mac on battery (33 %) entering sleep at 2026-10-13 01:38:09 KST (16:38:09Z), with only maintenance dark wakes until about 09:14 KST. The verifier was paused across that interval, not hung. Every step result is from the same process (`verify-local.sh` pid 1261).
- No host network, firewall, SIP, sudoers or BPF change. No cloud, server or deploy. No commit, reset, clean, stash or push. QA never ran sudo.

## Cases

Times are UTC. KST is +9 h.

### QA-01 / AC-01, AC-05 — one whole `scripts/verify-local.sh --with-emulator`

- **Command:** `CAREFULL_AC05_EVIDENCE_ROOT=<this folder>/evidence/case1 bash scripts/verify-local.sh --with-emulator`. `verify-local.sh` has no `--evidence-dir` flag, so the driver's documented `CAREFULL_AC05_EVIDENCE_ROOT` was used to point its durable root at this QA folder. No `evaluate` and no `--app` were used (DR3-03).
- **Times:** start 2026-10-12T15:42:45Z, end 2026-10-13T00:29:34Z, **exit code 3**.
- **Log:** `evidence/case1/verify-local.log`. Times are in `evidence/case1/verify-local.times`.
- **Expected:** every gate PASS and exit 0. The iOS AC-05 step should get a fresh collector armed after the checkpoint, pass the post-READY built-identity re-check, and produce a verdict with `built_identity` bound.
- **Actual:** **34 PASS and 1 BLOCKED_ENV, with no FAIL.**
  - Host unit tests: 96, 0 skipped.
  - iosX64 tests: 153, 0 skipped, all required SQL suites present.
  - Xcode Simulator XCTest: 23/23, 0 skipped.
  - `HOSTED_STORE cipher_version=4.10.0 community`, plus the app log line `GRAPH_MARKER mode=EncryptedDevice schema=1 cipher=4.10.0 community`.
  - AC-05 harness: 68 tests OK.
  - AC-05 `prepare`: `build-for-testing rc=0`, `AUDIT_RESULT exit=0`.
  - Android instrumentation: 160, 0 skipped, required suites present.
  - Installed Android flows: 5/5 PASS. Airplane-mode flows: 2/2 PASS.
  - Static network, Release and backup checks: PASS.
  - **BLOCKED_ENV:** `iOS AC-05 runtime offline …`.
- **AC-05 checkpoint:**
  - PID preflight passed: launch and terminate, with the exact PID detected.
  - `AC05_AWAITING_COLLECTOR {"driver_pid": 15645, "timeout_seconds": 1800, "collector_sha256": "ea41e8e2…5364ad"}` was printed at 2026-10-12T15:55:32Z, so the deadline was 16:25:32Z (2026-10-13 01:25:32 KST).
  - One coordinator `ask` was sent at 15:55:45Z (`msg_ac139627ac40`). It contained the exact hash-checked human command, the driver pid as the checkpoint session identifier, the deadline, and the names of the stale sessions not to reuse.
  - No collector session appeared before the deadline. The driver printed `BLOCKED_ENV: no armed target-scoped collector … nothing was measured`. `AWAITING_COLLECTOR.json` records `resolved=false` and `session=null` (`evidence/case1/AWAITING_COLLECTOR.json`).
  - The `ask` client timed out after 1800 s with the question still pending. QA then sent escalation `msg_35c7edcc07eb` saying the checkpoint had expired.
  - The coordinator later corrected the record (`msg_35f5de06ba04`): the human started the collector at 2026-10-13 09:14 KST, session `20261013T091416-ea4d6c13`, which is after the deadline. Per that instruction, **this late session was not used for any observation or verdict.** It ended on its own 15-minute watchdog (FINAL 09:29 KST). The two stale sessions from 2026-10-12 and the old run-2 observation were not used either.
- **Post-READY built-identity re-check: NOT REACHED.** No READY happened, so the driver returned before that check. In this run nothing was measured, and no `verdict.json`, `identity.json` or `marks.json` was written. The files of those names in `build/evidence/ac05/` predate this checkpoint (2026-10-12) and were not used.
- **Outcome:**
  - **QA-01 BLOCKED.** Cause: the environment (human collector start) missed the bounded checkpoint. The candidate showed no failure.
  - **AC-01: BLOCKED. The whole run exited 3, not 0.**
  - **AC-05 iOS fresh packet observation: BLOCKED_ENV.**

### QA-01R / AC-01, AC-05 — retry: second whole `scripts/verify-local.sh --with-emulator` (decides AC-01 and AC-05)

- **Preconditions** (2026-10-13T02:34:44Z, `evidence/case1-rerun/identity-before.txt`):
  - candidate 170/170 and `STATUS_MATCH`;
  - pinned script hashes unchanged (collector `ea41e8e2…5364ad`);
  - Mac on AC power at 100 %;
  - no collector, `verify-local` or `ios_ac05_session` process running;
  - the only existing sessions were the three stale ones (`20261012T105821-9f632e95`, `20261012T124642-4c87e88d`, `20261013T091416-ea4d6c13`).
- **Command:** `CAREFULL_AC05_EVIDENCE_ROOT=<this folder>/evidence/case1-rerun caffeinate -dimsu bash scripts/verify-local.sh --with-emulator > evidence/case1-rerun/verify-local.log 2>&1`. No `evaluate` and no `--app` (DR3-03).
- **Times:** start 2026-10-13T02:35:08Z, end 03:38:05Z, **exit code 3** (`evidence/case1-rerun/verify-local.times`). With `caffeinate -dimsu` and AC power, the host did not sleep.
- **Durable AC-05 files:** this run's `AWAITING_COLLECTOR.json`, `audit.json`, `audit.log` and `built-identity.json` were written to `build/evidence/ac05/`, not to the `CAREFULL_AC05_EVIDENCE_ROOT` folder. QA copied them into `evidence/case1-rerun/` with `cp -p`; their hashes are in `durable-copies.sha256`. Their mtimes are 11:48–12:18 KST, which is inside this run.
- **Expected:** every gate PASS and exit 0. A fresh collector armed within the checkpoint, the post-READY built-identity re-check passes, and an observation verdict with `built_identity` bound.
- **Actual: 34 PASS and 1 BLOCKED_ENV, with no FAIL.** This is the same gate set and result as QA-01.
  - Host unit tests: 96, 0 skipped.
  - iosX64 tests: 153, 0 skipped, `missing_required=[]`.
  - Simulator XCTest: 23 (13 hosted + 10 UI), 0 failures.
  - `HOSTED_STORE cipher_version=4.10.0 community`, plus the app log line `GRAPH_MARKER mode=EncryptedDevice schema=1 cipher=4.10.0 community`.
  - `BACKUP_READBACK … isExcludedFromBackup=true` for the directory, DB, WAL and SHM.
  - SQLCipher negative controls: 12/12.
  - AC-05 harness: 68 tests OK.
  - AC-05 `prepare`: `build-for-testing rc=0`, `AUDIT_RESULT exit=0`.
  - Android instrumentation: 160 on API 36.
  - Installed Android flows: restart, failure, postcommit, lostkey and delete all PASS, with inventory `uncovered: []`.
  - Airplane-mode flows: restart and delete both PASS.
  - Static network, Release and backup checks: PASS.
  - **BLOCKED_ENV:** `iOS AC-05 runtime offline …`.
- **Built identity:** `case1-rerun/built-identity.json` is identical to QA-01: `iosApp be066910…`, `iosApp.debug.dylib d697c3d7…`, `__preview.dylib 4f1f6795…`, `SQLCipher 9cc51087…`, `xctestrun d2862699…`, `audit_sha256 ea9ff562…`. The build is reproducible from the frozen candidate.
- **AC-05 checkpoint:**
  - PID preflight passed with `PIDPROBE OK two distinct exact lifetimes [61010, 61095]`.
  - `AC05_AWAITING_COLLECTOR {"driver_pid": 60905, "timeout_seconds": 1800, …}` was printed at 2026-10-13T02:48:36Z (`started_epoch 1791859716.745`). The deadline was **03:18:36Z, which is 12:18:36 KST**.
  - QA sent **one** coordinator `ask` at about 02:49:04Z (`msg_ce9469a7d97c`). It contained:
    - the exact hash-checked command `echo 'ea41e8e2…5364ad  …/scripts/ios_pktap_collector.py' | shasum -a 256 -c - && sudo /usr/bin/python3 -I -B …/scripts/ios_pktap_collector.py`;
    - driver pid 60905;
    - the session root `build/evidence/ac05-session/`;
    - the three stale session ids not to reuse;
    - the deadline in UTC and KST.
  - **No reply came.** The ask client timed out at 03:19:04Z with the question pending.
  - At 03:18:37Z the driver resolved `resolved=false` and `session=null` (`case1-rerun/AWAITING_COLLECTOR.json`). It printed `BLOCKED_ENV: no armed target-scoped collector (needs the one-time human sudo start); nothing was measured.`
  - At 03:19Z QA sent escalation `msg_ea59b4aaa235`: the checkpoint had expired and the collector should not be started for this run.
- **Late session, not used:**
  - A collector session `20261013T123057-af86ea12` started at **2026-10-13 12:30:57 KST (03:30:57Z), 12 min 21 s after the deadline**, while the verifier was already in its Android steps.
  - Its `READY.json` has script sha `ea41e8e2…` and collector pid 3391; a copy is in `case1-rerun/late-session-20261013T123057-READY.json.copy`.
  - Its `capture.txt` was 0 bytes at 03:38Z.
  - Driver 60905 had already resolved without a session, and this run never wrote STOP for it. It was **not used for any observation or verdict.** It runs out on its own 900 s watchdog at about 12:45:57 KST.
  - At the end, the human-started root processes (pids 3120, 3390 and 3391) were still present. QA did not touch them and never ran sudo.
- **Post-READY built-identity re-check: NOT REACHED again.** No READY happened in time, so the driver returned before that check. No `verdict.json`, `identity.json` or `marks.json` was written by this run. The files of those names in `build/evidence/ac05/` are dated 2026-10-12 or 2026-10-13 00:12 KST, predate this run, and were not used.
- **Outcome:**
  - **QA-01R BLOCKED.** Cause: the human collector start missed the bounded checkpoint a second time. The coordinator did not answer the ask before the deadline. The candidate showed no failure.
  - **AC-01: BLOCKED. The whole run exited 3, not 0.**
  - **AC-05 iOS fresh packet observation: BLOCKED_ENV.**
  - Per the retry scope, there is no third run.

### QA-05A / AC-05 only — fresh iOS packet observation (task `task_81883dcde3a8`, dispatch `ctx_da0013d1760e`)

Decides AC-05 only. It does not decide AC-01: no whole `verify-local.sh` was run.

- **Owner:** Claude Opus 5.5 (`claude-opus-5-5`), the designated QA model. Mode `REPORT_ONLY`. No subagents.
- **Preconditions** (2026-10-13T07:03:25Z, `evidence/case5-ac05-only/identity-before.txt`):
  - candidate list SHA `ebc4f489…8f8d1`, `shasum -c` **170/170 OK**, `STATUS_MATCH`;
  - HEAD `1dfb70f2` with 1 commit;
  - pinned hashes unchanged: collector `ea41e8e2…5364ad`, `verify-local.sh` `161d510e…d405a`, `ios_ac05_session.py` `41cc3052…bdce7`;
  - Mac on AC power at 100 %;
  - no collector, `verify-local` or `ios_ac05_session` process running;
  - Simulator: the same iPhone 17 Pro `CEB78CCC-1804-44BB-83EB-3436F44A5E8A` (iOS 26.5) as QA-01R, already booted;
  - existing sessions: only the four stale ones (`20261012T105821-9f632e95`, `20261012T124642-4c87e88d`, `20261013T091416-ea4d6c13`, `20261013T123057-af86ea12`).
- **Commands:** exactly the two AC-05 commands of `verify-local.sh` (lines 107 and 109), in order, under `caffeinate -dimsu`, with `CAREFULL_AC05_EVIDENCE_ROOT=<this folder>/evidence/case5-ac05-only`:
  1. `python3 -I scripts/ios_ac05_session.py prepare --sim CEB78CCC-1804-44BB-83EB-3436F44A5E8A`: 07:03:38Z–07:04:17Z, **rc 0** (`prepare.log`). Output: `AUDIT_RESULT exit=0`, and the audited built identity `iosApp be066910…`, `iosApp.debug.dylib d697c3d7…`, `__preview.dylib 4f1f6795…`, `SQLCipher 9cc51087…`, `xctestrun d2862699…`. These are identical to QA-01 and QA-01R.
  2. `python3 -I scripts/ios_ac05_session.py run --sim CEB78CCC-1804-44BB-83EB-3436F44A5E8A --pid-preflight --wait-ready 1800`: 07:04:17Z–07:22:14Z, **rc 0** (`run.log`, `ac05.times`).
  - No manual `evaluate` and no `--app` were run on this evidence (DR3-03).
- **Checkpoint:**
  - PID preflight: `PIDPROBE OK two distinct exact lifetimes [45936, 46057]`.
  - `AC05_AWAITING_COLLECTOR {"driver_pid": 45785, "timeout_seconds": 1800, "collector_sha256": "ea41e8e2…5364ad"}` printed at **07:04:32Z** (`started_epoch 1791875072.005`). Deadline: **2026-10-13T07:34:32Z = 16:34:32 KST**.
  - QA sent **one** coordinator `ask` at 07:04:46Z (`ask-sent.txt`). It contained:
    - the exact hash-checked command `echo 'ea41e8e2…5364ad  /Users/user/Desktop/harness/carefull/scripts/ios_pktap_collector.py' | shasum -a 256 -c - && sudo /usr/bin/python3 -I -B …/scripts/ios_pktap_collector.py`;
    - driver pid 45785;
    - the session root `build/evidence/ac05-session/`;
    - the four stale session ids to avoid;
    - the deadline in KST and UTC.
  - QA never ran sudo.
  - **Coordinator reply** (`ask-reply.txt`, received about 07:20:49Z): "started. Coordinator verified at 16:20:42 KST (07:20:42Z): new session 20261013T162025-f8a1394b created 16:20:25 KST, before the 16:34:32 KST deadline, containing READY.json and capture.txt; collector processes 61044/61085/61086 running; driver pid 45785 alive. Not one of the stale sessions."
- **Fresh collector session** `20261013T162025-f8a1394b`:
  - `READY.json`: started 2026-10-13T16:20:25+0900 (07:20:25Z), **14 min 7 s before the deadline**. Collector pid 61086, tcpdump pid 61103, script sha `ea41e8e2…5364ad`, filter `proc = iosApp or eproc = iosApp` on `pktap,all`, watchdog 900 s.
  - The driver resolved it at 07:20:27Z (`AWAITING_COLLECTOR.json`: `resolved=true`, `session=…/20261013T162025-f8a1394b`). It printed `collector READY … remaining=898s sha256=ea41e8e2…`, which is above the 600 s minimum.
  - None of the stale sessions was used.
- **Post-READY built-identity re-check: PASS (executed for the first time in a real run).**
  - After READY, the driver re-hashed the built products against the prepared hashes. A mismatch would print `BLOCKED_ENV: built products changed after the audit/prepare` and return 3 (`ios_ac05_session.py` line 570). That did not happen, and the run went on to measure.
  - Installed-vs-built identity (`identity.json`): `ok: true` and `pre_flow_ok: true`, both before and after the flow. iosApp, debug dylib and SQLCipher are installed == built, arch x86_64.
- **`built_identity` binding in `verdict.json`: bound.**
  - `prepared_hashes` are the five full hashes above.
  - `prepared_audit_sha256` = `rerun_audit_sha256` = `ea9ff56202e84ec42e19ed7b421d8929d146d681486276bc3bf9f88625c9ec47`.
  - `audit_exit` is 0.
- **Observation:**
  - Native controls ran twice, each with xcodebuild rc 0 and one exact pid (61296 and 61719). Each sent udp4, udp6 and tcp4. Each control was observed on its own ports: udp4 1, udp6 1 and tcp4 4 records per control. This is the positive control that the collector sees app-process traffic.
  - Clean flow window 07:21:02Z–07:22:11Z, test `testRestartKeepsMealTimesAlarmTodayAndTheChosenResult` **passed** (`flow.log`). App PIDs observed in the window: [62581, 63186, 63535].
  - Capture: 22 records, continuation 0, unattributed 0. **Target-attributed records outside the verifier's own control endpoints: 0.**
  - Collector FINAL: `STOPPED_CLEAN` via the STOP file, tcpdump rc 0, 22 captured, 0 dropped by kernel, duration 108.49 s, ended 16:22:14 KST.
- **Verdict:** `AC05_IOS_RUNTIME exit=0 (complete approved method, flow succeeded, zero app-attributed packets)`. `verdict.json` has `exit 0`, `fail []`, `incomplete []`. The `run` command exit code is **0**.
- **Durable files:**
  - The driver retained hash-bound copies under `evidence/case5-ac05-only/ac05-session-20261013T162025-f8a1394b/`: capture `edd55a31…`, FINAL `199ab1a3…`, verdict and marks. `shasum -c SHA256SUMS` gave 4/4 OK.
  - The other durable files were written to `build/evidence/ac05/` (all mtimes 16:04–16:22 KST, inside this run). QA copied them, with the session's READY, FINAL and capture, to `evidence/case5-ac05-only/durable/` using `cp -p`. Their hashes are in `durable-copies.sha256`.
  - The retained `ac05-verdict.json` (`0ba90a92…`) and the `build/` `verdict.json` (`99764a85…`) differ only in JSON serialization. Their key-sorted content is identical. The same holds for `marks.json`.
- **After** (07:22:47Z, `identity-after.txt`): 170/170 OK, `STATUS_MATCH`, HEAD `1dfb70f2` with 1 commit, pinned hashes unchanged, AC power. No collector, verifier or driver process remained, because the collector exited on STOP.
- **Outcome:**
  - **QA-05A PASS.**
  - **AC-05 iOS fresh packet observation: PASS**, with the post-READY built-identity re-check passed and `built_identity` bound.
  - **AC-01 stays BLOCKED**: this ac05-only run is not a whole `verify-local.sh` run and cannot produce a whole-run exit 0.

### QA-02 / AC-02, 03, 07, 08, 09, 12, 13 — iOS Simulator

All of this evidence comes from the same QA-01 run, at 2026-10-13 00:3x–00:53 KST. Logs: `evidence/case2-ios/ios-test.log` and `xctest-cases.txt`. Kotlin suite table with timestamps: `kotlin-suites.txt`.

| Sub-case | Evidence (this run) | Expected | Actual | Outcome |
|---|---|---|---|---|
| Installed restart flow (AC-03/04) | XCUITest `testRestartKeepsMealTimesAlarmTodayAndTheChosenResult` (53 s), `testAfterMealFlowSavesScheduleAndRecordsResult` | Values and the chosen result survive terminate and relaunch | passed | PASS |
| Early-hydration guard (loading line, controls disabled) | commonTest `MedicationFlowHydrationTest` 6/6 on iosX64 (Kotlin/Native) and on JVM, including `noEditorResultOrDeleteActionReachesTheDraftOrRepositoryBeforeTheFirstSnapshot`. `MedicationFlowStorageStateTest` 8/8 | No edit, result or delete before the first snapshot. Loading line shown and controls disabled until hydrated | passed | PASS (unit level). The sub-second loading state on the installed app was not separately captured on screen. |
| Controller/scene recreate (hosted) | `EncryptedStoreHostedTests.testControllerCreateOverlapDisposeRecreateKeepsExactlyOneOpenStore`, `IosStorageOwnerLifecycleTest` 3/3, `StorageOwnershipTest` 8/8 | Exactly one open store across overlap, dispose and recreate | passed | PASS |
| Offline (AC-05) | Static checks only: `ios-symbols` reports no network imports in the app, the debug dylib or SQLCipher (with a positive control), and the capability audit exit is 0. The runtime packet observation is BLOCKED (QA-01) | Flow passes with zero app-attributed packets | not measured | **BLOCKED** (same cause as QA-01) |
| Storage failure (AC-07/08) | `testInjectedStorageFailureShowsErrorNeverSuccessAndRestartKeepsThePreviousValue`, `testPostCommitSafetyFailureStopsWritingAndRestartShowsTheCommittedResult`. iOS Release excludes the injection (5 → 0 strings) | Error and never success, previous value kept, no injection in Release | passed | PASS |
| Lost key (AC-09c) | `testLostKeyShowsUnavailableAndNeverCreatesNewData`, hosted `testMissingKeyForAnExistingDatabaseIsUnavailableAndMintsNothing`, `testWrongSecretInTheKeychainFailsOnARealEncryptedRead`, `testCorruptedAndZeroByteDatabasesAreRejectedAndPreserved` | Unavailable state, nothing new created, DB preserved | passed | PASS |
| Delete (AC-12) | `testDeleteCancelKeepsDataConfirmEmptiesAcrossRestart` | Cancel keeps the data. Confirm leaves it empty across restart | passed | PASS |
| Backup and Keychain (AC-13) | `BACKUP_READBACK … isExcludedFromBackup=true` for the directory, `carefull.db`, `-wal` and `-shm`. `testCreatesSecretWithThisDeviceOnlyAndNotSynchronizableReadBack`, weaker-accessibility rejection tests | All true, ThisDeviceOnly, not synchronizable | passed | PASS (restore NOT_RUN) |

### QA-03 / AC-03, 05, 08, 09, 10, 12, 14 — Android AVD

**(a) Rotate/recreate `MainActivity` during and after a save (new QA probe).**

- **Command:** `python3 -I evidence/case3-android/qa_rotation_probe.py`, 2026-10-13T00:31:13Z–00:33:59Z, rc 1. Files: `rotation.log`, `rotation-logcat.txt`, `rotation-recreate-evidence.txt`, screenshots `rot-*.png`. Rotation settings were restored afterwards to `accelerometer_rotation=1`, `user_rotation=0`.
- **Steps:**
  1. Do a cold start in a fresh namespace and count the open fds of the namespace DB.
  2. Enter the three meal times and choose after-meal. Tap 저장 and set landscape in **one `adb shell` call**: rotation during the save.
  3. Check the recreated instance and the fd count.
  4. Force-stop, restart and compare.
  5. Tap 복용함 and rotate in one call: rotation during a result write.
  6. Rotate back after the save, which gives a 3rd instance, and record 건너뜀 there.
  7. Wait 3 s, force-stop and restart.
- **Expected:**
  - Each rotation recreates the activity in the same process.
  - Exactly one open handle to the DB at every point.
  - The in-flight save either commits fully or not at all, and the new instance shows what the store holds.
  - No disposed instance writes later: the newest result wins after restart.
  - No crash.
- **Actual:**
  - Four recreates happened. Each `ActivityTaskManager: Config changes=… land|port` is followed by a new `GRAPH_MARKER mode=EncryptedDevice schema=1 cipher=4.9.0 community` in the **same pid**: 20152 twice and 20584 twice.
  - `AndroidManifest.xml` declares no `configChanges`. The landscape screenshots are 2400×1080.
  - The main DB fd count was **1** after the first open, after each recreate and after the final restart.
  - The save made during the rotation committed. The recreated instance showed `08:00/12:00/18:00` with `08:30/12:30/18:30 · 예정`, and the force-stop restart showed the same values.
  - The result written during the rotation (`복용함`) was shown by the new instance.
  - After 건너뜀 in the 3rd instance and a restart, the screen showed `08:30 응답함: 건너뜀`, and `복용함` was absent: **no stale write**.
  - The crash buffer was empty. All 7 GRAPH_MARKER lines show the encrypted graph, and none says `unavailable`.
- **Probe instrument defect, disclosed:** the 3 FAIL lines in `rotation.log` ("MainActivity instance was recreated …") came from the probe's recreate check. It compared the `ActivityRecord{token}` from `dumpsys`, which is kept across a config-change relaunch, so the check was invalid. It is replaced by the logcat evidence above (`rotation-probe-note.md`). The probe's own GRAPH_MARKER filter returned an empty list, so that line is not used. The marker evidence is taken from `rotation-logcat.txt`.
- **Limit:** the tap and the rotation were ≈0.4 s apart in one shell call. The overlap with the in-flight transaction is likely but not proven by timing. The atomicity under overlapping owners is covered by `AndroidStorageOwnerLifecycleTest` and `StorageOwnershipTest`, which were GREEN in this run.
- **Outcome: PASS**, with the instrument correction above.

**(b) Force-stop restart, failure, post-commit, lost key, delete, raw files and backup inventory.** These were run inside QA-01 by `scripts/android_installed_flow.py`, 2026-10-13 09:16–09:24 KST:

- restart, failure, postcommit, lostkey and delete: **PASS**;
- inventory check: `every generated file is covered by an exclude rule or the no-backup directory (uncovered: [])`;
- the graph marker was seen with `cipher=4.9.0`;
- the raw-file checks passed;
- screenshots: `evidence/case3-android/verify-android-installed/`.

**Outcome: PASS.**

**(c) Airplane mode.**

- Run inside QA-01 by `android_installed_flow.py --offline restart delete`, 09:25–09:29 KST.
- Observed before: `airplane_mode_on=0`, ping ok, `Active default network: 103`.
- Observed after enabling: `airplane_mode_on=1`, ping returns no output, `Active default network: none`.
- restart [airplane] and delete [airplane] were both **PASS**, and airplane mode was restored afterwards.
- Screenshots: `verify-android-installed-offline/`.

**Outcome: PASS.**

**(d) Instrumentation.** 160 tests with 0 skipped, including:

- `AndroidSqlNativeSuiteTest` (wrong, missing and same key; corrupt rows; raw files without marker or key; version witnesses);
- `SqlCareStoreContractTest`;
- `PersistenceSecurityTest` (envelope wrong-length and tamper);
- `AccessibilityTreeTest`;
- `AndroidStorageOwnerLifecycleTest`.

**Outcome: PASS.**

### QA-04 — Negative controls

| Control | Evidence (QA-01 log) | Expected | Actual | Outcome |
|---|---|---|---|---|
| SQLCipher cache tamper (CR-03) | `scripts/test_setup_sqlcipher.sh` | 12/12 tampers restored or refused, nonzero where unrepairable | `sqlcipher setup negative controls: 12/12 passed` | PASS |
| Wrong archive pin | step "SQLCipher pin negative control" | nonzero | PASS | PASS |
| Inspection-tool failure (harness) | `python3 -I scripts/test_ac05_harness.py`, which covers per-tool, per-image and per-mode PATH-wrapper failures (`nm`, `otool`, `strings`, `codesign`, `lipo`: rc, empty, garbage) → UNKNOWN or exit 3, plus FINAL/identity tests | all OK, 0 skipped | `Ran 68 tests … OK` | PASS |
| Release has no debug injection | iOS: 5 strings in Debug → 0 in Release. Android `release-apk` | 0 in Release | PASS | PASS |

## AC-01..AC-15 status on candidate `ebc4f489…8f8d1`

"Now" means evidence produced by this QA: the QA-01 run on 2026-10-12/13, the QA-01R rerun on 2026-10-13 02:35–03:38Z, the QA-05A AC-05-only run on 2026-10-13 07:03–07:22Z, or the QA-03a probe. QA-01R repeated every automated gate behind the "now" rows with the same results. "Earlier" means evidence from Implementation or Review, which is not re-counted as a QA result.

| AC | QA status | Evidence now | Earlier evidence (not reused as a QA PASS) |
|---|---|---|---|
| AC-01 | **BLOCKED** (final, from QA-01R; unchanged by QA-05A) | Both whole runs exited rc 3 with 34 PASS, 1 BLOCKED_ENV (AC-05 runtime) and 0 FAIL: QA-01R and QA-01. `cipher_version` 4.10.0 seen in the hosted XCTest and in the app log. QA-05A ran only the two AC-05 commands, so it cannot give a whole-run exit 0 and does not change AC-01 | Impl/Review suites green. Never a whole-run exit 0 on this candidate |
| AC-02 | PASS | GRAPH_MARKER EncryptedDevice on iOS (4.10.0) and Android (4.9.0). Hosted fresh-open test. Installed first launch | — |
| AC-03 | PASS | iOS XCUITest restart. Android force-stop restart (online and airplane). Rotation probe restart | — |
| AC-04 | PASS | Android installed restart → 건너뜀 latest after restart. Contract suites (revision and outbox order survive reopen) on iOS and Android | — |
| AC-05 | **PASS** (final, from QA-05A) | **QA-05A:** fresh iOS packet observation `AC05_IOS_RUNTIME exit=0`, `run` rc 0. Fresh session `20261013T162025-f8a1394b`, READY 14 min before the deadline. Post-READY built-identity re-check passed. `built_identity` bound (audit `ea9ff562…` prepared = rerun). Both native controls observed. 0 target-attributed records outside the control endpoints in the clean flow window, and the flow test passed. Android airplane-mode restart and delete PASS in QA-01 and QA-01R. Static: no INTERNET in the merged manifests, no network client in sources, no iOS network imports, iOS capability audit exit 0. (QA-01 and QA-01R iOS observation BLOCKED_ENV; superseded by QA-05A) | Run-2 observation from an older build is explicitly not reused |
| AC-06 | PASS | `IosSqlCareStoreContractTest` 22, Android `SqlCareStoreContractTest`, memory contract. Reopen cases on all three. No clock reads outside the adapter | — |
| AC-07 | PASS | Native suites (iOS 23, Android) and Android `failure`/`postcommit` flows. iOS failure XCUITests | — |
| AC-08 | PASS | Installed failure flows on both platforms. Release exclusion on iOS and Android | — |
| AC-09 | PASS | Same, wrong and missing key, corrupt and zero-byte DB, envelope tamper and wrong length, lost-key installed flows on both platforms. DB preserved | — |
| AC-10 | PASS | `rawFilesHaveNeitherMarkerNorKeyAndTheDetectorFindsPlaintext` on iOS and Android. Android installed raw-file checks. Positive-control detector. Plus AC-09(b) and `cipher_version` | — |
| AC-11 | PASS | `versionWitnessesMustAgreeAndBeSupported` (iOS, Android) and the higher-version rejection inside the native suites | — |
| AC-12 | PASS | iOS `testDeleteCancelKeepsDataConfirmEmptiesAcrossRestart`. Android delete (online and airplane). Tombstone contract after reopen | — |
| AC-13 | PASS (restore NOT_RUN) | BACKUP_READBACK true for the directory, DB, WAL and SHM. Keychain ThisDeviceOnly and not synchronizable read-back | — |
| AC-14 | PASS (restore NOT_RUN) | `check-backup-rules.sh` on both APKs. Installed inventory `uncovered: []` | `bmgr` dry-run not run |
| AC-15 | PASS | 170/170 at start and end, `STATUS_MATCH`, no new commit, `git diff --check` clean, no network permission or client | Preservation 506/507 (`AGENTS.md` user edit) per Review |

## Defects / Repairs

- **Product defects found: none.** No failing case points at the candidate.
- **Repairs:** none (`REPORT_ONLY`).
- **QA-side issue, disclosed:** the QA-03a probe's recreate indicator was invalid (see QA-03a). It is a QA instrument issue, not a candidate defect.
- **Open follow-ups from delta review 3, not QA defects:**
  - **DR3-01 (P3):** the polling test for FINAL does not exercise polling.
  - **DR3-02 (P3):** a schema-malformed or deeply nested FINAL raises (exit 1) instead of giving INCOMPLETE.
  - **DR3-03 (P3):** manual `evaluate` and `--app` paths can produce an unbound verdict. QA did not use them, including in QA-05A.
  - DR3-01..03 stay **open follow-ups** after QA-05A. The QA-05A PASS used only the integrated `run` path, so it does not close them.

## Original flow / Adjacent flow

- **Original changed flow:** encrypted DB wired to the screens on both platforms. Restart, failure, lost key and delete were exercised in this run on both platforms (PASS). Android rotate/recreate PASS.
- **Adjacent flows:** first launch, accessibility text inputs and the largest text size on iOS (`testTextInputsExposeAccessibleNames`, `testLargestAccessibilityTextSize…`, `testLargestTextNextFieldFocuses…`), and Android `AccessibilityTreeTest`. All passed in this run.

## Review after repair

Not applicable: no code, test or config change by QA.

## Not tested / Blockers

- **Resolved by QA-05A:** the AC-05 iOS fresh packet observation is now PASS (exit 0, built identity re-checked after READY and bound). The QA-01 and QA-01R history below is kept as the record.
- **BLOCKED:**
  - **AC-01 whole-run exit 0.** It is still BLOCKED. The ac05-only QA-05A cannot provide it: only a whole `verify-local.sh --with-emulator` run with exit 0 can.
  - (History) AC-05 iOS fresh packet observation in QA-01 and QA-01R.
  - Exact cause: in both whole runs, the human-started privileged collector (sudo, human only by design) was not armed within the 1800 s checkpoint.
    - **QA-01:** the window was 15:55:32Z–16:25:32Z. The collector started at 2026-10-13 09:14 KST, after the deadline, and was not used. Contributing factor: the host slept on battery from 01:38 KST.
    - **QA-01R:** the window was 02:48:36Z–03:18:36Z (11:48:36–12:18:36 KST), with the host awake on AC power. The coordinator ask `msg_ce9469a7d97c` got no reply before the deadline. A collector started at 12:30:57 KST, 12 min 21 s late, and was not used.
  - The post-READY built-identity re-check (RR-01) therefore did not execute in either whole run. It first executed, and passed, in QA-05A.
  - Next step, if the user wants it: the human must be ready at the keyboard **before** `AC05_AWAITING_COLLECTOR` prints, so that the collector reaches READY inside the 30-minute window. The prepare and preflight steps take about 13 minutes from the run start. Per the retry scope, QA does not start a third run.
- **NOT_RUN:**
  - real iCloud and Android backup/restore, and `bmgr`: out of scope (scope §2);
  - physical device;
  - arm64 Simulator slice (the host is x86_64);
  - signing and deploy;
  - the participant path.
- **Kept separate, not re-judged:** the earlier small-screen (iPhone SE) and accessibility-name findings, and the Android 8–10 system-bar test finding (scope §7, D-10). This run executed only the default iPhone 17 Pro and API 36 targets.

## Status

**BLOCKED** (after QA-05A).
- Every executed mandatory case passed in both whole runs and in QA-05A, and no product defect was found.
- **AC-05 is now PASS** (QA-05A).
- **AC-01 is still BLOCKED.** No whole `verify-local.sh` run on this candidate has exited 0, and an ac05-only run cannot provide that. Under the SKILL, a mandatory case that could not be completed keeps the overall Status BLOCKED, not PASS. The cause is environmental and operator-side (the collector missed the checkpoint in both whole runs), not a candidate failure.
- Getting AC-01 to PASS needs a new whole `verify-local.sh --with-emulator` run, with the human ready at the checkpoint. That is a new user or coordinator decision.

Participant release: **NOT_IN_SCOPE**

## Commands (summary)

| UTC | Command | Exit | Evidence |
|---|---|---|---|
| 2026-10-12 15:42:04–15:42:41 | `shasum -a 256 -c candidate-sha256.txt`, hashes, `git status` compare | 0, 170/170, STATUS_MATCH | `evidence/identity-before.txt` |
| 15:42:45 → 2026-10-13 00:29:34 | `CAREFULL_AC05_EVIDENCE_ROOT=… bash scripts/verify-local.sh --with-emulator` | **3** | `evidence/case1/` |
| 15:55:45 | `orca orchestration ask` (collector, `msg_ac139627ac40`) | client timeout 1800 s, pending | — |
| 16:38 | `orca orchestration send --type escalation` (checkpoint expired) | sent `msg_35c7edcc07eb` | — |
| 2026-10-13 00:31:13–00:33:59 | `python3 -I evidence/case3-android/qa_rotation_probe.py` | 1 (instrument defect, see QA-03a) | `evidence/case3-android/` |
| 00:35–02:05 | `orca orchestration ask` "separate AC-05 re-run? ac05-only / whole-rerun / no-rerun" (`msg_cd259d5f57e3`), resumed twice | **no reply in 90 min**, still pending | — |
| 02:05:56 | identity after: `shasum -c` 170/170, HEAD unchanged with 1 commit, STATUS_MATCH, emulator `airplane_mode_on=0`, `user_rotation=0`, no collector process | 0 | `evidence/identity-after.txt` |
| **Retry `ctx_8a19feb0831f`** | | | |
| 2026-10-13 02:34:44 | identity before: `shasum -c` 170/170, hashes, STATUS_MATCH, `pmset` AC power, no stale process | 0 | `evidence/case1-rerun/identity-before.txt` |
| 02:35:08 → 03:38:05 | `CAREFULL_AC05_EVIDENCE_ROOT=…/case1-rerun caffeinate -dimsu bash scripts/verify-local.sh --with-emulator` | **3** | `evidence/case1-rerun/verify-local.log`, `.times` |
| 02:49:04 → 03:19:04 | `orca orchestration ask` (collector, `msg_ce9469a7d97c`) | client timeout 1800 s, no reply | — |
| 03:19 | `orca orchestration send --type escalation` (checkpoint expired, do not start the collector) | sent `msg_ea59b4aaa235` | — |
| 03:38 | `cp -p` of this run's `build/evidence/ac05/{AWAITING_COLLECTOR,audit,built-identity}.json`, `audit.log` and the late READY.json | 0 | `evidence/case1-rerun/durable-copies.sha256` |
| 03:38:46 | identity after: 170/170, HEAD `1dfb70f2` with 1 commit, STATUS_MATCH, emulator `airplane_mode_on=0`, `user_rotation=0`, human collector pids listed (not touched) | 0 | `evidence/case1-rerun/identity-after.txt` |
| **Follow-up `ctx_da0013d1760e` (QA-05A)** | | | |
| 2026-10-13 07:03:25 | identity before: `shasum -c` 170/170, hashes, STATUS_MATCH, AC power, no collector/verifier process, Simulator booted | 0 | `evidence/case5-ac05-only/identity-before.txt` |
| 07:03:38–07:04:17 | `CAREFULL_AC05_EVIDENCE_ROOT=…/case5-ac05-only caffeinate -dimsu python3 -I scripts/ios_ac05_session.py prepare --sim CEB78CCC-…` | 0 | `evidence/case5-ac05-only/prepare.log` |
| 07:04:17–07:22:14 | same env, `python3 -I scripts/ios_ac05_session.py run --sim CEB78CCC-… --pid-preflight --wait-ready 1800` | **0** | `evidence/case5-ac05-only/run.log`, `ac05.times` |
| 07:04:46 → 07:20:49 | `orca orchestration ask` (collector, one question) | reply `started` (verified by the coordinator at 07:20:42Z) | `ask-sent.txt`, `ask-reply.txt` |
| 07:22 | `cp -p` of `build/evidence/ac05/*` from this run plus the session READY/FINAL/capture; `shasum -c SHA256SUMS` of the driver-retained copies | 0, 4/4 OK | `evidence/case5-ac05-only/durable-copies.sha256` |
| 07:22:47 | identity after: 170/170, HEAD `1dfb70f2` with 1 commit, STATUS_MATCH, pinned hashes unchanged, no collector/verifier/driver process | 0 | `evidence/case5-ac05-only/identity-after.txt` |

## Open decision handed back

**After QA-05A (2026-10-13).** The user chose ac05-only. QA-05A gave AC-05 PASS. AC-01 is still BLOCKED, so the overall Status stays BLOCKED. The only remaining way to move AC-01 is a whole `verify-local.sh --with-emulator` run on the same candidate, with the human ready at the checkpoint. Whether to run it is a new decision for the user or coordinator. QA does not start it under this task.

**Resolved by the retry.** The user chose WHOLE-RERUN. QA-01R ran it, and it was BLOCKED_ENV for the same reason. No further run is planned under this task. Any new AC-05 attempt is a new decision for the user or coordinator.

The rest of this section is the text of the first dispatch, kept unchanged.

The coordinator asked QA to ask, before `worker_done`, whether a separate AC-05 re-run is wanted. That ask (`msg_cd259d5f57e3`) got no reply in 90 minutes (00:35–02:05Z), so QA finalized without a re-run. Recommended next step: a fresh dispatch on the same candidate in which the human is at the keyboard with the Mac awake on power.
- **Option A, AC-05 only:** `ios_ac05_session.py prepare`, then `run --pid-preflight --wait-ready 1800`, with `CAREFULL_AC05_EVIDENCE_ROOT` in a QA folder. AC-01 would still be BLOCKED.
- **Option B, whole run:** a second whole `verify-local.sh --with-emulator`, which decides both AC-01 and AC-05.
