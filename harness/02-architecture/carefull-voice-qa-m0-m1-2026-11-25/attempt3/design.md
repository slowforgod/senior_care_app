# Core ML 선행 Architecture — attempt3

Task `carefull-voice-qa-m0-m1-2026-11-25`, M0 Architecture attempt3. Role `carefull_architecture`, parent `/root`, agent `/root/coreml_architecture`. 요청/적용 `gpt-6.1-sol/high`: 부모의 native `spawn_agent(agent_type=carefull_architecture, fork_turns=none)` 정상 생성 ID와 고정 역할 메타데이터를 근거로 한다. 부모 `gpt-6.1-terra`, effort UNVERIFIED이며 조정만 담당한다. 보조 생략: 단일 변환/기기 소유권을 순차 검사하는 집중 작업이며 손자 없음. Architecture SKILL/review-sections 1회와 workflow 위임·인계·토큰·기기/사람 개입 절을 적용했다.

고정 Planning attempt3 manifest SHA256 `d0b443916d4e052bd9dd2e42c1b26dd576daffc810c4ad266a85d9d9980d632b`, 시작 시 72파일 drift0. 그중 Architecture root 산출물4개는 사전 snapshot/hash를 보존한 뒤 이번 단계 산출물로 교체하는 허용 경로다. 최종 입력 검사는 나머지68개 현물+이전4개 snapshot을 고정한다. Planning 문서 16/16은 제품 결과가 아니다. 이전 Architecture 문서/후보/검증은 이 디렉터리 `prior-*`로 먼저 복사했다. 종전 ORT1.24.2 획득 blocker는 역사 기록이며 현재 iOS 실행 전제에서 제거한다. 사용자 승인: Core ML 먼저, Android ONNX 별도 후속, 실제 Intel G1 유지+iosArm64 추가, 원본 모델/골든/수치 유지, 단계 연속 진행. 제품 파일 읽기 전용이며 commit 없음.

## 1. 범위·구조·더 작은 대안

M0는 두 iOS target·SQLCipher/Whisper native 설정, e5 Core ML 자산/브리지, 원본 RAG 보존/패키징·고지, Ktor core 정책을 준비한다. 기존 복약 앱과 암호화 저장을 실행하지만 QA 진입점/녹음/HTTP/화면/기록을 추가하지 않는다. M1은 common tokenizer/BM25/범위/필터/RRF와 iOS embedding adapter를 별도 제품 후보에서 구현한다. Android adapter, M2~M7, 배포는 제외한다.

이번 단계에서만 격리 ONNX→MIL→ML Program 변환과 합성 fixture 기반 native probe를 실행한다. 제품 구현/리뷰/QA를 대신하지 않는다. 기존 ONNX 파일을 직접 읽는 작은 MIL lowering을 조사하여 새로운 checkpoint/weights 다운로드·PyTorch/Transformers 설치를 피했다. coremltools9.0의 공식 unified source는 TensorFlow/PyTorch/MIL이며 ONNX 직접 frontend가 아니다. 따라서 API에 `source=onnx`를 전달하는 실패를 모델 변환 불가의 증거로 쓰지 않는다. 원본 FP32 checkpoint를 단순 Core ML FP16/INT8로 다시 변환하는 대안은 기존 동적 양자화 의미와 다르므로 선택하지 않았다.

## 2. 모델·도구 출처와 양자화 계약

`official-provenance.json`은 Hugging Face upstream revision `614241f622f53c4eeff9890bdc4f31cfecc418b3`의 metadata를 저장한다. 로컬 source ONNX 470,268,510 bytes/SHA `ca456c06b3a9505ddfd9131408916dd79290368331e7d76bb621f1cba6bc8665`, tokenizer 17,082,730 bytes/SHA `0b44a9d7b51c3c62626640cda0e2c2f70fdacdc25bbbd68038369d14ebdf4c39`가 upstream LFS SHA와 일치한다. 현재 revision이 원래 다운로드 시각의 revision이었다고 주장하지 않는다. **현재 정확한 파일 bytes가 이 revision의 파일과 같음**을 고정한다. 모델 card MIT 표시를 확인하며 기존 e5 고지를 유지한다.

