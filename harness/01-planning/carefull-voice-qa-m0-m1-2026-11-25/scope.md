# 음성 질의응답 M0·M1 Planning — Core ML 선행 검증

## 실행과 판정

- Task / Stage / Attempt: `carefull-voice-qa-m0-m1-2026-11-25` / Planning / 3.
- Mode: **HOLD_SCOPE**, 사용자 승인 iOS runtime 경로와 순서 변경. Role / Parent / Agent: `carefull_planning` / `/root` / `/root/coreml_replanning`.
- Requested / Effective model+effort: `gpt-6.1-sol/high` / `gpt-6.1-sol/high`. 근거: 부모의 구조화된 native `spawn_agent(agent_type=carefull_planning)` 호출·역할 고정 설정·정상 생성 ID. 부모는 `gpt-6.1-terra`, effort `UNVERIFIED`, 조정만 수행한다. 이전 Planning agent는 `/root/voice_qa_planning`이다.
- Guide: Planning SKILL 1회, workflow 시작/역할/완료/토큰/인계/원인분류/재개 관련 절. AGENTS 재독 없음. 보조 생략: 승인된 단일 경로의 문서 정합화라 단독 순차 검토로 충분하다. 손자 없음.
- Write scope: 이 task Planning 디렉터리 및 `docs/voice-qa-pipeline-spec.md`의 runtime·종속 검증/패키징 문장만. MVP에는 ONNX 필수 조항이 없어 수정하지 않았다. 기존 변경 보존, 제품 코드/설정·연구 문서 수정·commit 없음.
- Resources: Planning 디렉터리 단독 소유. build/Simulator/기기/네트워크/변환/모델 추론/참여자 데이터/비밀 접근 없음. 현재 자원 프로세스 소유 없음.
- Result: **READY — 새 부모 세션의 Core ML 선행 검증 Architecture 진입 가능.** 변환·수치·플랫폼 검증은 **NOT_RUN**이며 M0/M1 제품 구현을 지금 여는 판정이 아니다. 필수 제품 결정 미결정 없음. 기술 가능성은 다음 담당이 실제 검증한다.

## 문제·범위·실행 순서

사용자가 원하는 결과는 iOS에서 기존 근거 검색을 Core ML로 구현할 수 있는지 **기존 reference를 바꾸지 않고 실제로 확인**하는 것이다. 성공을 전제한 제품 연결보다 이 검증이 먼저다. Android ONNX 어댑터는 별도 후속 단계로 유지하며 삭제하지 않는다. v1 고혈압, Q-01/Q-02, 나머지 M0/M1·Whisper·Ktor·M2~M7 선택은 보존한다.

| 단위 | 포함 | 제외 / 다음 소유자 |
|---|---|---|
| 이번 Planning | 승인 경로·AC·순서·spec 종속 문장 정합화, 이전 후보 보존/검증 | 변환 도구 실행, 제품 코드·build·Simulator·네트워크 |
| M0 선행 Architecture | 고정 입력 확인, 변환 도구/계약/버전·출처 조사, 격리한 **실제** 변환→컴파일/로드→Intel iosX64 추론 138건과 ranking/score 비교, iosArm64 컴파일/링크 가능성 probe, 실패/차단 근거 | 제품 adapter/UI/빌드 설정 수정, 새 모델/가중치·reference 재생성·임계값 완화·배포 |
| M0 제품 단위 | 선행 검증 성공 뒤 iosArm64+기존 G1, SQLCipher/Whisper target 설정, 검증된 Core ML 브리지/자산, 원본 RAG+파생 자산 패키징/무결성, Ktor core 정책·고지 | iOS ONNX C API 설치 필수 요구는 대체. Whisper 모델 자체 동봉/로드는 M4, HTTP/Relay/녹음/UI/기록/참여자 활성화 없음 |
| M1 제품 단위 | `qa/rag/*`, commonMain tokenizer/BM25/범위/필터/RRF, 검증된 Core ML 최소 임베더 경계, golden과 플랫폼 전수 시험, 오류 차단 | Android 어댑터 및 M2~M7는 별도 후속 |
| Android 후속 | 고정 원본 ONNX를 쓰는 Android 어댑터의 별도 Planning/Architecture→구현·리뷰·QA | 이번 iOS 검증·M0/M1 완료 증거로 Android 구현 PASS 주장 불가 |

