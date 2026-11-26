# 음성 질의응답 M0·M1 Planning 인계

## 실행과 판정

- Task / Stage / Attempt: `carefull-voice-qa-m0-m1-2026-11-25` / Planning / 2
- Mode: **HOLD_SCOPE**. 이번 작업은 §13의 M0(빌드 기반)와 M1(RAG 이식)에 한정한다.
- Role / Parent / Assigned agent: `carefull_planning` / `/root` / `/root/voice_qa_planning`.
- Requested / Effective: `gpt-6.1-sol / high` / `gpt-6.1-sol / high`. 근거는 부모가 전달한 native `spawn_agent(agent_type=carefull_planning)` 구조화 호출, 해당 런타임 역할 정의와 정상 생성 ID다. 프롬프트 자기소개는 근거로 사용하지 않았다. 부모 런타임은 GPT-6 기반으로만 식별되어 상세 모델·effort는 `UNVERIFIED`; 부모는 단계 실무를 대체하지 않는다.
- Stage guide: `harness/01-planning/SKILL.md` 1회, `harness/codex-workflow.md` 시작·역할·완료 필드·토큰·단계 인계 절 적용. AGENTS는 자동 로드 입력으로 사용했다.
- Write scope: `product/MVP-요구사항.md`, 이 task Planning 디렉터리, attempt2에서 명시 승인된 spec §5.5·§7.3·T-LLM-1·§14-8/11 문장만. 제품 코드·설정·연구 문서는 수정하지 않았다. commit 없음.
- Resources: Planning 디렉터리 단독 소유. 빌드·설치·Simulator·기기·실제 네트워크·모델 추론·비밀 접근 없음. 부모가 다른 변경을 보존하며 통합한다.
- 보조 역할: 생략. M0·M1의 고정된 명세/현황 대조를 한 담당자가 순차 처리할 수 있어 추가 비용·파일 경합이 불필요하다. 손자 agent 없음.
- Result: **READY — M0 Architecture 진입 가능.** Q-01과 Q-02는 사용자 명시 답변으로 해소했다. 이 Planning은 M0/M1의 승인 범위·AC·인계를 확정하며, M0/M1 구현·리뷰·QA 완료 판정은 아니다.
- 재개 이력: attempt1의 `NEEDS_CONTEXT`와 후보/검증은 `scope.attempt1.md`, `candidate-manifest.attempt1.json`, `planning-validation.attempt1.final.json` 등에 그대로 보존했다. 같은 agent를 Planning attempt2로 재개했고, 작업 전 이전 후보 13파일 모두 일치(exit0, drift0)를 확인했다.

## 문제와 사용자 성공 장면

고혈압 사용자가 나중에 음성/텍스트로 질문할 때, 기기 안에서 동일한 근거 문단을 재현 가능하게 찾는 기반이 필요하다. 이번 M0·M1의 관찰 가능한 결과는 개발자가 iOS 두 대상의 검증 가능한 빌드와 Python 기준에 일치하는 RAG를 실행할 수 있는 것이다. 아직 사용자용 음성 대화·외부 AI 호출을 제공하는 단계는 아니다. 질문·질병 선택은 검색에 기기 안에서만 사용하며 새 참여자 데이터는 수집하지 않는다.

## 포함·제외와 실행 순서

| 단위 | 포함 | 제외 / 다음 소유자 |
|---|---|---|
| Planning | §0의 구체 결정과 같은 MVP 문서의 종속 충돌 수정, 기존 §14 확정값 정합화, 이 범위·AC·현황 증거 | 미결정 제품/보안/배포 선택의 임의 확정 |
| M0 | iosX64 유지 + 승인된 iosArm64 추가, SQLCipher 기기 슬라이스·framework/cinterop 확장, ONNX Runtime·whisper.cpp 버전/해시 고정 설치 스크립트와 연결, 필요한 번들 리소스 복사·누락 오류, Ktor 의존성, 관련 라이선스 고지 | RAG 검색 로직, Whisper 녹음/STT 어댑터, RelayClient·HTTP 요청, Worker·secret·호스트 배포, TTS/UI/대화 저장. STT 모델 자체의 로드·녹음 검증은 M4 |
| M1 | `qa/rag/*`, 필요한 최소 모델/임베더 경계와 iOS ONNX C API 구현, commonMain 토크나이저/BM25/범위/활성 필터/RRF, golden 테스트 픽스처 및 플랫폼 테스트, 번들 무결성 실패 차단 결과 | M2 규칙/거절 분류기, M3 프롬프트·LLM/출력 파서, M3b 중계 서버, M4 STT, M5 TTS, M6 화면·상태 머신·qa_turn/qa_profile, M7 실기기 확인, Android 플랫폼 어댑터 |

