# M0 Architecture attempt4 고정 계약·구현 인계

Task `carefull-voice-qa-m0-m1-2026-11-25`. [이전 attempt3 설계](../../attempt3/design.md)의 §3–8을 아래 그대로 보존하여 적용한다. 이 문서의 제품 작업 순서는 선행138 전수 성공과 최종 판정 후에만 활성화된다. 실행 probe는 제품 검증이 아니다. 현재 실행의 결과·상태는 `handoff.md`와 `final-validation.json`이 소유한다.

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

제품 검증 명령은 원래 Gradle native/Android task와 Xcode Debug/Release simulator+unsigned device 빌드, iosX64Test, actual XCTest/app launch, backup/security/observer/package 검사를 그대로 사용한다. 원래 명령 목록은 `../../attempt3/prior-design.md` §8에서 **ORT 관련 검사만 CoreML shim/파생 검사로 교체**하여 구현자가 실행 기록에 정확히 펼친다. 이전 명령이 실제 이번 실행된 것으로 표시하지 않는다. 모든 로그는 별도 파일, command/env/시작·종료/exit/testcases/skip과 후보 hash를 기록한다. 실제 hardware inference/signing/install은 선행 범위 밖이며 device cross-link를 기기 PASS라고 하지 않는다.

## 8. 검토 항목

1 구조 OK: 기존 KMP/adapter 경계, 현재 소비자가 있는 C shim 하나. 2 상태 OK: 검증→로드→예측→전체 결과 publish, malformed/unknown manifest fail-closed. DB payload/enum 변화 N/A. 3 시간/알림 N/A: 기존 Clock/권한/예약 변화 없음. 4 저장/삭제/동기화 N/A: schema/revision/tombstone/key lifecycle 변화 없고 SQLCipher link 영향 회귀 유지. 5 보안/플랫폼 CHANGE: 두 target/compiled 자산·Ktor 정책 검사, plain fallback 없음, backup 실제검증 구분. 6 콘텐츠 OK: validation_only/golden/공공 원형/동의 gate 유지, STT/외부 모델 호출 N/A. 7 UX/접근성 N/A: 이번 UI 변화 없음, 기존 접근성 회귀 유지. 8 운영 CHANGE: 후보/도구/기기 바인딩·전수 수치·제품 gate 구분. 성능≤100ms는 실측 목표이며 정확도 면제 아님. 성능 병목 근거 없는 부하시험·새 서버 비용 없음.

