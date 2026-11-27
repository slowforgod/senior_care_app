# HANDOFF — M2 텍스트 규칙

## 작업
- 수정 범위: `composeApp/src/commonMain/kotlin/carefull/qa/rules/*`, `composeApp/src/commonTest/kotlin/carefull/qa/rules/*`, `qa-rules/*.json` (위치는 spec §5·§6 기준).
- 내용: spec §5 — S4 정규화, S5 응급 표현, S6 거절 검사 중 기기 쪽 2개, S7 범위 검사, S9 비식별(질병명은 유지, 이름·전화번호 등 식별자 제거·치환, 등록한 질환 선택값은 보내지 않음). §6 데이터 형식.
- 완료 조건: spec §12.1 T-RULE-1~4 단위 테스트 통과(commonTest, iosX64). 거절 테스트 세트는 초안으로 두고 현 검토를 받는다.
- M3(LLM 연동)가 이 결과를 쓴다. 공개 인터페이스를 바꾸면 HANDOFF에 기록한다.

## 공통 규칙
- 저장소: 이 폴더(/Users/user/Desktop/harness/carefull-m2)는 git worktree, 브랜치 `voice-qa-m2` (기준: `voice-qa-m0` ebd6d86). 원본 폴더 ~/Desktop/harness/carefull 은 M0 스레드 소유.
- 기준 문서: `docs/voice-qa-pipeline-spec.md`, `AGENTS.md`. iOS 우선, 고혈압만. 보고는 한국어.
- **빌드 설정 변경 금지**: `composeApp/build.gradle.kts`, `gradle/libs.versions.toml`, `iosApp/` Xcode 프로젝트, `scripts/gen-ios-project.rb` 는 M0 스레드가 소유한다. 필요하면 수정하지 말고 필요한 라이브러리·버전·cinterop def·이유를 M0 스레드(코디네이터 경유)로 보낸다.
- 손대지 않는 곳: `qa/rag/*`, Core ML 브리지(`qa/platform/TextEmbedder.kt`, `CoreMlTextEmbedder.kt`), `harness/02-architecture/carefull-voice-qa-m0-m1-2026-11-25/`, 다른 작업의 경로.
- 커밋은 현에게 묻고 이 브랜치에만. push·배포 금지.
- `build/third-party`(SQLCipher)와 `build/app-assets`(RAG 번들·골든·Core ML 모델, Core ML 테스트에 필요)는 원본 폴더에서 복사해 두었다.
- 검증: `./gradlew :composeApp:iosX64Test` (Intel Simulator, G1) 가 통과해야 한다. 기존 156개 테스트 회귀 금지.
- **사용량 규칙: 남은 사용량이 10% 아래로 떨어지면 새 작업을 시작하지 말고 이 HANDOFF.md의 "현재 상태"를 정확히 갱신한다**(끝난 것, 하던 것과 멈춘 지점, 바뀐 파일, 마지막 테스트 명령과 결과, 다음 단계, 미해결 질문). 갱신 전에 실행 중인 빌드·시뮬레이터를 정리한다.

