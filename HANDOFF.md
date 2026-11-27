# HANDOFF — M0 (원본 폴더, 브랜치 voice-qa-m0)

## 작업
- M0 선행 검증과 빌드 기반. 이후 M1(RAG 이식). 빌드 설정(`composeApp/build.gradle.kts`, `gradle/libs.versions.toml`, `iosApp/`, `scripts/gen-ios-project.rb`) 소유. 병렬 작업 worktree: ~/Desktop/harness/carefull-m2(텍스트 규칙), -m3(LLM 연동+중계 서버), -m4(녹음·STT), -m5(TTS). 각 폴더의 HANDOFF.md 참조.
- **사용량 규칙: 남은 사용량이 10% 아래로 떨어지면 새 작업을 시작하지 말고 이 파일의 "현재 상태"를 정확히 갱신한다.**

## 현재 상태 (2026-11-26)
- 끝남: M0 선행 검증. fp32 기준 재생성(정답률 93/107), iOS 모델 e5-emb16(사전 표 fp16, 278MB), Simulator 1+4 기준 138/138. 근거 `harness/02-architecture/carefull-voice-qa-m0-m1-2026-11-25/attempt5/CLAUDE-RESUME-RESULT.md`, `attempt6-fp16/RESULT.md`.
- 끝남: M0 빌드 기반 일부. TextEmbedder + CoreMlTextEmbedder + iosX64 골든 테스트, iosArm64 대상, SQLCipher 기기 슬라이스, Xcode 모델 리소스·arm64. iosX64Test 156/156, XCTest 23/23. 커밋 ebd6d86.
- 끝남(a4afdf8): Ktor 3.4.3 의존성(core/darwin/okhttp/mock), 네트워크 검사 허용 목록 방식(scripts/check-network-capability.sh sources·ios-symbols, 테스트 추가), whisper.cpp 빌드 설정(M4 파일이 있을 때만 켜짐: build.gradle.kts, gen-ios-project.rb), third-party-notices 갱신. iosX64Test 156/156, arm64 링크, Android 컴파일 통과. whisper 켜진 상태의 빌드는 M4 브랜치에서 확인 필요.
- 남음(M0): 최종 .app의 컴파일된 모델 무결성 manifest·누락 시 질의응답 끔, Android INTERNET 권한(Android 단계), 실기기 서명(현 Apple Developer 팀 필요). 디스크 여유 101GB(2026-11-27).
- 끝남(미커밋, 2026-11-27) M1 RAG: `composeApp/src/commonMain/kotlin/carefull/qa/rag/`(UnigramTokenizer·Bm25·RagBundle·Retriever), iosMain `IosRagBundle`(앱 rag/ 폴더), Xcode 'Copy RAG bundle' 단계(model.onnx 제외 6파일). qa/model/RetrievedChunk.kt는 M3와 같은 내용, qa/rules/Nfc*.kt는 M2와 같은 내용으로 복사(병합 시 add/add 동일). 골든 테스트는 저장소 파일을 읽어서 commonTest 대신 iosTest `RagGoldenTest`(T-RAG-1~5, 7건): 토큰 146/146, BM25·범위·RRF 138/138, Core ML 검색 138/138(최소 코사인 0.99999999998, e5 엄격 순서 138/138), 추가 토크나이저 348/348(`scripts/make-tokenizer-extra-fixture.py`, .venv 필요, 없으면 NOT_RUN). iosX64Test 167/167, Android 컴파일·arm64 링크·시뮬레이터 앱 빌드 통과. 시뮬레이터 Debug .app 348MB(e5 265MB, rag 18MB, whisper 미포함). 번들 로드(해시+JSON) 시뮬레이터 약 7초: 백그라운드 1회 로드 필요, 실기기 측정 전.
- 다음: M2~M6 병합(현 커밋 승인 대기; M6는 carefull-m6/HANDOFF-M6.md: QaPorts 어댑터, App.kt 진입, QaHistoryViewModel.startRetention(), DB 스키마 v2, M2 FixedNotice↔M3 FixedKind 불일치) → QaPipeline 연결(S3~S14). Core ML 컴파일 산출물 무결성 manifest는 남음.
- 다음: M1 RAG 이식(qa/rag/*, Kotlin 토크나이저·BM25·범위·RRF, T-RAG-1~5).
- 미커밋: 이미 추적 중이던 product/, research/*.md, reviews/, superpowers/, testing/ 변경(현 결정 대기).
