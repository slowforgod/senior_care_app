# M0 dependency evidence

확인 시각: 2026-11-25 15:12 UTC 부근(한국 시각 2026-11-26). 외부 사실은 아래 공식 원문/배포 metadata 및 독립 probe로 구분한다. 검색에 보존된 문서와 현재 live endpoint 가용성을 같은 것으로 보지 않는다.

| 항목 | 공식 출처 / 결과 / 보존 증거 |
|---|---|
| ORT 지원 플랫폼 | [공식 iOS build 문서](https://onnxruntime.ai/docs/build/ios.html): device arm64와 simulator x86_64 지원. 이 일반 문구는 특정 1.24.2 archive 현물 검증이 아님 |
| ORT C 배포 | [공식 설치 문서](https://onnxruntime.ai/docs/install/#install-on-ios): C/C++은 `onnxruntime-c`. 현재 문서 확인 성공 |
| ORT 1.24.2 archive/hash | [Microsoft SPM Package.swift](https://github.com/microsoft/onnxruntime-swift-package-manager/blob/main/Package.swift) 공식 primary-source 내용이 web search에 반환됨. release URL `https://download.onnxruntime.ai/pod-archive-onnxruntime-c-1.24.2.zip`, SHA256 `f7100a992d2a8135168c8afd831e6a58b465349101982aa58b3e11d36e600b54`. ORT Extensions checksum과 구분. 현재 GitHub live open/raw/API는404라 원 파일을 내려받았다고 주장하지 않음 |
| ORT podspec | CocoaPods의 published `onnxruntime-c 1.24.2` spec 현물: `probes/ort-1.24.2-podspec.json`. iOS15.1, `onnxruntime.xcframework`, `Headers/*.h`, static_framework true, c++, weak CoreML 선언. JSON 자체는 실제 바이너리 형태 증거가 아님 |
| ORT 다운로드 probe | `python3 .../probe_ort_download.py` **exit3**, `probes/ort-download-probe.json`의 `SSLCertVerificationError` hostname mismatch. 정상 TLS 유지. 추가 official repository404 및 DNS/CDN alias TLS/404 관찰은 `probes/ort-dns-alias-probe.json`과 아래 기록. archive 미확보/실제 slice·ABI 미검증이 B-01 |
| Whisper release | [공식 v1.8.2](https://github.com/ggml-org/whisper.cpp/releases/tag/v1.8.2), official API raw `probes/whisper.cpp-release.json`. release의 `whisper-v1.8.2-xcframework.zip` bytes42,187,623 / SHA256 `3ffeec1df254d908f01ee3d87bf0aedb8fbc8f29cbf50dc8702741bb85381385`가 actual download와 일치 |
| Whisper prebuilt | ZIP Info.plist 실제 7 platform variants 중 ios-arm64와 ios-arm64_x86_64-simulator 존재. `vtool`은 두 iOS binary minos16.4, `otool -L`은 CoreML. 현재 앱 최저16.0과 spec default CoreML OFF 보존을 위해 비선택. `probes/whisper-prebuilt-slices.json`, `whisper-packaging-probe.json`에 원 도구 출력 |
| Whisper source 선택 | [공식 source tag archive](https://github.com/ggml-org/whisper.cpp/archive/refs/tags/v1.8.2.tar.gz) 실제 SHA256 `bcee25589bb8052d9e155369f6759a05729a2022d2a8085c1aa4345108523077`, bytes7,584,994. [공식 build script](https://github.com/ggml-org/whisper.cpp/blob/v1.8.2/build-xcframework.sh) 현물 `probes/whisper-v1.8.2-build-xcframework.sh`를 읽어 flag/packaging 근거 확인. source를 수정하지 않고 CMake 옵션으로16.0/Metal ON/embedded/CoreML OFF. 실제 x64/device CMake4명령 exit0, merge/link18-case probe exit0, XCFramework packaging6-case probe exit0. STT 실행 없음 |
| Whisper license | [공식 source LICENSE](https://github.com/ggml-org/whisper.cpp/blob/v1.8.2/LICENSE), 현물 `probes/whisper-v1.8.2-LICENSE`, SHA256 `e562a2ddfaf8280537795ac5ecd34e3012b6582a147ef69ba6a6a5c08c84757d` |
| SQLCipher | 기존 공식4.10.0 archive 실제 SHA256 `99a41a3d838a3365982b7e300b326917951e5bb4e8b0d0a862b4137fd5692c98`. read-only 두 target 소비 member 비교와 Info.plist/Mach-O platform 검사 모두 성공. 정본 `probes/native-probe.json`. 원본 캐시를 고치거나 setup script를 실행하지 않음 |
| Ktor 설계 근거 | [공식 dependency 문서](https://ktor.io/docs/client-dependencies.html): core와 network requests를 처리하는 engine은 별도 dependency. 최신 문서의 default-engine 예제를 M0에 적용하지 않고3.3.3 core만 선택 |
| Ktor 3.3.3 target 지원/hash | [공식 Maven metadata](https://repo.maven.apache.org/maven2/io/ktor/ktor-client-core/3.3.3/ktor-client-core-3.3.3.module), published variants의 iosX64/iosArm64 available-at와 target metadata 실제 다운로드. `probes/ktor-core-artifact-pins.json`에 URL/size/hash, `ktor-approved-closure.json`에10개 base module 및 dependency edges. 원 `.module`도 보존. Native core는 kotlin-stdlib2.2.21/coroutines1.10.2를 요구; 프로젝트2.3.10/1.10.2 조합의 실제 Gradle build는 별도 NOT_RUN |
| Python 생성 환경 | 비밀 없는 `.venv` dist-info METADATA 현물 해시를 input pin과 `probes/environment.json`에 기록: ORT1.23.2, ONNX1.23.2, tokenizers0.23.3, numpy2.4.6. 코드 import/모델 추론/재생성 없음. 과거 생성 시점의 lock을 복원했다는 주장이 아님 |

## 현재 endpoint 관찰

환경 제한 안의 첫 공개 API 조회는 DNS 실패였다. 같은 승인된 공개-source 조사 범위의 sandbox escalation 후 Whisper/Maven/CocoaPods는 성공했고 ORT repository/API/tag/raw는404였다. ORT 공식 binary URL은 TLS hostname mismatch로 실패했다. 정상 TLS의 DNS/CDN alias 확인도 mismatch/404여서 성공 archive가 없다. 인증 실패/사용량 한도/제품 RED로 분류하지 않는다. 출처가 불명확한 mirror, TLS 검증 해제, account/login/secret 변경은 하지 않았다. 검색에 보이는 제3자 장애 설명은 이번 기술 판단의 근거로 사용하지 않았다.

## 재현 범위

`probe_native.py`는 이미 생성된 이 task의 두 CMake build가 전제다. design §4.3의 flags로 각각 configure/build한 후 실행한다. 라이브러리당 정확한 source-output 목록을 merge하고 model 없는 C API 호출을 target별 clang executable로 link할 뿐 실행하지 않는다. `probe_whisper_packaging.py`는 prebuilt 비교와 source-built 두 slice wrapper 생성만 한다. 두 스크립트 모두 제품 Gradle/Xcode app output·기기를 사용하지 않는다.

성공한 probe 뒤 중복 추출물/컴파일 중간 파일은 정리했다(`whisper-source/`, `whisper-inspection/`, `whisper-build-x64/`, `whisper-build-arm64/`, 비교용 prebuilt 복사본). 원본 공식 두 archive, CMake configure/build 로그, merge한 각 target archive, link smoke executable, 완성 XCFramework, 원 도구 argv/exit/stdout/stderr JSON은 보존했다. 재현 시 `whisper-v1.8.2.tar.gz`를 동일 `probes/whisper-source/`에 다시 안전 추출하고 design §4.3의 두 CMake build를 복구한 뒤 스크립트를 실행한다. 여기 보존한 generated archive 이름의 `-x64/-arm64` suffix는 probe 구분용이고 제품 installer는 각 target 디렉터리의 `libwhisper.a`로 안정화한다.

다운로드 archive와 검증·probe 출력은 모두 Architecture output manifest에 묶인다. 이 raw source archive/fixture는 제품 candidate와 다르며 Implementation은 product files/설정/실행 결과를 별도 고정해야 한다. M0→M1 input은 M0 독립 Review/QA가 끝난 후보이고 이 Architecture 디렉터리만으로 대체하지 않는다.
