# Voice QA M0 Architecture

## 판정과 고정 입력

- Task / Stage / Attempt: `carefull-voice-qa-m0-m1-2026-11-25` / **M0 Architecture** / 2 (사용자 “다시 시작”, 동일 native agent 재개).
- Role / Parent / Agent: `carefull_architecture` / `/root` / `/root/voice_qa_m0_architecture`.
- Requested / Effective: `gpt-6.1-sol / high` / `gpt-6.1-sol / high`. 부모가 확인한 정상 native `spawn_agent(agent_type=carefull_architecture, fork_turns=none)` 응답 ID와 런타임 역할의 고정 모델/effort가 근거다. 부모의 상세 모델/effort는 `UNVERIFIED`, 조정만 담당한다.
- 재개 근거: 부모의 same-agent native followup과 사용자 restart 승인. 변경 전 이전 후보310파일의 `validate_architecture.py --outputs`를 재실행해 **7/7 exit0 skip0**을 확인했다. `attempt1-preserved/`와 `attempt1-preservation.json`에 이전 manifest/최종 결과 및 변경 예정 문서·validator 원본을 먼저 보존했다. 이전 실패 probe는 덮어쓰지 않았다.
- **Status: NEEDS_CONTEXT.** ORT 1.24.2의 공식 URL과 upstream SHA256은 확인했지만, 현재 공식 iOS archive를 TLS 검증 상태로 얻을 수 없어 **실제 archive의 슬라이스·헤더·배포 최저 버전·정적 라이브러리 형태를 확인하지 못했다**. 아래 B-01이 해소되기 전 Implementation을 열지 않는다. 다른 패키지/모델로 자동 대체하지 않는다. 제품 테스트 실패라는 판정은 아니다.
- Planning: `harness/01-planning/carefull-voice-qa-m0-m1-2026-11-25/{scope.md,candidate-manifest.json}`. Manifest SHA256 `e1af48ba61e5c4c386bb361b0c389c30d39c6c28e610773fde82234a1403cb78`, HEAD `1dfb70f2fa446a392947d31b2fb445b20bdd8b4a`.
- Architecture source/config/resource pin: [input-manifest.json](input-manifest.json), 216 파일; 코드·설정·계약 등 204 파일은 `input-snapshot/`에 복사했다. 대형 자산은 원위치의 bytes/SHA256만 고정한다. Planning 후보는 실행 가능한 제품 후보가 아니다. HEAD diff만으로 dirty/untracked 제품을 재구성하지 않는다.
- Write scope는 이 Architecture task 디렉터리뿐이다. 제품·빌드·scripts·연구·Planning 파일 수정, commit, Simulator/기기, 계정/secret/서명 변경, 모델 추론·녹음·HTTP 앱 호출은 없었다. 공개 배포본 조사/다운로드와 이 디렉터리의 독립 CMake/clang probe만 수행했다.
- Architecture guide/review-sections와 workflow의 시작·역할·완료·토큰·인계·자원 절을 적용했다. Brainstorming의 현황 조사와 작은 대안 비교를 적용하되, 이미 승인된 Q-01/Q-02와 M0 진입을 재개방하지 않는다. 단계 보조는 생략: 하나의 빌드/설정 경계라 단독 순차 검토로 충분하고 추가 문맥 비용/파일 경합을 피한다. 손자 agent 없음.

## 1. M0 경계와 더 작은 대안

현재 제품은 KMP/CMP `composeApp`과 Swift host `iosApp`, 암호화된 `SqlCareStore`, Android/iosX64 회귀 시험을 이미 갖고 있다. `composeApp/build.gradle.kts`는 iosX64 한 개와 SQLCipher simulator 경로만 정의하고, `gen-ios-project.rb`/pbxproj는 모든 SDK에 x86_64를 고정한다. QA/RAG/LLM/STT 제품 코드는 아직 없다.

M0는 **빌드 입력을 검증하여 두 iOS 대상과 기존 Android 제품에 연결하는 작업**이다. RAG 알고리즘/임베딩 세션(M1), 텍스트 규칙(M2), RelayClient/engine/HTTP/호스트/토큰(M3), 서버(M3b), 녹음·Whisper 모델 로드(M4), TTS(M5), QA UI/대화 저장(M6), 참여자·실기기 전체 흐름(M7)은 추가하지 않는다. 기존 화면 → ViewModel → repository → 암호화 플랫폼 adapter 흐름은 그대로 실행하며 QA 진입점을 만들지 않는다.

| 대안 | 판단 |
|---|---|
| SQLCipher와 같이 검증한 원본 + 직접 cinterop/link | **선택**. 기존 빌드 방식에 가장 작은 변경이며 CocoaPods/SPM의 두 번째 해석기·lock·자동 갱신을 만들지 않는다. 새 native 공통 프레임워크나 미래용 DI 계층 없음 |
| CocoaPods/SPM 자동 통합 | 제외. archive hash/오프라인 검증과 K/N test link를 결국 별도로 연결해야 하며 현재 ORT 배포 장애도 해결하지 못한다 |
| Whisper v1.8.2 공식 prebuilt 그대로 사용 | **거절**. probe에서 min iOS 16.4와 CoreML 동적 연결을 확인했다. 현재 앱 16.0을 몰래 올리거나 CoreML 기본 OFF 요구를 흐리지 않는다 |
| Whisper v1.8.2 공식 source archive를 필요한 2대상만 빌드 | **선택**. iOS 16.0, Metal ON/embedded, CoreML OFF를 명시한다. 실제 두 대상 독립 CMake/clang link probe를 수행했다. 신규 모델/음성 기능은 없다 |
| ORT를 더 오래된 버전/임의 mirror/source fork로 대체 | 제외. Python runtime 1.23.2 이상이라는 명세와 공식 배포본 pin 조건을 유지한다. B-01을 환경 제약으로 남긴다 |
| Ktor core만 등록하고 engine은 M3로 미룸 | **선택**. M0의 의존성 AC를 충족하는 최소 추가다. Darwin/OkHttp/CIO client engine·default engine·logging·HTTP 호출은 아직 필요 없다 |

## 2. 흐름·소유 책임·계약

```text
고정 native lock + 검증된 원본 archive       고정 RAG manifest pin + 공공 6파일
        │ archive SHA / safe extraction                 │ bytes/SHA, 파일 집합 검사
        ▼                                              ▼
target별 slice / fresh Whisper source build      staging → 최종 app/rag 또는 APK assets/rag
        │ headers/cinterop → Kotlin static framework     │ copy 후 재검증
        │ Native test link + Xcode final app link        │ golden 포함이면 실패
        └──────────────────────┬────────────────────────┘
                         M0 개발용 제품
             기존 로컬 복약 흐름, QA entry/client/recording 없음
```

