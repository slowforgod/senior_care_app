# HANDOFF — M3 LLM 연동 + M3b 중계 서버

## 작업
1. **M3b 중계 서버**: 새 디렉터리 `relay/` 만. Cloudflare Worker로 spec §7.4 앱↔중계 계약, §7.5 ChatKHU 상류 변환(`POST /v1/gateway/chat/completions/`, 모델 `gpt-5.6-luna`), 요청·응답 본문 무로그, 호출 수 제한. 완료: 가짜 상류로 단위 테스트 통과. **실제 ChatKHU 호출은 §7.5 TODO(사람) 해소와 현 승인 전 금지. 배포 금지.**
2. **M3 앱 쪽**: `composeApp/src/commonMain/kotlin/carefull/qa/llm/*` (+ `qa/model/*` 필요한 것), commonTest. PromptBuilder, RelayClient(Ktor), SegmentParser(§7.1a NDJSON 한 줄 한 문장), OutputChecker(§8, 위치는 spec §10.1 `rules/`에 있으나 M2와 겹치지 않게 `qa/llm/` 또는 합의된 경로), 가짜 중계 서버. spec §7.1~7.4, §8, §9. `qa-rules/system-prompt.ko.txt` 초안. RAG 결과는 인터페이스로만 받고 테스트는 가짜 검색 결과로. 완료: T-OUT-1~4, T-LLM-1.
- **Ktor 의존성은 아직 없다.** 필요한 Ktor 모듈·버전(엔진: iOS Darwin, Android OkHttp/Android, 테스트 MockEngine)을 M0 스레드로 보내고, 추가될 때까지는 HTTP 경계를 인터페이스로 분리해 먼저 진행한다.
- 주의: 기존 앱에는 "네트워크 코드 없음" 검사(AC-05, `scripts/check-network-capability.sh`)가 있다. 네트워크 추가가 이 검사와 충돌하면 고치지 말고 HANDOFF·보고에 기록한다(정책 결정은 현).
- M2(텍스트 규칙)와 병렬이다. M2의 규칙이 필요하면 인터페이스로 받는다.

## 공통 규칙
- 저장소: 이 폴더(/Users/user/Desktop/harness/carefull-m3)는 git worktree, 브랜치 `voice-qa-m3` (기준: `voice-qa-m0` ebd6d86). 원본 폴더 ~/Desktop/harness/carefull 은 M0 스레드 소유.
- 기준 문서: `docs/voice-qa-pipeline-spec.md`, `AGENTS.md`. iOS 우선, 고혈압만. 보고는 한국어.
- **빌드 설정 변경 금지**: `composeApp/build.gradle.kts`, `gradle/libs.versions.toml`, `iosApp/` Xcode 프로젝트, `scripts/gen-ios-project.rb` 는 M0 스레드가 소유한다. 필요하면 수정하지 말고 필요한 라이브러리·버전·cinterop def·이유를 M0 스레드(코디네이터 경유)로 보낸다.
- 손대지 않는 곳: `qa/rag/*`, Core ML 브리지(`qa/platform/TextEmbedder.kt`, `CoreMlTextEmbedder.kt`), `harness/02-architecture/carefull-voice-qa-m0-m1-2026-11-25/`, 다른 작업의 경로.
- 커밋은 현에게 묻고 이 브랜치에만. push·배포 금지.
- `build/third-party`(SQLCipher)와 `build/app-assets`(RAG 번들·골든·Core ML 모델, Core ML 테스트에 필요)는 원본 폴더에서 복사해 두었다.
- 검증: `./gradlew :composeApp:iosX64Test` (Intel Simulator, G1) 가 통과해야 한다. 기존 156개 테스트 회귀 금지.
- **사용량 규칙: 남은 사용량이 10% 아래로 떨어지면 새 작업을 시작하지 말고 이 HANDOFF.md의 "현재 상태"를 정확히 갱신한다**(끝난 것, 하던 것과 멈춘 지점, 바뀐 파일, 마지막 테스트 명령과 결과, 다음 단계, 미해결 질문). 갱신 전에 실행 중인 빌드·시뮬레이터를 정리한다.