순서: 이 Planning 확정 → **새 부모 세션에서 M0 Architecture → Implementation → 독립 Code Review → Basic QA** → 새 부모 세션의 M1 Architecture → Implementation → 독립 Code Review → Basic QA. §13의 M0 리뷰 통과 전 M1을 시작하지 않는다. AGENTS의 전체 순서를 보존하여 M0 QA도 마친 후보를 M1 입력으로 고정한다. 단계 전환마다 새 부모 세션을 사용한다. 동일 task-id와 `M0/M1` 단위 표기를 유지하고 단계별 attempt/agent/base/manifest를 기록한다. M2~M7은 구현·활성화·배포하지 않는다.

## 수용 기준

모든 구현 AC는 현재 **NOT_RUN**이다. 아래는 앞으로 같은 고정 후보에 대해 판정할 기준이며, 입력 현황 확인을 구현 PASS로 재사용하지 않는다.

| ID | 사전 상태·동작·관찰 결과 | 단위 / 근거 / 검증 |
|---|---|---|
| AC-01 | §0를 적용한 MVP에서 v1 고혈압만, Whisper 원음 비전송, ChatKHU→gpt-5.6-luna 설정값, 하이브리드 top3, 음성 우선 대화체·문장별 출처·원문 카드 없음, 상류 정책 별도 확인 없이 진행 및 동의 유지, 네트워크 허용 목록이 서로 일치한다. 종속 §4·6.6·7.1·10·11도 기존 반대 문구를 남기지 않는다 | Planning / §0·§14-9 / before diff·정적 문서 검사. 질문·직전 대화의 질병명 유지/S9 식별자 제거/등록 선택값 미전송은 Q-02 승인대로 명시 |
| AC-02 | 사용자 승인대로 iosX64와 기존 G1을 유지하고 iosArm64 기기 framework가 빌드된다. SQLCipher 포함 모든 소비 바이너리/cinterop가 올바른 기기/시뮬레이터 슬라이스를 사용한다 | M0 / §10.2·13 / Architecture가 정확한 Gradle·Xcode 명령 고정, 두 대상 exit 0 |
| AC-03 | Intel G1에서 실제 iosX64 테스트 실행·앱 빌드/실행을 확인한다. ARM 교차 컴파일, SKIPPED/NO-SOURCE만으로 통과시키지 않는다. 기존 Android 빌드·공통 자동 테스트와 저장/백업 등 영향 회귀를 유지한다 | M0 / §10.2·기존 G1·MVP §11-14 / 건수·skip·기기/OS·로그 기록 |
| AC-04 | onnxruntime/whisper.cpp 설치는 공식 배포본 버전·sha256 고정, 검증 후에만 소비한다. 다운로드/추출 실패·해시 불일치·손상 캐시는 빌드 실패이며 검증된 캐시/오프라인 입력 재사용도 동일 무결성을 보장한다. 고지는 MIT/Apache-2.0 등 명세 라이선스를 포함한다 | M0 / §10.2 / 정상·손상 입력/캐시 실패 사례. 버전·실제 슬라이스 지원은 Architecture 조사 |
| AC-05 | 빌드된 앱 리소스의 RAG 6파일·manifest가 입력 sha256/바이트와 일치하며 누락·복사 실패를 숨기지 않는다. `rag-golden.json`은 테스트 전용으로 앱 배포 리소스에서 제외한다 | M0 / §4.1·4.4·13 / 최종 패키지 파일 목록·해시. Whisper 모델 동봉 경로/시점은 Architecture가 M0 설치 기반과 M4 기능을 구분해 명시 |
| AC-06 | Ktor 의존성이 있어도 M0·M1에서 HTTP 요청·RelayClient·호스트·토큰·참여자 기능을 활성화하지 않는다. 현행 “라이브러리도 없음” 네트워크 검증과 충돌을 숨기지 않고, Ktor 1개/미승인 API 없음/원음 경로 호출 없음 정책으로 검증을 설계한다 | M0 / §12.3·MVP §11-15 / 의존성·소스·패키지 검사, 실제 호출 0. 기존 제품 AC-05 오프라인 동작 유지 |
| AC-07 | golden의 `tokenizer_cases` **8건**과 `items` **138문항** 모두 `token_ids`가 원소·순서까지 정확히 일치한다. 모델 질의에는 `query: ` 접두어·최대 512토큰·special token 규칙을 적용한다 | M1 / T-RAG-1·§4.3~4.4 / commonTest 8+138 비교, fixture 카운트 검사 |
| AC-08 | 138문항 각각 `bm25_terms`, `mentioned`, `allowed_docs`가 정확히 일치하고 BM25 상위 최대50 결과의 chunk_id 순서가 같으며 모든 점수 절대차 ≤ **1e-3**이다. RRF는 golden e5 목록을 입력받아 top3 순서/점수 동일 조건을 만족한다 | M1 / T-RAG-2·§4.2·4.4 / commonTest, 전 문항별 비교/실패 식별자 |
| AC-09 | 동일 번들 CPU ONNX C API에서 138개 질의의 attention-mask 평균 pooling·L2 정규화 벡터가 Python `query_vector`와 코사인 **≥0.999**이다. e5 상위50과 RRF `top`3의 chunk_id 순서가 일치하고 각 점수 절대차 ≤ **1e-3**이다 | M1 / T-RAG-3·§4.4·10.3 / **실제 iosX64Test**, 실패/오차·환경·건수 기록. Core ML 변환/EP 사용 안 함 |
| AC-10 | 정상 manifest를 쓰면 로드할 수 있으나 각 번들 파일의 sha256 불일치·누락이면 검색 결과를 내지 않고 질의응답 비활성 상태를 반환한다. 오류를 빈 검색 성공으로 바꾸지 않는다 | M1 / T-RAG-4·§3·4.1 / commonTest 정상/각 파일 손상·누락. 제품 오류 화면 연결은 M6 |
| AC-11 | golden 동등성 시험은 전체 topic 활성으로 138문항을 유지하고, 별도 v1 시험은 `enabled_topics=[hypertension]`에서 다른 질환 청크가 BM25/e5/RRF 결과에 없음을 확인한다. 사용자 질환·질문 언급·미선택/빈 질문 조건도 필터를 우회하지 않는다 | M1 / T-RAG-5·§4.2 / commonTest, hypertension 3개 doc와 비활성 5개 topic. 매핑 없는 문서 처리의 원본 계약도 보존 |
| AC-12 | sparse 검색 IDF는 전체 색인, BM25 동점은 색인 순서, e5 동점은 기준 구현의 점수 내림차순, RRF 동점은 chunk_id 오름차순을 재현한다. 부동소수·정렬 차이는 임의 기준 완화 없이 golden 실패로 보고한다 | M1 / §4.2·golden.tie_break / commonTest + iosX64Test |
| AC-13 | M0/M1에서 새 사용자 데이터 수집·외부 전송·기록 보존 변경·참여자 활성화·배포가 없다. 고혈압 외 기능과 M2~M7를 구현하지 않는다 | 두 단위 / §1·13·사용자 한정 / diff·의존성·리소스·런타임 호출 경계 검토 |
| AC-14 | M1 완료 보고에 동일 후보의 T-RAG-1~5 **모두 PASS**, §4.4 전 항목 전수 결과, 실행 명령·exit code·비교건수·skip·hash manifest·독립 리뷰/QA가 연결된다. 입력 누락, 스킵, 다른 모델 재생성으로 맞추기, 일부 문항 성공은 완료가 아니다 | M1 완료 gate / §12.1·13 / 최종 Code Review와 Basic QA 증거 |

