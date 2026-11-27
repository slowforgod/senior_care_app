# HANDOFF-M4 — M4 iOS 녹음·STT (이 worktree의 M4 기록. HANDOFF.md는 M0 기록)

## 작업
- 수정 범위: `composeApp/src/commonMain/kotlin/carefull/qa/platform/` 의 `AudioCapture`, `SpeechToText` 인터페이스(새 파일만), `composeApp/src/iosMain/kotlin/carefull/qa/platform/IosAudioCapture.kt`, `WhisperSpeechToText.kt`, 해당 iosTest, whisper.cpp 설치 스크립트(`scripts/` 새 파일).
- 내용: spec §10.5 AVAudioEngine 녹음(원음 파일을 만들지 않음, 메모리 버퍼만), §10.4 whisper.cpp(모델 small-q5_1 확정, 소스·모델 해시 고정).
- 완료 조건: 원음 파일이 만들어지지 않음을 보이는 테스트, 모델·해시 기록.
- 참고 자료: Codex가 만든 whisper 패키징 probe가 `harness/02-architecture/carefull-voice-qa-m0-m1-2026-11-25/probe_whisper_packaging.py`, `probes/`에 있다(읽기만).
- **whisper.cpp cinterop·링크 설정은 build.gradle.kts / Xcode 변경이 필요하다.** 직접 고치지 말고 def 파일 초안(`src/nativeInterop/cinterop/whisper.def` 새 파일은 작성 가능)과 필요한 gradle/Xcode 변경 내용을 M0 스레드로 보낸다. 그 전까지는 whisper 호출을 인터페이스 뒤로 두고 녹음 쪽과 테스트를 먼저 진행한다.

## 공통 규칙
- 저장소: 이 폴더(/Users/user/Desktop/harness/carefull-m4)는 git worktree, 브랜치 `voice-qa-m4` (기준: `voice-qa-m0` ebd6d86). 원본 폴더 ~/Desktop/harness/carefull 은 M0 스레드 소유.
- 기준 문서: `docs/voice-qa-pipeline-spec.md`, `AGENTS.md`. iOS 우선, 고혈압만. 보고는 한국어.
- **빌드 설정 변경 금지**: `composeApp/build.gradle.kts`, `gradle/libs.versions.toml`, `iosApp/` Xcode 프로젝트, `scripts/gen-ios-project.rb` 는 M0 스레드가 소유한다. 필요하면 수정하지 말고 필요한 라이브러리·버전·cinterop def·이유를 M0 스레드(코디네이터 경유)로 보낸다.
- 손대지 않는 곳: `qa/rag/*`, Core ML 브리지(`qa/platform/TextEmbedder.kt`, `CoreMlTextEmbedder.kt`), `harness/02-architecture/carefull-voice-qa-m0-m1-2026-11-25/`, 다른 작업의 경로.
- 커밋은 현에게 묻고 이 브랜치에만. push·배포 금지.
- `build/third-party`(SQLCipher)와 `build/app-assets`(RAG 번들·골든·Core ML 모델, Core ML 테스트에 필요)는 원본 폴더에서 복사해 두었다.
- 검증: `./gradlew :composeApp:iosX64Test` (Intel Simulator, G1) 가 통과해야 한다. 기존 156개 테스트 회귀 금지.
- **사용량 규칙: 남은 사용량이 10% 아래로 떨어지면 새 작업을 시작하지 말고 이 HANDOFF-M4.md의 "현재 상태"를 정확히 갱신한다**(끝난 것, 하던 것과 멈춘 지점, 바뀐 파일, 마지막 테스트 명령과 결과, 다음 단계, 미해결 질문). 갱신 전에 실행 중인 빌드·시뮬레이터를 정리한다.

## 현재 상태 (마지막 갱신: 2026-11-26 19:20 KST)

- **갱신**: M0 커밋 a4afdf8(whisper 빌드 설정 포함)을 이 브랜치에 fast-forward 병합, `ruby scripts/gen-ios-project.rb $PWD`로 Xcode 프로젝트 재생성(iosApp 2파일 수정됨, 미커밋). whisper 연결 상태로 `./gradlew :composeApp:iosX64Test` → BUILD SUCCESSFUL 6분, **171 tests / 0 fail / 0 skip** (WhisperSpeechToTextTest 2개 포함). 아래 1번·2번 단계 완료. M4 기록은 HANDOFF-M4.md로 분리, HANDOFF.md는 M0 버전 그대로(코디네이터 결정).