순서: Planning attempt3 READY → **새 부모 세션 M0 선행 Architecture(Core ML 실제 검증)** → 기술 검증 근거 충족 시 M0 설계 확정 → 새 부모 Implementation → 독립 Code Review → Basic QA → 새 부모 M1 Architecture → Implementation → 독립 Code Review → Basic QA. 단계마다 새 부모 세션, 같은 task-id와 단위·attempt·agent·base·manifest 유지. Architecture는 격리 검증 harness/probe를 소유하며 제품 구현을 대신 완료하지 않는다. 모든 제품 코드/설정 변경은 Implementation에 배정한다. 선행 검증의 BLOCKED/FAIL은 M0 제품 구현과 M1을 보류하며, 환경 복구·동일 모델 범위의 기술 조사만 계속할 수 있다.

## 수용 기준과 변경 영향

아래 AC는 검증 목표다. AC-01의 문서 정합화만 Planning 검사 대상이며, 나머지는 제품 **NOT_RUN**이다. Core ML 선행 probe는 AC-09의 수치·호환 가능성만 사전 조사하고 M1 실제 후보의 T-RAG PASS를 대체하지 않는다.

| ID | 사전 상태·동작·관찰 결과 | 단위 / 근거 / 검증 |
|---|---|---|
| AC-01 | §0를 적용한 MVP에서 v1 고혈압만, Whisper 원음 비전송, ChatKHU→gpt-5.6-luna 설정값, 하이브리드 top3, 음성 우선 대화체·문장별 출처·원문 카드 없음, 상류 정책 별도 확인 없이 진행 및 동의 유지, 네트워크 허용 목록이 서로 일치한다. 종속 §4·6.6·7.1·10·11도 기존 반대 문구를 남기지 않는다 | Planning / §0·§14-9 / before diff·정적 문서 검사. 질문·직전 대화의 질병명 유지/S9 식별자 제거/등록 선택값 미전송은 Q-02 승인대로 명시 |
| AC-02 | iosX64와 기존 G1을 유지하고 iosArm64 기기 framework가 빌드된다. SQLCipher/Whisper와 Core ML 브리지·자산이 대상/최저 OS/링크를 만족한다 | M0 / Q-01·§10.2 / 선행 두 target 가능성 probe 후 제품 두 대상 빌드 exit0. 교차 컴파일은 G1 대체 불가 |
| AC-03 | Intel G1에서 실제 iosX64 테스트 실행·앱 빌드/실행을 확인한다. ARM 교차 컴파일, SKIPPED/NO-SOURCE만으로 통과시키지 않는다. 기존 Android 빌드·공통 자동 테스트와 저장/백업 등 영향 회귀를 유지한다 | M0 / §10.2·기존 G1·MVP §11-14 / 건수·skip·기기/OS·로그 기록 |
| AC-04 | iOS 임베딩 필수 의존성은 ONNX Runtime archive/cinterop 대신 검증된 Core ML 시스템 프레임워크·브리지와 변환 자산이다. SQLCipher/whisper.cpp 및 변환 도구/입력은 실제 출처·버전·해시·라이선스를 고정하고 손상/누락/캐시 실패를 숨기지 않는다 | M0 / §4.5·10.2~3 / 개발 변환 도구와 앱 의존성 분리, 정상/손상·캐시 사례. Android ORT는 후속 pin. 설치/획득 환경 차단과 무결성 FAIL 분리 |
| AC-05 | 원본 RAG 6파일+manifest는 bytes/SHA 그대로 앱에 보존하고, 검증된 Core ML 파생/컴파일 자산과 별도 provenance/무결성 manifest를 추가한다. 원본 canonical manifest를 고치지 않는다. 최종 .app의 파생물도 bytes/SHA·target과 일치하며 누락/복사 실패/stale를 차단한다. golden은 앱에서 제외한다 | M0 / §4.1·10.3 / 입력 디렉터리만 아닌 최종 패키지 목록·해시. Android 기존 빌드 자산 회귀 유지. Whisper 모델은 M4 |
| AC-06 | Ktor 의존성이 있어도 M0·M1에서 HTTP 요청·RelayClient·호스트·토큰·참여자 기능을 활성화하지 않는다. 현행 “라이브러리도 없음” 네트워크 검증과 충돌을 숨기지 않고, Ktor 1개/미승인 API 없음/원음 경로 호출 없음 정책으로 검증을 설계한다 | M0 / §12.3·MVP §11-15 / 의존성·소스·패키지 검사, 실제 호출 0. 기존 제품 AC-05 오프라인 동작 유지 |
| AC-07 | golden의 `tokenizer_cases` **8건**과 `items` **138문항** 모두 `token_ids`가 원소·순서까지 정확히 일치한다. 모델 질의에는 `query: ` 접두어·최대 512토큰·special token 규칙을 적용한다 | M1 / T-RAG-1·§4.3~4.4 / commonTest 8+138 비교, fixture 카운트 검사 |
| AC-08 | 138문항 각각 `bm25_terms`, `mentioned`, `allowed_docs`가 정확히 일치하고 BM25 상위 최대50 결과의 chunk_id 순서가 같으며 모든 점수 절대차 ≤ **1e-3**이다. RRF는 golden e5 목록을 입력받아 top3 순서/점수 동일 조건을 만족한다 | M1 / T-RAG-2·§4.2·4.4 / commonTest, 전 문항별 비교/실패 식별자 |
| AC-09 | 검증된 Core ML iOS 경로에서 138개 질의의 attention-mask 평균 pooling·L2 정규화 벡터가 기존 Python query_vector와 각각 cosine **≥0.999**이다. 기존 324×384 문서 벡터로 계산한 e5 상위50과 RRF top3의 chunk_id 순서가 같고 각 점수 절대차 **≤1e-3**이다 | M1 / T-RAG-3·§4.4·10.3 / 실제 Intel iosX64Test 전수; 선행 검증에서도 같은 138건 비교. ONNX Runtime Core ML EP·CPU fallback 성공은 이 경로 검증 대체 불가 |
| AC-10 | 정상 원본/파생 manifest이면 로드되며 각 원본/파생 파일 SHA 불일치·누락·호환 불가·로드 실패면 검색 결과 없이 질의응답 비활성 결과를 반환한다. 오류를 빈 검색 성공으로 바꾸지 않는다 | M1 / T-RAG-4·§4.1·10.3 / 정상+파일별 손상·누락 및 파생 manifest binding 실패. 제품 오류 UI는 M6 |
| AC-11 | golden 동등성 시험은 전체 topic 활성으로 138문항을 유지하고, 별도 v1 시험은 `enabled_topics=[hypertension]`에서 다른 질환 청크가 BM25/e5/RRF 결과에 없음을 확인한다. 사용자 질환·질문 언급·미선택/빈 질문 조건도 필터를 우회하지 않는다 | M1 / T-RAG-5·§4.2 / commonTest, hypertension 3개 doc와 비활성 5개 topic. 매핑 없는 문서 처리의 원본 계약도 보존 |
| AC-12 | sparse 검색 IDF는 전체 색인, BM25 동점은 색인 순서, e5 동점은 기준 구현의 점수 내림차순, RRF 동점은 chunk_id 오름차순을 재현한다. 부동소수·정렬 차이는 임의 기준 완화 없이 golden 실패로 보고한다 | M1 / §4.2·golden.tie_break / commonTest + iosX64Test |
| AC-13 | 선행 probe와 M0/M1 모두 새 사용자 데이터 수집·외부 전송·보존 변경·참여자 활성화·배포·새 모델이 없다. 기존 합성 golden/공공 자산만 사용한다. 고혈압 외 기능·M2~M7·Android adapter는 이번에 구현하지 않는다 | 전 단위 / 기존 개인정보 경계 / diff·의존성·리소스·실제 호출 경계. Android ONNX는 이후 별도 단계 |
| AC-14 | M1 완료 보고에 동일 후보의 T-RAG-1~5 **모두 PASS**, §4.4 전 항목 전수 결과, 실행 명령·exit code·비교건수·skip·hash manifest·독립 리뷰/QA가 연결된다. 입력 누락, 스킵, 다른 모델 재생성으로 맞추기, 일부 문항 성공은 완료가 아니다 | M1 완료 gate / §12.1·13 / 최종 Code Review와 Basic QA 증거 |