## 현재 상태 (마지막 갱신: 2026-11-27, Claude 스레드 "M2 텍스트 규칙")
- 2026-11-27 추가(현 지시 "150에 95면 고혈압 가능성을 알리고 병원 진단을 권하라"): 거절 유형이 diagnosis이고 질문에 혈압 두 수치(예 "150에 95", "135/85")가 있으면 질병관리청 기준과 비교한 고정 안내를 보낸다. 140 이상 또는 90 이상 → `diagnosis_bp_hypertension`(고혈압에 해당하는 수치, 한 번으로 진단하지 않음, 여러 번 재고 병원 진단, 급한 증상은 119), 120 미만이고 80 미만 → `diagnosis_bp_normal`, 그 사이 → `diagnosis_bp_between`. 범위 밖(수축기 90~250, 이완기 50~150 밖, 저혈압 포함)이나 단일 수치는 일반 `diagnosis` 문구. 일반 문구도 덜 딱딱하게 고침. 근거 청크는 refusal-messages.json `sources`(kdca:6765#2, 5303#2, 6765#9, 6765#13). 여전히 외부 호출 없음. 코드: `BloodPressureRules`(QaRules.kt), `GateResult.Refused.reading`, `QaRules.message(notice, reading)`, 테스트 `BloodPressureNoticeTest`. iosX64Test 190/190.
  - **기준 문서 충돌, 현 확인 필요**: MVP §6.6 "이 앱은 위험한 수치를 찾아내지 않습니다", §6.7 "진단은 답변 범위에서 제외", spec §5.3 diagnosis 고정 안내와 다르다. spec·MVP 문구 갱신은 이 스레드 범위 밖이라 반영하지 않았다. 수치가 매우 높을 때(예 180 이상) 따로 급히 병원에 가라고 안내할지도 결정 필요(번들 자료에 그 기준 문장이 없어 넣지 않음).
- 끝남(구현, 미커밋): S4 정규화, S5 응급 표현, S6 거절 검사(결정적 패턴 + 최근접 이웃 분류기 로직 + 300 ms·오류 시 check_failed), S7 범위 검사, S9 비식별, 단계 묶음 `TextRuleGate`.
- 검증(11-26 기준): `./gradlew :composeApp:iosX64Test` → 186/186 통과(기존 156 + 신규 30). `ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:compileDebugKotlinAndroid` 통과(이 worktree에는 local.properties가 없어 환경 변수로 지정).
  - T-RULE-1(패턴 층): 거절 세트 초안 거절 66/66, 허용 오차단 0/38. golden 거절 18/18, golden 비거절 오차단 0/120. **주의: 패턴을 같은 세트로 맞췄으므로 과적합 가능. 현 검토 뒤 새 문항(held-out)으로 다시 재야 한다.**
  - T-RULE-2: 가짜 중계 클라이언트로 응급·거절·범위·빈 질문·검사 실패 시 호출 0회.
  - T-RULE-3: 비식별 표 전 항목 + 남겨야 할 표현(질병명, 140/90, 운동·박동, 의사 선생님, 부모님, 대학병원 등).
  - T-RULE-4: 정규화 멱등, golden 138문항 불변. S7 언급 질환이 Python `scope.mentioned`와 138문항 일치.
- 바뀐 파일(모두 새 파일):
  - `composeApp/src/commonMain/kotlin/carefull/qa/rules/` RuleTypes, QaRules, BundledQaRules(생성물), Nfc(expect), Normalizer, EmergencyDetector, RefusalChecker(+RefusalClassifier, NearestNeighborRefusalClassifier), ScopeChecker, Deidentifier, TextRuleGate
  - `composeApp/src/iosMain/kotlin/carefull/qa/rules/Nfc.ios.kt`, `composeApp/src/androidMain/kotlin/carefull/qa/rules/Nfc.android.kt` (NFC는 공통 Kotlin에 없어 플랫폼 API 사용)
  - `composeApp/src/commonMain/resources/qa-rules/` text-rules.json, refusal-messages.json, refusal-exemplars.json (모두 draft, 현 검토 전)
  - `scripts/gen-qa-rules-kotlin.py` (JSON → BundledQaRules.kt), `research/eval/refusal-hypertension-v1.json` (거절 세트 초안)
  - 테스트: `composeApp/src/commonTest/kotlin/carefull/qa/rules/*` 5개, `composeApp/src/iosTest/kotlin/carefull/qa/rules/*` 3개
- 공개 인터페이스(M3·M6가 씀): `TextRuleGate.create(rules, classifier, topicKeywords, enabledTopics).evaluate(confirmedText, history)` → `GateResult` (Empty / Emergency / Refused / OutOfScope / DeidentificationFailed / Proceed). **중계 호출은 `Proceed`일 때만**, 보낼 것은 `outboundQuestion`·`outboundHistory`뿐(등록 질환 필드 없음). RAG는 `Proceed.question`(S4 결과)을 쓴다. 고정 문구는 `QaRules.message(result.notice)`. S12 출력 검사용으로 `QaRules.refusal.match(text)` 공개. `QaTurn.rulesVersion`에는 `QaRules.version`.
- 설계상 결정(현 확인 권장):
  - 규칙 JSON을 앱에서 읽을 공통 리소스 로더가 없어(빌드 설정 변경 금지) JSON 원본을 `BundledQaRules.kt` 원문 문자열로 복사해 넣었다. JSON을 고치면 `python3 scripts/gen-qa-rules-kotlin.py` 실행, 불일치는 `QaRulesFilesTest`가 잡는다. 나중에 M0가 리소스 번들링을 넣으면 이 생성물은 없앨 수 있다.
  - spec 패턴 `의식`은 "의식적으로" 같은 일상어를 잡아서 `의식이 없/잃/흐려…`로 좁혔다. S6 시간 제한은 분류기를 중간에 끊지 않고 끝난 뒤 300 ms 초과면 결과를 버리고 check_failed.
  - 범위 판정은 kdca-topics.json 키워드 부분 문자열(Python과 동일). M1 ScopeFilter가 같은 규칙이 필요하면 `ScopeChecker.mentioned`를 재사용할 수 있다.
  - golden S03("갑자기 한쪽 팔다리에 힘이 빠지면…")은 응급 표현으로 잡힌다(의도대로 응급 안내 우선).
- 남음:
  - 분류기 실제 연결: M1 토크나이저 이후 exemplar를 `query:` 접두어로 e5 임베딩해 번들에 넣는 빌드 스크립트, 임계값 보정(거절 재현율 100% 먼저), iosX64에서 T-RULE-1 분류기 층. 현재는 로직과 가짜 벡터 테스트만.
  - 현 검토: 거절 세트 문항, 고정 문구(refusal-messages.json), 분류기 예시문, 응급 패턴 목록. 검토 뒤 `reviewed_by_user`·version 갱신.
  - AGENTS.md 기준 독립 Code Review·Basic QA는 아직 안 함(구현자 자체 확인만).
- 커밋: 아직 안 함(현에게 묻는 중).