§4.4 gate는 정확 일치(`token_ids`, `bm25_terms`, `mentioned`, `allowed_docs`), BM25/e5 목록과 top3의 ID 순서 일치 및 점수 오차, 벡터 cosine를 **모두** 요구한다. 기존 91/107 근거 적중률 같은 retrieval 성능 수치는 이식 동등성 138문항 통과를 대체하지 못한다.

## 입력 현황·고정 기준

기준 HEAD: `1dfb70f2fa446a392947d31b2fb445b20bdd8b4a`. 시작 시 4,666개의 porcelain 항목(전체 untracked 포함)이 있었고 기존 MVP/연구 문서 수정·여러 삭제·앱/문서 untracked를 보존한다. HEAD diff만으로 현재 제품 후보를 재구성하지 않는다. `baseline-status.txt`와 `baseline-manifest.json`이 초기 상태다. 작은 MVP만 `MVP-요구사항.before.md`로 복사하고 대형 자산은 복사하지 않았다.

| 입력 | 확인 사실 |
|---|---|
| `docs/voice-qa-pipeline-spec.md` | 초기 498줄, 2026-11-25 초안/현 검토 전 표기. 사용자 현재 요청으로 §0·M0/M1와 확정 결정은 실행 입력; 미결정·사람 TODO까지 승인된 것으로 보지 않는다. attempt2 승인 부분만 수정(아래 hash/diff), 나머지 보존 |
| 기준 Python | 명세의 `content-ingest/scripts/content_ingest/`라는 문자 경로는 현재 cwd에 없으며 실제 동일 목적 구현은 **`scripts/content_ingest/{retrieve,bm25,dense,scope}.py`**다. `scripts/build-rag-bundle.py`가 현재 자산/golden 생성기다. Architecture는 이 파일 해시를 유지해 기준 구현을 사용하고 임의 다른 checkout으로 대체하지 않는다 |
| `build/app-assets/rag/manifest.json` | `carefull-rag/1`, built `2026-11-25T01:42:00+00:00`; 6파일의 sha256·bytes 모두 현물 일치. 324청크, 벡터 324×384 float32 LE, BM25 k1=1.2/b=.75, pool50/RRF60/top3 |
| `build/app-assets/rag-golden.json` | `carefull-rag-golden/1`, 138문항·tokenizer8, 6파일 bundle_sha256 일치. 문항 필드 `set,id,type,question,user_conditions,mentioned,allowed_docs,bm25_terms,bm25,token_ids,query_vector,e5,top` 확인. 앱에는 넣지 않는다 |
| topic 범위 | 6질환. 문항 수: 고혈압43·당뇨31·이상지질혈증19·골다공증14·뇌졸중19·편도염12. v1 고혈압 doc는 `kdca:6765`, `kdca:6855`, `kdca:5303`. 138개는 전체 비교용이며 제품 허용 질환을 확대하지 않는다 |
| tokenizer | Unigram vocab250,002. 실제 normalizer는 **Sequence(Precompiled charsmap → Replace ` {2,}`→한 칸)**이다. Metaspace(`▁`, add_prefix_space=true), TemplateProcessing `<s>`0/`</s>`2 확인. JSON truncation=null이지만 Python Encoder가 실행 시 max512를 설정한다. 명세의 Precompiled 요약만 보고 Sequence의 Replace를 빠뜨리면 안 된다 |
| tokenizer8 | 숫자/단위, LDL, 다중 공백, HbA1c/소수, 영문 괄호, 이모지, 자모, 빈 질문. fixture `text`에는 이미 `query: `가 있으므로 다시 접두어를 붙이지 않는다 |
| 플랫폼 현황 | 현재 Gradle `listOf(iosX64())`, SQLCipher simulator 슬라이스를 고정 사용. Ktor/Whisper/ORT 새 연결은 없음. `build/third-party`/`build/models`의 제한된 이름 검사에서 Whisper/ORT 설치 자산은 확인되지 않았다. 새 공식 배포본의 iosX64 지원과 빌드 가능성은 미검증 |
| 라이선스/메타 | chunks source는 publisher/portal/title/url/updated/retrieved/license/license_note. Kotlin SourceMeta와 필요한 원본 메타 매핑은 Architecture 소유. `noDerivatives`는 원본 license에 근거해 설정하고 메타를 꾸미지 않는다 |