AC-02~06: 02/04/05만 runtime·파생물에 따라 바뀌고 03(실제 Intel G1·Android 기존 회귀)/06(Ktor만 추가, HTTP 실제 호출0)은 유지한다. AC-07~14: 07/08/11/12의 tokenizer·BM25·범위·동점·정렬은 그대로, 09는 Core ML, 10은 파생 자산 실패까지 확장, 13은 선행 검증에도 같은 경계, 14는 같은 최종 M1 후보의 T-RAG-1~5와 독립 리뷰·QA를 계속 요구한다. 8 tokenizer 사례+138문항, 모든 순위/점수 조건·cosine 임계값을 줄이거나 평균/일부 성공으로 대체하지 않는다.

## 선행 검증의 구체 인계·성공/차단 기준

다음 담당: 새 부모 세션의 `carefull_architecture / gpt-6.1-sol/high`, 같은 task의 Architecture attempt3(기존 agent `/root/voice_qa_m0_architecture`와 기록 연결). 다음 단계는 Architecture SKILL을 그 세션에서 읽고 시작한다. 입력은 이 scope/새 candidate manifest, 보존한 Planning attempt2/Architecture attempt2 manifest·design·handoff, 현재 spec/MVP 및 고정 baseline 자산/생성기다. 필요한 코드·도구만 추가 조사하고 과거 전체 로그를 다시 읽지 않는다.

