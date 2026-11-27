# HANDOFF — M5 iOS TTS

## 작업
- 수정 범위: `composeApp/src/commonMain/kotlin/carefull/qa/platform/TextToSpeech.kt`(인터페이스 새 파일), `composeApp/src/iosMain/kotlin/carefull/qa/platform/IosTextToSpeech.kt`, 해당 iosTest.
- 내용: spec §10.6 AVSpeechSynthesizer, §9 읽기 규칙(숫자·단위 읽기 등 공통 로직이 필요하면 commonMain `qa/speech/` 같은 새 경로).
- 완료 조건: 한국어 음성이 없는 경우의 경로를 포함한 단위 테스트, iosX64 빌드·테스트 통과.

## 공통 규칙
- 저장소: 이 폴더(/Users/user/Desktop/harness/carefull-m5)는 git worktree, 브랜치 `voice-qa-m5` (기준: `voice-qa-m0` ebd6d86). 원본 폴더 ~/Desktop/harness/carefull 은 M0 스레드 소유.
- 기준 문서: `docs/voice-qa-pipeline-spec.md`, `AGENTS.md`. iOS 우선, 고혈압만. 보고는 한국어.
- **빌드 설정 변경 금지**: `composeApp/build.gradle.kts`, `gradle/libs.versions.toml`, `iosApp/` Xcode 프로젝트, `scripts/gen-ios-project.rb` 는 M0 스레드가 소유한다. 필요하면 수정하지 말고 필요한 라이브러리·버전·cinterop def·이유를 M0 스레드(코디네이터 경유)로 보낸다.
- 손대지 않는 곳: `qa/rag/*`, Core ML 브리지(`qa/platform/TextEmbedder.kt`, `CoreMlTextEmbedder.kt`), `harness/02-architecture/carefull-voice-qa-m0-m1-2026-11-25/`, 다른 작업의 경로.
- 커밋은 현에게 묻고 이 브랜치에만. push·배포 금지.
- `build/third-party`(SQLCipher)와 `build/app-assets`(RAG 번들·골든·Core ML 모델, Core ML 테스트에 필요)는 원본 폴더에서 복사해 두었다.
- 검증: `./gradlew :composeApp:iosX64Test` (Intel Simulator, G1) 가 통과해야 한다. 기존 156개 테스트 회귀 금지.
- **사용량 규칙: 남은 사용량이 10% 아래로 떨어지면 새 작업을 시작하지 말고 이 HANDOFF.md의 "현재 상태"를 정확히 갱신한다**(끝난 것, 하던 것과 멈춘 지점, 바뀐 파일, 마지막 테스트 명령과 결과, 다음 단계, 미해결 질문). 갱신 전에 실행 중인 빌드·시뮬레이터를 정리한다.

## 현재 상태 (마지막 갱신: 2026-11-26)
- 구현·테스트 완료, **커밋 전**(현의 커밋 승인 대기). 빌드 설정 변경 없음(AVFAudio는 Kotlin/Native 기본 플랫폼 라이브러리).
- 새 파일
  - commonMain `qa/platform/TextToSpeech.kt`: 인터페이스(isAvailable, isSpeaking, rate 0.5~1.5 배율·기본 0.9, speak/skip/stop/close)
  - commonMain `qa/speech/SpeechQueue.kt`: 자체 문장 큐. 엔진에는 한 문장씩, skip=다음 문장, stop=큐 비움. 이전 문장의 취소 보고가 온 뒤에 다음 문장 시작(정지 직후 넣은 문장이 같이 취소되는 것 방지)
  - commonMain `qa/speech/KoreanVoiceSelection.kt`: ko-KR 중 품질 높은 음성 우선, 없으면 null(화면만)
  - commonMain `qa/speech/SpokenText.kt`: 읽기용 변환 `140/90`→`140에 90`, `30~40`→`30에서 40`, 숫자 뒤 mmHg·g·mg·kg·mL·%·kcal 등 한국어. 화면 문장은 그대로
  - commonMain `qa/speech/AnswerReadout.kt`: §9 규칙(음성 질문만 자동 읽기, 읽기 끄기, 읽기 버튼, 첫 Sourced/General 머리말 보충, 거절 시 교체)
  - iosMain `qa/platform/IosTextToSpeech.kt`: AVSpeechSynthesizer + delegate, word 경계 정지, 메인 스레드 전용
  - 테스트: commonTest `qa/speech/` 4개 + Fake, iosTest `qa/platform/IosTextToSpeechTest.kt`
- 마지막 시험: `./gradlew :composeApp:iosX64Test` BUILD SUCCESSFUL, 175건 통과(기존 156 + 새 19), 실패 0. Simulator에 ko-KR Yuna(compact) 음성이 있어 실제 음성 경로와 음성 없음 경로 모두 실행됨.
- 남은 것 / 다른 단위와의 연결
  - `SentenceSource`·`QuestionInput`은 임시로 `qa/speech/`에 둠. M3(출력 검사)의 `AnswerSegment`가 생기면 그 타입으로 맞춘다.
  - 오디오 세션 `.playback` 전환은 녹음 단위(§10.5) 몫으로 남김.
  - 실제 소리·속도 체감은 실기기에서 확인 필요(§12.2).