모든 세부 입력 sha256/바이트는 `baseline-manifest.json`에 있다. 자산 변경/재생성이 필요하면 golden과 함께 버전·원인·재평가 범위를 별도 고정해야 한다. 현재 ONNX 생성 환경 버전은 manifest에 없으므로 Architecture가 로컬 비밀 없는 패키지 메타/생성 기록으로 확인한다. 정확한 ONNX Runtime/Ktor/whisper.cpp 버전과 cinterop·패키징 설계는 **Architecture 기술 선택**이며 그 자체로 사람 질문이 아니다.

## 승인된 결정과 문서 변경

사용자가 명세 §0 적용과 M0/M1 구현 순서를 명시했다. §14의 확정값(Cloudflare Worker, ChatKHU 원본 모델 API/gpt-5.6-luna, 예방 표현 금지, 직전2턴, 기록7일+수동삭제/qa_profile 두 항목, 음성 우선2~4문장/카드 없음, Whisper small-q5_1, 상류정책 별도 확인 없이 진행, KDCA 참여자 전 허용 확인)은 재질문하지 않는다. 이 범위에서 아직 사용하지 않는 값은 후속 milestone의 입력이다.

MVP에는 §0의 7개 변경과 종속되는 §4 활성화 문장·§6.6 원문 전용 규칙·§6.9·§7/7.1 제공자 선행 조건·§8 STT·§10 제외 범위·§11-3/10/11/15를 반영했다. 이미 확정된 §11-12/13와 §7.1의 보존/턴 수·qa_profile도 정합화했다. 복수 질환 선택/저장 요구는 보존하고 v1 답변·정보 범위만 고혈압으로 제한했다. 앱/코퍼스 제공 상태를 `available`로 바꾸지 않았다.