### 끝난 것
- commonMain `qa/platform/`: `AudioCapture.kt`(인터페이스 + `PcmBuffer`, wipe 시 0으로 덮고 해제), `PcmAccumulator.kt`(16 kHz 메모리 버퍼 최대 30초, 100 ms 창 RMS 0.01, 말소리 뒤 1.2초 무음 자동 종료), `SpeechToText.kt`(인터페이스, `Transcript`, `transcribeAndWipe` = 성공·실패·취소 모두 버퍼 wipe, 고정 설정 ko/초기 프롬프트/모델 경로).
- iosMain `IosAudioCapture.kt`: AVAudioEngine 탭 → `Pcm16kConverter`(AVAudioConverter, 중간 버퍼 매번 0) → 메모리. 파일 API 사용 없음. 세션 playAndRecord/measurement → 끝나면 playback.
- `scripts/setup-whisper-ios.sh`: whisper.cpp v1.8.2 소스(sha256 bcee2558…3077) 매번 새로 빌드, 두 슬라이스(ios-arm64, ios-x86_64-simulator) 정적 libwhisper.a xcframework, minos 16.0·플랫폼 검사, Metal ON(embedded)/Core ML OFF. 모델 `ggml-small-q5_1.bin` HF ggerganov/whisper.cpp 커밋 5359861c739e955e79d9a303bcbc70fb988958b1, sha256 ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb, 190,085,487 bytes → `build/app-assets/whisper/` + manifest.json. 실행 완료(exit 0).
- `scripts/make-whisper-fixture.sh`: macOS Yuna 합성 음성 질문 1개 → `build/test-fixtures/whisper/question.f32` (사람 녹음 아님).
- `composeApp/src/nativeInterop/cinterop/whisper.def` 초안.
- `composeApp/src/iosWhisper/kotlin/.../WhisperSpeechToText.kt` (cinterop 사용, Mutex로 1건씩, Dispatchers.IO, 샘플 pin 후 무복사 전달). **gradle 소스셋 밖**이라 M0가 cinterop을 연결하기 전엔 컴파일되지 않음. 테스트 초안 `src/iosWhisperTest/.../WhisperSpeechToTextTest.kt`도 같은 상태.
- 테스트: commonTest `PcmAccumulatorTest` 9개, iosTest `IosAudioCaptureTest` 4개(48k 모노/44.1k 스테레오 변환, 무음 종료, take 뒤 push 무시, **녹음→STT→wipe 동안 홈·tmp에 새 파일 0개**).

### 검증
- `./gradlew :composeApp:iosX64Test` → BUILD SUCCESSFUL, 169 tests, 0 fail, 0 skip (기존 156 + 신규 13).
- gradle 밖 수동 검증(스크래치, 저장소 미변경): konan `cinterop -target ios_x64` + `kotlinc-native`로 WhisperSpeechToText 컴파일·링크(`-L<sim slice> -lwhisper -framework Foundation -framework Metal -framework Accelerate -lc++`) 후 iPhone 17e Simulator(iOS 26.5)에서 실행: 합성 질문 "혈압약은 아침에 먹어야 하나요? 저녁에 먹어야 하나요?" 정확히 인식, avgLogProb -0.070, 로드 1.2 s, 디코드 94.8 s(Intel Simulator CPU), 모델 없음/손상/0.3초 미만/close 후 호출 모두 SpeechToTextException, 버퍼 wipe 확인. `WhisperSpeechToTextTest.kt`는 아직 컴파일 미확인.

### 남은 것 / 다음 단계
1. M0 스레드가 gradle·Xcode 변경 반영(코디네이터 경유 요청 보냄): whisper cinterop 두 target, iosMain/iosTest에 `src/iosWhisper/kotlin`, `src/iosWhisperTest/kotlin` srcDir 추가, test·앱 링크 옵션, setup 태스크, Info.plist NSMicrophoneUsageDescription, 앱 번들에 `whisper/ggml-small-q5_1.bin` 복사, third-party notices.
2. 반영 후 iosX64Test 재실행해 WhisperSpeechToTextTest 통과 확인(디코드 약 95초).
3. 실기기(M7): 실제 마이크 녹음·무음 임계값 조정, iPhone 지연(Metal) 측정, 패킷 캡처. 현 녹음 30개 CER은 `TODO(사람)`.
4. 커밋: 아직 안 함, 현 승인 대기.

### 미해결 질문
- 없음(커밋 여부만 현 확인 필요).