1. 시작 시 새 manifest와 `attempt3-precheck.json`을 대조하고 원본 ONNX·tokenizer·문서 벡터·golden·Python 기준 해시를 고정한다. 원본/변환 소스의 정확한 동일성·출처·가중치·양자화 의미를 증명한다. 다른 checkpoint/모델이나 재양자화 가중치로 조용히 바꾸지 않는다. 필요한 동일 모델 원천이 없으면 정확한 입력 부족을 반환한다.
2. 실제 지원 형식/연산을 확인해 변환 경로·도구/패키지 버전·공식 출처/라이선스·환경·명령·입출력 tensor와 mask·shape(최대512)·정밀도·pooling/정규화 위치를 고정한다. CPU Core ML 경로를 재현 기준으로 사용하고 실제 compute 설정/경로를 기록한다. 속도 ≤100ms는 측정 목표, 정확도 면제 조건이 아니다.
3. 격리 디렉터리에 실제 변환 후 Core ML 컴파일·로드·Intel iosX64 Simulator 실행을 한다. 먼저 golden token_ids+mask로 모델 차이를 분리해 138개 query_vector 각각의 cosine·오차·e5 top50/RRF top3 ID 순서/점수를 기존 벡터와 비교한다. 경계 shape도 확인한다. iOS target/minOS와 iosArm64 컴파일/링크 가능성을 probe하고 실제 기기 추론/서명/설치는 아직 필요하지 않은 작업으로 구분한다. Mac host 추론만으로 실제 Intel Simulator 근거를 대체하지 않는다.
4. 출력에는 원본/파생 hash manifest, 도구/환경 lock·변환 명령/exit/log, 각 문항 결과·min cosine·최대 점수차·실패 ID·총138건/skip, target/OS/브리지 근거와 미실행 항목을 남긴다. 원본 해시의 전후 일치와 독립 검토 가능한 증거를 확정한다. 성공 가능성 제안만 내고 실제 변환 검증을 후속 구현자에게 미루지 않는다.
5. 선행 기술 검증이 충족되면 M0 Core ML 브리지·자산을 설계하고 제품 파일 소유권·테스트 전략·M1 재검증을 인계한다. 지원 연산·브리지 수명/스레딩/오류·파생 무결성 계약은 Architecture 소유, 제품 구현은 Implementation 소유다. 제품 후보는 별도 고정하고 독립 Code Review/Basic QA를 거친다.