앱 기준 int8 ONNX는 118,308,811 bytes/SHA `739c8f25bbe6d8a6001cd2f048701da9879140cc67d4e9327716111e869dd717`, opset11, producer `onnx.quantize/0.1.0`. 실제 연산은 DynamicQuantizeLinear48, MatMulInteger72, DequantizeLinear3을 포함한다. `weight-source-relationship.json`은 75개 양자화 initializer가 **원본 source + 보존된 scale/zero point**의 계산과 모두 같고 비양자화 initializer mismatch0임을 검사했다. 새 weights/골든을 쓰지 않았다. 과거 생성 당시 완전한 lock이 있었다고 주장하지 않는다. 현재 Python reference 환경은 ORT1.23.2/ONNX1.23.2/tokenizers0.23.3/numpy2.4.6이며 실제 재추론 138건을 기존 골든과 다시 대조했다.

격리 converter는 Python3.11.7/x86_64/coremltools9.0/numpy1.26.4/ONNX1.23.2/ORT1.23.2. 설치된 패키지 버전·wheel URL/SHA는 `converter-lock.json` 및 두 pip report가 정본이다. coremltools wheel SHA `e6e58143c5270c1a37872fef41f8c18c042d22fa38f0ad33b33250007d9e1186`, BSD license. 격리 venv의 include-system-site-packages=false이며 제품 .venv는 변경하지 않았다.

수치 후보 `convert_exact_graph.py`는 저장된 int8/uint8 값과 scale/zero를 바꾸지 않고 MIL fp32 값으로 나타낸다. DynamicQuantizeLinear의 min/max에 0 포함, span/255(0 span→1), zero point clamp+round-to-nearest-even, activation clamp+round를 명시한다. MatMulInteger는 `(A−azp)@(B−bzp)` **fp32 matmul 후보**다. 정수 누적→fp32 cast와 fp32 누적의 rounding 및 CPU kernel 차이는 아직 동등성 보장이 아니며 별도 숫자/순위 검증이 필수다. Core ML의 weight-only affine quantization·FP16으로 바꾸거나 재양자화하지 않았다. 후보 asset이 커지는 이유는 저장 정수값을 fp32로 표현했기 때문이며 새 가중치를 훈련/선정한 것이 아니다.

고정 IO: int32 `input_ids`, `attention_mask`, `token_type_ids`, batch1×sequence1..512, 기본16. 원본은 int64이지만 token IDs<250002/mask0·1/zeros를 범위 검사 후 int32로 손실 없이 복사한다. output fp32 `last_hidden_state` [1,L,384]. pooling은 모델 밖에서 mask 평균 후 L2 1회만 수행한다. zero mask·out-of-range IDs·L0/>512·mask shape mismatch를 호출 전에 거부한다. 새 pooling 모델이나 이중 normalization 없음. CPU_ONLY, iOS deployment16.0, FLOAT32를 재현 기준으로 고정한다. GPU/ANE 최적화는 별도 재검증 전 도입하지 않는다.