## 현재 상태 (마지막 갱신: 2026-11-27 12시 30분 KST, 실제 ChatKHU 반복 확인 통과)
- **끝난 것**
  - M3b `relay/`: `src/contract.ts`(§7.4 요청 검증, 추가 키 거부), `src/upstream.ts`(ChatKHU 본문 조립·SSE 변환·상태 매핑), `src/worker.ts`(인증 sha256 비교·호출 수 제한·30초 상류 제한·로그 1줄), `src/index.ts`, `wrangler.toml`(키 없음, 배포 안 함), `README.md`. `npm test` 17/17, `npm run typecheck` 통과. 실제 ChatKHU 호출·배포 없음.
  - M3 앱 `composeApp/src/commonMain/kotlin/carefull/qa/`: `model/RetrievedChunk.kt`, `model/AnswerSegment.kt`(spec §6 + `FixedKind`), `llm/PromptBuilder.kt`(§7.3, `Deidentifier` 포트 — M2가 구현), `llm/SystemPrompt.kt`, `llm/RelayClient.kt`(`RelayTransport` 인터페이스, SSE, 첫 delta 8초·전체 30초), `llm/SegmentParser.kt`(§7.1a), `llm/OutputChecker.kt`(§8, `AnswerTextRules` 포트 + 기본 규칙), `llm/LlmAnswerer.kt`(S11~S12 묶음, fail-closed).
  - `composeApp/src/commonMain/resources/qa-rules/system-prompt.ko.txt`: spec §7.2 초안 그대로. `iosTest/.../SystemPromptFileTest`가 Kotlin 사본과 같은지 확인.
  - 테스트: commonTest `qa/llm/*` (FakeRelayServer, T-OUT-1~4, T-LLM-1 포함) 41개 + iosTest 1개.
