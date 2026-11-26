# Ongoing M0 Architecture attempt5 checkpoint

LATEST UPDATE: compact while-loop host LayerNorm passed25/25 bit-exact, max error0, exit0,0.592s. `layernorm_core.py` now implements that proven loop; `convert_fused_faithful.py` uses it. Full conversion is RUNNING under `run_conversion.py`; inspect `active-resource.json` for driver/child PID and finish/exit. No simulator exists. Do not rerun while an owned PID is alive. Exact next restart: first inspect active-resource/full-conversion.exit/tail20 full-conversion.log; on exit0 proceed to first12+512 host model checks; on failure repair the specific error. Stable checkpoint hashes are in `checkpoint-manifest.json`; active logs/partial output are deliberately excluded. The detailed original checkpoint below is historical where superseded by this update.


Task `carefull-voice-qa-m0-m1-2026-11-25`; agent `/root/coreml_architecture_resume`, previous `/root/coreml_architecture`; native carefull_architecture role fixes requested/applied `gpt-6.1-sol/high`. Same Architecture session continued by parent followup after explicit user continue request. Parent now requests a durable handoff for Claude when remaining usage reaches10%; this file prepares that handoff and does not itself switch runtime/model/authentication. Coordinator owns the transition.

**Status IN_PROGRESS, not READY. Full new model conversion is running; no full-model inference yet.** Product Implementation/M1 remain held. Write scope is this Architecture task directory; original product/source/model/golden/reference/thresholds/Planning and previous candidates are unchanged. No commits. No descendants. Read Architecture SKILL once in this session; do not reread AGENTS. Native workflow, no Orca coordination.

## Frozen prior candidate and resources

Previous final candidate: `../attempt4/resume1/candidate-manifest.json`, SHA256 `a0b9a4381fb46340010dc0f34a5ac05436441732115868aa60823d1286b5aa94`,460 files, post-freeze drift0. NEEDS_CHANGES: actual Intel golden138 inferred,49 PASS/89 FAIL, cosine85/138, e5 order49/138, RRF order125/138, min cosine0.996765077. Shape1 passed; shape512 ended with signal9, RBS jetsam/generic; exact trigger unknown, padded NOT_RUN. Candidate validation13/15, failed checks are boundary/completion coverage. Prior artifacts remain immutable.

Prior dedicated simulator67D0053E-6F38-4E0B-A086-DF9846DAD4D9 was shutdown0/delete0, pgrep owned app no match. Next-attempt start again confirmed pgrep no prior builds/apps and simctl booted empty. **No Simulator/device currently owned.** Cheap operator probes use host CoreML only. The last running conversion is finished; live process ownership must be checked before a different executor writes/runs. Never kill user/system simulator services.

## Completed evidence

| Artifact | Actual result |
|---|---|
| `precheck.json` | same task/new attempt5, prior460-file candidate binding, resource/authorization record |
| `source-fetch.json` | public exact ORT v1.23.2 tag/source fetches returned404; do not claim exact tagged implementation was acquired |
| `fused-intermediate-diagnostic.v2.json` / `.log` | exit0,12 golden queries×25 optimized LayerNormalization tensors=300 comparisons. **Sequential fp32 raw sum and square sum, then mean=sum/384, std=sqrt(square_sum/384−mean²+epsilon), then (x−mean)/std×gamma+beta matches all300 exactly, max error0.** Tree/centered reductions differ, max3.433e−5. These are bounded diagnostic outputs, never reference regeneration. |
| `layernorm-arithmetic-variants.json` | B01 first LN only: sequential fp32 moment/division form exact; reciprocal/affine forms differ. |
| `sequential-layernorm.mlpackage`, `coreml-layernorm-diagnostic.json` | unrolled tiny native host CoreML operator,25 B01 layer inputs/outputs all bit-exact, max error0, host run exit0,0.731s total. Not Simulator acceptance. |
| `integer_core.py`, `integer512.mlpackage`, `integer512.onnx`, `integer512-host-diagnostic.json` | width128/K128 tiled signed16 pair saturation→int32 sum/correction. Host CoreML vs frozen ORT matrix kernel, lengths1/12/512 all integer outputs exact;512 has786432 outputs, diff0,2.948s. Largest pair intermediate4,194,304 fp32 elements=16MiB. Actual host maxrss_raw recorded; not a full-model memory guarantee. |
| `loop-layernorm.mlpackage`, `loop-layernorm-conversion.log` | compact MIL while_loop sequential reduction conversion exit0; **host numerical test is NEXT**, not yet recorded. |
| `convert_fused_faithful.py` | prepared full candidate script, NOT_RUN. Reads unchanged source ONNX; replaces25 LayerNorm subgraphs using optimized-node metadata, preserves original gamma/beta/epsilon; calls tiled integer_core; attention/Gelu constant Div uses explicit fused reciprocal alpha; disables common::divide_to_multiply for other divisions. Currently uses unrolled LayerNorm; replace with proven compact loop only after cheap loop test passes. |