## 승인 기록과 미래 사람 TODO

**Q-01 — 해소(2026-11-25 사용자 명시 승인):** “iosArm64 추가 + 기존 G1 유지”. 기존 G1의 Intel iosX64 실제 시뮬레이터 빌드·테스트·실행을 유지하면서 iosArm64를 추가한다. §14-8의 “기본안”을 “결정”으로 고쳤다. 이 승인에 맞춰 M0/AC-02를 확정했다. MVP에는 이 결정과 충돌하는 target 절이 없어 Q-01로 인한 불필요한 MVP 수정은 하지 않았다.

**Q-02 — 해소(2026-11-25 사용자 확인):** 최초 답변 원문은 “질문을 변형할 필요가 없음. 그대로 외부 ai로 보내기”였다. 식별자 처리 범위에 대한 후속 확인의 최종 답변은 **“질병명만 유지하고 이름·전화번호 등은 제거”**다. 최종 답변에 따라 질문과 직전 대화 속 질병명은 유지하고, 이름·전화번호·주소 등은 S9에서 제거·치환한다. 사용자가 등록한 질환 선택값은 별도 필드나 프롬프트에 보내지 않는다. 원문 식별자 전송을 승인받은 것으로 해석하지 않는다.

기존 충돌은 MVP §7.1·spec §7.3의 질병명 금지와 spec §5.5의 질병명 유지 사이에 있었다. 이 세 절과 T-LLM-1의 “질환명 없음” 의미 및 §14 결정 기록을 좁게 정합화했다. T-RULE-3은 이미 “질병 선택값이 요청 본문에 없음”이라 수정이 필요 없다. 미래 M2/M3은 **현재 질문과 직전 대화 모두**에서 질병명 유지·식별자 제거·등록 선택값 미전송을 검사해야 한다. S9 자체·동의·원음 비전송·중계 본문 무로그·참여자 gate는 유지한다.

**도구 선택:** 사용자는 Ponytail 없이 진행하기로 했다. skill/plugin 설치는 하지 않으며, 이 선택은 독립 Code Review·Basic QA 또는 어떤 기존 QA 기준의 면제가 아니다.

| 미래 미결정/사람 작업 | 담당 / 필요한 시점 | 현재 처리 |
|---|---|---|
| 거절 문항 유형별≥15+허용30 검토 | 현 / M2 T-RULE 확정 전 | 초안/문항 검토 TODO를 확정하지 않음 |
| 실제 Base URL·발급 키·Gateway/마스킹 동작·잔여 §7.5 값 | 현 + M3b 담당 / 실제 ChatKHU 1회 전 | secret 접근·발급·실호출 없음; 이미 확정된 API 형식·모델 ID 재질문 안 함 |
| 한국어 녹음30개, CER/iPhone 지연 기록 | 현 + M4 담당 / STT 실측 | 녹음 저장소 반입 없음, 모델은 이미 small-q5_1 확정 |
| KDCA 대화체 변환 허용 회신/청킹·임베딩 이용 범위 | 현·권리자 / 참여자 활성화 전 | 개발 합성 검증만. 불허 시 출처 교체/원문 방식 회귀는 별도 범위 변경 |
| IRB/기관 판단·동의·전문가·코퍼스 게이트 | 연구책임자/기관/전문가 / 참여자 등록·수집·배포 전 | 미확정/미실행, 이 작업에서 판정하지 않음 |
| Developer Program·서명·배포 경로·기기 자원 | 현 + 후속 QA / M7·설치/참여자 배포 전 | M0의 기기 target framework 빌드와 실기기 설치를 구분. 필요 권한은 구체 시험 시 workflow대로 준비 |
| 적응형 신호·다질병 총량 등 MVP 나머지 미결정 | 연구책임자/해당 후속 Planning | 이번 범위 외. qa_profile의 확정 두 항목을 다른 데이터 수집 승인으로 확대하지 않음 |

