# 실제 실행 명령·분류

모든 경로는 repository root 기준. `A=harness/02-architecture/carefull-voice-qa-m0-m1-2026-11-25/attempt3`. 변수는 설명을 줄이기 위한 표기이며 실제 호출은 각 tool 기록의 명시 경로다. 로그/JSON이 결과 정본이며 이 목록 자체가 실행 성공 증거는 아니다.

| 실제 호출 | 결과 파일 / 의미 |
|---|---|
| `uname -m; sw_vers; xcodebuild -version` | x86_64, macOS26.6.2/25G83, Xcode26.5/17F42. 실제 host 환경 |
| `pgrep -fl 'xcodebuild\|xctest\|gradle\|CoreSimulator\|coreml'` | processes.log. sandbox 거부 뒤 권한 있는 읽기 재시도 성공, 사용자 프로세스 종료 없음 |
| `xcrun simctl list devices -j; xcrun simctl list runtimes -j` | simulator-inventory.json/runtimes.json. 기존 기기는 전부 Shutdown, 기존 runtime18.5 지원 x86_64/arm64 |
| `conversion-venv/bin/python -m pip install --report ... coremltools==9.0 onnx==1.23.2 onnxruntime==1.23.2 numpy==1.26.4` | pip-install/pip-isolation logs/reports. initial network sandbox DNS 실패, 승인된 escalation 후 성공. system-site-packages 격리 보완. 제품 .venv 변경 없음 |
| `.venv/bin/python` ONNX graph/input/hash inspection | input-inspection.json. Planning72 drift0, source/int8 실제 연산·shape 고정 |
| Python `urllib.request.urlopen` public HF API/PyPI metadata | official-provenance.json, hf-model-metadata.json, coremltools-metadata.json. source weights 다운로드 없음 |
| `.venv/bin/python` source+scale/zero-point quantized initializer comparison | weight-source-relationship.json. 75/75 quantized initializer exact, nonquant mismatch0 |
| `conversion-venv/bin/python -u $A/convert_exact_graph.py` | conversion.1/.2 실패 exit1: 재사용 TensorSpec 객체의 잘못된 이름 alias(TEST_DEFECT), source graph 문제 아님. 수정 후 conversion.3 exit0, 1226 nonconstant nodes/284 constants |
| `xcrun coremlcompiler compile $A/e5-exact-graph.mlpackage $A/CoreMLProbe.app --platform iOS --deployment-target 16.0` | coreml-compile.log, exit0. compiled asset만, 제품 빌드 아님 |
| `xcrun swiftc -parse-as-library -sdk <iPhoneSimulator26.5.sdk> -target x86_64-apple-ios16.0-simulator -module-cache-path $A/swift-module-cache -framework UIKit -framework CoreML $A/Probe.swift -o $A/CoreMLProbe.app/CoreMLProbe` | swift-simulator-exit.json/link.log. 첫 parse-as-library 누락 v1은 TEST_DEFECT exit1, 수정 exit0 |
| `xcrun swiftc -parse-as-library -sdk <iPhoneOS26.5.sdk> -target arm64-apple-ios16.0 -module-cache-path $A/swift-device-module-cache -framework UIKit -framework CoreML $A/Probe.swift -o $A/CoreMLProbe-arm64` | swift-device-exit.json/link.log. 동일 v1 실패 보존, 수정 exit0. arm64 설치·추론 아님 |
| `xcrun vtool -show-build <two binaries>; otool -L <simulator binary>` | native-binary-inspection.log. 실제 IOSSIMULATOR x86_64/IOS arm64, minOS16.0/SDK26.5와 시스템 CoreML linkage 확인 |
| `codesign --force --sign - $A/CoreMLProbe.app` | codesign-probe.log exit0. probe simulator ad-hoc 서명만, 사용자 계정/기기 서명 변경 없음 |
| `.venv/bin/python $A/compare_vectors.py --baseline --output $A/baseline-comparison.json` | baseline-comparison.log/json, exit0. 같은 int8 ONNX+golden IDs CPU 재추론138/138, skip0, max e5/RRF error0 |
| `xcrun simctl --set <A/simulator-devices> create Carefull-CoreML-attempt3 com.apple.CoreSimulator.SimDeviceType.iPhone-16e com.apple.CoreSimulator.SimRuntime.iOS-18-5` | simulator-create.log/probe-device-id.txt. 첫 set directory 미생성 exit1 보존, 생성 후 exit0. UDID9E85D8D4-D3D5-4144-A866-968906E9B3EC |
| `xcrun simctl --set <A/simulator-devices> boot <UDID>; ... bootstatus <UDID> -b` | simulator-boot.log/exit.json exit0. 기존 device set/기기 건드리지 않음 |
| `xcrun simctl --set <A/simulator-devices> install <UDID> <A/CoreMLProbe.app>` | simulator-install.log/exit.json |
| `xcrun simctl --set <A/simulator-devices> launch --console <UDID> org.carefull.architecture.coreml.attempt3` | simulator-launch.log. 완료 marker 이후 이 실행자가 시작한 probe만 종료하고 자기 기기만 shutdown/delete |
| `.venv/bin/python $A/compare_vectors.py --vectors $A/simulator-results.json --output $A/coreml-comparison.json` | coreml-comparison.log/json. 실제 Intel iOS CoreML CPU 138 numerical/ranking 비교. 판정은 이 결과에 따름 |