Initial tiny host test failed sandbox native compiler temp creation; native host CoreML prediction requires sandbox escalation. Next attempt failed float16 gamma/beta numpy input conversion; v2 explicitly casts those input arrays to declared fp32 and passes. Preserve those logs as TEST_DEFECT/environment evidence, not model failures.

## Exact next actions

Working directory `/Users/user/Desktop/harness/carefull`.

1. Run `harness/02-architecture/carefull-voice-qa-m0-m1-2026-11-25/attempt3/conversion-venv/bin/python harness/02-architecture/carefull-voice-qa-m0-m1-2026-11-25/attempt5/run_loop_layernorm_host.py` with native compiler/cache escalation; save output to a new loop-host log. Inspect JSON `coreml-loop-layernorm-diagnostic.json`:25 outputs must match exactly. This diagnostic source still contains unused unrolled mb program declaration inherited from host runner; actual loaded package is loop-layernorm. Do not confuse that declaration with executed model.
2. If exact, factor/insert same loop arithmetic into `convert_fused_faithful.py` (keep original script version first), then full conversion into attempt5 only. Capture exact exit/log. Ensure replacement nodes skip their removed original dependencies (`x=[] if index in ln_replace`). Keep mask/IO/batch1/L1..512/fp32/CPU_ONLY and all weights unchanged.
3. Cheap full-model host check on first12 existing golden IDs and boundaries, especially512, before any full138 Simulator run. Host output does not count as Intel Simulator acceptance. Compare to unchanged golden and stored ONNX baseline; no baseline or model regeneration. If mismatch, expose first divergent optimized intermediate to isolate remaining MatMulScale/DQL/Gelu/attention arithmetic, rather than long138 runs with an unsupported hypothesis.
4. Only if improvement supported, compile model and Swift probe for x86_64 Simulator+arm64 device using isolated outputs/caches. Create a new dedicated custom simulator set/UDID and app ID. Run shape512/padded/1 **before** full138 so a boundary failure does not waste the long numerical run. Preserve original raw outputs and exact ordering/count; compare all138 with original compare_vectors.py and direct frozen baseline.
5. Freeze current candidate/derived manifests, map AC-01~14 using previous contracts/test plan, record all exits/counts/skips/not-runs, release only owned processes/device, verify hashes. READY_FOR_IMPLEMENTATION requires all prerequisite decisions and complete numerical/boundary proof; current state is not READY.

## Contracts and limitations to carry forward

`../attempt4/resume1/contracts-and-test-plan.md` retains common tokenizer→typed CoreML C ABI→external mask mean/L2→e5/BM25/scope→RRF; single-owner serialized session load/predict/close; capacity/shape/token/mask/finiteness validation; failure→Disabled without partial output; no raw question/token/vector production logging; immutable original bundle plus separate provenance/compiled package manifest and final app verification. It contains AC matrix, product file ownership and I1 native/provenance→I2 KMP/cinterop/Ktor→I3 Xcode→I4 packaging/notices→I5 narrow policy/context→I6 Self-Check/independent Review/QA sequence. A0 faithful conversion/actual Intel success comes first.

No new weights, requantization, relaxed cosine/rank/score thresholds, baseline regeneration, ORT-wrapper masquerading as CoreML, external user-data transfer, product/Android adapter/UI/HTTP/participant/deployment work. Product G1/iosX64Test/C ABI/Kotlin/SQLCipher/Whisper/Android regressions/observer/backup/signed hardware/independent Review/QA remain NOT_RUN. Host operator bit equality is a probe, not full-model or product verification. Performance≤100ms target is unmet/unknown at full new model; operator512 alone takes2.948s. Full-model512 memory safety remains unverified despite bounded tile proof.