## 연구·개인정보·출처의 경계

읽은 근거: `research/데이터-모델-RAG-실험-구현-순서.md` §1·4/4.1·6·9, `research/정보-출처-레지스트리.md` §2(B1), `research/연구윤리-및-동의-절차.md` §3/3.1·관련 동의/변경 규칙. 기존 연구 문서는 상류 정책 미확정 시 참여자 전송 금지, 변경금지 출처 원문만을 요구한다. 이번 사용자/명세 §0·§14-9/10의 최신 구체 결정을 MVP에 적용했지만 연구 문서는 write scope 밖이라 고치지 않았다. 후속 담당은 이 구문 차이를 새 제품 결정처럼 재개방하거나 개발 금지로 오독하지 말고, 최신 결정과 미확정 **참여자** gate를 함께 인계한다.

이 작업은 기기 안의 기존 공공 번들·합성 golden으로 개발한다. KDCA 제4유형의 청킹/임베딩/대화체 허용에 대한 기관 판단을 내리지 않으며, 레지스트리의 미확인 사항을 승인으로 표시하지 않는다. 전문가·출처·표현·기관·동의가 필요한 `available` 전환, 참여자 등록/데이터/배포는 모두 별도다. 상류 정책 별도 확인 없이 진행 결정이 이 나머지 gate를 없애지는 않는다.

## 검증 계획·증거(시도별 구분)

재현 명령: 저장소 루트에서 `python3 harness/01-planning/carefull-voice-qa-m0-m1-2026-11-25/inspect_inputs.py`. Python 표준 라이브러리와 기존 순수 Python reference 함수만 사용하며 tokenizer/ONNX 추론·네트워크·build는 실행하지 않는다.

- 초기 입력 검사 exit **1**: 15/16. 담당자가 normalizer 최상위가 Precompiled라고 가정한 검사식이 실제 Sequence 래퍼를 처리하지 못했다. 원 결과는 `input-inspection.attempt1.json`에 보존했다. 이는 제품/모델 결함이 아니다.
- 실제 JSON 구조를 확인하고 검사식을 Sequence(Precompiled→Replace)로 수정한 재실행 exit **0**: **16/16**, skip0. `input-inspection.json`에 6파일 해시/바이트·golden binding/count/schema/tolerance·tokenizer 구조·번들 shape·기존 reference 비교가 있다.
- reference 비교는 scope, BM25 terms, BM25 ranking/score, golden e5 입력의 RRF 각각 **138/138**(총552 비교). Kotlin 구현 T-RAG-1~5 통과가 아니며 토크나이저 token_ids 동등성·벡터 재추론은 미실행이다.
- 문서 검사 첫 실행 exit **1**(7/8)은 정기 전달에 의도적으로 보존한 원문 규칙까지 구문 부분 일치로 금지한 검사 오류였다. 전체 구문 검사로 바로잡고 `validate_planning.py` 재실행 exit **0**, **8/8**, skip0을 확인했다. 최초 결과는 `planning-validation.attempt1.json`에 보존했다. 재현 명령은 `python3 harness/01-planning/carefull-voice-qa-m0-m1-2026-11-25/validate_planning.py`다.
- 위 16/16 입력 검사와 8/8 문서 검사는 **attempt1** 결과다. attempt2에서는 자산 drift가 없어 552 reference 비교·모델/토크나이저 추론·빌드를 다시 실행하지 않는다. 기존 검증 최종 결과는 `planning-validation.attempt1.final.json`에 보존했다.
- attempt2 시작 전 이전 후보 13파일의 manifest 일치(exit0, drift0)는 `attempt2-precheck.json`에 있다. `approved-changes.attempt2.json`은 spec/MVP의 정확한 승인 replacement, before/after hash, snapshot·diff를 연결한다. spec을 초기 read-only baseline 검사에서 통째로 제외하지 않고 원본 해시 확인 후 승인 replacement로만 재구성해 현재와 비교한다. 다른 초기 기준값은 갱신하지 않는다.
- attempt2 재현 명령은 `python3 harness/01-planning/carefull-voice-qa-m0-m1-2026-11-25/validate_resume.py`다. 문서·승인 변경/이전 manifest의 영향 부분만 검사했으며 최종 exit **0**, **16/16**, skip **0**을 `planning-validation.json`에 남겼다. 첫 실행 exit1(15/16)은 비교 대상 경로의 절대/상대 표현을 정규화하지 않은 검사식 오류였고, 정규화 후 승인 외 이전 후보 9파일 drift0을 확인했다. 최초 출력은 `planning-validation.attempt2.initial.json`에 보존했다. 최종 hash는 `candidate-manifest.json`에 기록한다. 외부/사람/기기 실행 검증은 없다.