선행 probe는 제품 Gradle native 시험·G1·Android·observer·최종 제품 패키지·M1 T-RAG의 PASS가 아니다. tool success/exit0와 수치 전수 성공을 분리한다. 성능은 load/각 질의 시간을 수집하지만 ≤100ms를 정확도 면제로 쓰지 않는다. actual hardware install/inference는 NOT_RUN.

추가 실제 진단:

- `sample 82772 2 1 -file $A/probe-sample.txt`: exit0, 이 실행자가 시작한 앱의 CoreML prediction stack 확인. 전체 사용자 프로세스 목록/데이터 조사 없음.
- `xcrun simctl ... spawn <UDID> uname -m`: iOS runtime에 uname CLI가 없어 ENOENT. 이 원문은 tool transcript에 남아 있으며 `simulator-arch.log`는 후속 성공 결과로 갱신했다. 이를 simulator 불가로 판정하지 않았다. `arch_probe.c`를 x86_64 iOS Simulator target으로 compile한 뒤 `simctl ... spawn <UDID> <absolute arch-probe>`로 uname syscall 실행: exit0, x86_64. 결과 로그가 실제 실행 architecture 근거다.
- `.venv/bin/python $A/diagnose_integer_lowering.py`: exit0, integer-lowering-diagnostic.json 5case/skip0. MatMulInteger72만 float 연산으로 바꾼 별도 diagnostic ONNX를 쓰며 원본/골든 변경 없음.
- 단일 MatMulInteger kernel script(도구 transcript의 Python): actual first-query-layer weights, RNG seed314159, input[1,4,384] U8, ORT1.23.2 CPU와 int32 dot 및 pair-saturation 비교, integer-kernel-diagnostic.json. output1536 중 순수 int32 dot323 mismatch/max28065, pair int16 saturation mismatch0. 근거의 범위는 이 1개 matrix case다.
- `python3 $A/release_resources.py`: exit0, resource-release.json에 실제 terminate/shutdown/delete 명령/각 exit0·pgrep 결과1(no match) 보존. launch --console 프로세스도 exit0으로 종료했다.

첫 freeze_validate 실행은 exit1/12 of14였다. validator가 허용된 Architecture root4개 산출물 갱신을 입력 drift로 취급하고 자기 manifest를 포함한 TEST_DEFECT다. initial candidate/validation을 보존한 뒤 68 unchanged inputs+4 immutable prior snapshots를 검사하고 자기/derived manifest를 제외하도록 수정했다. 제품 기준이나 수치 판정은 바꾸지 않았다.
- 재현용 `diagnose_integer_lowering.py`가 보존된 simulator-results.json을 우선 읽도록 수정하고 같은5건을 재실행 exit0/skip0. `diagnose_integer_kernel.py`도 실행 exit0, 1536 outputs의323 math differences/saturation mismatch0을 재현했다. 수치 기준 변경 없음.