| 관찰 | 분류·후속 |
|---|---|
| 도구/버전/필수 원천/권한/Simulator 이용 불가 | BLOCKED_ENV/TOOL/INPUT, NOT_RUN 건수와 원문 exit 보존. 제품 결함·PASS로 표시하지 않는다 |
| 입력과 환경이 유효하나 지원 불가 연산/변환 실패 또는 실제 수치·순위·점수 기준 미달 | 선행 기술 검증 FAIL, 원인 미확인은 UNKNOWN. 재현 로그와 최소 원인을 보존, 제품 runtime 회귀로 단정하지 않는다. 제품 구현 보류 |
| 테스트/harness 자체 오류 또는 중단 | TEST_DEFECT 또는 INTERRUPTED, 근거 보존·수정 후 재검증. 기준 변경·skip 성공 처리 불가 |
| 격리 변환/Intel 추론/138 수치/iosArm64 가능성 충족 | Architecture가 설계를 확정할 근거. 제품 PASS가 아니며 M0 G1·M1 실제 tokenizer/검색·adapter·회귀를 새 후보에서 수행 |

새 모델/가중치·reference 재생성·임계값/G1 완화·외부 전송·배포가 필요한 대안만 제품 결정으로 부모에게 올린다. 도구 버전/브리지 방식/오프라인 캐시 등 routine 기술 선택은 기존 범위 안에서 진행하며 재승인 요청하지 않는다. 변환 실패 시 iOS ONNX C API로 자동 회귀하지 않는다.

## M0 의존성·패키징 영향과 역사 증거

M0 선행 검증 없이 iOS ORT archive/cinterop를 제품에 추가하는 기존 순서는 대체한다. Apple Core ML 브리지·개발용 변환 도구와 원본→파생/compiled 자산의 두 manifest를 설계하고, 원본 RAG 7파일에 파생물과 descriptor만 추가한다. 최종 .app 검사·M1 hash 실패 계약을 함께 확장한다. 자산 크기는 변환 후 실측이며 기존 330MB 추정으로 새 크기를 확정하지 않는다. iOS 원본 ONNX를 빼는 크기 최적화는 이번 범위에 포함하지 않는다. Android 기존 빌드/자동 시험·Ktor core-only/no engine 정책·무승인 HTTP 없음·Whisper M4 모델 시점·SQLCipher 두 target은 유지한다. Whisper의 선택적 Core ML encoder OFF는 e5 runtime 변경과 별개로 유지한다.

Architecture attempt2 B-01은 ORT1.24.2 공식 iOS archive의 검증 TLS 획득 차단(`BLOCKED_ENV`)이었다. **당시 정당한 역사 증거이며 이번 iOS runtime 선택 변경으로 현재 필수 의존성에서 대체**된다. 실패 로그나 NEEDS_CONTEXT 판정은 수정하지 않는다. B-01을 해결·제품 PASS로 표시하지 않으며, 해당 archive를 재시도하는 것이 새 경로의 필수 gate도 아니다. SQLCipher/Whisper 등의 기존 probe 증거는 변하지 않은 부분의 조사 입력이며 새 제품 후보 PASS로 재사용할 수 없다.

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

