# Core ML 선행 Architecture attempt4 — 재개 설계

Task `carefull-voice-qa-m0-m1-2026-11-25`, M0 Architecture attempt4/resume1. 새 agent `/root/coreml_architecture_resume`, 이전 `/root/coreml_architecture`; 요청/적용 `gpt-6.1-sol/high`. 근거는 부모의 정상 native `spawn_agent(agent_type=carefull_architecture, fork_turns=none)`와 역할 고정 설정이다. 부모는 `gpt-6.1-terra/UNVERIFIED`이며 조정만 담당한다. Architecture SKILL/review-sections와 workflow의 토큰·자원·재개 절을 적용했다. 단일 lowering/기기 실행이라 보조 생략, 손자 없음.

이전 agent의 usage-limit 원문 전달은 `You’ve hit your usage limit ... try again at 5:31 AM`이며 timezone은 알려지지 않았다. 인증·모델 전환 없음. 재개 전 elevated pgrep에서 이전 변환/빌드/probe 프로세스가 없고 simctl booted 목록이 비어 있음을 확인했다. 살아 있는 CoreSimulator 시스템 서비스는 사용자 프로세스이므로 종료하지 않았다. 사전 자원 소유권 확인 전에는 읽기만 수행했다. `resume-precheck.json`이 이전 attempt4의17개 파일과 모델 bytes를 고정한다. 이후 쓰기·빌드·전용 기기는 이 resume1 경로만 소유한다.

고정 Planning manifest SHA `d0b443916d4e052bd9dd2e42c1b26dd576daffc810c4ad266a85d9d9980d632b`의72개 입력은 drift0이다. 역사 Architecture root4개는 `../../attempt3/prior-*`의 불변 snapshot으로 대조한다. 이전 Architecture attempt3 후보357개도 drift0이다. 원본 ONNX/FP32 source/tokenizer/문서 벡터/golden/Python 기준과 제품 파일·Planning은 수정하지 않았다. 이전 attempt3의138/138 FAIL과 현재 attempt4의 partial 파일은 그대로 보존한다. 현재 최종 판정은 이 디렉터리 `handoff.md`/`final-validation.json`에만 있으며 root의 이전 보고서는 덮어쓰지 않는다.

## 변환·수치 계약

원본 int8 ONNX SHA `739c8f25bbe6d8a6001cd2f048701da9879140cc67d4e9327716111e869dd717`와 source/75개 quantized initializer 관계, tool/package/license pin은 [attempt3 설계](../../attempt3/design.md) §2와 보존된357-file 후보에 고정한다. 새 checkpoint·가중치 다운로드·재양자화·reference 재생성 없음. 기존 격리 Python3.11.7/coremltools9.0/numpy1.26.4/ONNX1.23.2 도구를 사용한다.

[현재 lowering](../convert_saturated_graph.py)은 원본1510노드 중 constant284를 보존하고 nonconstant1226개를 MIL에 내린다. DynamicQuantizeLinear는 min/max에0 포함, span/255(0 span→1), clamp+nearest-even round를 사용한다. 이번 MatMulInteger 후보는 원본 U8S8 값의 인접한2개 곱을 fp32에서 정확히 표현하고 합을 signed16 범위[-32768,32767]로 포화한 뒤 int32로 합산하고 activation zero-point×weight column sum을 뺀다. frozen weight zero-point=0/짝수 K만 허용하고 바뀌면 변환을 거부한다. K축128씩 나눠 중간 tensor 크기를 제한한다. 이전 후보의 단순 fp32 matmul을 대체한 기술 후보이며 전체 ONNX Runtime 기본 최적화 경로와의 동등성을 보장하는 선언은 아니다.

IO는 int32 `input_ids/attention_mask/token_type_ids` [1,L], L1..512, 기본16; output fp32 `last_hidden_state` [1,L,384]. IDs 범위검사 후 원본 int64에서 손실 없이 복사한다. mask mean/L2는 외부에서1회 수행한다. FLOAT32/CPU_ONLY/iOS16.0. 실제 Swift probe도 cpuOnly를 명시한다. mask0·길이/shape/range/nonfinite 실패 계약은 [계약·시험 계획](contracts-and-test-plan.md)에 있다. 원본/파생 asset 오류를 empty-success로 바꾸지 않는다.

## 검증과 실패 분류

`build-results.json`/`build-followup-results.json`에 fresh compiler와 두 Swift target의 command/exit가 있다. 실행 앱은 첫 compile 결과를 사용했고, 첫 shell이 zsh readonly `status` 변수 때문에 compiler exit 기록 후처리에 실패했다. 이를 compiler FAIL로 표시하지 않는다. 별도 fresh compile은 exit0이며 `compiled-output-equivalence.json`에서 model.mil/weights/metadata/analytics4개는 같고 coremldata.bin1개는 다름을 기록했다. binary difference의 원인은 확정하지 않았다. 두 tree를 같은 bytes라고 주장하지 않는다. 실행 앱 자체의 artifact hash와 실제 load/inference를 별도로 고정한다. 또 vtool에 두 입력을 한 번에 준 검사 exit1은 도구 사용 오류이며 각각 실행한 결과 exit0을 보존한다. 원문 실패 로그를 지우지 않는다.

전용 iPhone16e/iOS18.5 Simulator의 syscall uname은 x86_64이고 두 binary의 Mach-O platform은 IOSSIMULATOR x86_64/IOS arm64, minOS16.0/SDK26.5다. arm64는 Swift link 가능성 probe이며 기기 설치/서명/추론·KMP framework build PASS가 아니다. golden138+shape1/512/padded3을 실제 Simulator에서 실행한다. raw 결과와 Python 비교는 각각 `simulator-results.json`, `coreml-comparison.json`이다. `compare_vectors.py`는 기존 파일을 읽기만 하고 cosine≥.999, e5 top50/RRF top3 ID 순서 정확 및 score 절대차≤.001을 문항별 그대로 적용한다. 속도≤100ms는 측정 목표이며 정확도 면제가 아니다.