근거: [Apple source/target formats](https://apple.github.io/coremltools/docs-guides/source/target-conversion-formats.html), [Apple convert API](https://apple.github.io/coremltools/docs/source/coremltools.converters.convert.html), [MIL ops](https://apple.github.io/coremltools/source/coremltools.converters.mil.mil.ops.defs.html), [ONNX DynamicQuantizeLinear](https://onnx.ai/onnx/operators/onnx__DynamicQuantizeLinear.html), [ONNX MatMulInteger](https://onnx.ai/onnx/operators/onnx__MatMulInteger.html), [model card](https://huggingface.co/intfloat/multilingual-e5-small), [pinned model tree](https://huggingface.co/intfloat/multilingual-e5-small/tree/614241f622f53c4eeff9890bdc4f31cfecc418b3), [converter release](https://pypi.org/project/coremltools/9.0/). 일반 지원 문구를 실제 simulator/두 target 근거로 대체하지 않는다.

## 3. 제품 경계·데이터 흐름·브리지 계약

```text
고정 원본 6파일+manifest ─ hash 검증 ─ 추가 파생 descriptor/asset ─ 최종 app 검증
                 │                                  │
M1 common tokenizer(query: + max512) ─ int32 ids/mask ─ iOS CoreML bridge(CPU)
                 │                          hidden[1,L,384]
                 └── common masked mean/L2 ─ 기존 324×384 vectors 내적/top50
                      BM25 top50 ─ scope + enabled_topics ─ RRF top3
```

commonMain은 CoreML/Foundation/UIKit 타입에 의존하지 않는다. M0에 build/link용 최소 adapter factory만 준비하고 M1은 common `QueryEmbedder` 계약과 오류 결과를 소비한다. iOS ONNX Runtime C API, CPU fallback 또는 Core ML EP는 추가하지 않는다.

제안 제품 경계는 작은 Objective-C++ C ABI shim(`scripts/native/coreml/CarefullCoreML.{h,mm}`)과 `coreml.def`, Kotlin `IosQueryEmbedder`다. Swift host DI는 iosX64Test가 host Swift 구현 없이 돌아야 한다는 제약이 있으므로 선택하지 않는다. C header는 `stdint.h` 타입·opaque session·상태 코드만 노출하며 ObjC framework 타입을 내보내지 않는다. 시스템 CoreML/Foundation을 링크하고 shim static archive를 x86_64 simulator/arm64 device 각각 빌드한다. SQLCipher만 dynamic embed하며 CoreML 시스템 framework를 앱에 복사하지 않는다. **Swift probe 두 target 링크는 이 제안 C ABI/Kotlin cinterop 제품 구현의 통과 증거가 아니다.**

- create(modelURL, descriptor, outHandle, error): 원본/파생 무결성 확인 후 CPU_ONLY MLModel 로드. 성공 전 session publish 없음. handle은 단일 owner에 속한다.
- predict(handle, ids, mask, tokenTypes, length, hiddenOut, capacity): L1..512, 3개 같은 shape, binary mask/positive mask sum, token range, output capacity=L×384를 검사한다. MLMultiArray는 owned buffer이며 임시 Kotlin 포인터를 MLModel에 보관하지 않는다. output rank/type/shape/finiteness를 검증하고 **모든 성공 결과를 생성한 뒤** 호출자 buffer에 복사한다. 실패 때 부분 결과를 노출하지 않는다.
- close(handle): 진행 중 예측과 직렬화하고 owned MLModel/array를 release. 중복 close는 wrapper에서 idempotent 처리한다. 해제된 포인터 사용을 허용하는 test-only API를 만들지 않는다.
- 한 session의 load/predict/close는 worker queue 또는 Kotlin Mutex로 직렬화한다. UI thread에서 컴파일/로드/추론하지 않는다. 취소는 요청 generation을 폐기하고 결과 publish를 막는다. Core ML 내부 prediction이 즉시 중단된다고 보장하지 않는다. 앱 lifecycle exit에서 신규 호출을 막고 완료 뒤 close한다.
- M1 결과는 Ready/Disabled(reason)로 구분한다. missing/corrupt/incompatible/load/predict/nonfinite는 실패이며 empty hits 성공으로 바꾸지 않는다. 원문 질의/토큰/벡터를 production log·DB·네트워크에 남기지 않는다. 상세 probe 로그는 기존 합성 골든/공공 데이터뿐이다. 제품 오류 화면은 M6 소유다.

DB schema/event_id/revision/tombstone/outbox/삭제/key/동기화 계약은 변경 없음. 신규 개인 데이터/외부 전송 없음. 기존 암호화 실패는 평문 fallback 없이 실패하고 key loss·백업/삭제 회귀를 보존한다. IRB/전문가·출처·동의·available/참여자·배포 gate는 그대로다.

## 4. 파생 자산·최종 패키지 무결성

원본 RAG 7파일은 byte-for-byte 보존한다. 원본 manifest SHA `a763b44d588f7de48de34fcf8943064d12d114f8a0a40d6986f96505ea28c1d7`를 제품 lock에서 pin한다. golden은 앱/APK에서 제외하고 test fixture로만 사용한다. 원본 ONNX 제거 최적화 없음. Android 기존 번들 회귀는 유지하지만 Android embedding adapter는 이번에 만들지 않는다.

두 manifest를 구분한다. (1) provenance descriptor는 format `carefull-coreml/1`, 원본 manifest/model/tokenizer/vectors/golden/reference hash, upstream revision, graph semantics, converter/스크립트 lock, minOS/IO/precision/compute units, 파생 `.mlpackage` 각 상대파일 bytes/SHA와 정렬된 tree digest를 묶는다. golden hash는 시험 근거 binding이며 golden 내용을 제품에 넣지 않는다. (2) build package manifest는 descriptor hash + compiled `.mlmodelc` 각 상대파일 bytes/SHA/tree digest + target/platform/SDK/Xcode/compiler 버전을 묶는다. compiled bytes는 toolchain 종속이므로 다른 compiler의 과거 digest를 무조건 재사용하지 않는다. 승인된 source/descriptor로 fresh compile한 뒤 같은 build의 final `.app`와 재대조한다.

Xcode compile → staging → final app copy → 재해시 순서를 고정한다. 경로는 `.app/rag/<원본7>`과 `.app/rag-coreml/<compiled,descriptor,package-manifest>`. 추가/누락/심볼릭링크·절대경로·탈출 경로·stale compiler/target·copy 실패·manifest binding 불일치는 build fail-closed다. 읽기 전용 앱 bundle이 runtime source이며 임의 다운로드/cache fallback 없음. 기기 첫 질의 전에 검증/로드하고 binary cache를 사용자 backup namespace에 두지 않는다. probe에만 들어 있는 141 synthetic inputs/Swift app은 제품 staging에 포함하지 않는다.

실측 파생/compiled bytes와 전체 추가 용량은 결과표에 기록하며 예전 330MB 추정이나 압축 전후 혼합 수치를 쓰지 않는다. raw integer values를 fp32로 보관하는 후보의 용량 비용은 실제로 노출한다.

## 5. 나머지 M0 계약 유지

SQLCipher.swift4.10.0 official source SHA `99a41a3d838a3365982b7e300b326917951e5bb4e8b0d0a862b4137fd5692c98`: simulator `ios-arm64_x86_64-simulator/SQLCipher.framework`, device `ios-arm64/SQLCipher.framework`. compiler define SQLITE_HAS_CODEC=1, 각 SDK slice/F search path, 동적 framework 최종 link/embed 1회. 실제 platform variant+Mach-O minOS/arch를 검사하며 arm64만으로 device를 추정하지 않는다. 이전 probe18/18은 역사 증거로 보존하고 제품 두 target build/저장·백업 회귀는 새 후보에서 다시 실행한다.

Whisper v1.8.2 source SHA `bcee25589bb8052d9e155369f6759a05729a2022d2a8085c1aa4345108523077`, 7,584,994 bytes. 공식 `https://github.com/ggml-org/whisper.cpp/archive/refs/tags/v1.8.2.tar.gz`. 기존 선택은 iOS16.0, Metal ON+embedded, **Whisper CoreML encoder OFF**이며 e5 CoreML 변경과 별개다. fresh source build 후 whisper/ggml/ggml-base/ggml-cpu/ggml-metal archive를 합쳐 두 slice를 만든다. source cache를 검증하고 임의 binary marker를 신뢰하지 않는다. archive traversal/partial/hash/license/필수 symbol 누락·target mismatch를 비0으로 처리한다. 모델 `ggml-small-q5_1.bin`은 M4 다운로드/동봉/로드 시점이며 M0에 받지 않는다. 기존 prebuilt의 minOS16.4/CoreML 의존은 선택하지 않는다.

Gradle `iosX64()`+`iosArm64()`, static ComposeApp, target별 SQLCipher/Whisper/shim link를 사용한다. iosSimulatorArm64 추가 없음. generator의 global x86_64 고정을 SDK별 x86_64 simulator/arm64 device로 수정하고 device unsigned build와 실제 설치를 구분한다. deployment16.0 유지. simulator에서 실제 native 테스트/앱 실행이 필요하며 교차 컴파일로 G1을 통과시키지 않는다. IDE override·NO-SOURCE·SKIP을 PASS로 쓰지 않는다. app-hosted Swift tests는 host symbols를 사용하고 Kotlin static framework를 재링크하지 않는다.

Ktor3.3.3 direct `ktor-client-core`만 추가한다. 정확한 전이 허용 base 모듈은 events/http/http-cio/io/serialization/sse/utils/websocket-serialization/websockets이며 `probes/ktor-approved-closure.json`의 metadata pin을 재사용한다. http-cio parser는 client-cio engine 허용이 아니다. JVM/iosx64/iosarm64 published variants의 해석 graph/artifact SHA를 lock/verification metadata로 검증한다. engines=[], authorizedHosts=[], httpCallsAllowed=false. 다른 engine/family/plugin/logging/default client/endpoint/token/RelayClient는 금지다. source/classpath/모든 최종 Mach-O·DEX app caller 검사와 runtime process-attributed observer의 UDP4/UDP6/TCP4 control3종 검출+normal window outbound0을 모두 요구한다. 라이브러리 존재와 실제 호출을 분리하며 광범위 Ktor skip/검사 무력화 없음. 기존 Android manifest network 권한 부재/오프라인 회귀를 유지한다.

observer `prepare --no-build --context`와 run을 같은 app/xctestrun/attempt_root/output/collector 절대경로·built identity/hash에 묶는 최소 수정만 한다. 현재 run --context 미지원은 감추지 않으며 prepare의 output-empty 검사를 run에 그대로 재사용하지 않는다. 변조/context mismatch/symlink/owner/collector 실패 부정 사례를 추가한다. positive-control Hosted test1은 observer 전용으로 test1/skip0, normal suite는 제외 후 discovery ID와 skipped0을 맞춘다. collector가 실제 필요할 때만 부모에게 사람 준비를 요청한다. provisional verify.py를 acceptance로 승격하는 전체 재작성은 범위 밖이다.

## 6. AC 시험 행렬과 실패 주입

| AC | Architecture probe / 이후 제품 검증 |
|---|---|
| AC-01 | Planning72 pin/문서 유지. 승인 Q-02: 질의/직전 대화의 질병명 유지, S9 식별자 제거, 등록 선택값 미전송. 제품 QA 기능은 아직 없음 |
| AC-02 | Swift CoreML 두 target minOS16 링크/Mach-O probe. 제품은 cinterop+shim/SQLCipher/Whisper 포함 Debug/Release 두 framework, unsigned arm64 app build가 별도 필수 |
| AC-03 | 실제 Intel simulator의 synthetic CoreML 추론은 선행 가능성만. 제품 iosX64Test 실제 실행+Xcode test/app launch와 Android unit/build/lint/instrumented 저장·보안·접근성 회귀가 G1 |
| AC-04 | source/weights/도구 lock·실제 변환/컴파일/로드 기록. 제품 installer/shim 두 target·offline/손상/누락/안전 추출/컴파일·링크 실패 시험. iOS ORT 설치 요구 없음 |
| AC-05 | 원본 해시 전후 일치·파생 tree pin. 제품 정상 staging+최종 debug/release simulator/unsigned device .app와 debug/release APK의 원본/파생 bytes·target·notice 전수. golden 제외 |
| AC-06 | probe는 public metadata 패키지 획득만, 앱 HTTP 없음. 제품 exact Ktor closure/source/Mach-O/DEX·실제 observer control3종/normal0 및 Android offline 유지 |
| AC-07 | M1 commonTest tokenizer 8+138 exact IDs/순서/query-prefix/special/max512. probe는 golden IDs 직접 사용하여 tokenizer 이식 성공을 주장하지 않음 |
| AC-08 | M1 commonTest 138 terms/mentioned/allowed_docs/BM25 top50 순서·각 score≤1e-3, golden e5를 입력한 RRF top3. 현재 비교의 골든 BM25 재사용은 이 시험을 대체하지 않음 |
| AC-09 | 선행 실제 Intel CoreML CPU 138개 각 cosine≥.999, e5 top50/RRF top3 exact IDs와 각 score≤1e-3. aggregate/일부/평균으로 대체 금지. M1 iosX64Test 실제 common tokenizer+adapter 경로로 동일 전수 재실행 |
| AC-10 | M1 정상 manifest+각 원본6/파생 각 파일 missing/corrupt, canonical/descriptor/compiler/target binding 변경, load/shape/nonfinite/predict 실패; 결과 없는 Disabled, empty-success 금지 |
| AC-11 | M1 golden 전체 topic138 유지. 별도 enabled_topics=[hypertension]에서 사용자 질환·질문 언급·미선택·빈 질문에도 비활성5 topic 청크 배제. unmapped 문서 계약 유지 |
| AC-12 | M1 BM25 전체-index IDF/동점 index order, e5 기존 numpy score desc, RRF chunk_id asc를 boundary fixtures+전수 골든으로 검사. 임의 정렬·threshold 완화 금지 |
| AC-13 | 원본/제품 source pin+읽기 전용 경계 확인. 합성/public만, 새 weights/원음/개인 데이터/전송/보존/참여자/배포/Android adapter 없음 |
| AC-14 | M1 최종 동일 후보 T-RAG-1~5 전부 PASS+독립 Review/QA+명령/exit/count/skip0/manifest. Architecture probe·M0 PASS를 M1 완료에 재사용하지 않음 |

failure injection은 실제 경계에 둔다: 축소 합성 archive/가짜 tool로 안전 추출·다운로드 오류를 빨리 시험하되 실제 pin 두 target compile/link를 대체하지 않는다. package는 정상+원본 파일별 missing/corrupt12+manifest변경+copy실패+extra+golden, 추가 파생 파일별 corruption/binding/target mismatch까지 확장한다. native dependency는 SQLCipher/Whisper/source/shim 각각 applicable 정상 offline·bad hash·missing/truncated·traversal·wrong platform·missing header/symbol·forged cache·compile/link·notice 사례를 이름으로 고정한다. iOS ORT의 옛 12사례를 무의미하게 유지하지 않는다. 중요한 테스트는 구현 결과를 되풀이하는 대신 실패/관찰 계약을 검증한다.

환경(DNS/TLS/권한/기기)/tool/input 부족은 BLOCKED_ENV/TOOL/INPUT, 그래프/실수 연산/수치·순위 기준 미달은 선행 기술 FAIL, probe 코드 오류는 TEST_DEFECT로 구분하여 실패 로그를 보존한다. 형식·도구 검사불가는 exit3, 실제 계약위반은 exit1, 검사완료만 exit0. no-run/skip을 PASS로 합산하지 않는다. 미해결 선행 실패에서 M0/M1 제품 구현을 열지 않는다.

## 7. 구현 순서와 파일 소유권 — 선행 성공 후에만 활성화

단일 Implementation owner가 domain/공유 계약→adapter/build 순으로 진행한다. 부모는 정확한 output/Simulator/Android 자원을 재배정한다. 현재 Architecture가 시작한 기기는 반환/정리 후 인계한다.

1. A0 Architecture: **수치 실패가 있으면 원인 분리/동일 source 기반 기술 수리→새 파생 후보→실제 Intel138+두 target 재검증**. 기존 골든/기준 변경, ONNX로 자동 회귀 없음. 완전한 선행 성공 전 아래 I작업은 보류한다.
2. I1 `scripts/native-dependencies.json`, `setup-whisper-ios.sh`, `setup-sqlcipher-ios.sh`, `setup-coreml-ios.sh`, `scripts/native/coreml/*`, 필요한 작은 검증 helper/tests. source/input/converter/descriptor 계약 및 두 slice minOS/compile/link/cinterop header 고정. 변환 개발도구는 앱 runtime dependency와 분리한다.
3. I2 `gradle/libs.versions.toml`, `composeApp/build.gradle.kts`, `src/nativeInterop/cinterop/{coreml,whisper,sqlcipher}.def`, `iosMain/.../qa/rag/IosQueryEmbedder.kt`의 M0 최소 factory/link hook, `iosTest/.../NativeDependencyLinkageTest.kt`. iosX64/iosArm64·Ktor core only·static framework·공통/기존 저장 tests. M1 알고리즘/UI를 M0에 미리 구현하지 않는다.
4. I3 `scripts/gen-ios-project.rb`, generated pbxproj/shared scheme, `embed-ios-native.sh`. SDK별 arch/native path, dependency→framework→link→SQLCipher embed→assets phases, 실제 Intel G1+device unsigned package.
5. I4 `copy-qa-assets.py`, `check_qa_package.py`, packaging tests, resource/provenance lock, Gradle/Xcode asset hooks, `docs/third-party*`, license pin. 원본7/파생 manifest/최종5packages/golden 제외/고지 전수.
6. I5 `check-network-capability.sh`, 필요한 `ios_network_audit.py`, `verification/stages.py`, `verify-local.sh`, `ios_ac05_session.py`의 좁은 context binding, 관련 정책 부정 tests. 기존 identity/collector/control 유지. 다른 verifier 작업 금지.
7. I6 Self-Check→제품 후보 freeze→새 독립 Code Review→Basic QA. M0 AC-02~06/13 및 기존 회귀가 같은 후보에 맞아야 한다. M0 완료 후 M1 Architecture에서 common tokenizer/BM25/scope/RRF/adapter/golden test 파일을 별도로 확정한다. 과거 PASS 재사용 없음.

제품 검증 명령은 원래 Gradle native/Android task와 Xcode Debug/Release simulator+unsigned device 빌드, iosX64Test, actual XCTest/app launch, backup/security/observer/package 검사를 그대로 사용한다. 원래 명령 목록은 `prior-design.md` §8에서 **ORT 관련 검사만 CoreML shim/파생 검사로 교체**하여 구현자가 실행 기록에 정확히 펼친다. 이전 명령이 실제 이번 실행된 것으로 표시하지 않는다. 모든 로그는 별도 파일, command/env/시작·종료/exit/testcases/skip과 후보 hash를 기록한다. 실제 hardware inference/signing/install은 선행 범위 밖이며 device cross-link를 기기 PASS라고 하지 않는다.

## 8. 검토 항목

1 구조 OK: 기존 KMP/adapter 경계, 현재 소비자가 있는 C shim 하나. 2 상태 OK: 검증→로드→예측→전체 결과 publish, malformed/unknown manifest fail-closed. DB payload/enum 변화 N/A. 3 시간/알림 N/A: 기존 Clock/권한/예약 변화 없음. 4 저장/삭제/동기화 N/A: schema/revision/tombstone/key lifecycle 변화 없고 SQLCipher link 영향 회귀 유지. 5 보안/플랫폼 CHANGE: 두 target/compiled 자산·Ktor 정책 검사, plain fallback 없음, backup 실제검증 구분. 6 콘텐츠 OK: validation_only/golden/공공 원형/동의 gate 유지, STT/외부 모델 호출 N/A. 7 UX/접근성 N/A: 이번 UI 변화 없음, 기존 접근성 회귀 유지. 8 운영 CHANGE: 후보/도구/기기 바인딩·전수 수치·제품 gate 구분. 성능≤100ms는 실측 목표이며 정확도 면제 아님. 성능 병목 근거 없는 부하시험·새 서버 비용 없음.

## 9. 실제 결과·판정·다음 소유자

**Status: NEEDS_CHANGES — 선행 기술 검증 FAIL. M0 제품 Implementation과 M1은 보류한다.** 환경 차단이나 일반적인 Core ML 미지원이라는 결론이 아니다. 실제 동일 source 기반 후보를 변환·컴파일·로드하고 Intel simulator에서 전수 실행했지만 수치 기준을 충족하지 못했다. 사용자 경계/골든/threshold 변경은 하지 않았다.

| 실제 검사 | exit / 건수 / skip | 결과와 한계 |
|---|---|---|
| Planning fixed inputs | 0 /72 /0 | drift0; 제품 테스트 아님 |
| source→quantized initializer relationship | 0 /75 /0 | 모두 exact, 비양자화 mismatch0. weights 변경 없음 |
| 원본 ONNX reference CPU 재추론 | 0 /138 /0 | 138/138 모두 기준 충족, cosine min0.9999998807907104, e5/RRF score error0 |
| 최종 ONNX→MIL→ML Program 변환 | 0 /1226 nonconstant +284 constants | 초기 TensorSpec alias TEST_DEFECT 2회 exit1 로그 보존 후 수정. 새 기준 모델을 선정한 것이 아님 |
| iOS16 compiled model 생성 | 0 /1 command | mlpackage470,539,864 bytes, compiled470,620,932 bytes. 최종 제품 패키지는 아님 |
| CoreML Swift compile/link | 0 /2 target /0 | 실제 Mach-O IOSSIMULATOR x86_64, IOS arm64, 각각 minOS16.0/SDK26.5. parse-as-library 누락 초기 exit1은 별도 로그 보존 |
| 실제 Intel simulator CoreML CPU | inference141/141 /0 | iPhone16e, iOS18.5/22F77, 전용 UDID9E85D8D4-D3D5-4144-A866-968906E9B3EC. CPU_ONLY. 골든138+shape1/512/padded3건 모두 finite vectors 생성. 비교 결과는 다음 행 |
| CoreML→골든 수치 전수 비교 | **1 /138 /0** | **PASS0, FAIL138**. cosine 통과0/138, 최소0.9899969100952148. e5 top50 순서 통과0/138, RRF top3 순서72/138. 공통 chunk ID의 e5 score 최대차0.01970000000000005, RRF 최대차0.001170000000000001. 모든 문항 결과/실패 ID는 coreml-comparison.json |
| 성능 관찰 | 138 queries, cold load60.8075s | query min0.2985s/median0.9799s/max2.6227s. shape512 7.6495s. ≤100ms 목표 미달; 단일 cold run이며 thermal/warm 반복·기기 벤치마크 아님 |
| 제한 differential probe | 0 /5 query /0 | ONNX의 MatMulInteger만 float matmul/cast로 바꿔도 골든 cosine0.994695..~0.996454..로 실패. CoreML 후보와의 cosine은 첫3개≈1, 나머지0.9993039/0.9995903. 범위를 넘는 동등성 주장은 하지 않음 |
| 실제 int8 kernel differential | 0 /1 matrix case,1536 elements /0 | 원본 첫 MatMulInteger weights+seed314159 U8 input: ORT vs 수학적 int32 dot323 elements 다름, max abs28065. 인접 pair의 int16 saturation을 포함한 계산과는 mismatch0. 이 현물을 특정 kernel 경로의 근거로만 사용 |
| 기기/프로세스 반환 | terminate0/shutdown0/delete0 | 자기 probe와 전용 기기만 정리, no owned probe processes. 기존 user device 변경 없음 |

F-01 (blocking): 현재 fp32 MatMulInteger lowering 후보는 기존 Python/Intel quantized kernel의 결과를 보존하지 못한다. ONNX Runtime [공식 quantization 문서](https://onnxruntime.ai/docs/performance/model-optimizations/quantization.html)는 x86 AVX2/AVX512 U8S8의 VPMADDUBSW int16 saturation을 설명한다. 이 작업의 실제 1행렬 probe에서도 수학적 dot와 saturation 경로 차이가 확인됐다. 따라서 **단순한 int8 weight dequantization/fp32 matmul은 고정 reference의 대체 경로가 될 수 없다.** 다만 모든 전체-model 차이를 saturation 하나로 설명했다고 주장하지 않는다. 5-case differential에서 남는 CoreML/float 경로 차이도 존재하며 정확한 rounding/reduction/zero-point 보정은 추가 분리 검증이 필요하다.

다음 소유자는 동일 **M0 Architecture attempt4**다. 새 제품 결정 없이 진행 가능한 다음 기술 작업: frozen source+weights를 유지한 채 원본 U8S8 kernel의 pair saturation·zero-point 보정·int32 누적·dynamic quant rounding을 단계별 intermediate tensors로 고정하고, CoreML에서 이를 보존할 수 있는 lowering 또는 native custom-layer 경계를 작은 연산부터 검증한다. CoreML 시스템 실행을 우회해 ORT를 호출하는 custom wrapper는 허용 대안이 아니다. 이 시도에서 그러한 faithful kernel/custom-layer를 구현·지원·성능 검증한 것은 **NOT_RUN**이며 설계 확정으로 표시하지 않는다. 다음 파생 후보를 만들면 과거 결과를 보존하고 두 target+실제 Intel138을 새 후보에서 다시 실행한다. 동일 기준을 만족할 수 없다는 추가 근거가 생기면 정확한 남은 경계를 부모에게 반환한다. 모델/weights/reference/G1/threshold를 바꾸는 대안은 기존 승인에 포함되지 않는다.

AC-01은 Planning에서 정합화/무결성 확인만 수용했다. AC-02/04의 isolated feasibility 일부와 AC-13의 no-change 경계는 증거가 있으나 제품 PASS가 아니다. AC-09 선행 검증 **FAIL**. AC-02~06/13 최종 제품 검증, AC-07~12/14 M1 및 Code Review/Basic QA 모두 NOT_RUN. C ABI/Kotlin interop 실제 제품 연결, device install/inference, Android regression, packet observer/backup restore, 공개/참여자 배포도 NOT_RUN이다. 본 stage의 최종 integrity 검사 exit0은 이 실패 사실/입출력 pin/자원 정리가 일치함만 증명한다.
