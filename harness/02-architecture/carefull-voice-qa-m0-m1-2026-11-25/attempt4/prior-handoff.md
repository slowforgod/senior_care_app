# M0 Architecture attempt3 handoff — numerical FAIL

Task / Stage / Attempt: `carefull-voice-qa-m0-m1-2026-11-25` / M0 Architecture / 3.
Role / Parent / Assigned: `carefull_architecture` / `/root` / `/root/coreml_architecture`.
Requested / Effective: `gpt-6.1-sol/high` / `gpt-6.1-sol/high`. 근거는 정상 native structured role spawn의 canonical ID와 역할 메타데이터다. 부모 gpt-6.1-terra, effort UNVERIFIED, coordinator only. helpers/descendants 없음.

**Result: NEEDS_CHANGES, 선행 기술 FAIL. M0 Implementation/M1을 시작하지 않는다.** 환경·필수 입력 부족이 아니라 실행한 수치 후보가 고정 기준에 실패했다. 사용자의 연속 진행 승인도 고정 Planning의 선행 실패 gate/골든/수치/G1 경계를 변경하지 않는다. 새로운 제품 승인 질문은 없다.

Inputs: Planning attempt3 scope/manifest SHA `d0b443916d4e052bd9dd2e42c1b26dd576daffc810c4ad266a85d9d9980d632b`, 시작 시72-file drift0. Planning이 묶은 종전 Architecture root 산출물4개는 사전 복사본을 보존한 뒤 명시 허용 경로에서 갱신했고, 최종 검사에서는 나머지68개 현물+이전4개 snapshot의 무결성을 확인한다. HEAD `1dfb70f2fa446a392947d31b2fb445b20bdd8b4a`. 이전 source216 중 바뀐3개는 승인된 spec/Planning scope/Planning manifest뿐이다. 원본 모델/tokenizer/vectors/golden/reference와 제품 코드/config는 그대로다. 이전 Architecture attempt2의 root design/handoff/manifest/final은 `attempt3/prior-*`에 먼저 보존했다.

Write scope: Architecture `attempt3/` 및 보존 후 root design/handoff/manifests. 제품/Planning/연구 수정·commit 없음. public HF/PyPI metadata·converter package만 획득했으며 weights 다운로드 없음. 합성 golden/public source만 사용했다.

Resources: Intel x86_64 macOS26.6.2/25G83, Xcode26.5/17F42. 전용 custom simulator set과 iPhone16e/iOS18.5/22F77, UDID `9E85D8D4-D3D5-4144-A866-968906E9B3EC`를 새로 만들었다. 실제 simulator uname syscall도 x86_64다. 앱 PID82772는 이 실행자가 시작한 probe뿐이다. 마지막 terminate/shutdown/delete 모두 exit0, pgrep no match로 반환 완료했다. 기존 기기/사용자 프로세스 종료 없음. isolated venv/module caches만 남고 실행중 자원 없음.

Artifacts: [design](attempt3/design.md) (모듈/IO·C ABI·수명·무결성·M0/M1 gates·AC 행렬·구현 파일 순서), [commands](attempt3/commands.md), [provenance](attempt3/official-provenance.json), [weight identity](attempt3/weight-source-relationship.json), [raw actual simulator vectors](attempt3/simulator-results.json), [per-item comparison](attempt3/coreml-comparison.json), [integer differential](attempt3/integer-lowering-diagnostic.json), [kernel differential](attempt3/integer-kernel-diagnostic.json), [resource release](attempt3/resource-release.json). Current candidate/input/output hashes and final evidence checks are `attempt3/candidate-manifest.json`, `attempt3/input-manifest.json`, `attempt3/final-validation.json`; root manifest/final mirror the current attempt. venv/module cache/deleted simulator state are deliberately excluded from candidate.

Checks:

| 실행 | exit / counts / skip | 의미 |
|---|---|---|
| Planning/input pin | 0 /72 /0 | drift0, 문서/입력 검증 |
| FP32 source→stored int8 weights | 0 /75 initializer /0 | 모든 exact, nonquant mismatch0; 원본 변경 없음 |
| Python ORT1.23.2 CPU baseline | 0 /138 PASS /0 | 기존 query vectors/e5/RRF 재현, max score error0 |
| 실제 ONNX→MIL→ML Program | 0 /1226 nonconstant+284 constants | coremltools9.0, FLOAT32, iOS16, CPU_ONLY. 초기 TensorSpec alias TEST_DEFECT exit1 두 로그 보존/수정 |
| coremlcompiler | 0 /1 command | 파생470,539,864 bytes, compiled470,620,932 bytes |
| Swift CoreML simulator/device link | 0 /2 target /0 | x86_64 IOSSIMULATOR+arm64 IOS, minOS16.0/SDK26.5. 초기 parse-as-library 누락 exit1 보존/수정 |
| 실제 Intel CoreML inference | 완료 /141 /0 | golden138+shape1/512/padded3, 모두 finite. load60.8075s, query median0.9799s; 실제 기기 추론 아님 |
| CoreML numerical/ranking | **1 /138 FAIL, PASS0 /0** | cosine min0.9899969100952148, cosine pass0/e5 order pass0/RRF order pass72. 공통ID e5 max score diff0.0197/RRF0.00117. 전수 결과 JSON 보존 |
| bounded float/integer differential | 0 /5 query /0 | float MatMulInteger 대체만으로도 골든 cosine0.9947..~0.9965.. 실패; CoreML 후보와는 대체로 매우 가까움. generic equivalence 근거 아님 |
| actual source-weight integer kernel | 0 /1 case,1536 output /0 | 수학적 int32 dot323 mismatch/max28065; 인접 pair int16 saturation과는 mismatch0 |
| evidence/candidate integrity | 0 /14 of14 /0, `attempt3/final-validation.json` | 문서·hash·count·자원 정리 검사이며 수치/제품 PASS와 별개 |

F-01 blocking: 현재 MatMulInteger를 fp32 matmul로 나타낸 lowering은 고정 Python/Intel U8S8 quantized kernel의 수치를 보존하지 못한다. 공식 ORT 문서의 x86 saturation 위험과 실제 kernel probe가 일치한다. 다른 query의 CoreML/float 잔여차도 존재하므로 전체 원인을 하나로 확정하지 않았다. Core ML 자체 또는 동일 모델 변환이 원천적으로 불가능하다는 결론은 아니다. 제안한 C ABI/Kotlin adapter는 설계이며 제품 연결/완료로 표시하지 않는다.

AC 상태: AC-01 Planning 정합화 유지; AC-02/04 feasibility 일부 probe/AC-13 no-change 증거 있음; **AC-09 선행 FAIL**. 제품 AC-02~06/13, M1 AC-07~12/14, G1 제품 iosX64Test/Xcode app tests, Android regression, packet observer, backup/restore, C ABI/Kotlin interop, signed device install/inference, 독립 Code Review/Basic QA, 공개/참여자 배포 모두 NOT_RUN. 위 probe를 제품 PASS로 재사용하지 않는다.

Next owner: **M0 Architecture attempt4**, 동일 task·고정 Planning/모델/골든/실제 Intel G1. 다음 기술 작업은 원본 U8S8 pair saturation/zero-point 보정/int32 누적/dynamic rounding을 intermediate tensors로 분리하고 이를 보존하는 CoreML lowering 또는 native custom-layer 가능성을 작은 연산부터 확인하는 것이다. 원본/이 후보/실패 로그를 보존하고 새 파생 후보마다 두 target+실제 Intel138을 다시 비교한다. 이 faithful 경로의 구현/지원·성능은 아직 NOT_RUN. ORT를 내부 호출해 CoreML로 위장하는 wrapper, 새 checkpoint/requantized weights/reference 재생성/임계값·G1 완화는 자동 대안이 아니다. M0 READY가 된 뒤에만 단일 Implementation→독립 Review→Basic QA를 진행한다.