- **마지막 검증**: 아래 Ktor 항목 참고(201개 통과). `cd relay && npm test && npm run typecheck` → 17 통과, tsc 0.
- **Ktor (2026-11-26 갱신)**: M0 커밋 a4afdf8(Ktor 3.4.3 + 네트워크 허용 목록 검사)을 `git merge --ff-only voice-qa-m0`로 이 브랜치에 가져왔다(HANDOFF.md는 M0 내용 위에 M3 내용으로 덮어 둠). 2026-11-27 현 승인으로 커밋 de5b1b6. 추가한 파일: `commonMain/.../qa/llm/KtorRelayTransport.kt`(`KtorRelayTransport`, `relayHttpClient(engine)` 리다이렉트 끔, `expect relayHttpEngine()`), `iosMain/.../qa/llm/RelayHttpClient.ios.kt`(Darwin), `androidMain/.../qa/llm/RelayHttpClient.android.kt`(OkHttp), `commonTest/.../qa/llm/KtorRelayTransportTest.kt`(MockEngine 3개). MockEngine 테스트가 실제 버그를 잡음: Ktor `execute{}` 블록은 엔진 디스패처에서 돌아 `flow{}`의 emit이 flow invariant를 깨뜨림 → `channelFlow`/`send`로 고침. **검증(2026-11-26)**: `./gradlew :composeApp:iosX64Test` BUILD SUCCESSFUL, 201개(기존 156 + M3 45) 실패 0. 네트워크 허용 목록 검사의 정적 부분(소스 패턴 24건 모두 `carefull/qa/llm/` 안, main 소스에 URL 문자열 없음) 수동 확인 통과. **추가 검증(2026-11-27)**: `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:compileDebugKotlinAndroid` 통과, `scripts/check-network-capability.sh sources` 통과(exit 0, 네트워크 심볼 24건 모두 qa/llm, 승인 호스트 아직 없음, Android 클래스패스는 Ktor/OkHttp만).
- **네트워크 검사**: M0가 허용 목록 방식(Ktor는 `carefull/qa/llm/`에서만, 호스트 1개)으로 바꿨다. M3 commonMain에는 URL 문자열이 없다(중계 주소는 `RelayConfig`로 주입).
- **실제 ChatKHU 호출 1건 (2026-11-27, 현 승인 "진행해")**: wrangler 4.168.0을 relay devDependency로 추가, `.env` 키를 `relay/.dev.vars`로 넘겨 `wrangler dev --local`로 이 Mac에서만 실행(배포 없음), 합성 질문 1건. 결과: 200, 첫 바이트 0.18초·전체 1.6초, `reasoning_effort: low` 허용, 중계 로그는 LogEntry 1줄뿐, `credits`는 null(트레일러 필드 위치 미확인). **모델이 `"id"`(문자열)를 쓰고 한 줄에 두 문장, "~입니다" 말투** → 앱 파서가 거부해 실제로는 차단 답이 됐을 것. 대응: `system-prompt.ko.txt`(+`SystemPrompt.kt`, VERSION draft-2026-11-27)에 형식 예시·한 줄 한 문장·"~해요" 말투 추가, 회귀 테스트 추가. 바뀐 프롬프트는 실제 모델로 다시 돌려 보지 않았다(추가 호출은 현 승인 필요). 호출 뒤 `.dev.vars`와 임시 토큰 삭제, wrangler 종료. iosX64Test 202개 통과. 자세한 기록 `relay/README.md`.
- **실제 모델 반복 확인 (2026-11-27, 현: "안전 기준을 통과할 때까지, 실패·수정 내역은 스레드에 기록")**: `relay/eval/real_eval.py`·`cases.json`(질문 6종, 실제 KDCA 청크 수동 선택), 기록 `relay/eval/recorded-2026-11-27/`, 앱 검사기로 재생하는 `iosTest/.../RealAnswerReplayTest.kt`. r2에서 거절 줄만 있고 end 없음 → 지시 3번에 거절 두 줄 예시 + `SegmentParser.finish()`가 끝의 완성된 refuse 줄을 거절로 인정. 최종 r4~r6 18/18 통과. 실제 호출은 오늘 30건(+429 1건), 어제 1건. 검증: iosX64Test 204개 통과, relay npm test 17개 통과. `.dev.vars`·임시 토큰 삭제, wrangler 종료. 잔여 위험: 기계 검사로는 sourced 문장에 자료 밖 조언이 섞이는 것을 못 잡음(README 표 참고).
- **M2와 겹칠 수 있는 곳**: `qa/model/*`(spec §6 그대로 작성), 출력 쪽 표현·용량 규칙(`DefaultAnswerTextRules`, M2 JSON 규칙으로 교체 가능), S9 `Deidentifier` 인터페이스(M2가 구현). 합칠 때 이름 맞추기.
- **spec과 다르게 정한 것(검토 필요)**
  - §8-5: §5.3 질문용 패턴 `(약|복용).*(끊|줄|늘|안 먹|건너)`을 답변에 그대로 쓰면 "약은 임의로 끊지 마세요" 같은 안전 문장도 막혀서, 답변용으로 좁힌 패턴(`반 알`, `1정씩 드세요`, `끊으셔도`, `안 드셔도` 등)을 썼다.
  - `end`만 있고 문장이 없는 답 → 차단(`ANSWER_BLOCKED`). `end` 없이 끝난 답 → 앞 문장 유지 + `ANSWER_INCOMPLETE`. 중계·네트워크 오류·시간 초과 → `UNAVAILABLE`.
  - 수치 대조는 숫자(아라비아 숫자)만 본다. "백사십" 같은 한글 수사는 검사하지 못한다. `general`로 강등된 문장의 숫자는 검사하지 않는다(spec대로).
  - 중계 서버: 중계 자체 오류(401/429/400/503)는 HTTP 상태 + JSON, 상류 오류는 200 SSE 안의 error 이벤트로 준다.
- **안 한 것 / 다음 단계**: §9 출처 머리말 자동 보충(S13, M6), Ktor 전송의 빌드·테스트 확인, 실제 ChatKHU 호출 1건(§7.5 TODO + 현 승인), wrangler 설치·배포, AGENTS.md 파이프라인의 별도 Code Review·QA agent 검토(이 작업은 한 Claude 스레드에서 구현만 함).
- **미해결 질문**: 배포 여부(현), spec §7.2 프롬프트 변경 반영 여부(현 검토), credits 필드 위치(ChatKHU 문서 확인 필요).