## 이전 시도 검증 증거(역사 기록; 현재 결과 아님)

재현 명령: 저장소 루트에서 `python3 harness/01-planning/carefull-voice-qa-m0-m1-2026-11-25/inspect_inputs.py`. Python 표준 라이브러리와 기존 순수 Python reference 함수만 사용하며 tokenizer/ONNX 추론·네트워크·build는 실행하지 않는다.

- 초기 입력 검사 exit **1**: 15/16. 담당자가 normalizer 최상위가 Precompiled라고 가정한 검사식이 실제 Sequence 래퍼를 처리하지 못했다. 원 결과는 `input-inspection.attempt1.json`에 보존했다. 이는 제품/모델 결함이 아니다.
- 실제 JSON 구조를 확인하고 검사식을 Sequence(Precompiled→Replace)로 수정한 재실행 exit **0**: **16/16**, skip0. `input-inspection.json`에 6파일 해시/바이트·golden binding/count/schema/tolerance·tokenizer 구조·번들 shape·기존 reference 비교가 있다.
- reference 비교는 scope, BM25 terms, BM25 ranking/score, golden e5 입력의 RRF 각각 **138/138**(총552 비교). Kotlin 구현 T-RAG-1~5 통과가 아니며 토크나이저 token_ids 동등성·벡터 재추론은 미실행이다.
- 문서 검사 첫 실행 exit **1**(7/8)은 정기 전달에 의도적으로 보존한 원문 규칙까지 구문 부분 일치로 금지한 검사 오류였다. 전체 구문 검사로 바로잡고 `validate_planning.py` 재실행 exit **0**, **8/8**, skip0을 확인했다. 최초 결과는 `planning-validation.attempt1.json`에 보존했다. 재현 명령은 `python3 harness/01-planning/carefull-voice-qa-m0-m1-2026-11-25/validate_planning.py`다.
- 위 16/16 입력 검사와 8/8 문서 검사는 **attempt1** 결과다. attempt2에서는 자산 drift가 없어 552 reference 비교·모델/토크나이저 추론·빌드를 다시 실행하지 않는다. 기존 검증 최종 결과는 `planning-validation.attempt1.final.json`에 보존했다.
- attempt2 시작 전 이전 후보 13파일의 manifest 일치(exit0, drift0)는 `attempt2-precheck.json`에 있다. `approved-changes.attempt2.json`은 spec/MVP의 정확한 승인 replacement, before/after hash, snapshot·diff를 연결한다. spec을 초기 read-only baseline 검사에서 통째로 제외하지 않고 원본 해시 확인 후 승인 replacement로만 재구성해 현재와 비교한다. 다른 초기 기준값은 갱신하지 않는다.
- attempt2 재현 명령은 `python3 harness/01-planning/carefull-voice-qa-m0-m1-2026-11-25/validate_resume.py`다. 문서·승인 변경/이전 manifest의 영향 부분만 검사했으며 최종 exit **0**, **16/16**, skip **0**을 `planning-validation.json`에 남겼다. 첫 실행 exit1(15/16)은 비교 대상 경로의 절대/상대 표현을 정규화하지 않은 검사식 오류였고, 정규화 후 승인 외 이전 후보 9파일 drift0을 확인했다. 최초 출력은 `planning-validation.attempt2.initial.json`에 보존했다. 최종 hash는 `candidate-manifest.json`에 기록한다. 외부/사람/기기 실행 검증은 없다.