| 경계 | 입력 → 출력 / 소유자 |
|---|---|
| `scripts/native-dependencies.json` (신규 제안) | 아래 버전/공식 URL/SHA, 라이선스, 두 target 정책. 앱 런타임 설정과 구분하며 HTTP host/token을 포함하지 않는다 |
| `setup-onnxruntime-ios.sh`, `setup-whisper-ios.sh` | `--target iosX64\|iosArm64`, 고정 archive 또는 명시 offline input → 검증된 target 경로만 stdout, 진단은 stderr, 성공0. 다른 target/입력/검증 실패는 비0. 환경 도구 불가와 제품 integrity 오류는 보고서에서 분리 |
| installer 내부 공통 검증 helper | 두 installer에서만 공유 가능한 파일/해시/안전 추출 함수. 이 두 현재 소비자를 넘는 plugin/registry 설계는 만들지 않는다. SQLCipher 기존 동작은 별도 유지·대상 확장 |
| `setup-sqlcipher-ios.sh` 확장 | target 기본 iosX64로 기존 소비자를 유지. simulator와 device **모두의 소비 파일과 XCFramework Info.plist/LICENSE**를 검증. 기존의 검증 후 atomic 재추출은 유지 가능. 시스템 SQLite fallback 금지 |
| cinterop `.def` | C header만 노출. Kotlin 공개 QA 모델/인터페이스를 M0에 만들지 않는다. `commonMain`에 Apple/C API 타입 없음 |
| Ktor catalog entry | `commonMain implementation(io.ktor:ktor-client-core:3.3.3)`만. factory/import/client instance/engine/config/endpoint 없음 |
| `copy-qa-assets.py` (신규 제안) | 고정 source manifest digest와 6파일 검증 → 전용 임시 디렉터리 → 복사본 검증 → 정확한 `rag/` 교체. 절대경로·`..`·symlink·추가/누락/중복 파일 거부 |
| 최종 패키지 검사 | `.app/rag` 및 각 APK `assets/rag`의 정확히 7파일, bytes/SHA, golden 부재, 전체 notices 검사. 입력 디렉터리만 검사하고 성공하지 않는다 |

M0에는 사용자 event, DB transaction, 새 enum/JSON 저장 payload, revision/tombstone/outbox, Clock, 삭제/키 수명, 백업 정책 변경이 없다. 빌드 상태만 `Unverified → Verified → Staged → Linked → Packaged`이며, 어느 실패에서도 다음 상태로 진행하지 않는다. 부분 결과/예전 앱을 새 후보의 성공으로 쓰지 않는다. 런타임 번들 오류를 QA 비활성으로 매핑하는 계약과 SourceMeta/Kotlin 모델 매핑은 M1 Architecture 소유다. M0는 원본 chunks의 source/license 메타를 변경하지 않고 그대로 패키징한다.

## 3. native 버전·출처·무결성

정확한 공식 source/metadata와 probe 결과는 [dependency-evidence.md](dependency-evidence.md), `probes/`에 둔다. 다음 hash는 추정값이 아니다. 다운로드 성공과 최종 앱에서 실행 성공은 서로 다르다.

| 구성 | 선택 버전/공식 배포 | SHA256 / 근거 |
|---|---|---|
| SQLCipher.swift Community | 4.10.0, `https://github.com/sqlcipher/SQLCipher.swift/archive/refs/tags/4.10.0.tar.gz` | `99a41a3d838a3365982b7e300b326917951e5bb4e8b0d0a862b4137fd5692c98`; 기존 검증 archive의 실제 bytes/hash 및 두 소비 slice를 read-only 비교 |
| ONNX Runtime C iOS | **1.24.2**, `https://download.onnxruntime.ai/pod-archive-onnxruntime-c-1.24.2.zip` | `f7100a992d2a8135168c8afd831e6a58b465349101982aa58b3e11d36e600b54`; 공식 Microsoft Swift package `Package.swift`의 web 검색에 보존된 원문. archive 다운로드/실제 slice probe는 **BLOCKED_ENV** |
| whisper.cpp source (선택) | **v1.8.2**, `https://github.com/ggml-org/whisper.cpp/archive/refs/tags/v1.8.2.tar.gz` | `bcee25589bb8052d9e155369f6759a05729a2022d2a8085c1aa4345108523077`; 공식 source archive 실제 7,584,994 bytes 측정. publisher-signed checksum이라고 주장하지 않는다 |
| whisper.cpp prebuilt (비선택 비교 증거) | v1.8.2 official release `whisper-v1.8.2-xcframework.zip` | `3ffeec1df254d908f01ee3d87bf0aedb8fbc8f29cbf50dc8702741bb85381385`, 42,187,623 bytes; GitHub release digest와 현물 일치. 실제 iOS/device+simulator slice 존재 |
| Ktor core | **3.3.3**, Maven Central `io.ktor:ktor-client-core` | common jar `5985f38f5bc796b8f82300e15217c85eaa7337649aac40f72eb0d51fdb147820`; JVM jar `6c403b39cac342892839c251275cc441b27c7f194983b9226cb46bc3a44259f9`; iosX64 klib `6132f19cd514bc8a270795b2bdcfb883e52c6a71367e29134217a27bece82f12`; iosArm64 klib `8f42fce9762cc7b0cd7513a3c432190b1a3d3616b4b28ca5a753b2aa73e9fd78`. 공식 `.module` metadata 값; Gradle 제품 해석/실행은 NOT_RUN |

로컬 `.venv/.../METADATA`에서 **onnxruntime 1.23.2 / onnx 1.23.2 / tokenizers 0.23.3 / numpy 2.4.6**를 확인했다. 생성기는 `scripts/build-rag-bundle.py`, CPU Encoder/quantize는 `scripts/content_ingest/dense.py`다. 이것은 현재 남은 생성 환경의 메타 증거이며, 과거 생성 당시 전체 환경 lock이 있었다는 주장은 아니다. 선택 iOS runtime **1.24.2 ≥ 1.23.2**. 현재 모델/golden을 재생성하거나 이 버전 선택으로 M1 벡터 동등성을 PASS 처리하지 않는다. M1은 138개 실제 iOS CPU 추론을 그대로 비교한다.