후속 Architecture는 실제 명령·테스트 파일·실행 환경/fixture·실패 로그 위치·버전/해시와 M0/M1 후보 분리 전략을 정한다. 빌드/테스트는 각각 파일로 로그를 저장하고 exit code·테스트 건수·skip을 보고한다. M0 시점에는 **Ktor 의존성 추가**와 **네트워크 클라이언트 실제 구현/활성화**를 분리한다. 현재 스크립트의 release-apk 네트워크 라이브러리 금지 등은 Ktor 의존성만으로도 충돌하므로, M0가 어디까지 정책 스크립트를 수정할지 Architecture가 명시한다. 호스트가 아직 없으면 임의 호스트를 승인하지 않고 실제 호출 금지 상태/구성 미제공 차단을 검증한다. 무조건 Ktor 문자열을 제외하거나 기존 검사 skip을 성공으로 표시하지 않는다. 완성 클라이언트/호스트/패킷 검증은 M3/M3b/M7 입력이다.

## 다음 세션 재개 진입점

1. **Planning READY. 다음 진입점은 새 부모 세션의 M0 Architecture**다. Q-01/Q-02의 위 명시 승인과 concrete MVP/spec diff를 고정 입력으로 사용한다. 추가 Planning 질문이나 Ponytail 설치는 필요 없다.
2. 새 부모 세션은 **이 `scope.md`와 `candidate-manifest.json`부터** 읽어 동일 입력과 결정을 확인하고, M0 Architecture `carefull_architecture / gpt-6.1-sol / high`를 새 컨텍스트로 배정한다. Architecture guide는 그 단계에서 읽는다. spec·MVP·본 입력 manifest와 필요한 실제 코드만 전달한다. M1은 M0 파이프라인 및 리뷰 관문 이후다.
3. 인계에 task/stage/attempt2/agent ID, 모델 적용 근거, HEAD/기존 dirty 상태, Q-01/Q-02 승인 원문, 변경 파일, 후보 manifest, 마지막 검사 exit/건수/미실행, 미해결 필수 finding 없음, 파일/빌드/기기 소유권을 포함한다. 과거 Orca/Claude 기록은 당시 증거이며 현재 배정 지시가 아니다.
4. 현재 코드 비교 기준은 HEAD가 아니라 **기존 dirty baseline + attempt1 MVP diff + attempt2 승인된 MVP/spec diff**다. 다음 구현자는 별도 M0 후보에서 모든 관련 untracked/dirty 코드·리소스 해시를 고정한다. 이 Planning manifest만으로 미래 제품 후보를 검토하지 않는다.
5. 연구 문서의 절대적인 “질병명은 요청에 넣지 않는다” 표현, 원문 전용/상류 제공자 선행 조건은 write scope 밖이라 수정하지 않았다. 후속 연구 문서 정합화에서 최신 승인 경계(질문·직전 대화의 질병명 유지, S9 식별자 제거, 등록 선택값 미전송)와 consent의 직접/간접 질병 노출 설명을 맞춰야 한다. 기존 기관·동의·KDCA·전문가/배포 gate는 여전히 남으며 이번 READY는 배포 승인이 아니다.
