# Next-session handoff — M0 Architecture blocked

Task / Stage / Attempt: `carefull-voice-qa-m0-m1-2026-11-25` / **M0 Architecture** / 1.

Role / Parent / Agent: `carefull_architecture` / `/root` / `/root/voice_qa_m0_architecture`.
Requested/Effective model+effort: `gpt-6.1-sol/high`, verified by successful structured native role spawn and canonical agent ID, role metadata. Parent exact model/effort `UNVERIFIED`, coordinator only. Helpers omitted as assigned. Historical Orca/provider records are evidence only.

**Result: NEEDS_CONTEXT; do not start Implementation.** Design, contracts/failure paths, narrow Ktor policy, resource/model timing, target-aware linking, AC matrix and implementation sequence are in [design.md](design.md). B-01 is the only unresolved technical prerequisite: the exact official ORT1.24.2 C iOS archive cannot currently be acquired over validated TLS. Its primary-source URL/SHA is pinned; exact binary slices/headers/minOS/static nature/link are unverified. No new user product/data/distribution decision is requested. Do not substitute an older runtime, guessed hash, arbitrary mirror, TLS bypass, cross-compile-only G1 acceptance, or a SKIPPED PASS.

Fixed input: Planning attempt2 `scope.md` / `candidate-manifest.json`, SHA256 `e1af48ba61e5c4c386bb361b0c389c30d39c6c28e610773fde82234a1403cb78`. HEAD `1dfb70f2fa446a392947d31b2fb445b20bdd8b4a`; existing large dirty/untracked baseline preserved. [input-manifest.json](input-manifest.json) pins216 source/config/resource files;204 have immutable copies under `input-snapshot/`. Planning26-file candidate is documents/evidence, not executable product. All writes are under this Architecture task directory, no commit.

Approved decisions preserved: iosArm64 addition plus actual Intel iosX64 G1; Q-02 keeps disease names within question/recent conversation, S9 removes identifiers, registered profile condition values are not sent. No Ponytail. M1 and M2–M7 remain deferred. M0 adds no user collection/transfer/store/UI/recording/participant activation/distribution. Whisper small-q5_1 model download/bundling/load is **M4**, not needed by M0 setup/link.

Technical choices: ORT1.24.2 (≥ local Python ORT1.23.2), Whisper v1.8.2 official source compiled16.0/Metal embedded/CoreML OFF, Ktor3.3.3 **core only/no engine**, SQLCipher.swift4.10.0 both verified iOS slices. Official Whisper prebuilt was inspected and rejected because minOS16.4/CoreML linkage would change current assumptions. No model weights were downloaded. Only isolated source build/link/package probes were run.

Checks and results:

| Command/result artifact | Exit / count / skip | Classification |
|---|---|---|
| `python3 .../capture_inputs.py` | 0 /216 inputs,204 copies | Source/config pin, not product |
| `python3 .../validate_architecture.py` → input-validation.json | 0 /6 of6 /0 | Input/Planning/bundle integrity only |
| Whisper two-target CMake configure/build, logs in probes | 0 each /4 commands | Source compile probe, no app/runtime tests |
| `python3 .../probe_native.py` → probes/native-probe.json | 0 /18 of18 /0 | SQLCipher read-only slice/hash + Whisper merge/clang link |
| `python3 .../probe_whisper_packaging.py` → probes/whisper-packaging-probe.json | 0 /6 of6 /0 | Native artifact packaging probe |
| `python3 .../probe_ort_download.py` → probes/ort-download-probe.json | **3 BLOCKED_ENV** /no successful archive | Environmental input probe, not skipped test or product failure |
| `python3 .../validate_architecture.py --outputs` → final-validation.json | See exact final artifact (expected7 integrity checks) | Input and Architecture output manifest only |

AC state: AC-01 Planning retained/input hashes checked; AC-02–06 and AC-13 **designed, product NOT_RUN**, AC-04 blocked at ORT archive acquisition; AC-07–12/14 M1 deferred. Product Gradle tests/frameworks/app builds, G1 Simulator execution, Android regression/instrumentation, ONNX/Whisper inference, observer/backup restore/device tests were not executed here. Probe PASS cannot be reused as product PASS.

Next owner is **M0 Architecture** in a fresh parent session, same task, attempt2. Resume the same native agent only if safely available, otherwise create the same `carefull_architecture` role and record the prior ID. Required input is this handoff/design/manifests/last validation; do not reload historical task logs. Inspect B-01 once official endpoint state changes or an existing offline **same official archive** is available. Verify SHA, safely inspect actual Info.plist/header/static archives/Mach-O target+minOS, do isolated C ABI/link probes, fill exact ORT paths in design and rerun input/output integrity before READY_FOR_IMPLEMENTATION. Preserve attempt1 failure/evidence and output manifest before any revised attempt.

After Architecture READY, new parent Implementation stage (`carefull_implementation`, gpt-6.1-terra/medium) owns the scoped I1–I6 files in design §9, then independent Code Review and Basic QA. Runtime observer's current CLI lacks run-context support; I5 explicitly specifies the minimal binding change plus negative tests, so proposed run commands are not misrepresented as existing capabilities. No whole-verifier rewrite is authorized. All shared build outputs/Simulator/ADB resources must be assigned and used serially by that next stage. No Architecture process or device remains running/owned after this handoff; all started tool sessions completed.