ORT는 [공식 설치 문서](https://onnxruntime.ai/docs/install/#install-on-ios)가 C API `onnxruntime-c` 배포를 지정하며, [공식 iOS build 문서](https://onnxruntime.ai/docs/build/ios.html)는 device arm64와 simulator x86_64 지원을 명시한다. **이 일반 지원 문구를 1.24.2 archive의 실제 슬라이스/ABI 검증으로 대체하지 않는다.** Published podspec은 iOS15.1, `onnxruntime.xcframework`, `Headers/*.h`, static framework, `c++`, weak CoreML을 선언한다. 실제 정적 archive임을 B-01에서 `file`/`ar`로 확인해야 한다.

**버전 존재는 확정:** [Microsoft가 관리하는 PyPI의 onnxruntime1.24.2](https://pypi.org/project/onnxruntime/1.24.2/)는 2026-02-19 release를 명시한다. attempt2에서 공식 PyPI JSON과 published CocoaPods1.24.2 spec을 다시 실제 다운로드했다. 따라서 “1.24.2가 존재하지 않음”은 blocker가 아니다. Python wheel의 존재와 iOS archive 다운로드·실제 target slice 확인은 별도 사실이다. `attempt2/version-metadata.json`, `onnxruntime-c-1.24.2.podspec.json` 및 `official-source-probe.json`에 이를 분리해 기록했다.

## 4. target별 cinterop·link·Xcode

### 4.1 고정 매핑

| target | SDK/arch | SQLCipher 실제 검증 slice | ORT archive의 확인할 조건 | Whisper 선택 출력 |
|---|---|---|---|---|
| iosX64 | iphonesimulator / x86_64 | `ios-arm64_x86_64-simulator/SQLCipher.framework` | SupportedPlatform=ios, variant=simulator, architectures에 x86_64. 정확한 LibraryIdentifier/경로는 B-01에서 채운다 | source-built `ios-x86_64-simulator/libwhisper.a`와 합친 headers |
| iosArm64 | iphoneos / arm64 | `ios-arm64/SQLCipher.framework` | SupportedPlatform=ios, simulator variant 없음, arm64. 정확한 LibraryIdentifier/경로는 B-01에서 채운다 | source-built `ios-arm64/libwhisper.a`와 합친 headers |

`lipo`의 arm64만으로 device/simulator를 판정하지 않는다. Info.plist의 variant와 Mach-O `LC_BUILD_VERSION`을 함께 확인한다. iosSimulatorArm64는 이번 새 target이 아니며 잘못 요청하면 실패한다.

### 4.2 Gradle과 native 연결

`composeApp/build.gradle.kts`에서 `listOf(iosX64(), iosArm64())`에 같은 설정 루프를 적용하고 target→slice 함수를 명시한다. SQLCipher compiler `-F<target-slice> -DSQLITE_HAS_CODEC=1`을 사용한다. 현재 `.def`의 `SQLCipher/sqlite3.h`는 유지한다. `cinteropSqlcipherIosX64/IosArm64`는 해당 setup task를 선행하며 framework와 test link도 setup 완료에 의존한다. source-set hierarchy를 끊는 수동 `dependsOn`은 추가하지 않는다.

`onnxruntime.def`: `language=C`, `headers=onnxruntime_c_api.h`, package `carefull.onnxruntime`, headerFilter `**/onnxruntime_c_api.h` 및 같은 공식 API가 포함하는 필요한 헤더. compiler include는 확인한 archive `Headers`와 선택 framework headers만. C++ wrapper/Objective-C binding은 사용하지 않는다. `whisper.def`: `language=C`, `headers=whisper.h`, package `carefull.whisper`, include는 source `include`와 `ggml/include`의 검증 복사본. `whisper.h`가 포함하는 ggml 헤더를 빠뜨리지 않는다.

`ComposeApp`는 `isStatic=true` 유지. SQLCipher dynamic framework는 **최종 앱에서 한 번 link/embed**, Kotlin/Native test executable에는 현재처럼 `-F... -framework SQLCipher -rpath <검증 slice>`를 준다. ORT가 확인된 정적 framework이면 `-F<ORT slice> -framework onnxruntime -lc++`를 최종 앱과 K/N test에 연결하며 embed하지 않는다. Whisper 합친 static archive는 `-L<target-dir> -lwhisper -framework Foundation -framework Metal -framework Accelerate -lc++`; embed하지 않는다. 정적 library를 `.def staticLibraries`와 최종 앱 양쪽에 중복 삽입하지 않는다.

M0 iosTest의 `NativeDependencyLinkageTest`는 **2 test**: ORT API base/version 접근, Whisper default context params 접근. 세션/모델/마이크를 만들지 않는다. 이는 native 설정 소비 확인이며 M1/M4 기능 시험이 아니다. M0 앱에서 code stripping으로 새 dependency 연결 자체가 사라지는 것을 막으려면 app link에 `-Wl,-u,_OrtGetApiBase`와 `-Wl,-u,_whisper_context_default_params`를 사용하고 최종 link map/`nm`로 확인한다. 초기화 side effect나 QA 진입점을 넣지 않는다. 공식 ORT archive가 정적이 아닌 경우 이 설계를 즉시 Architecture로 반환한다.

### 4.3 Whisper source build

검증한 source archive를 **fresh private work dir**에 안전 추출하고 두 SDK를 별도 build dir로 컴파일한다. reusable source archive는 매번 SHA 검증한다. **생성 binary cache/marker를 신뢰하여 빌드를 생략하지 않는다**. M0의 작은 구현은 installer 실행마다 fresh source compile하고 성공한 새 출력만 atomic publish한다. 두 Gradle target이 같은 publish를 동시에 하지 않도록 target별 경로와 단일 setup owner를 쓴다. 검증된 원본의 offline 재사용은 가능하다. 이미 생성된 객체/출력 manifest를 수정해 모두 신뢰시키는 경로는 없다.

공통 CMake flags (본 probe에서 두 대상 모두 configure/build exit0):

```text
-DCMAKE_SYSTEM_NAME=iOS
-DCMAKE_OSX_SYSROOT=iphonesimulator|iphoneos
-DCMAKE_OSX_ARCHITECTURES=x86_64|arm64
-DCMAKE_OSX_DEPLOYMENT_TARGET=16.0
-DCMAKE_TRY_COMPILE_TARGET_TYPE=STATIC_LIBRARY
-DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF
-DWHISPER_BUILD_EXAMPLES=OFF -DWHISPER_BUILD_TESTS=OFF -DWHISPER_BUILD_SERVER=OFF
-DWHISPER_COREML=OFF -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DGGML_BLAS=OFF
-DGGML_METAL=ON -DGGML_METAL_EMBED_LIBRARY=ON -DGGML_METAL_USE_BF16=OFF
```

`cmake --build <target-dir> --config Release --parallel 4`, 이후 `xcrun libtool -static`으로 정확히 `src/libwhisper.a`, `ggml/src/{libggml.a,libggml-base.a,libggml-cpu.a}`, `ggml/src/ggml-metal/libggml-metal.a`를 하나의 `libwhisper.a`로 합친다. 예상 archive 하나라도 없으면 실패한다. 각 archive의 arch/object platform과 최종 smoke executable의 minos16.0을 확인한다. `xcodebuild -create-xcframework -library <device/libwhisper.a> -headers <headers> -library <sim/libwhisper.a> -headers <headers> -output <staged/whisper.xcframework>`로 필요 2슬라이스만 묶고 Info.plist를 다시 검사한다. Metal 소스는 embedded이므로 별도 다운로드/모델/수동 metallib 탐색은 없다.

upstream source가 checkout 밖에서 부모 `.git`를 참조하지 않게 추출 work dir를 `/private/tmp`에 둔다. 이번 probe는 repo 안에서 compile하여 upstream ggml 로그의 commit 문자열이 Carefull HEAD를 가리킨다. 그 문자열은 upstream provenance로 쓰지 않았으며 실제 archive hash로 source를 고정했다. 배포 installer는 이 우연한 parent-git 탐색을 제거한다. 객체 SHA는 toolchain 종속인 **probe 출력**이고 공식 배포 binary hash라고 부르지 않는다.

### 4.4 Xcode project generator와 embedding

수정 소유는 `scripts/gen-ios-project.rb`가 기준이며 생성된 pbxproj/shared scheme도 함께 고정한다. 전역 `ARCHS=x86_64`/`VALID_ARCHS=x86_64`를 없애고 **SDK별** `ARCHS[sdk=iphonesimulator*]=x86_64`, `ARCHS[sdk=iphoneos*]=arm64`, simulator만 arm64 제외로 설정한다. iOS deployment target16.0과 simulator ad-hoc 서명을 유지한다. 실제 기기 서명/계정은 새로 설정하지 않는다.

설치/검증 phase → Gradle framework phase → 최종 link → dynamic SQLCipher embed/검증 → RAG/notices 복사 순서. 설정의 SDK별 SQLCipher/ORT path와 installer target 선택은 같은 두 행을 사용한다. **현재 simulator framework 고정 PBX embed reference를 제거**하고 target을 명시한 `embed-ios-native.sh`에서 선택 SQLCipher.framework만 `ditto`로 app/Frameworks에 복사·검증·필요 arch로 thin한다. simulator는 기존 ad-hoc identity `-`로 내부 framework를 서명, device unsigned build는 CODE_SIGNING_ALLOWED=NO이므로 unsigned 패키지 검사만 한다. 기기 설치로 오인하지 않는다. Header/module 제거 뒤 executable·Info·code signature와 올바른 arch/platform을 다시 검사한다. SQLCipher 암호화 기능이나 Keychain 접근 실패를 평문 fallback으로 바꾸지 않는다.

Xcode phase는 항상 재검증하며 `|| true`, IDE override로 setup 누락 성공, 환경 미비를 SKIP 성공으로 처리하지 않는다. `OVERRIDE_KOTLIN_BUILD_IDE_SUPPORTED=YES`가 관문 실행에 섞이면 G1 증거로 거부한다. App-hosted Swift tests는 Kotlin static framework를 다시 link하지 않고 host app symbols를 사용한다.

## 5. 리소스·모델·고지 계약

고정 RAG 입력은 manifest + 아래 6파일이며 내용과 이름을 바꾸지 않는다. 상세 bytes/hash는 input pin과 원본 manifest가 계약이다: `model_int8_pc.onnx`(118,308,811), `tokenizer.json`(17,082,730), `kdca_chunks.jsonl`(496,370), `kdca_bm25.json`(477,397), `kdca_e5.f32`(497,664), `kdca-topics.json`(1,467). 합계 **136,864,439 bytes** + manifest. 관련 `carefull-rag/1` 포맷·6개 key·상대 파일명·hash/byte 스키마를 검사한다. 원본 manifest 자체의 SHA도 native/resource lock에 고정해 파일과 manifest를 함께 교체한 변경을 숨기지 않는다. 다른 질환이 포함된 이 공공 비교 번들이 제품 기능 확대 승인은 아니다.

- iOS final path: `$TARGET_BUILD_DIR/$UNLOCALIZED_RESOURCES_FOLDER_PATH/rag/<7 files>`.
- Android staging: `composeApp/build/generated/qa-assets/rag/<7 files>`, Gradle task가 build source assets에 공급한다. 앱 variant별 packaging이 이 task에 의존한다. 필요하면 `.onnx/.f32`만 `noCompress`하고 최종 ZIP entry의 해제 bytes/hash를 비교한다. 다른 Android QA adapter는 구현하지 않는다.
- `rag-golden.json`은 **M0 production staging에 넣지 않는다**. M1 test fixture는 별도 test source set에만 들어가며 app/APK 어디에도 golden 또는 원본 eval JSON이 있으면 실패한다.
- **Whisper 모델은 M0에 다운로드/복사/로드하지 않는다.** 선택 모델 `ggml-small` q5_1은 유지하며 M4에서 공식 weights의 exact version/revision/hash를 고정한 뒤 iOS `whisper/ggml-small-q5_1.bin`에 동봉한다. M0 설치와 C API link probe는 모델 파일이 필요 없다. M4가 모델 부재/손상과 녹음 원음 비저장·비전송을 실제 검증한다. 이 위치 예약은 모델 존재나 STT 성공 증거가 아니다.
- `docs/third-party-notices.md`를 플랫폼/버전/출처/hash/실제 포함 여부 기준으로 갱신. ORT·Whisper code·Whisper weights·e5 MIT, Ktor Apache-2.0 및 SQLCipher 기존 notices를 보존한다. upstream ORT archive의 LICENSE/ThirdPartyNotices, Whisper source LICENSE와 포함된 ggml/관련 라이선스, 모델 원출처 MIT 고지, Ktor/전이 의존 고지를 `docs/third-party/`에 정확히 보존하고 `.app/third-party-notices/`와 APK assets에 복사/해시 검증한다. M0에 없는 Whisper weights는 'M4 예정, 현재 binary 미포함'으로 표시하여 포함 사실을 꾸미지 않는다. KDCA 출처/제4유형 표시는 원본 그대로 두며 `available` 승인으로 변경하지 않는다.

## 6. 네트워크 허용 정책: dependency와 호출 분리

현재 `check-network-capability.sh sources`는 Gradle classpath의 `ktor` 문자열만으로 실패한다. 이것을 고쳐야 AC-06이 정합하다. 기존 `ios_network_audit.py`와 `verification/stages.py`, legacy `verify-local.sh`의 'library 없음' 문구/판정도 정확히 검토한다. 이 수정을 하면서 broad Ktor skip, symbol scan 해제, positive control 제거, 무관한 verifier 재설계는 하지 않는다.

M0 정책 입력 `stage=M0`, `authorizedClient=Ktor-core`, `authorizedHosts=[]`, `engines=[]`, `httpCallsAllowed=false`. 미래 relay host 한 개는 M3/M3b에서 승인된 실제 값으로 추가하며 dummy host·token·ChatKHU key를 만들지 않는다. 앱의 HTTP 클라이언트 family가 한 개라는 뜻이지 Ktor 전이 모듈 하나만 있다는 뜻이 아니다.

**정확한 허용 집합:** direct `io.ktor:ktor-client-core:3.3.3` 한 개와 official metadata closure의 `ktor-events`, `ktor-http`, `ktor-http-cio`, `ktor-io`, `ktor-serialization`, `ktor-sse`, `ktor-utils`, `ktor-websocket-serialization`, `ktor-websockets` (모두3.3.3). `probes/ktor-approved-closure.json`에 모듈 metadata URL/SHA와 dependency edge를 보존했다. `ktor-http-cio`는 core의 전이 HTTP parser 모듈이며 `ktor-client-cio` engine을 허용하는 것이 아니다. target artifact는 이 정확한 base 좌표의 `-jvm/-iosx64/-iosarm64` published variants만. BOM/동적 버전/다른 version/추가 engine/`ktor-network`/default-engine/plugin/logging module 및 다른 HTTP family는 실패. Kotlin stdlib/atomicfu/coroutines/kotlinx-io 등 전이는 새 network family로 잘못 세지 않되, 실제 해석된 전체 dependency graph와 hashes를 별도 고정한다. Gradle version conflict로 달라진 transitive 값도 심사한다.

M0 implementation에서 Gradle dependency locking과 SHA256 verification metadata를 생성·검토하여 모든 실제 소비 artifact/metadata를 고정한다. `--write-verification-metadata sha256`의 생성 자체를 신뢰 근거로 삼지 않고 이 official metadata pins와 대조한다. 기존 dependency의 무관한 업그레이드는 하지 않는다. 이 단계의 metadata 조사는 Gradle resolve PASS가 아니다.

검증의 세 층은 모두 필요하다.

1. **소스:** production roots(`commonMain`, platformMain, androidDebug/Release, Swift app)의 network 호출·import·dynamic invocation·문자열 조합·endpoint/config를 검사하고 신규 HTTP/client/API/host/token이 0인지 확인. `qa`/STT 경로가 아직 없음도 명시적으로 확인한다. 라이브러리 선언은 version catalog/Gradle의 정확한 한 위치만 허용. 시험용 loopback positive-control Swift source는 정확한 파일·target 소속으로 구분하고 production/Release에 들어가지 않음을 패키지 검사한다.
2. **해석/패키지/호출 경로:** debug/release classpath를 둘 다 검사하고 위 exact closure만 허용. APK DEX의 Ktor 클래스 존재는 dependency로 기록하되 app caller가 `HttpClient` 생성·request 또는 다른 network API를 호출하면 실패. iOS는 **모든 실제 Mach-O**를 나열해 SQLCipher/ORT/Whisper linkage와 network imports/selectors/dlopen callers를 다시 검사. 일반 regex에서 `ktor`를 무조건 제외하지 않는다. 새 native library의 metadata/import가 나오면 현재 image SHA에 묶인 정확한 call-site disposition이 필요하며 분석 못 하면 UNKNOWN(3). '새 라이브러리니까 괜찮음'은 허용 근거가 아니다.
3. **실행 호출 0:** 같은 고정 debug candidate의 앱 시작·기존 복약 저장/재시작·키 손실/삭제 등 정상 offline 흐름을 실제 Intel Simulator에서 실행하고 기존 process-attributed packet observer의 통제/정상 window를 사용한다. test-only synthetic UDP4/UDP6/TCP4 control **3종 검출** 후 normal app window의 outbound packet **0**을 요구. app PID/binary hash/재실행 PID를 기록하고 OS 전체 패킷/다른 앱/positive-control window를 정상 호출로 섞지 않는다. Android는 기존 network permission 부재 + 실제 instrumentation/비행기 모드 회귀를 유지한다. capability 확인과 제한된 실행 window를 합쳐 M0 경계의 0회 증거로 쓰며 '어떠한 실행에서도 절대 전송 불가'로 확대하지 않는다.

권한 있는 collector가 필요한 순간에만 부모가 workflow의 사람 개입 절차로 구체 준비 요청한다. 현재 Architecture에서 권한/비밀번호를 요청하거나 observer PASS를 가정하지 않았다. collector/기기 불가·tool parse 실패는 BLOCKED_ENV/UNKNOWN이며 전체 AC-06 완료로 합산하지 않는다. source/package zero와 runtime zero를 서로 대체하지 않는다. 기존 제품 AC-05의 network 차단 시 offline 동작은 그대로 별도 유지한다.

## 7. 실패 처리와 수명

| 실패 주입 / 실제 경로 | 결과·복구·증거 |
|---|---|
| 다운로드 DNS/TLS/HTTP/partial 실패 | 비0, `.part` 정리, 기존 검증 완료 산출물도 이번 성공으로 사용하지 않음. TLS 검증 끄기/임의 mirror 없음. ORT 현재 상태는 B-01 |
| source/archive wrong hash·offline 명시 input 손상 | 즉시 비0. 다른 네트워크 source로 조용히 대체하지 않음. source bytes는 승인 pin 그대로 |
| zip/tar traversal·absolute path·symlink escape·unsupported type | 임시 안전 추출 중 거부, publish 없음. 검증 경로 밖으로 쓰지 않음 |
| ORT extracted cache의 header/binary/plist/license 손상·추가·누락·mode 변경 | archive 각 소비 member와 재비교, M0 신규 installer는 실패 후 명시 clean/reinstall만 허용. stale marker로 성공하지 않음 |
| Whisper binary cache 손상/marker 위조 | binary cache 재사용 경로 자체 없음. 매번 검증 source를 fresh compile하고 새 slice 검사 후 소비. 잘못된 source/build/merge/헤더는 비0 |
| target/platform mismatch·필수 symbol 없음·minOS>16.0 | cinterop/clang/link/package gate 실패. simulator arm64를 device arm64로 오인하지 않음. minimum OS 승격은 자동 해결책이 아님 |
| RAG manifest 자체 변경/파일 크기 또는 hash 변경/복사 실패 | staging 폐기 및 build 실패. 이전 app/rag·빈 색인·새 golden 생성으로 넘어가지 않음 |
| golden/fixture가 앱에 포함 | 최종 package 검사 실패. 테스트 소스 이동 후 전체 package 재검증 |
| notice/license 누락·원문과 불일치 | 빌드/패키지 gate 실패. 라이선스 승인 판단을 임의 생성하지 않음 |
| dependency 해석 실패/새 HTTP module/API/host/token | UNKNOWN 또는 정책 FAIL; 어떤 Gradle 오류도 '검색 결과 없음'으로 처리하지 않음 |
| native/package 검사 도구 없음/형식 다름 | UNKNOWN(3), 해당 AC 미완료. 성공0/위반1/검사불가3 구분 유지 |
| 기존 암호화 저장/Keychain/backup 시험 실패 | M0 회귀 finding. schema/키 정책을 바꾸거나 평문 fallback하지 않고 Implementation으로 반환 |

새 민감 데이터·원음·사용자 QA 기록·외부 전송·보존/삭제/동기화 변경은 없다. synthetic fixtures와 공공 번들만 사용한다. 출처 원문에 개인 participant 정보가 있는 것으로 가정하여 새 데이터를 만들지 않는다. 기존 backup/key/delete/revision contracts를 변경하지 않으므로 migration은 N/A이며 회귀 시험은 유지한다. 이후 M1/M4/참여자 활성화는 별도 후보/승인이다.

## 8. AC 시험 행렬과 실행 명령

아래는 **Implementation/독립 Review/QA가 실행할 계획**이며 현재 제품 검증은 전부 NOT_RUN이다. Architecture probe 결과는 §10만 참조한다. 로그는 후보별 전용 `E` 디렉터리에 저장하고 종료 코드·시작/종료·toolchain·case IDs/count·fail/error/skip·candidate hash를 JSON으로 묶는다. 파이프라인에서 `tee`를 쓰면 `pipefail`을 켜고 원 실행 exit를 기록한다. 오래된 XML/xcresult를 먼저 제거하거나 새 후보 출력 경로를 사용한다.

| AC | 검증 층 / 관찰 결과 / gate |
|---|---|
| AC-01 | Planning 확정 문서/26-file manifest 일치 유지. 이 단계에서 scope/문서를 재승인하거나 변경하지 않음 |
| AC-02 | 두 target의 cinterop·debug/release framework 및 Xcode simulator/device 패키지 빌드 exit0, arch/platform/SQLCipher·ORT·Whisper 소비 symbol·minOS16.0 검사. 실제 기기 설치/서명 PASS로 부르지 않음 |
| AC-03 | **실제 Intel x86_64** common+native tests와 2개 smoke tests, Xcode hosted/XCUITest 및 app install/launch 실행. Android debug/release/androidTest/lint + 공통 JVM과 실제 encrypted instrumentation/backup/offline 회귀. ARM compile, task SKIPPED/NO-SOURCE, 테스트0/skip>0으로 대체 불가 |
| AC-04 | installer/lock/license positive + negative tests, 아래 최소 case matrix. 실제 archive offline+online integrity·소비 cache 검사. CMake/native link는 별도 integration evidence |
| AC-05 | source RAG→iOS debug/release/device `.app` 및 Android debug/release APK의 정확한 7파일/bytes/hash; golden 부재; 각 파일의 missing/corrupt(6+6), manifest 변경, copy failure, unexpected file, golden injection을 fail-closed 검사 |
| AC-06 | exact dependency closure, production source/DEX/Mach-O call-path, 미승인 API/engine/host/token negative control + same candidate runtime observer controls3/정상 packet0 + 기존 offline 회귀. 정적만 PASS하고 전체 완료라고 하지 않음 |
| AC-13 | baseline→M0 diff와 package/runtime 경계: no new collection/client/audio/UI/store/schema/participant enablement. notice의 validation_only 경계 유지 |
| AC-07–12,14 | **M1 deferred**. tokenizer/BM25/e5/RRF/golden 검증 구현/실행은 M0에 넣지 않음 |

환경을 고정한 후 루트에서 실행할 정확한 native/build commands (`SIM_ID`는 부모가 할당한 Intel Simulator UDID, `ANDROID_SERIAL`은 할당한 에뮬레이터; 암묵적 첫 기기 선택 금지):

```bash
./gradlew --no-daemon --rerun-tasks :composeApp:testDebugUnitTest
./gradlew --no-daemon --rerun-tasks :composeApp:iosX64Test
./gradlew --no-daemon :composeApp:linkDebugFrameworkIosX64 :composeApp:linkReleaseFrameworkIosX64
./gradlew --no-daemon :composeApp:linkDebugFrameworkIosArm64 :composeApp:linkReleaseFrameworkIosArm64
./gradlew --no-daemon :composeApp:assembleDebug :composeApp:assembleRelease :composeApp:assembleDebugAndroidTest :composeApp:lintDebug
ANDROID_SERIAL="$ANDROID_SERIAL" ./gradlew --no-daemon --rerun-tasks :composeApp:connectedDebugAndroidTest
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -configuration Debug -destination "platform=iOS Simulator,id=$SIM_ID" -derivedDataPath "$E/ios-debug" build-for-testing
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -configuration Release -destination "platform=iOS Simulator,id=$SIM_ID" -derivedDataPath "$E/ios-release" build
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -configuration Debug -sdk iphoneos -destination 'generic/platform=iOS' -derivedDataPath "$E/ios-device" CODE_SIGNING_ALLOWED=NO build
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -configuration Debug -destination "platform=iOS Simulator,id=$SIM_ID" -derivedDataPath "$E/ios-debug" -resultBundlePath "$E/g1.xcresult" -skip-testing:iosAppTests/NetworkControlHostedTests test-without-building
xcrun xcresulttool get test-results summary --path "$E/g1.xcresult"
xcrun simctl install "$SIM_ID" "$E/ios-debug/Build/Products/Debug-iphonesimulator/iosApp.app"
xcrun simctl launch --console-pty "$SIM_ID" carefull.foundation.dev
bash scripts/check-backup-rules.sh
bash scripts/check-network-capability.sh android-manifest
bash scripts/check-network-capability.sh sources
bash scripts/check-network-capability.sh release-apk
CAREFULL_IOS_APP="$E/ios-debug/Build/Products/Debug-iphonesimulator/iosApp.app" bash scripts/check-network-capability.sh ios-linkage
CAREFULL_IOS_APP="$E/ios-debug/Build/Products/Debug-iphonesimulator/iosApp.app" bash scripts/check-network-capability.sh ios-symbols
python3 -I scripts/test_ac05_harness.py
python3 -I scripts/test_verification.py
```

각 command를 개별 logfile에 redirect하고 `exit_code`를 저장한다. device Debug는 unsigned 제품 패키지 검사이며 기기 실행은 NOT_RUN이다. 앱 launch는 PID와 `GRAPH_MARKER mode=EncryptedDevice schema=1 cipher=4.`를 기록하고 실행자가 시작한 app만 종료한다. G1에서 simulator boot/runtime/기기 제어 불가는 BLOCKED_ENV로 보고한다. shared build 출력/Simulator는 한 Implementation/QA owner가 직렬 사용한다.

K/N/JVM XML은 `scripts/verification/stages.py::inspect_junit`의 기존 fail-closed 검증처럼 testcase ID/실제 cases와 tests/skipped/failures/errors attribute를 일치시킨다. common/SQL plan/engine/viewmodel suite와 `IosStoreFileSecurityTest`, `IosBackupExclusionTest`, 새 `NativeDependencyLinkageTest`가 실제 실행돼야 한다. Android는 `SqlCareStoreContractTest`, `PersistenceSecurityTest`, `AccessibilityTreeTest`, `SystemBarsTest`를 포함하고 total>0/skip0/fail0/error0을 요구한다. 후보에 discovery된 tests의 정확한 기대 ID/count를 Implementation에서 고정하며 여기서 미실행 건수를 발명하지 않는다.

일반 XCTest 실행의 `-skip-testing:...NetworkControlHostedTests`는 미실행을 통과로 둔 것이 아니다. 이 **별도 시험 타깃의 positive-control test 1개**는 observer 세션에서만 환경 포트가 주어져 실행하며 UDP4/UDP6/TCP4 3종을 실제 검출해야 한다. 일반 suite는 이 control을 제외한 discovered IDs와 정확히 대응하고 `.xcresult` skippedTests=0/failures=0. control은 별도 결과 test1/skip0로 기록한다. 현재 CLI는 `prepare --no-build --context`만 지원하고 `run --context`는 지원하지 않으므로, I5에서 **같은 context를 run에 결합하는 최소 변경과 부정 시험**이 필요하다. 제안 명령은 `python3 -I scripts/ios_ac05_session.py prepare --no-build --context <explicit-context.json> --sim "$SIM_ID"`와 **I5 이후** `python3 -I scripts/ios_ac05_session.py run --context <explicit-context.json> --sim "$SIM_ID" --pid-preflight --wait-ready 60 --evidence-dir "$E/ac05"`다. context의 app/xctestrun/attempt_root/output/collector 절대경로를 prepare/run 모두 동일하게 바인딩하고 run은 이미 작성된 built-identity/audit와 비교한다. run에서 prepare의 'output must be empty' 검사를 그대로 호출하지 않는다. 다른 candidate/path/collector hash, symlink/소유권 불일치는 거부한다. 실제 collector 사람 준비가 완료된 뒤에만 run한다. legacy defaults의 고정 이전 UDID/출력은 사용하지 않는다.

`scripts/verify.py`는 현재 코드가 provisional/진단용이며 acceptance unavailable이라고 명시한다. 기존 executor가 새 M0 항목을 모른다고 이를 임의 PASS하거나 broad skip하지 않는다. M0에서는 위 direct native 명령과 새 dependency/assets/policy 사례의 원시 결과를 후보에 묶는다. 기존 adapter를 수정하면 그 영향 범위에 맞는 `test_verification.py`/관련 테스트를 실행하지만, 전체 verifier 제품을 새로 완성하는 작업을 끌어오지 않는다.

새 스크립트 검증 명령(Implementation에서 만드는 이름/계약):

```bash
bash scripts/test_setup_sqlcipher.sh
python3 -I scripts/test_native_dependencies.py
python3 -I scripts/test_qa_asset_packaging.py
python3 -I scripts/test_m0_network_policy.py
python3 -I scripts/check_qa_package.py --ios-app "$E/ios-debug/Build/Products/Debug-iphonesimulator/iosApp.app"
python3 -I scripts/check_qa_package.py --ios-app "$E/ios-release/Build/Products/Release-iphonesimulator/iosApp.app"
python3 -I scripts/check_qa_package.py --ios-app "$E/ios-device/Build/Products/Debug-iphoneos/iosApp.app"
python3 -I scripts/check_qa_package.py --apk <candidate-debug.apk> --apk <candidate-release.apk>
bash scripts/check-license-pin.sh
```

`test_native_dependencies.py` 최소 **24 case**: 두 archive family 각각 정상 offline, 검증된 source cache 재사용, bad hash, missing source, truncated archive, traversal, wrong target/platform, missing header, missing library/symbol, corrupt/forged extracted cache, compile/link failure, notice missing(12×2). source-built Whisper에서 corrupt binary cache는 '새 build가 손상 cache를 소비하지 않음'을 실제 증명한다. 실패 fixture는 합성 축소 archive/가짜 tool injection으로 빨리 검증하며 **실제 pin의 두 target compile/link**를 대신하지 않는다. `test_qa_asset_packaging.py`는 정상1 + 파일별 missing/corrupt12 + manifest변경1 + copy실패1 + extra1 + golden1 = 최소17 case. `test_m0_network_policy.py`는 허용된 exact closure, 새 engine, 다른 version, extra HTTP family, source request, endpoint/token, DEX app caller, native symbol 호출, 검사tool 실패/빈출력, test-control production 포함의 positive/negative case IDs를 고정한다. runtime packet control은 이 단위 mock 시험과 별도다.

## 9. 구현 순서·파일 소유·완료 gate

이 단계는 구현하지 않는다. **B-01을 먼저 해소한 Architecture 재개 → 새 부모 Implementation 세션** 순서다. 구현은 단일 `carefull_implementation / gpt-6.1-terra / medium` owner가 아래 순서로 담당한다. helper 없음, 다른 작업자의 dirty 변경 보존.

| 순서 | 파일 범위 / 작업 | 완료 gate |
|---|---|---|
| A0 (Architecture 재개) | 이 디렉터리만: B-01 archive 확보·공식 SHA 검증·실제 headers/Info/Mach-O/slices/minOS/static/clang probe, 입력 drift 검사, design/manifest 갱신 | 미확인 runtime 경로 없음, status READY_FOR_IMPLEMENTATION. 새 제품 판단 없이 다음 작업 시작 가능 |
| I1 | `scripts/native-dependencies.json`, `setup-{onnxruntime,whisper}-ios.sh`, 필요한 작은 검증 helper, `test_native_dependencies.py`; 기존 `setup-sqlcipher-ios.sh`/test의 두 target 확장 | pins/안전 추출/offline/손상 실패 통과, 실제 두 target source/link. 제품 코드 건드리기 전 계약 확정 |
| I2 | `gradle/libs.versions.toml`, `composeApp/build.gradle.kts`, `composeApp/src/nativeInterop/cinterop/{onnxruntime,whisper}.def`, SQLCipher def 필요 최소, `src/iosTest/.../NativeDependencyLinkageTest.kt`, Gradle lock/verification metadata | 기존 target+iosArm64의 cinterop/framework/test 설정. 두 smoke tests, common tests. Ktor core 한 direct dependency |
| I3 | `scripts/gen-ios-project.rb`, `iosApp/...pbxproj/shared scheme`, `embed-ios-native.sh` | SDK별 arch/slice/link/embed 검증. generator 산출물 일치. G1 실제 앱 및 unsigned device 패키지 빌드 |
| I4 | `scripts/{copy-qa-assets.py,check_qa_package.py,test_qa_asset_packaging.py}`, 고정 RAG lock, Gradle/Xcode resource phase, `docs/third-party-notices.md`, `docs/third-party/*`, `check-license-pin.sh` | 최종 5개 패키지의 RAG/golden/notices 비교, 17+ packaging cases |
| I5 | `scripts/check-network-capability.sh`, 필요 범위 `ios_network_audit.py`, `verification/stages.py`, `verify-local.sh`, `ios_ac05_session.py`의 run-context 결합, `test_m0_network_policy.py`와 영향받은 test files | exact dependency allow/actual call 금지. 기존 static/observer identity·collector integrity 및 negative controls 유지. no broad skip. 신규 context mismatch/변조/소유권 사례 포함 |
| I6 | Implementation task 산출물·candidate freeze·Self-Check | AC-02–06/13와 regression 명령·exit/count/skip·manifest 고정. 독립 새 Code Review, 후속 새 Basic QA에 같은 후보 인계 |

소유 범위를 넘어 데이터 schema/UI/AudioCapture/RelayClient/호스트/새 approval 결정이 필요하면 구현을 해당 범위에서 멈추고 부모에게 반환한다. 문서/코드 후보가 바뀌면 고정 manifest를 새로 만들고 기존 제품 PASS를 재사용하지 않는다. M0 Review+QA가 끝난 뒤에만 새 M1 Architecture 세션을 시작한다. 같은 제공자/모델 계열 독립 검토의 한계도 인계한다.

## 10. Architecture 검토 결과·실행 증거

| review-sections 항목 | 결과 / 적용 근거 |
|---|---|
| 1 범위·구조 (기본) | OK: 기존 모듈/target/도구에 집중. QA 앱 기능·공통 플랫폼 타입 없음. 두 installer만 필요한 작은 공유 검증 경계 |
| 2 데이터 흐름·상태 (기본) | OK: build input→검증→staging→link→package fail-closed. 사용자 payload/enum/transaction 변경 N/A |
| 3 시간·알림 (조건부) | N/A: Clock/알람 계산/권한·background 예약 변경 없음. 기존 회귀 유지 |
| 4 저장·삭제·동기화 (조건부) | OK/N/A: SQLCipher **binary/platform link** 변경은 검토/암호화·backup 회귀 대상. schema/event/revision/tombstone/outbox/키제거/migration 계약은 변경 없음 |
| 5 보안·플랫폼 (조건부) | CHANGE: exact Ktor dependency allow와 실제-call-zero 관문 설계. 기존 Keychain/backup/plaintext-fallback 금지 유지. 실제 backup/restore PASS를 설정 파일만으로 주장하지 않음. ORT 정확한 binary 지원은 UNKNOWN B-01 |
| 6 콘텐츠·출처 (조건부) | OK: 공공 번들 원형 복사, golden 별도, validation_only/참여자 gate 유지. 콘텐츠 검색/출력·STT/LLM 실행은 N/A. Q-02 승인과 연구 문구 차이는 Planning 기록대로 보존 |
| 7 UX·접근성 (조건부) | N/A: UI/마이크/TTS/권한 문구 변경 없음. 기존 UI 자동 회귀는 영향 확인용 |
| 8 테스트·운영 (기본) | OK: AC→native/package/unit/runtime 관문 구분, 공유 자원 직렬, fresh candidate/결과 binding. 저용량 fixture/pin 검사만; 부하 시험 N/A. B-01으로 READY gate 보류 |

실행 결과의 정본은 `input-validation.json`, `probes/native-probe.json`, `probes/*-configure/build*.log`, [dependency-evidence.md](dependency-evidence.md), `final-validation.json`이다. Planning 16/16 검사는 입력 점검이며 이 단계의 product acceptance로 합산하지 않는다. CMake/clang probe는 배포 앱/Kotlin cinterop/G1 시험과 구분한다.

실행한 Architecture 전용 검증: input integrity **6/6 exit0 skip0**; SQLCipher read-only archive/slice 검사와 Whisper source merge/두 target clang link **18/18 exit0 skip0**; 비선택 Whisper prebuilt의 minOS/CoreML 확인 및 선택 source-built 두 slice XCFramework packaging **6/6 exit0 skip0**. Whisper CMake configure/build는 두 target 각 exit0(총4명령)이며 실제 앱 테스트 건수로 세지 않는다. ORT HTTPS probe는 **exit3 BLOCKED_ENV**, 성공/skip으로 합산하지 않는다. 최종 input/output manifest 검사는 `final-validation.json`에 별도 기록한다. 제품 Gradle/Xcode app build/테스트·Simulator·Android 실행·모델 추론·마이크·packet observer는 **NOT_RUN**이다.

## 11. 남은 blocker와 다음 세션

**B-01 / BLOCKED_ENV → NEEDS_CONTEXT:** 공식 ORT GitHub repository/tag/raw URL은 현재404, `download.onnxruntime.ai`는 정상 TLS 검증에서 hostname mismatch, 확인한 CDN alias도 TLS mismatch/404다. SSL 검증을 끄거나 다른 제공자 binary를 사용하지 않았다. 공식 upstream web 검색에 남은 `Package.swift` checksum과 published podspec은 보존했지만 실제 archive/headers를 확보하지 못했다. 따라서 정확한 target slice identifier/minOS/static binary/cinterop/clang link를 확정할 수 없다.

해소 조건: 공식 endpoint 복구 또는 **동일 official archive를 가진 기존 offline 파일**을 확보하고 위 SHA256과 일치시킨 뒤, 실제 두 slice와 C API를 이 디렉터리의 probe에서 확인한다. 새로운 라이브러리/OS 승격/임의 mirror를 승인받아야 한다는 뜻은 아니다. 외부 상태 변화 없이 같은 다운로드를 무한 재시도하지 않는다. 현재 단계에서 사용자 data/distribution 결정을 추가로 요구하지 않는다.

### Attempt2의 한정 재시도와 source fallback 판단

공식 입력 **5 URL을 각1회** 확인했다. PyPI JSON과 CocoaPods spec **2개 확보**, 공식 iOS zip **TLS hostname mismatch**, 공식 `codeload.github.com/microsoft/onnxruntime/.../v1.24.2` source archive **404**, 공식 SPM1.24.2 raw manifest **404**. probe 종료 코드는 **3 BLOCKED_ENV**다. 추가 반복 요청은 하지 않았다. 지정된 dependency cache4곳을 읽기 전용으로 좁게 확인했고 기존 경로1곳/ORT 파일0이었다. home 전체·비밀 파일 검색은 없다.

공식 source build는 기술적으로 허용 가능한 대안이다. 위 공식 iOS build 문서는 x86_64 simulator와 arm64 device용 `build.sh --use_xcode --ios --apple_sysroot ... --osx_arch ... --apple_deploy_target 16.0` 경로를 제공하고 CoreML 옵션을 별도로 둔다. 그러나 현재 tagged official source 자체가404이고 PyPI1.24.2에는 **wheel만 있으며 sdist가 없다**. 신뢰 가능한 동일 release source, 필요한 dependency/submodule pins, 헤더와 산출 slice/ABI를 확인하지 못한 상태에서 source build로 B-01을 해소했다고 볼 수 없다. 공식 배포본 복구보다 작은 실용 대안이라고 증명되지 않아 비싼 전체 source build는 실행하지 않았다. 임의 fork/mirror나 다른 버전·macOS Python wheel을 iOS native binary로 대체하지 않는다.

이번 attempt2에서 제품 build/test, 모델 추론/가중치 다운로드, Whisper 재빌드, Simulator/Android 실행은 추가하지 않았다. 기존 AC 계약/실패 처리/구현 순서/시험 행렬은 유지하며 **AC-02–06/13 제품 검증 NOT_RUN, AC-04의 B-01 미해소**다. 이번 최종 input/output integrity와 attempt1 보존 검사는 최신 `final-validation.json`에 기록한다.

다음 부모는 [handoff.md](handoff.md), input/output manifests와 마지막 integrity 결과를 읽고 **같은 task/M0 Architecture attempt3**로 재개한다. B-01 미해소 상태에서 Implementation으로 넘기지 않는다. 공식 endpoint 상태 변화나 동일 archive offline 입력이 있어야 다음 재시도가 의미 있다. 현재 product AC는 모두 NOT_RUN이고 필수 제품 finding이 없다는 주장은 하지 않는다.