후속 Architecture는 실제 명령·테스트 파일·실행 환경/fixture·실패 로그 위치·버전/해시와 M0/M1 후보 분리 전략을 정한다. 빌드/테스트는 각각 파일로 로그를 저장하고 exit code·테스트 건수·skip을 보고한다. M0 시점에는 **Ktor 의존성 추가**와 **네트워크 클라이언트 실제 구현/활성화**를 분리한다. 현재 스크립트의 release-apk 네트워크 라이브러리 금지 등은 Ktor 의존성만으로도 충돌하므로, M0가 어디까지 정책 스크립트를 수정할지 Architecture가 명시한다. 호스트가 아직 없으면 임의 호스트를 승인하지 않고 실제 호출 금지 상태/구성 미제공 차단을 검증한다. 무조건 Ktor 문자열을 제외하거나 기존 검사 skip을 성공으로 표시하지 않는다. 완성 클라이언트/호스트/패킷 검증은 M3/M3b/M7 입력이다.


## 이번 시도 검증·후보와 다음 세션

수정 전 Planning attempt2 manifest SHA `e1af48ba61e5c4c386bb361b0c389c30d39c6c28e610773fde82234a1403cb78`: **26/26**, Architecture attempt2 manifest SHA `9fb654e06a9f92ed74571beca90c6ff2369ee69d4eaba3ced87e6c5ceddc95e8`: **324/324**, 모두 drift0/exit0. Architecture의 기존 8/8 integrity 결과도 보존했으며 제품 수치/변환 PASS가 아니다. immutable 이전 manifest/scope/spec/MVP/design/handoff/validation은 `attempt3-prior/`, 해시 인덱스는 `attempt3-precheck.json`에 있다. 이전 후보가 가리키는 scope/spec의 현재 변경은 frozen before로, 나머지 파일은 원래 위치로 검사한다.

현재 baseline은 HEAD `1dfb70f2fa446a392947d31b2fb445b20bdd8b4a` + 기존 dirty/untracked + 이전 승인 변경이며 HEAD diff만으로 후보를 재구성하지 않는다. 초기 전체 git 상태는 `attempt3-prior/git-status.txt`에 보존했다. 변경은 scope/spec와 Planning 증거뿐이며 `approved-changes.attempt3.json`/`spec.attempt3.diff`가 before→승인 변경→after를 연결한다. MVP bytes는 그대로다. 입력 자산/기준 구현은 `baseline-manifest.json`과 기존 Architecture input manifest로 고정하며 재생성/참조 추론을 실행하지 않았다.

재현: `python3 harness/01-planning/carefull-voice-qa-m0-m1-2026-11-25/validate_attempt3.py`. 최종 문서/보존/범위/manifest 검사 결과는 `planning-validation.attempt3.json`, 새 후보는 `candidate-manifest.json`이다. 검사 통과는 문서·무결성만 의미한다. 변환·Core ML/ONNX inference·제품 build/test·실제 Intel G1·iosArm64 framework·Android regression·참여자/배포는 이번 단계 **NOT_RUN**이다. 세부 도구 로그/환경·exit/건수는 다음 실제 실행 담당이 기록한다.

결정 로그: (D3-01) 사용자 승인 iOS Core ML 먼저 실제 검증, Android ONNX 별도 후속. (D3-02) 종전 iOS ONNX C API 필수/Core ML 금지와 B-01 재시도 우선 순서 대체. (D3-03) reference·모델·golden·수치·Q-01/Q-02와 나머지 범위 유지. (D3-04) MVP 변경 불필요, spec 종속 문장만 정합화. (D3-05) 실제 선행 검증은 새 Architecture 담당, 제품 코드는 그 후 Implementation 담당. 기술 불확실성은 검증할 대상이며 Planning 미결정 제품 선택으로 취급하지 않는다.

다음 부모는 이 scope/새 manifest를 확인해 새 Architecture 역할과 파일·격리 빌드/Simulator 실행 소유권을 배정한다. 이 세션에서는 다음 단계를 실행하지 않는다. **READY는 배포 승인이나 Core ML 변환 성공 판정이 아니다.**