추가 진단 `ort-optimization-diagnostic.json`은 첫12개에 대해 같은 원본 ONNX를 ORT 최적화 disabled/basic/extended/all로 실행했다. `ort-fusion-diagnostic.json`은 기본 경로에서 LayerNormFusionL1/L2, GeluFusion, MatMulScaleFusion, DynamicQuantizeMatMulFusion, MatMulIntegerToFloatFusion을 각각 제외한 bounded probe다. 이는 baseline 변경·제품 검증이 아니다. `optimized-fusions.json`은 실제 저장된 basic/extended 그래프의 차이를 기록한다. B01의 disabled/basic cosine은 golden0.99850166/CoreML1.00000012이며 extended/all은 golden1.00000012/CoreML0.99850178다. B01은 MatMulScaleFusion 제외 때 CoreML과 일치하고, B06은 LayerNorm 제외 때 CoreML과 일치한다. 이 증거는 최적화 경로의 부동소수 연산 차이가 quantization 이후 확대될 수 있음을 보여 준다. 모든 문항의 원인 또는 특정 단일 연산의 단독 책임을 확정하지 않는다. 정수 pair saturation만으로 기본 reference 동등성이 해결됐다고 주장하지 않는다.

정확도 실패는 선행 기술 FAIL/NEEDS_CHANGES다. 기기·서비스·권한·timeout은 BLOCKED_ENV, 입력 부족은 BLOCKED_INPUT, harness 오류는 TEST_DEFECT로 분리한다. 부분 성공·int32 kernel 진단 성공·compiler exit0·hash integrity PASS를 AC-09 또는 제품 PASS로 대체하지 않는다.

## 모듈·실패·구현 순서·AC

[고정 계약·시험 계획](contracts-and-test-plan.md)은 common tokenizer → platform CoreML C ABI → masked pooling/L2 → 기존 e5/BM25/scope → RRF 경계, session 단일 owner/직렬 load-predict-close, 취소 generation, buffer 수명/부분 결과 차단, 원문 로그 금지, 파생 provenance/최종 app tree 검증, 모든 AC-01~14 및 M0 I1~I6 파일/순서를 포함한다. DB/revision/tombstone/삭제/key/동기화 계약 변경 없음. 새 사용자 데이터/HTTP/원음/참여자/배포/UI/Android adapter 없음.

A0는 기본 ORT 최적화 경로의 intermediate tensors를 비교해 MatMulScale/LayerNorm/quantization rounding 및 나머지 fused 연산을 분리하고 같은 source의 faithful lowering을 검증하는 것이다. 새 후보마다 두 target+실제 Intel138 및 shape를 다시 시험한다. 기준 변경·골든 재생성·ORT를 내부 호출하는 위장 CoreML wrapper는 대안이 아니다. 선행 완전 성공 전 제품 I1~I6은 열지 않는다. 성공 뒤 I1 native/source/provenance → I2 KMP/cinterop/두 target/Ktor → I3 Xcode link/embed → I4 최종 자산·고지 → I5 좁은 네트워크 정책/context binding → I6 Self-Check/고정 제품 후보/독립 Review/Basic QA 순서다. 현재 probe를 제품 T-RAG/G1 PASS로 재사용하지 않는다.

## 검토 항목

1 범위·구조 OK: 단일 source lowering와 시스템 CoreML, 제품 계약은 기존 경계를 유지한다. 2 상태·데이터 OK/수치 CHANGE: transient synthetic 입력만 사용하고 실패 시 부분 결과 차단; reference 동등성은 실제 전수 판정 대상이다. 3 시간·알림 N/A: 변경 없음. 4 저장·삭제·동기화 N/A: 계약 변경 없음. 5 플랫폼 OK/UNKNOWN: 실제 Intel 실행·두 target link 근거 있음, 제품 cinterop/G1/서명기기/백업은 NOT_RUN. 6 콘텐츠 OK: 기존 public/synthetic golden만, validation_only/출력 gate 변경 없음. 7 UX·접근성 N/A: UI 변경 없음. 8 시험·운영 OK/CHANGE: AC 전수 매핑·고정 hash·원문 오류·전용 자원·독립 Review/QA 경계 유지, 수치가 실패하면 차단한다. 보조 생략으로 독립 설계 감사를 했다고 주장하지 않는다.

최종 실행 범위: golden138+shape1의139개 출력을 보존했다. shape512 도중 signal9, RBS jetsam(1)/generic(1) 종료가 확인됐으며 정확한 trigger는 UNKNOWN이다. shape512 완료와 padded 실행을 PASS로 표시하지 않는다. sample은 exit0이지만 call graph가 없어 병목 위치를 확정하지 않았다. 종료 원인 로그를 보존한 뒤 polling driver만 SIGINT(130)로 중단하고 전용 Simulator를 반환했다. 최종 수치·건수는 handoff/final-validation을 따른다.

자원 정리에서는 이미 종료된 앱의 simctl terminate가120초 timeout이었다. 이를 제품 실패로 삼지 않았고 초기 오류를 resource-release.initial.json에 보존했다. 별도 전용 기기 shutdown/delete는 각각0, 소유 앱 pgrep는1(no match)로 반환을 확인했다. 사용자 기존 기기·시스템 서비스는 종료하지 않았다.
