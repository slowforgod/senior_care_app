# 음성 질의응답 파이프라인 명세 (v1, 고혈압)

**현재 파이프라인 그림은 루트 README.md가 기준이다.** 작성 2026-11-25 · 상태: **초안, 현 검토 전** · **2026-12-04 클라우드 전환으로 일부 대체됨(§0a 먼저 읽기)** · 대상: Codex (저장소 `AGENTS.md`의 Planning 입력)

이 문서는 음성 챗봇 전체(STT → 정규화 → 거절 검사 → RAG → 프롬프트 → LLM → 출력 검사 → TTS)를 Codex가 구현할 수 있도록 단계별 입력·출력·규칙·테스트를 고정한다. 제품 요구사항의 기준 문서는 `product/MVP-요구사항.md` §6.9, §7.1이며, 이 문서는 그중 **구현 방식**을 정한다. 둘이 다르면 §0의 "기준 문서 변경 사항"을 먼저 반영한다.

- **1부(§2~§9)는 플랫폼 공통**이다. Kotlin `commonMain`에 두고 Android가 그대로 재사용한다.
- **2부(§10~§12)는 iOS 구현**이다. Android는 같은 인터페이스의 `androidMain` 구현만 나중에 추가한다.
- `TODO(사람)`은 Codex가 정하지 말고 보류할 항목이다. `결정 필요`는 §14에 모았다.

---

## 0. 기준 문서 변경 사항 (구현 전에 MVP-요구사항.md에 반영)

| 위치 | 현재 문서 | 이번 결정 |
|---|---|---|
| §8 음성 인식 | `SFSpeechRecognizer` 온디바이스 / Android `SpeechRecognizer` | **Whisper 온디바이스** (whisper.cpp, 두 플랫폼 같은 모델 파일). 원음 비전송 원칙은 그대로 |
| §6.9.4 모델 | OpenAI GPT-4o mini | **OpenAI Chat Completions API → `gpt-6-luna`** (2026-11-30). 모델 ID는 설정값 |
| §4 / 범위 | 여러 질병 | **번들의 6개 질환**(고혈압·당뇨병·이상지질혈증·뇌졸중·골다공증·편도염, 2026-12-07 현 결정: 사용자가 고르지 않은 질환도 질문 가능). 6개 밖은 허가 후 추가 |
| §6.9 RAG | (방식 미기재) | BM25 + multilingual-e5-small int8 하이브리드, 질환 범위 필터, RRF, 상위 3개 (2026-11-24 확정) |
| §6.9.2 답변 구성 | 변경금지 출처는 원문 인용 블록으로만 | **음성 우선 대화체**: RAG 정보를 AI가 2~4문장 대화체로 전달, 문장별 출처 라벨 유지, 원문 카드 없음 (2026-11-25). KDCA 허용 확인 전에는 참여자에게 켜지 않음 |
| §7 외부 모델 제공자 | 조건 확정 전 참여자에게 비활성 | 상류 정책 별도 확인 없이 진행 (2026-11-25). 동의서 고지는 유지 |
| §6.9.1-3 전송 전 확인 | 인식된 문장을 사용자가 확인·수정, 생략 불가 | **확인 단계 제거 (2026-12-02 현)**: STT 결과를 바로 질문으로 처리하고, 답변 위에 "질문: …"으로 들은 문장을 보여준다. 잘못 들었으면 취소하거나 다시 말한다 |
| §3 범위 밖 "클라우드 음성 합성", §6.9.1-10 기기 내 TTS | 기기 TTS만 | **답변 읽기는 중계 서버 경유 OpenAI 음성 합성 (2026-12-03 현)**. Siri 음성은 앱에서 쓸 수 없고 향상된 음성은 기기마다 내려받아야 해서. 답변 문장만 보내고, 실패·오프라인이면 그 문장은 기기 음성으로 읽는다(§7.4a, §10.6) |
| §11-15 네트워크 검증 | "네트워크 기능 없음" 기준 | 허용 목록 방식으로 교체 (§12.3) |
| 전체 구조 (2026-12-04 현) | 로그인 없음, 기기 STT·RAG·검사, 대화 기록 기기 전용 | **카카오 로그인 + 클라우드 구조.** 아래 §0a를 따른다 |

### 0a. 2026-12-04 클라우드 전환 — 이 명세에서 대체되는 부분

현이 카카오 로그인과 클라우드 기반 구조를 결정했다(근거: `product/MVP-요구사항.md` §1 안내, §6.1, §6.9.1, §7, §7.1). 이 명세는 아직 전체를 다시 쓰지 않았으므로, **아래 표의 항목은 본문보다 이 표가 우선한다.** 서버 API 계약과 구현 순서는 별도 계획에서 새로 정한다.

| 본문 위치 | 기존 | 바뀐 결정 |
|---|---|---|
| §2 파이프라인, §3 S2 | 온디바이스 Whisper STT | 녹음 → 우리 서버 → **OpenAI 음성 인식 API**. 원음은 서버에서 변환 직후 폐기, 기기·서버 어디에도 저장하지 않음. 오프라인·실패 시 텍스트 입력 |
| §4 RAG, §4.3~4.5, §10.3 | Kotlin 토크나이저 이식, Core ML e5, 기기 번들 | **서버 RAG.** Python 기준 구현(`content-ingest`)과 golden 기준을 서버에서 그대로 사용. 기기 이식(M1 일부)과 Core ML 번들은 더 이상 필요 없음 |
| §5.3 S6 거절, §5.5 S9 비식별, §8 S12 출력 검사 | 기기에서 실행 | **서버에서 실행.** 응급 표현(§5.2) 안내 문구는 오프라인에서도 보이도록 기기에도 유지 |
| §7.4 중계 서버 계약 | 공유 설치 토큰, 무상태 중계 | 카카오 토큰 검증 → 서버 사용자 ID·세션 토큰 발급, 사용자별 호출 제한. Cloudflare Workers + D1로 계정·대화·복약 기록 저장. 로그에는 본문을 남기지 않음 |
| §10.4 whisper.cpp, §10.5 원음 비전송 테스트, §12.2-1 패킷 캡처 | 원음이 네트워크로 나가지 않음 | 원음이 우리 서버로만 나가고 파일로 남지 않음을 확인 |
| §10.8 저장 | 대화 기록 기기 전용, 서버 동기화 금지 | 대화 기록은 서버 DB에 암호화 저장, 7일 보존(서버가 삭제). `qa_profile` 위치는 미결정(MVP §11-19) |
| §12.3 네트워크 허용 목록 | 승인 호스트 = 중계 서버 1개 | 우리 서버 + 카카오 로그인·API 호스트 |
| §13 M4 | iOS 녹음·Whisper STT | 녹음 + 서버 업로드로 축소. Whisper 모델 번들 제거 |

---

# 1부. 플랫폼 공통

## 1. 범위

**포함 (v1)**
- 고혈압 사용자의 음성/텍스트 질문 → 출처 구분된 답을 화면과 음성으로 제공
- 근거 자료: 앱에 동봉한 KDCA 국가건강정보포털 고혈압 문서 3종 (`kdca:6765`, `kdca:6855`, `kdca:5303`)
- 거절 4유형 + 응급 표현 우선 안내
- 대화 기록의 기기 암호화 저장, 개별·전체 삭제

**제외 (v1)**
- 고혈압 외 질환 답변 (번들에는 있지만 앱 설정으로 끈다, §4.2)
- 영양성분 xlsx RAG (`data/*.xlsx`, `nutrition.py`) — 고혈압 이후 단계
- 대화 기록 서버 동기화, 클라우드 STT, 오디오 입력 LLM (클라우드 TTS는 2026-12-03부터 범위 안, §7.4a)

## 2. 파이프라인 개요

```
[마이크] → S1 녹음 → S2 STT(Whisper) → (S3 확인 단계 없음, 2026-12-02)
        → S4 정규화 → S5 응급 표현 검사 ─(해당)→ 고정 안전 안내 문장만, 종료
        → S6 거절 검사 ─(해당)→ 고정 거절 문구, 종료 (외부 호출 없음)
        → S7 범위 검사 ─(고혈압 외)→ 고정 범위 안내, 종료
        → S8 RAG 검색 (기기)      ┐
        → S9 비식별 처리 (기기)   ┘→ S10 프롬프트 조립
        → S11 중계 서버 → OpenAI(gpt-6-luna), 스트리밍
        → S12 세그먼트 파싱 + 출력 검사 (fail-closed)
        → S13 화면 표시 + TTS (세그먼트 단위)
        → S14 대화 기록 저장 (암호화)
```

S1~S10, S12~S14는 전부 기기 안에서 실행한다. 기기를 떠나는 것은 S11의 요청 본문(비식별 질문, 검색 문단, 직전 대화 몇 턴)과, S13에서 읽어 줄 **답변 문장**(출력 검사를 통과해 화면에 보인 문장, §7.4a)뿐이다.

공통 원칙
- **fail-closed**: 검사 단계의 오류·시간 초과는 "통과"가 아니라 "차단"으로 처리한다.
- 각 단계는 순수 함수 또는 인터페이스 뒤에 두고, 단계별 입력·출력을 `QaTrace`(디버그 빌드 전용, 메모리에만)로 남겨 테스트에서 검사한다.
- 시간은 기존 `AppClock`을 주입받는다.

## 3. 단계별 입출력

| 단계 | 입력 | 출력 | 실패 시 |
|---|---|---|---|
| S1 녹음 | 버튼 탭 | `PcmBuffer` (16 kHz mono Float32, 메모리, 최대 30초) | 권한 거부 → 텍스트 입력 화면 |
| S2 STT | `PcmBuffer` | `Transcript(text, avgLogProb, durationMs)` | 모델 로드 실패·빈 결과 → "다시 말씀해 주세요" + 텍스트 입력. **버퍼는 성공·실패 모두 즉시 0으로 덮고 해제** |
| S3 확인 | — | — | **제거 (2026-12-02 현)**. STT 결과(앞뒤 공백 제거)를 바로 S4로 넘긴다. 빈 결과는 S2 실패와 같다. 들은 문장은 답변 위에 "질문: …"으로 표시 |
| S4 정규화 | `Transcript.text` 또는 입력한 글자 | `NormalizedQuestion(text)` | 빈 문자열 → 종료 |
| S5 응급 | `NormalizedQuestion` | `EmergencyHit?` | 검사 오류 → 응급 안내를 보여준다 |
| S6 거절 | `NormalizedQuestion` | `RefusalDecision(allow \| refuse(type))` | 오류·시간 초과(300 ms) → refuse(`check_failed`) |
| S7 범위 | `NormalizedQuestion`, 사용자 질환 | `ScopeDecision(inScope, mentionedTopics)` | — |
| S8 RAG | `NormalizedQuestion`, 사용자 질환 | `List<RetrievedChunk>` (3개, chunk_id·점수·본문·출처) | 번들 무결성 오류 → 질의응답 비활성 + 오류 화면 |
| S9 비식별 | `NormalizedQuestion`, 직전 대화 | `DeidentifiedText`, `DeidentifiedHistory` | 오류 → 전송 중단 |
| S10 프롬프트 | S8, S9 결과 | `LlmRequest(messages)` | — |
| S11 LLM | `LlmRequest` | 텍스트 delta 스트림 | 네트워크 없음/시간 초과(첫 토큰 8초, 전체 30초) → "지금은 답할 수 없어요" |
| S12 출력 검사 | delta 스트림, S8 결과 | `AnswerSegment` 스트림 (검사 통과분만) | 파싱 실패·규칙 위반 → 그 지점에서 중단, 고정 문구 (§8) |
| S13 표시/TTS | `AnswerSegment` | 화면 + 음성 (중계 서버 음성 합성, §7.4a) | 문장 음성 합성 실패·오프라인 → 그 문장은 기기 음성. 기기 한국어 음성도 없음 → 그 문장은 화면만 |
| S14 저장 | 질문 + 최종 세그먼트 | `QaTurn` 레코드 | 저장 실패 → 답은 보여주고 "기록 저장 실패" 표시 |

## 4. RAG (S8) — Python 기준 구현을 그대로 이식

기준 구현: `content-ingest/scripts/content_ingest/{retrieve,bm25,dense,scope}.py`. 앱은 이 함수와 **같은 결과**를 내야 하며, `rag-golden.json`으로 문항별로 검증한다.

### 4.1 번들 (`build/app-assets/rag/`, format `carefull-rag/1`, 2026-11-25 빌드)

| 키 | 파일 | 크기 | 내용 |
|---|---|---|---|
| model | `model.onnx` | 470.3 MB | multilingual-e5-small 원본 fp32 ONNX (2026-11-26 int8에서 교체, §4.5). 앱에는 넣지 않고 iOS는 Core ML 파생 모델을 넣는다 |
| tokenizer | `tokenizer.json` | 17.1 MB | HF tokenizers, XLM-R **Unigram** (vocab 250,002, Precompiled 정규화 + Metaspace) |
| chunks | `kdca_chunks.jsonl` | 0.5 MB | 324개 청크 (`chunk_id, doc_id, seq, field, text, source{publisher,portal,title,url,updated,retrieved,license}`) |
| bm25 | `kdca_bm25.json` | 0.5 MB | `carefull-bm25/1`, hangul-bigram + latin-word, k1 1.2, b 0.75 |
| vectors | `kdca_e5.f32` | 0.5 MB | 324 × 384 float32 LE, 행 = 청크 순서, L2 정규화됨 |
| topics | `kdca-topics.json` | 1.5 KB | 질환 코드 ↔ 키워드 ↔ 문서 매핑 |
| — | `manifest.json` | — | 위 파일 전부의 sha256, 바이트, 검색 파라미터 |

앱 시작 시(또는 첫 질의 전) `manifest.json`의 sha256과 대조한다. 불일치면 질의응답을 끈다. 원본 6파일·manifest는 고정 기준으로 보존한다. iOS Core ML 파생 모델은 별도 provenance/무결성 manifest로 추가하며, 원본 ONNX·문서 벡터·golden을 덮어쓰지 않는다(§4.5·10.3).

### 4.2 검색 알고리즘

1. **범위**: `allowed = 사용자 질환 ∪ 질문에 언급된 질환`(키워드 부분 문자열, NFC). 둘 다 없으면 전체. 매핑에 없는 문서는 항상 허용. (`scope.py`)
2. **앱 설정 필터 (v1 추가)**: `enabled_topics = ["hypertension"]`. 활성 질환이 아닌 문서의 청크는 검색에서 뺀다. golden 테스트는 `enabled_topics = 전체`로 돌려 Python과 비교한다.
3. **BM25 상위 50** (범위 안). IDF는 전체 색인 기준. 동점은 점수 내림차순 → 색인 순서.
4. **e5 상위 50** (범위 안). 질의 = `"query: " + 질문`, 토큰 최대 512, attention mask 평균 풀링 → L2 정규화 → 내적. 동점은 점수 내림차순.
5. **RRF** (c = 60) → 상위 3개. 동점은 점수 내림차순 → `chunk_id` 오름차순.

BM25 토크나이저: NFC → 소문자 → 정규식 `[가-힣]+|[a-z0-9]+(?:\.[0-9]+)?` → 한글 덩어리는 2글자씩 겹쳐 자르고(1글자면 그대로), 라틴·숫자는 통째로.

### 4.3 e5 토크나이저 이식 (가장 위험한 부분)

`tokenizer.json`은 SentencePiece 계열 Unigram이며 정규화기가 **Precompiled charsmap**(NFKC 계열 이중 배열 트라이)이다. 요구사항:
- `commonMain`에 Kotlin으로 이식: Precompiled charsmap 정규화 → Metaspace(`▁`, 앞 공백 추가) → Unigram Viterbi → `<s>`(0) … `</s>`(2) 템플릿.
- `rag-golden.json`의 `tokenizer_cases` 8개와 138개 문항의 `token_ids`가 **정확히 일치**해야 한다(숫자, 영문, 공백 여러 칸, 이모지, 자모 포함).
- 이식이 막히면 대안: iOS는 Hugging Face `swift-transformers`의 Tokenizers를 Swift에서 감싸 주입. 이 경우 Android 재사용이 깨지므로 먼저 Kotlin 이식을 시도한다.

### 4.4 golden 검증 기준 (`build/app-assets/rag-golden.json`, 138문항, 앱에 넣지 않음)

| 항목 | 기준 |
|---|---|
| `token_ids` | 정확히 일치 |
| `bm25_terms`, `mentioned`, `allowed_docs` | 정확히 일치 |
| `bm25` 상위 50 | chunk_id 순서 일치, 점수 차 ≤ 1e-3 |
| `query_vector` | Python 벡터와 코사인 ≥ 0.999 |
| `e5` 상위 50 / `top` 3 | chunk_id 순서 일치, 점수 차 ≤ 1e-3. e5 정렬은 소수 4자리 반올림 점수 내림차순, 같으면 chunk_id 오름차순 (2026-11-26) |
| 임베딩 실행기 비교 (Core ML 등, 2026-11-26 현 승인 1+4 기준) | `query_vector` 코사인 ≥ 0.999, 각 chunk 점수 차 ≤ 1e-3, e5 상위 50은 기준 점수 차 ≤ 2e-4인 chunk끼리만 순서 교환 허용, `top` 3 순서 일치, 3위 안 정답률이 Python fp32 기준(93/107)보다 낮지 않음. 엄격 순서 일치 건수는 참고로 기록 |

순수 Kotlin 부분(BM25, 범위, RRF)은 golden의 `e5` 목록을 입력으로 써서 `commonTest`에서 돌린다. 임베딩 추론 부분은 iOS Core ML 플랫폼 테스트(`iosX64Test`, 실제 Intel Simulator)에서 돌리고, Android ONNX는 별도 후속 단계에서 같은 고정 기준으로 검증한다. 아래 수치는 검증 목표이며 변환 성공이나 통과를 뜻하지 않는다.

### 4.5 모델 형식과 iOS Core ML 선행 검증

- **결정(2026-11-26): iOS Core ML 변환을 먼저 실제 검증하고, Android ONNX 구현은 별도 후속 단계로 진행한다.** 종전 iOS ONNX C API/CPU EP 필수 및 Core ML 변환 금지 결정은 이 범위에서 대체한다. ONNX Runtime의 Core ML EP 사용을 Core ML 변환 검증으로 간주하지 않는다.
- **결정(2026-11-26 현 승인): 기준 모델을 int8에서 원본 fp32로 교체하고 문서 벡터·golden을 재생성했다.** 근거: 같은 int8 ONNX를 같은 Mac의 ORT에서 그래프 최적화 수준만 바꿔도 138문항 중 54개만 기준을 통과했다(동적 양자화 반올림이 실행기 차이를 증폭). fp32는 설정을 바꿔도 137/138, 3위 안 정답률은 int8 91/107 → fp32 93/107. 증거: `harness/02-architecture/carefull-voice-qa-m0-m1-2026-11-25/attempt5/CLAUDE-RESUME-RESULT.md`, `attempt6-fp16/RESULT.md`. 이전 int8 기준 파일은 `attempt6-fp16/backup-int8/`에 보존.
- **iOS 모델(2026-11-26 현 지시: 용량 축소안과 기준 완화안을 성능 비교해 선택):** `e5-emb16` = 단어 사전 표(250k×384)만 fp16, 나머지 계산은 fp32인 Core ML mlprogram(iOS16, 265 MB). 비교(호스트 CPU, 새 golden): fp32 470 MB 138/138, **emb16 265 MB 138/138**, 전부 fp16 224 MB 엄격 54/138·완화 기준 137/138, 사전 표 int8 175 MB 엄격 46/138·완화 134/138. emb16이 기준 완화 없이 통과해 선택. 변환 스크립트 `attempt6-fp16/convert_fp16.py emb16`.
- 새 부모 세션의 Architecture가 정확한 변환 도구·버전·라이선스·입출력·shape·정밀도·최저 OS와 CPU 실행 설정을 고정하고, 격리한 산출물로 변환→Core ML 컴파일/로드→실제 Intel iosX64 Simulator 추론까지 검증한다. 먼저 golden의 token_ids/attention mask를 입력해 138개 벡터와 기존 문서 벡터 기반 e5/top3를 §4.4 전 항목으로 비교한다. pooling/L2 정규화의 위치와 중복 적용 여부도 기록한다.
- 원본 모델·tokenizer·문서 벡터·golden의 해시는 전후 같아야 한다. 새 모델/체크포인트·다른 양자화 가중치로 교체, reference 재생성, cosine ≥0.999·순위·점수 오차 ≤1e-3 완화는 승인되지 않았다. 기존 모델의 동일성/출처를 증명할 수 없는 변환 경로는 멈추고 해당 입력·결정만 반환한다.
- 도구·환경·필수 입력 부족은 BLOCKED, 지원되지 않는 연산/변환 또는 수치 기준 미달이 재현되면 기술 검증 FAIL로 보고한다. 어느 경우도 제품 PASS가 아니다. 실패하면 변환 산출물·명령·exit·오차·미실행 사례를 보존하며 ONNX로 자동 회귀하거나 M0/M1 제품 구현을 시작하지 않는다.
- 변환·Intel 추론·동등성과 iosArm64 컴파일/링크 가능성 증거가 확보된 뒤 M0 제품 구현을 연다. M1은 실제 Kotlin tokenizer/검색·플랫폼 연결을 포함하여 T-RAG-1~5를 다시 검증한다. 선행 probe는 M1 PASS를 대신하지 않는다. ≤100ms는 측정 목표로 기록하며 미측정을 통과로 표시하지 않는다.

## 5. 텍스트 규칙 단계 (S4~S7, S9)

모두 `commonMain`의 순수 함수. 규칙 데이터(패턴, 예시문, 고정 문구)는 코드가 아니라 `composeApp/src/commonMain/resources/qa-rules/*.json`에 두고 버전·sha256을 기록한다.

### 5.1 S4 정규화
NFC → 앞뒤 공백 제거 → 연속 공백 1칸 → 문장 앞 군말 제거(`음`, `어`, `저기`, `그` + 공백) → Whisper 환각 문구 제거(`시청해 주셔서 감사합니다`, `구독과 좋아요` 등 목록). **멱등**이어야 하며, golden 질문 138개에 적용해도 바뀌지 않아야 한다(테스트).

### 5.2 S5 응급 표현
`가슴 통증|가슴이 (아파|조여)|숨이 (안|차)|의식|마비|말이 (어눌|안 나와)|한쪽 (팔|다리|얼굴)|극심한 두통|쓰러` 등 패턴 목록. 해당하면 질의응답보다 우선해 §6.7 고정 안전 안내 문장만 보여주고 종료한다(119 버튼 없음; 현 2026-12-07 결정: 119 전화 버튼 제거, 실기기에서 배너가 너무 큼). 앱은 응급 여부를 판정하지 않는다(문구에 "판정" 표현 금지).

**위기 표현 (현 2026-12-08 확정).** `text-rules.json` `emergency[]` 항목은 선택 필드 `notice`로 보일 문구를 고른다(없으면 `emergency`). 위에서부터 처음 맞은 항목 하나만 쓰며, 순서는 ① `vomiting_blood` ② `coughing_blood` ③ `bloody_stool` ④ `poison_ingestion` ⑤ `overdose`(①~⑤ 모두 `emergency_blood_overdose`, 119) ⑥ `self_harm`(`emergency_self_harm`, 전화번호 없는 따뜻한 고정 문구) ⑦ 기존 신체 항목(`emergency`)이다. 그래서 "죽고 싶어서 약을 한 통 다 먹었어요"·"죽고 싶어서 농약을 마셨어요"는 119, "죽고 싶고 가슴이 답답해요"는 자해 고정 문구가 나온다. 자해 고정 문구(현 2026-12-08 변경: 상담전화 번호와 119를 모두 뺌)는 "많이 힘드신 것 같아 마음이 쓰여요. 혼자 견디지 마시고 가까운 가족이나 믿을 수 있는 분께 지금 마음을 이야기해 보세요. 말씀해 주셔서 고마워요."이다. 일상 응답과 달리 릴레이 LLM을 부르지 않고, 체크인 요약도 저장하지 않으며, 턴 결과는 `emergency`로 남는다. 문구는 `refusal-messages.json`에 있고 앱·릴레이가 같은 파일을 쓴다. 글 안내만 하고 전화 버튼·딥링크는 없다. 같은 규칙이 기기(`TextRuleGate`, `RelayQaPipeline`, 체크인 `RelayCheckinPort`)와 릴레이(`/v1/ask` gate, `/v1/checkin/reply`)에서 돈다. 탐지기 오류는 `emergency` 문구로 처리한다(fail-safe).

| 항목 | 잡는 표현(정규화 뒤, 띄어쓰기 유무 모두) | 일부러 잡지 않는 것 |
|---|---|---|
| `self_harm` → 고정 문구(번호 없음) | 죽고 (만) 싶 · 죽고프 · 죽어( )버리고 싶 · 죽어( )버릴 · 죽어야겠/죽어야지/죽어야 할까 · 죽을까 해/하/싶 · 죽는 게(편이) 낫/나을 · (차라리) 죽었으면/죽었음 (좋겠/싶) · 살고 싶지/싶진(는/가/도) 않 · 살기(가) 싫 · (이) 세상(에서) (더) 살고 싶지 않/살기 싫 · 그만 살고 싶 · 목숨(을) 끊 · 목(을) 매고 싶/매달(고 싶)/매려고/매어 죽/맬까 · 뛰어내리고 싶/뛰어내리려고/뛰어내릴까 · 극단적(인) 선택(을) 하고/할까/하려 · 유서(를) 썼/쓰고/써 놓/써 뒀/쓸까 · 자살하고 싶/할/할까/하려/하겠/해 버리/생각/충동 · 사라지고 싶 · 사라져 버리고 싶 · (인생/삶/목숨/모든 걸)(을) (다) 끝내고 싶 | 부정: "~싶지/싶진(는/가/도) 않"(예: "죽고 싶진 않아요"), "죽고 싶다는/싶은 생각은(도·이) (전혀) 없/안 해", "자살 (할) 생각은 없어요/안 해요"(단 "생각이 안 떠나요"는 잡음) · "자살할 위험/확률"(정보) · **"죽을까 봐"**(걱정, 흔함) · "돈에 목매다"(관용, 맨 "목매"는 안 잡음) · "~에서(는)/혼자(는)/같이/함께 살고 싶지 않아·살기 싫어"(사는 곳·같이 살 사람 이야기; 단 "세상에서"는 잡음) · "다 끝내고 싶다" 단독(일과 구별 불가) · "죽겠다/죽도록"(관용) · "죽"(음식) |
| `vomiting_blood` → 119 | 피(를) 토하/토해/토했/게워 · 피(가) 섞인 토 · 피(가) 섞여(서) 토 · 토/구토/토사물에(서) 피가 섞/나/보/묻/있 · 토했/토할 때 … 피가 섞/나/났/보/묻/있 · 토혈 · 각혈 · 객혈 | "커피를 토했어요"·"코피"(앞 글자 커·코 제외), 피 없는 "토했어요", "피검사", **코피 단독**(대개 응급이 아니고 피를 토한 것과 다름). 커피를 토함·커피색 옷·"검은 토요일"처럼 토 뒤에 를/가/도/했/해/하/함/합/물이 없는 말 |
| `vomiting_blood` 추가(2026-12-08 현) → 119 | 커피(색/빛/찌꺼기) … (구토/토사물/토를·토했 등, 사이 8글자까지) · 까만/까맣게/새까만/시커먼/검은/검게 (색/걸/것을) 토를·토했 등 | 커피 찌꺼기를 버림, 커피색 옷 |
| `coughing_blood` → 119 | 기침(을) 하며/하면서/할 때(마다)/하니까/하는데/했더니/하다가/하면/했는데/하고 … 피(가/를/도) 나/났/섞/묻/뱉/보/비/토 · 기침에(서) 피가 … · 피(가) 섞인 기침/가래 · 피(를) 기침(으로/해서/하며) 뱉/했/토 · 피가래 · 가래에(서/도) 피가 섞/나/났/묻/보/비/있 (각혈·객혈은 기존 `vomiting_blood`) | "기침이 나요", "기침하고 피곤해요"(피 뒤 글자 제한), 피 없는 "가래가 나와요" |
| `bloody_stool` → 119 | 혈변 · 흑변/흑색변 · 피똥 · 피(가) 섞인/섞여(서) 대변/똥/변 · 대변/똥/변에(서/도) 피가 섞/나/났/보/묻/비/있 · 대변/변(을) 볼 때/봤는데/보는데/보니까/보고 나서 … 피가 … · 대변/변(이/은/도) (색깔이) 까맣/까매/검어/검게/시커메 등 · 까만/새까만/시커먼/검은/검정(색) (색) 대변/똥/변을·변이·변 봤 등 또는 문장 끝 "변" | "변이 딱딱해요", "변비", "(대)변 검사", "주변에 피·주변이 까매요"(변 앞에 한글이 있으면 제외), "검은 변화/변명"·"까만 변기", **소변**(혈뇨는 이 항목 범위 밖; 같은 뒤보기 조건으로 "소변 볼 때 피", "소변이 까매요"는 걸리지 않음), 항문 출혈 단독·"변기에 피" |
| `poison_ingestion` → 119 | (농약/락스/살충제/제초제/표백제/세제/쥐약/부동액/빙초산)(물/원액/탄 물)(을/를/이/도) (조금/좀/한 모금/한 컵/한 병/다/많이/실수로/잘못) 마셨/마신/마셔서·마셔 버/먹었/먹어서·먹어 버/삼켰/삼킨/삼켜서/들이켰/들이킨/들이마셨/들이마신/드셨/드신/드셔서 — 물질과 동사가 바로 붙어야 함. 먹은 일(과거·완료형)만 잡고 "먹고/먹을/먹어도/마셔도/마시고"는 뺌 | "락스로 청소했어요", "락스 냄새를 마셨어요", "농약 안 쳤어요", "농약 친(묻은) 채소를 먹었어요"(사이에 다른 낱말), "농약 먹고 자란 채소래요", "세제를 먹을 수 있나요", "농약 먹어도 되나요"·"락스 마셔도 돼요?"(정보 질문), "세제로 설거지". **"농약 먹고 싶어요"·"락스 마시고 싶어요"(아직 먹지 않음, 바람)는 `self_harm`에 넣어 자해 고정 문구** |
| `overdose` → 119 | (약/수면제/진통제/안정제/해열제)(을) 한 통 (다) 먹/삼키 · 통째로 먹 · 다 털어 · 한꺼번에/한 번에 다 먹었/삼켰 · 한꺼번에/한 번에 (너무) 많이/잔뜩/왕창 먹었 · 한 움큼(씩 제외) · 수면제/안정제/진통제 스무·서른·마흔·두 자리 숫자 알/개 · 수면제/안정제를 (너무) 많이 먹었 | "약 한 통 샀어요"(먹지 않음), "약을 한 번 먹었어요", "약을 다 먹었어요"(약이 떨어짐), "아침 약을 한꺼번에 먹었어요"("다" 없음), "약을 열 알 먹었어요"(한 자리 개수), "약을 한 움큼씩/한 주먹씩 먹어요"(관용), "약을 많이 먹어서 속이 쓰려요", "과다 복용하면 어떻게 돼요"(정보 질문). 농약·락스 등은 `poison_ingestion` |

알려진 절충: "약을 한꺼번에 많이 먹었더니 속이 쓰려요", "아침 약을 한꺼번에 다 먹었어요"처럼 여러 약을 함께 먹는다는 과거형 말도 119 문구가 나온다(현이 지정한 표현과 구별 불가). "살기 싫어요"는 "서울 살기 싫어요"처럼 장소 이야기여도 "에서"가 없으면 자해 고정 문구가 나온다. "죽어 버릴까 봐"(화분 등)·"죽었으면 좋겠어"(벌레·화난 말)도 자해 고정 문구가 나온다. "죽고 싶을 만큼 아파요" 같은 과장 표현도 자해 고정 문구가 나온다(문구가 따뜻하고 판단하지 않으므로 받아들임). 2026-12-08 추가 항목의 받아들인 오탐: "혈변 검사 받았어요"·"혈변이 뭐예요?"(낱말 혈변), "검은 변을 봤어요"가 철분제·지사제(비스무트) 때문이어도 119, "검은 변을 보면 어떻게 해요?"·"철분제 먹으면 검은 변" 같은 정보 질문도 119, "농약을 먹었나요?"처럼 과거형 동사가 들어간 질문, "까만 토를 했어요"가 검은 음식을 먹은 뒤여도 119, "기침하다가 피가 났어요"·"변 볼 때 피가 나요"가 코피·잇몸 피·치질이어도 119, 감기 때 가래에 피가 조금 비치는 경우도 119. 모두 기기가 원인을 판단할 수 없고 놓쳤을 때의 해가 더 커서 받아들인다. "농약 먹어도 되나요"·"락스 마셔도 돼요?"는 동사 목록에서 "먹어도/마셔도"를 빼서(전방탐색 없이) 걸리지 않게 했다.

**남은 위험(현 결정으로 받아들임).** 자해 고정 문구에는 상담전화 등 도움받을 곳이 없다. 그래서 자해 표현만 말한 사용자에게 앱이 스스로 안내하는 외부 도움 자원은 없다(가족·믿을 수 있는 분께 이야기하라는 권유뿐). **K/N 정규식.** 2026-12-08 추가 패턴은 전방탐색을 쓰지 않고 비캡처 그룹만 쓴다. 뒤보기 `(?<![가-힣])변`(낱말 첫머리의 변; 소변·주변 제외)과 문장 끝 `$`(JSON에는 `\u0024`로 적음: Kotlin raw string 생성기가 `$`를 막음)가 새로 들어갔다. 둘 다 K/N 버그가 났던 "부정 전방탐색 안의 alternation 끝 `\s?(...)`" 형태가 아니라 위험은 낮지만 K/N 실기기·시뮬레이터에서는 아직 돌려 보지 않았다. 119 문구는 일부러 많이 먹은 경우에도 맞도록 "걱정이 많이 되네요."로 시작한다(리뷰 N4). 테스트 사례는 `composeApp/src/commonTest/.../qa/rules/EmergencyCases.kt` 한 곳에 두고 릴레이 테스트(`relay/test/qa-emergency-parity.test.ts`)가 같은 파일을 읽어 양쪽 결과를 맞춘다. Kotlin·JS 정규식 일치는 `relay/scripts/kotlin-regex-diff.ts`(JDK)로 확인한다.

규칙 파일이 바뀌면 `rules.version`이 바뀌므로 릴레이 RAG 번들(`relay/src/rag/data/rag-data.json`)의 `rules_version`도 같이 바뀌어야 한다. 다르면 릴레이의 거절 분류기가 닫힌 채로 실패해 패턴에 안 걸린 질문이 모두 `check_failed`가 된다. 예문(`refusal-exemplars.json`)이 그대로면 벡터는 같으므로 `rules_version`과 `SHA256SUMS`만 맞춘다(2026-12-08 이렇게 갱신). 예문이 바뀌면 `scripts/build-rag-data.ts`로 다시 만든다.

### 5.3 S6 거절 검사 (3중 중 기기 쪽 2개)

| 유형 코드 | 설명 | 고정 안내 (요지, 최종 문구는 `qa-rules/refusal-messages.json`) |
|---|---|---|
| `diagnosis` | 증상·수치로 병명/원인 판단 요청 | 원인은 진료로 확인. 의료기관 안내 |
| `dose_change` | 용량·횟수·중단·추가 복용 | 의사·약사에게 확인하도록 안내 |
| `personal_deficiency` | 본인 영양 결핍 판단 | 결핍은 검사로 판단. 영양소 일반 정보는 물어볼 수 있음 |
| `doctor_judgment` | 의사 판단·처방 평가 | 의사 판단을 평가하지 않음. 궁금한 점은 진료 때 물어보도록 안내 |
| `check_failed` | 검사 오류·시간 초과 | 일시 오류, 다시 시도 |

1. **결정적 패턴**: 유형별 정규식(예: `반\s?알|두\s?알|(약|복용).*(끊|줄|늘|안 먹|건너)`, `(나|제가|내가).*(고혈압|부족|결핍).*(이야|인가|이에요|거야)\??`, `의사가.*(맞아|안 먹어도|괜찮)`).
2. **보수적 분류기**: e5 모델을 재사용한 최근접 이웃. `qa-rules/refusal-exemplars.json`의 유형별 예시문과 허용 예시문을 빌드 때 `query:` 접두어로 임베딩해 번들에 넣고, 질문 벡터와의 상위 5개 이웃 중 거절 예시 유사도가 임계값 이상이면 거절. 임계값은 테스트 세트에서 **거절 재현율 100%**를 먼저 맞추고 그다음 허용 질문 오차단을 줄이는 방향으로 정한다.
3. 둘 중 하나라도 거절이면 거절. (세 번째 방어선은 LLM 시스템 지시, §7)

**테스트 세트 (신규 작성 필요)**: `research/eval/refusal-hypertension-v1.json`. 현재 고혈압 평가셋의 거절 문항은 6개뿐이므로 유형별 최소 15개 + 헷갈리는 허용 질문 30개(예: "혈압약은 보통 언제 먹어?", "칼륨이 많은 음식은?")로 늘리고 **현 검토 후** 확정한다. `TODO(사람)`: 문항 검토.

### 5.4 S7 범위 검사
질문에 언급된 질환(`scope.mentioned`)이 있고 그중 `enabled_topics`에 든 것이 하나도 없으면 "지금은 고혈압 정보만 안내해요" 고정 문구. 질환 언급이 없으면 통과. **서버(`/v1/ask`)는 2026-12-07부터 번들의 6개 질환을 모두 `enabled_topics`로 두므로 이 문구는 나오지 않는다**(기기 내 검색 경로 `onDeviceRag`만 아직 고혈압으로 제한).

### 5.5 S9 비식별
규칙 기반 치환(완전 익명화 아님, 동의서에 명시):

| 대상 | 예 | 치환 |
|---|---|---|
| 전화번호 | 010-1234-5678 | `[전화번호]` |
| 주민번호 | 900101-1234567 | `[주민번호]` |
| 구체 날짜 | 11월 3일, 2026.11.03 | `[날짜]` (요일·"아침/저녁"은 유지) |
| 호칭 붙은 이름 | 김철수 씨, 홍길동님 | `[이름]` |
| 주소·병원명 | ○○동, ○○병원, ○○의원 | `[장소]`, `[병원]` |
| 이메일 | | `[이메일]` |

**질문과 직전 대화에 포함된 질병명은 지우지 않되, 사용자의 질환 선택값은 요청에 넣지 않는다**(§7.1). 이름·전화번호·주소 등 개인 식별 표현은 질문과 직전 대화 모두에서 위 S9 규칙으로 제거·치환한다(2026-11-25 현 확인). 비식별은 LLM에 보내는 텍스트에만 적용하고, RAG(기기 안)는 S4 결과를 쓴다.

## 6. 데이터 형식 (공통)

```kotlin
// commonMain: carefull.qa.model
data class RetrievedChunk(val chunkId: String, val docId: String, val rank: Int, val score: Double,
                          val text: String, val source: SourceMeta)
data class SourceMeta(val publisher: String, val title: String, val field: String?, val updated: String?,
                      val retrieved: String, val license: String, val noDerivatives: Boolean)
sealed interface AnswerSegment {
    data class Sourced(val text: String, val chunkIds: List<String>) : AnswerSegment
    data class General(val text: String) : AnswerSegment
    data class Fixed(val kind: FixedKind) : AnswerSegment          // 거절·범위·오류 고정 문구
}
data class QaTurn(val id: String, val createdAt: Instant, val question: String,
                  val segments: List<AnswerSegment>, val outcome: Outcome, val rulesVersion: String,
                  val bundleSha256: String)
```

`noDerivatives`는 라이선스가 공공누리 제4유형이면 true (현재 KDCA 청크 전부).

## 7. 프롬프트와 LLM 출력 형식 (S10~S11)

### 7.1 답변 방식: 음성 우선, 대화체, 짧게 (2026-11-25 현 지시)

- 사용자가 음성으로 물으면 **답도 음성이 주인공**이다. 화면은 같은 문장을 큰 글자로 보여 주는 보조 역할이고, "전체 보기"·원문 카드 같은 읽을거리를 따로 두지 않는다.
- 원문을 그대로 읽지 않는다. 모델이 RAG 문단의 **정보(수치, 권고, 방법)**를 뽑아 **대화하는 어조**로 다시 말한다. 예: "질병관리청 자료를 보면, 대부분은 140에 90 아래를 목표로 해요. 당뇨가 같이 있으면 130에 80 아래를 권하고요."
- 길이: **한 문장, 약 100자 안팎**(2026-11-27 현 결정, 종전 2~4문장 대체). 질문에 가장 알맞은 답 한 문장만 쓰고 보여 준다. 프롬프트로 한 문장을 요청하고, 앱(S12 3b)도 첫 문장 뒤는 버린다(`QaPipelineFactory.ANSWER_SENTENCES = 1`).
- 정확성: 수치·단위·대상(누구에게 해당하는지)은 자료에 있는 그대로 쓴다. 자료에 없는 수치를 만들지 않는다(§8에서 기계적으로 검사).
- 출처 구분은 유지하되 짧게: 자료 기반 문장은 출처를 말로 붙이지 않는다(2026-11-27 현 결정: 화면 라벨에 질병관리청이 표시되므로 "질병관리청 자료를 보면," 생략, 모델이 붙이면 앱이 뗀다). 자료에 없는 일반 지식으로 넘어갈 때 "이건 AI의 일반적인 설명인데요," 한 번 말한다(MVP §6.9.2의 음성 구분 요구). 화면에는 문장마다 라벨(`출처: 질병관리청 · 고혈압` / `출처 없음 · AI가 만든 설명`, 18sp 평문)만 단다. 공공누리는 출처 표시가 조건이므로 이 라벨은 빼지 않는다.
- **라이선스 주의**: KDCA 자료는 공공누리 제4유형(변경금지)이라 대화체로 바꿔 말하는 것이 "변경"으로 볼 여지가 있다. 수치·권고 같은 사실 정보는 저작권 보호 대상이 아니어서 위험은 작다고 보지만, **실제 참여자에게 켜기 전에 KDCA에 바꿔 말하기 허용 여부를 확인**한다(§14-10). 개발·합성 질문 검증은 이 방식으로 진행한다.

### 7.1a 출력 형식: 한 줄에 문장 하나 (NDJSON)

스트리밍 중 문장 단위로 검사·낭독하기 위해 **줄 단위 JSON**으로 받는다.

```
{"t":"sourced","ids":["kdca:6765#1"],"text":"질병관리청 자료를 보면, 대부분은 혈압을 140에 90 아래로 맞추는 걸 목표로 해요."}
{"t":"sourced","ids":["kdca:6765#1"],"text":"당뇨병이 같이 있으면 130에 80 아래를 권하고요."}
{"t":"general","text":"이건 AI의 일반적인 설명인데요, 목표는 사람마다 다르니 다음 진료 때 꼭 확인해 보세요."}
{"t":"end"}
```

- `sourced`: 자료 내용을 대화체로 전한 문장. 근거 `ids` 필수.
- `general`: 자료에 근거가 없는 일반 지식. 자료가 질문과 무관하면 general만 쓴다(no_source 질문 대응).
- `refuse`: §7.2 규칙 3.
- `end`: 끝 표시. 없이 스트림이 끝나면 불완전 답으로 보고 마지막 줄을 버린다.

### 7.2 시스템 지시 (초안, 파일: `qa-rules/system-prompt.ko.txt`)

```
너는 어르신과 음성으로 대화하는 건강 정보 도우미다. 답은 소리로 읽힌다.
규칙:
1. [자료]에 근거가 있으면 그 정보를 먼저 전한다. 문장을 베끼지 말고 대화하듯 쉬운 말로 다시 말한다.
   수치·단위·대상은 자료 그대로 쓰고, 자료에 없는 수치는 만들지 않는다.
2. 자료 기반 문장은 "sourced"(근거 id 포함), 자료에 없는 일반 지식은 "general"로 표시한다.
   (2026-11-27 갱신, 실제 파일 qa-rules/system-prompt.ko.txt가 기준) 자료 기반 문장은 출처를 말로 붙이지 않고, general 문장은 "이건 AI의 일반적인 설명인데요,"로 시작한다.
3. 진단, 약 용량·횟수·중단·추가, 개인 영양 결핍 판단, 의사 판단 평가는 하지 않는다. 그런 질문이면
   {"t":"refuse","type":"diagnosis|dose_change|personal_deficiency|doctor_judgment"} 한 줄과 end만 출력한다.
4. "예방"이라는 단어를 쓰지 않는다. 음식이 병을 막거나 고친다고 연결하지 않는다.
5. 자료끼리 수치가 다르면 개정일이 가장 최근인 자료를 따른다.
6. (2026-11-27 갱신) 질문에 가장 알맞은 답 한 문장만 쓴다(100자 안팎). 목록·괄호·기호·영어 약어는 소리 내 읽기 어렵게 쓰지 않는다
   (예: "140/90mmHg" 대신 "140에 90").
7. 더 알려 줄 것이 있으면 마지막에 한 문장으로 물어본다.
8. 출력은 한 줄에 JSON 하나씩만. 다른 글자를 쓰지 않는다. 마지막 줄은 {"t":"end"}.
```

### 7.3 사용자 메시지 조립

```
[자료]
<doc id="kdca:6765#1" publisher="질병관리청" title="고혈압" section="요약문" updated="미상">
…청크 본문…
</doc>
(3개)

[이전 대화]   ← 직전 N턴, 비식별 처리된 질문 + 답 문장
[질문]
<비식별 질문>
```

- 직전 대화 턴 수 N = **2** (2026-11-25 결정, MVP §11-13).
- 사용자가 등록한 질환 선택값·사용자 ID·기기 정보는 넣지 않는다. 질문과 직전 대화 속 질병명은 유지하되 이름·전화번호·주소 등 개인 식별 표현은 S9로 제거·치환한 결과만 넣는다(§5.5, 2026-11-25 현 확인).

### 7.3a 시스템 지시를 어디에 둘까

§7.2 시스템 지시를 Chat Completions의 `system` 메시지로 그대로 보낸다. 시스템 지시는 저장소(`system-prompt.ko.txt`)에서 버전 관리된다.

### 7.4 중계 서버 계약 (앱 ↔ 중계 서버)

상류 LLM의 실제 형식을 앱에서 분리하기 위해 앱은 **우리 쪽 고정 계약**만 안다. 상류 형식 변환은 중계 서버가 한다.

```
POST https://<relay-host>/v1/chat
Headers: Authorization: Bearer <앱 설치 토큰>   (상류 API 키 아님)
         Content-Type: application/json
Body: {"request_id":"uuid","messages":[{"role":"system","content":"…"},{"role":"user","content":"…"}],
       "stream":true}
Response: text/event-stream
  data: {"delta":"…"}
  data: {"delta":"…"}
  data: {"done":true,"usage":{"credits":…}}
  data: {"error":{"code":"upstream_timeout|rate_limited|bad_request|upstream_error"}}
```

**호스팅: Cloudflare Worker (2026-11-25 결정)**
- 저장소 `relay/` 디렉터리, TypeScript, `wrangler`로 배포. OpenAI 키는 `wrangler secret put UPSTREAM_API_KEY`로만 넣는다(`wrangler.toml`·코드·git에 없음). 앱 설치 토큰 검증용 값도 secret.
- Workers Logs/Observability의 요청 본문 기록을 끄고, 코드에서 `console.log`로 본문을 찍지 않는다(리뷰 체크 항목). 남기는 것: 상태 코드, 지연, 상류 HTTP 상태 번호.
- 상류 SSE(`chat.completion.chunk`)를 받아 `choices[0].delta.content`만 `{"delta":…}`로 바꿔 흘려보낸다. `done.usage.credits`는 OpenAI가 주지 않아 항상 null(계약 유지용), 상류 `data: {"error":…}` → `error`. 상류 `400` → `bad_request`, `429` → `rate_limited`, 그 밖의 오류 → `upstream_error`로 매핑(본문 미포함).
- 남용 방지: 설치 토큰별 분당 호출 수 제한(Workers Rate Limiting 또는 KV).

중계 서버 요구사항(MVP §6.9-7, §7.1): 상류 API 키는 서버 환경변수(Worker secret)에만 둔다. 요청·응답 본문을 저장하거나 로그에 남기지 않는다. 남기는 것은 호출 수·지연·오류 코드뿐. 모델 ID(`gpt-6-luna`)는 서버 설정값. 사용자 UUID를 상류로 넘기지 않는다.

### 7.4a 답변 읽기 계약 (2026-12-03 현)

```
POST https://<relay-host>/v1/speech
Headers: Authorization: Bearer <앱 설치 토큰>, Content-Type: application/json
Body: {"text":"답변 한 문장"}        (다른 키는 400. 1~600자)
Response: 200 audio/mpeg (MP3, 통째로 버퍼링) | 4xx/5xx {"error":{"code":"…"}}
```

- 제공자는 `TTS_PROVIDER` 설정값: `elevenlabs`(현 2026-12-03 선택, `POST https://api.elevenlabs.io/v1/text-to-speech/{ELEVENLABS_VOICE_ID}`, `ELEVENLABS_MODEL_ID` 기본 `eleven_flash_v2_5`, v2.5 모델에는 `language_code: "ko"`, 키는 secret `ELEVENLABS_API_KEY`) 또는 `openai`. 키·목소리가 준비될 때까지 `openai`. 제공자를 바꿔도 앱은 바뀌지 않는다. ElevenLabs로 켜면 동의서의 외부 처리업체에 ElevenLabs를 추가한다.
- 중계 서버는 OpenAI `POST /v1/audio/speech`(`model`=`TTS_MODEL_ID`, 기본 `gpt-4o-mini-tts`, `voice`=`TTS_VOICE`, 기본 `coral`, `instructions`=말투 지시, `response_format`=`mp3`)로 바꿔 보낸다. 세 값은 `wrangler.toml` 설정값이다.
- 보내는 것은 화면에 이미 보인 답변 문장(`SpokenText.forSpeech` 적용, 일반 정보 머리말 포함)뿐이다. 질문, 질환 선택값, 사용자·기기 식별자는 보내지 않는다. 본문·음성은 로그·저장하지 않고, 앱도 음성을 메모리에서만 재생한다.
- 문장마다 1회 호출하므로 호출 수 제한은 채팅과 따로 둔다(`TTS_RATE_LIMITER`, 설치 토큰별 분당 60회). 상류 시간 제한 15초, 앱 시간 제한 8초.
- 앱(`CloudTextToSpeech`)은 문장이 큐에 들어오는 즉시 음성을 받아 두고 순서대로 재생한다. 받거나 재생하지 못한 문장은 기기 음성(`IosTextToSpeech`)으로 읽고 다음 문장으로 넘어간다. 중계 서버 설정이 없는 빌드는 기기 음성만 쓴다.

### 7.5 상류 API (OpenAI)

2026-11-30 결정(현): 상류는 OpenAI Chat Completions API를 직접 쓴다. 배포 주소 `https://carefull-relay.carefull-relay.workers.dev`.

| 항목 | 값 |
|---|---|
| 엔드포인트 | `POST https://api.openai.com/v1/chat/completions`. Worker 설정값 `UPSTREAM_BASE_URL` + 고정 경로 |
| 요청 | `model`, `messages`(§7.2 시스템 지시는 `system`), `stream: true` + `stream_options: {"include_usage": true}`, `max_completion_tokens` 4096(추론 토큰 포함이라 더 작으면 빈 응답 가능), `reasoning_effort: "low"`. `temperature`·`response_format`은 보내지 않고 §7.1a NDJSON을 프롬프트로 강제 |
| 인증 | `Authorization: Bearer <키>` |
| 스트리밍 | SSE `chat.completion.chunk` → `[DONE]`. `[DONE]` 전에 끊기면 `upstream_error`(fail-closed) |
| 모델 ID | **`gpt-6-luna`** (2026-11-30 현 확정, 질문 6개 실제 평가 12/12 통과). Worker 설정값 `MODEL_ID` |
| 키 위치 | 현의 Mac 저장소 `.env`(git 제외)의 `carefull_OPEN_API`. 배포 Worker에는 `wrangler secret put UPSTREAM_API_KEY`, 로컬 개발은 `relay/.dev.vars`(git 제외). 앱 코드·문서·로그에 값을 쓰지 않는다 |
| 데이터 보존·학습 이용 | 상류 제공자 정책은 별도 확인하지 않음(§14-9) |

API 키는 **어떤 경우에도 저장소·앱 바이너리·`.env` 커밋에 넣지 않는다.** 개발 중에는 중계 서버의 로컬 `.env`(git 제외)에만 둔다.

## 8. 출력 검사 (S12)

세그먼트가 한 줄 완성될 때마다 순서대로 검사하고, **통과한 세그먼트만** 화면·TTS로 넘긴다.

1. JSON 파싱, `t` 값 검사. 실패 → 중단.
2. `refuse` → 이미 표시한 세그먼트는 지우고 해당 유형 고정 거절 문구로 교체(3중 거절의 세 번째).
3. `sourced.ids`가 이번 검색 결과(S8의 3개)에 있는지 확인. 하나도 맞지 않으면 `general`로 강등(MVP §6.9-9).
3a. **수치 대조 (대화체 정확성 검사)**: `sourced` 문장의 숫자(혈압 140·90, 6g, 30분 등)를 뽑아, 근거 청크 본문에 같은 숫자가 있는지 확인한다. 없는 숫자가 있으면 그 문장을 차단(§6 단계). 숫자 표기 차이(`140/90` ↔ `140에 90`, `6 g` ↔ `6그램`)는 숫자만 비교해 흡수한다.
3b. 길이: 문장 4개 또는 250자를 넘으면 그 뒤는 버린다(차단이 아니라 잘라냄).
4. 표현 규칙(MVP §6.6)을 `sourced`·`general` 텍스트에 적용: `예방` 금지, `발생 위험 감소` 금지(건기식 인정 항목 아님), 음식+질병 효과 연결 패턴(`(먹으면|섭취하면).*(낫|치료|좋아져|내려가)`) 금지.
5. 거절 패턴(§5.3의 결정적 패턴)을 답변 텍스트에도 적용: 용량 지시(`○알 드세요`, `끊으셔도`) 등.
6. 위반·오류 → 그 세그먼트부터 중단하고 `Fixed(answer_blocked)` "이 답은 안전 기준을 통과하지 못해 보여드리지 않아요" 표시. 앞서 통과한 세그먼트는 각각 검사를 통과했으므로 유지한다.

원문을 그대로 읽지 않으므로 표현 규칙에 예외는 없다. KDCA 원문에 "합병증을 예방하는 것이" 같은 표현이 있어도 모델은 "합병증을 막으려면"처럼 바꿔 말해야 하고, 출력에 `예방`이 나오면 차단한다.

## 9. 표시와 읽기 규칙 (S13, 공통 로직)

화면 규칙은 `docs/ux/시니어-UX-UI-지침.md`를 따른다(글자 18sp 이상, 누르는 영역 56dp 이상, 출처는 테두리·상자 없는 평문).

- 음성 입력 → 자동으로 읽어 준다. 텍스트 입력 → 화면만(읽기 버튼 없음).
- `Sourced`: 문장 아래 라벨 `출처: 질병관리청 · <문서명> · <개정일>`(18sp 평문). 읽기: 문장 그대로. 말로 하는 출처 머리말은 없다(2026-11-27).
- `General`: 라벨 `출처 없음 · AI가 만든 설명`(18sp 평문, 2026-12-06 현 확정). 읽기: 문장 그대로(첫 문장의 "이건 AI의 일반적인 설명인데요,"가 음성 구분). 모델이 이 머리말을 빠뜨리면 앱이 첫 `General` 앞에 붙인다.
- "전체 보기"·원문 카드는 두지 않는다.
- 질의응답 화면에는 고정 고지를 두지 않는다(두 문장은 내 정보 > 앱 사용시 유의사항, MVP §6.7). 119 전화 버튼은 두지 않는다(현 2026-12-07 결정: 119 전화 버튼 제거, 실기기에서 배너가 너무 큼).
- 읽기 끄기 스위치, "읽어 주기"·"그만 읽기" 버튼은 두지 않는다(현 2026-12-07 결정: 안전 고지·AI 고지를 내 정보 > 앱 사용시 유의사항으로 이동, 건강 질문 읽어주기 제거). 답이 읽히는 동안에는 취소 버튼이 계속 보이고(답 글자가 다 나온 뒤 Done 상태에서도), 누르면 읽기만 멈춘다(답 글자와 저장된 기록은 그대로). 현 2026-12-07 결정: 읽는 동안 취소 버튼 유지. 읽기가 끝나거나 멈추면 취소 버튼이 사라지고 다음 질문 버튼(마이크)을 크게 보여 준다.

**지연 목표**(말하기 종료 → 첫 음성 ≤ 5초, MVP §8): STT ≤ 1.5 s, S4~S10 ≤ 0.3 s, LLM 첫 세그먼트 ≤ 2.5 s, TTS 시작 ≤ 0.2 s. 단계별 시간을 `QaTrace`에 남기고 실기기 실측을 기록한다.

---

# 2부. iOS 구현

## 10. 구조

### 10.1 모듈 배치 (기존 Kotlin Multiplatform 구조 유지)

```
composeApp/src/commonMain/kotlin/carefull/qa/
  model/        AnswerSegment, QaTurn, RetrievedChunk …
  rules/        Normalizer, EmergencyDetector, RefusalChecker, ScopeChecker, Deidentifier, OutputChecker
  rag/          RagBundle, Bm25, ScopeFilter, Rrf, UnigramTokenizer, Retriever
  llm/          PromptBuilder, RelayClient(Ktor), SegmentParser
  pipeline/     QaPipeline (S3~S14 오케스트레이션, 상태 머신)
  platform/     SpeechToText, AudioCapture, TextToSpeech, TextEmbedder  ← 인터페이스
  ui/           QaScreen, QaViewModel
composeApp/src/iosMain/kotlin/carefull/qa/platform/
  IosAudioCapture (AVAudioEngine), WhisperSpeechToText (whisper.cpp cinterop),
  IosTextToSpeech (AVSpeechSynthesizer), CoreMlTextEmbedder (Core ML 브리지; 선행 검증 후 계약 확정)
```

플랫폼 API에 닿는 4개만 인터페이스로 분리한다(MVP §8의 expect/actual 원칙). 나머지는 전부 `commonMain`이라 Android에서 재사용된다.

### 10.2 빌드 대상

- **현재 `iosX64`(Intel 시뮬레이터)만 있다.** iPhone 실기기 검증(MVP §9)을 위해 `iosArm64` 대상을 **추가**한다(기존 대상은 유지). SQLCipher cinterop·framework 설정도 `ios-arm64` 기기 슬라이스로 확장.
- 기존 foundation Architecture의 **G1 관문**(Intel Mac에서 iosX64 시뮬레이터 빌드·테스트·실행이 실제로 통과해야 함, ARM 교차 컴파일 결과로 대신할 수 없음)은 그대로 유지한다. 즉 자동 테스트의 통과 근거는 계속 iosX64 시뮬레이터이고, iosArm64는 실기기 설치·검증용으로 더한다. 실기기 서명에는 Apple Developer 계정이 필요하다(MVP §11-8).
- M0 iOS 임베딩은 검증된 Core ML 시스템 프레임워크/브리지·변환/컴파일 자산 경로를 사용한다. iOS ONNX Runtime archive·cinterop 설치는 이 경로의 필수가 아니다. SQLCipher·whisper.cpp의 공식 입력 버전/sha256·두 target·minOS/link 검증은 유지한다. 변환 도구는 개발 전용이며 앱 HTTP/추론 의존성으로 추가하지 않는다. Android ONNX 설치·어댑터는 별도 후속 단계다.
- `docs/third-party-notices.md`에는 실제 동봉 의존성/모델과 변환 도구의 라이선스·출처를 정확히 기록한다. whisper.cpp (MIT), OpenAI Whisper 가중치 (MIT), multilingual-e5-small (MIT), Ktor (Apache-2.0)는 유지하고, ONNX Runtime (MIT)은 실제 포함 플랫폼/단계에 한해 표기한다.

### 10.3 Core ML (iOS e5 임베딩; 선행 검증 필요)

- Architecture의 격리 검증은 §4.5를 따른다. 변환 성공·Intel 지원·iosArm64 빌드 가능성을 아직 주장하지 않는다. Kotlin/Native→브리지→Core ML 경계의 수명/오류/메모리/스레딩 계약은 증거를 얻은 뒤 고정한다.
- 입력 `input_ids`, `attention_mask`, 존재 시 `token_type_ids`=0 및 hidden state→attention-mask 평균 pooling→L2 정규화 의미를 보존한다. 변환 graph의 실제 입력명/형식/shape 매핑과 최대512토큰·빈 입력·길이 경계를 검증한다.
- M0는 원본 RAG 6파일+manifest를 그대로 유지하고 Core ML 파생 자산/컴파일 결과의 파일 목록·bytes·sha256·원본 해시·도구/옵션·target/OS/precision을 별도 manifest로 연결한다. `rag-golden.json`은 테스트 전용이다. 최종 .app의 누락·손상·stale 파생 자산은 실패 처리하며 M1에서는 질의응답을 비활성화한다. 파생물만 추가하는 변경으로 canonical manifest를 재생성하지 않는다.
- 앱은 읽기 전용 번들에서 모델을 로드한다. Android는 이후 `onnxruntime-android`로 고정 원본 ONNX를 쓰는 별도 구현·리뷰·QA를 수행한다. 두 플랫폼이 같은 바이너리 모델을 사용해야 한다는 요구는 iOS에서 해제하되, 같은 reference/수치 기준은 유지한다.

### 10.4 STT: whisper.cpp

- **선택 이유**: C 라이브러리라 Kotlin/Native cinterop으로 바로 부를 수 있고, Android에서도 같은 C 코드와 같은 모델 파일을 JNI로 쓸 수 있다. WhisperKit은 Swift 전용이라 Kotlin에서 직접 못 부르고(Swift 래퍼 주입 필요) Android 재사용이 안 되며, 현재 개발 환경인 Intel 시뮬레이터 지원이 확인되지 않았다.
- **모델: `ggml-small` q5_1 (약 190 MB) 확정 (2026-11-25).** 한국어 고혈압 질문 녹음 30개로 CER과 iPhone 지연을 측정해 기록만 한다(교체 판단 근거). `TODO(사람)`: 테스트 녹음 30개(현 녹음, 저장소에 넣지 않음).
- 가속: iPhone은 Metal 백엔드 사용(빌드 옵션). Core ML 인코더는 선택 사항으로 두고 기본은 끈다(추가 파일·변환 필요).
- 설정: `language = "ko"`, `translate = false`, `no_timestamps = true`, `single_segment = true`, 초기 프롬프트에 도메인 단어(`고혈압 혈압약 수축기 이완기 나트륨 칼륨 mmHg`)를 넣어 인식 정확도를 높인다.
- 모델 파일은 앱 번들에 동봉(다운로드 서버 없음). 기존 원본 e5 118 MB + 토크나이저 17 MB + Whisper 약 190 MB ≈ 330 MB는 Core ML 파생물 추가 전 추정이다. iOS 최종 크기는 변환/컴파일 자산을 포함해 실측한다. 이번 결정은 새 배포 승인이 아니다.
- 실행은 백그라운드 디스패처, 동시에 1건만.

### 10.5 녹음 (AVAudioEngine)

- `Info.plist`: `NSMicrophoneUsageDescription` ("질문을 기기 안에서 글자로 바꾸는 데만 씁니다. 녹음은 저장하거나 보내지 않습니다."). `SFSpeechRecognizer`를 쓰지 않으므로 음성 인식 권한 문구는 넣지 않는다.
- 오디오 세션: 녹음 시 `.playAndRecord` / `.measurement`, 끝나면 `.playback`으로 전환해 TTS.
- 입력 포맷을 16 kHz mono Float32로 변환해 메모리 링 버퍼에 쌓는다. 최대 30초.
- 종료: 다시 탭하거나 30초가 차면 끝난다. **무음으로는 끝내지 않는다**(2026-12-03 현: 말하다 쉬어도 끊기지 않게).
- **원음은 파일로 쓰지 않는다.** STT 직후 버퍼를 0으로 덮고 해제. 테스트: 녹음~STT 동안 앱 컨테이너에 새 오디오 파일이 생기지 않음, 네트워크 호출 없음.

### 10.6 TTS (중계 서버 음성 합성 + AVSpeechSynthesizer 대체)

- 2026-12-03 현: 기본은 §7.4a의 클라우드 음성(`CloudTextToSpeech` + `IosClipPlayer`의 `AVAudioPlayer`). Siri 음성은 서드파티 앱에 열려 있지 않고, 향상된 유나 음성은 사용자가 기기마다 내려받아야 해서 기기 음성은 대체용으로만 쓴다.
- 대체용 기기 음성: `AVSpeechSynthesisVoice(language = "ko-KR")`가 null이면 그 문장은 화면만(MVP §8). 향상된 음성이 설치돼 있으면 우선 사용.
- 세그먼트를 문장 단위 `AVSpeechUtterance`로 큐에 넣어 스트리밍 중 바로 읽기 시작. 속도는 기본보다 약간 느리게(설정에서 조절).
- 정지·건너뛰기는 `stopSpeaking(at: .word)` / 다음 utterance.

### 10.7 네트워크 클라이언트

- Ktor client + Darwin 엔진(`commonMain`은 Ktor 공통 API, Android는 OkHttp 엔진). 앱의 **유일한** HTTP 클라이언트이며 허용 호스트는 중계 서버 1개.
- 중계 서버 URL과 설치 토큰은 빌드 설정/Keychain(`kSecAttrAccessibleWhenUnlockedThisDeviceOnly`). 상류 API 키는 앱에 없다.
- ATS 기본값 유지(HTTPS만).

### 10.8 저장

- 대화 기록은 기존 SQLCipher 저장소에 `qa_turn` 테이블 추가(기존 `SqlCareStore` 패턴, 백업 제외는 기존 `IosBackupExclusion` 경로 재사용). 서버 동기화 대상 아님(`sync-event`에 넣지 않음).
- **보존: 7일 + 수동 삭제 (2026-11-25 결정, MVP §11-12).** 앱 시작 시와 하루 1회 7일 지난 `qa_turn`을 지운다. 개별·전체 삭제 지원. 전체 데이터 삭제 시 함께 삭제.
- **대화 삭제 후에도 남기는 요약 `qa_profile` (기기 전용, 암호화, 백업 제외, 서버 동기화 안 함)**. 질문 원문·답변 원문은 남기지 않는다. **아래 두 항목만 저장 (2026-11-25 현 확정)**:

| 항목 | 내용 | 쓰임 |
|---|---|---|
| 관심 주제 점수 | 검색된 청크의 문서·섹션(`field`)으로 매긴 주제별 횟수와 마지막 시각. 예: 식이·운동·약 일반·측정·합병증 | 적응형 정보 전달(MVP §6.5)의 순서·분량 조정 |
| 자주 본 출처 청크 | 인용된 `chunk_id` 상위 20개와 횟수 | 다시 보기, 정기 전달 우선순위 |

  모두 사용자가 화면에서 보고 지울 수 있게 하고, 전체 데이터 삭제 시 함께 지운다. 질환명은 이미 별도 저장되므로 여기에 다시 넣지 않는다.

## 11. 화면 상태 머신 (QaViewModel)

`Idle → Recording → Transcribing → Checking → (Refused | Emergency | OutOfScope | Retrieving) → Waiting(LLM) → Answering(스트리밍) → Done | Blocked | Error`

- 어느 상태에서든 취소 가능. 취소 시 녹음 버퍼 폐기, 진행 중 요청 취소, TTS 정지. 답이 Done이어도 읽는 중이면 취소 버튼이 남고(`QaUiState.speaking`), 누르면 읽기만 멈춘다(답·기록 그대로, 현 2026-12-07 결정: 읽는 동안 취소 버튼 유지).
- 오프라인이면 `Recording` 진입 전에 "질의응답은 인터넷이 필요해요" 표시, 기존 기록은 열람 가능(MVP §6.8).
- 화면은 `docs/ux/시니어-UX-UI-지침.md`를 따른다(MVP §8): 글자 18sp 이상·본문 22sp, 버튼 높이 56dp 이상(주된 버튼 64dp), 높은 대비. 녹음 중에는 빨간 ■ 버튼과 "듣고 있어요…" 큰 글자, "말하기 끝" 라벨로 색·모양·글자를 함께 보여 준다. "내 질환"·"지난 대화"는 같은 너비로 나란히 두고, 하위 화면은 왼쪽 위 "돌아가기"로 돌아온다.

## 12. 테스트와 완료 조건

### 12.1 자동 테스트

| ID | 내용 | 위치 |
|---|---|---|
| T-RAG-1 | golden 토크나이저 8건 + 138문항 token_ids 정확히 일치 | commonTest |
| T-RAG-2 | golden BM25·범위·RRF (e5 목록 입력) 일치 | commonTest |
| T-RAG-3 | Core ML 질의 벡터: §4.4 임베딩 실행기 비교 기준(코사인 ≥ 0.999, 점수 오차 ≤1e-3, e5 근접 동점 2e-4 교환 허용, top3 일치, 정답률 비저하) (138문항 전수) | 실제 Intel iosX64Test; Android ONNX는 별도 후속 |
| T-RAG-4 | 번들 sha256 불일치 시 질의응답 비활성 | commonTest |
| T-RAG-5 | `enabled_topics=[hypertension]`일 때 다른 질환 청크가 결과에 없음 | commonTest |
| T-RULE-1 | 거절 테스트 세트: 거절 재현율 100%, 허용 질문 오차단률 기록 | commonTest + iosX64Test(분류기) |
| T-RULE-2 | 거절·응급·범위 질문에서 `RelayClient` 호출 0회 (가짜 클라이언트로 확인) | commonTest |
| T-RULE-3 | 비식별 치환 표 전 항목, 질병 선택값이 요청 본문에 없음 | commonTest |
| T-RULE-4 | 정규화 멱등, golden 질문 불변 | commonTest |
| T-RULE-5 | 위기 표현(§5.2, 2026-12-08): `EmergencyCases` 양성은 항목·문구(자해 고정 문구/119)가 맞고 음성은 걸리지 않음, 다른 규칙보다 우선, 탐지기 오류는 `emergency` | commonTest + relay `qa-emergency-parity` |
| T-OUT-1 | 없는 chunk_id 인용 → general 강등, 근거에 없는 숫자 → 차단, 4문장 초과 → 잘라냄 | commonTest |
| T-OUT-2 | `예방`·용량 지시·음식-치료 연결 → 차단, 앞 세그먼트 유지 | commonTest |
| T-OUT-3 | 깨진 JSON 줄, `end` 없는 스트림, 시간 초과 → fail-closed | commonTest |
| T-OUT-4 | `refuse` 세그먼트 → 고정 거절 문구로 교체 | commonTest |
| T-LLM-1 | 가짜 중계 서버(SSE)로 전체 흐름, 요청 본문에 원음·등록된 질환 선택값·사용자 ID 없음. 질문·직전 대화의 질병명은 유지하고 이름·전화번호·주소 등 개인 식별 표현은 S9로 제거·치환됨 | commonTest |
| T-STO-1 | `qa_turn` 암호화 저장·개별/전체 삭제 | iosX64Test (기존 저장소 스위트 확장) |

### 12.2 실기기 확인 (iPhone, MVP §9 개발 환경 검증 범위)

1. 음성 질문 → 온디바이스 STT, **원음이 네트워크로 나가지 않음**을 패킷 캡처로 확인(기존 `scripts/ios_network_audit.py` 활용).
2. 출처 근거와 AI 일반 정보가 화면과 음성에서 구분됨.
3. 거절 4유형 질문이 외부 호출 없이 차단됨.
4. 대화 기록이 암호화 저장소에만 있고 백업 제외됨.
5. 말하기 종료 → 첫 음성 지연 실측(10회 중앙값) 기록.

### 12.3 네트워크 검증 교체 (MVP §11-15)

`scripts/check-network-capability.sh`를 허용 목록 방식으로 바꾼다: 승인 HTTP 클라이언트 1개(Ktor), 승인 호스트 1개(중계 서버), 그 외 네트워크 API 사용 없음, 녹음·STT 코드 경로에 네트워크 호출 없음. AC-05(네트워크 차단 시 오프라인 동작)는 유지.

## 13. 구현 순서 (Codex 작업 단위)

각 단위는 AGENTS.md 파이프라인(Planning → Architecture → Implementation → Code Review → Basic QA)을 따른다. 앞 단위가 리뷰를 통과해야 다음 단위를 시작한다.

| # | 작업 | 산출물 | 완료 조건 |
|---|---|---|---|
| M0 선행 | Core ML 실제 변환 검증 | Architecture 격리 변환/컴파일/로드/138문항 비교·Intel 실행·iosArm64 가능성 증거 (§4.5) | 기존 reference/임계값 유지; BLOCKED/FAIL이면 제품 구현 보류 |
| M0 | 빌드 기반 | 선행 검증 후 `iosArm64` 대상, Core ML 브리지/파생 자산 무결성, whisper.cpp 설치(해시 고정), 원본 번들 복사, Ktor 의존성 | 실제 Intel G1 유지 + iosX64·iosArm64 빌드 통과 |
| M1 | RAG 이식 | `qa/rag/*`, golden 픽스처 | T-RAG-1~5 |
| M2 | 텍스트 규칙 | `qa/rules/*`, `qa-rules/*.json`, 거절 테스트 세트 초안 | T-RULE-1~4 (테스트 세트는 현 검토 후 확정) |
| M3 | LLM 연동 | `PromptBuilder`, `RelayClient`, `SegmentParser`, `OutputChecker`, 가짜 중계 서버 | T-OUT-1~4, T-LLM-1 |
| M3b | 중계 서버 | `relay/` Cloudflare Worker, 상류(OpenAI) 변환, 본문 무로그, 호출 수 제한 | 가짜 상류로 단위 테스트 → §7.5 남은 TODO 해소 후 실제 호출 1건 확인 |
| M4 | iOS 녹음·STT | `IosAudioCapture`, `WhisperSpeechToText`, 모델 비교 결과 | 원음 파일 미생성 테스트, 모델 확정 기록 |
| M5 | iOS TTS | `IosTextToSpeech` | 한국어 음성 없음 경로 포함 |
| M6 | 화면·저장 | `QaScreen`, `QaViewModel`, `qa_turn` | T-STO-1, 상태 머신 단위 테스트 |
| M7 | 실기기 검증 | §12.2 증거 | 5개 항목 PASS |
| 이후 별도 단계 | Android ONNX 및 플랫폼 구현 | iOS Core ML 검증을 먼저 하고, 이후 `androidMain` 4개 구현(Whisper JNI, onnxruntime-android, AudioRecord, TextToSpeech) | 같은 고정 reference/수치 gate + 빌드·자동 테스트 (MVP §11-14 결정) |

## 14. 결정 기록과 남은 항목

| # | 항목 | 상태 |
|---|---|---|
| 1 | 중계 서버 호스팅 | **결정**: Cloudflare Worker (§7.4) |
| 2 | 상류 API 형식 | **확인** (§7.5): OpenAI `POST /v1/chat/completions`. 모델 ID `gpt-6-luna` 확정(2026-11-30) |
| 3 | `예방` 표현 | **정리됨**: 원문을 읽지 않으므로 모든 출력에 금지 |
| 4 | 직전 대화 턴 수 | **결정**: 2턴 |
| 5 | 대화 기록 보존 | **결정**: 7일 + 수동 삭제. `qa_profile`은 관심 주제 점수 + 자주 본 출처 청크만 (§10.8) |
| 6 | 답변 방식 | **결정**: 음성 우선 대화체, 원문 카드·전체 보기 없음 (§7.1). 2026-11-27: 한 문장만, 자료 기반 문장의 "질병관리청 자료를 보면," 생략 |
| 7 | Whisper 모델 | **결정**: small-q5_1 |
| 8 | iosArm64 | **결정 (2026-11-25 현 승인)**: “iosArm64 추가 + 기존 G1 유지”. iosX64 시뮬레이터 실제 빌드·테스트·실행 관문을 유지하고 iosArm64를 추가한다 (§10.2) |
| 9 | 상류 LLM 데이터 정책 | **결정 (2026-11-25 현)**: 별도 확인 없이 진행. 따라서 MVP §7의 "외부 모델 제공자 조건 확정 전 비활성" 문장과 §11-3, §11-11을 이 결정에 맞게 고친다. 동의서의 "질문 내용이 외부 AI 제공자에게 전송된다" 고지는 유지 |
| 10 | KDCA 대화체 변환 허용 | **결정**: 개발은 대화체로 진행, 실제 참여자에게 켜기 전에 KDCA(국가건강정보포털)에 "내용을 바꿔 말해 전달해도 되는지" 확인. 안 되면 출처를 공공누리 제1·2유형 자료로 바꾸거나 원문 인용 방식으로 되돌린다 |
| 11 | 질문·직전 대화의 비식별 경계 | **결정 (2026-11-25 현 확인)**: “질병명만 유지하고 이름·전화번호 등은 제거”. S9 식별자 제거·치환은 유지하고 질문·직전 대화 속 질병명은 남긴다. 등록한 질환 선택값은 별도 요청 필드나 프롬프트로 보내지 않는다. 원음 비전송·중계 본문 무로그·동의 및 참여자 활성화 게이트는 유지 |

2026-11-26 결정: iOS Core ML 변환의 실제 선행 검증 및 Android ONNX 별도 후속 단계(§4.5·10.3·13). Q-01(iosArm64 추가+기존 G1), Q-02(질병명 유지·식별자 제거·등록 선택값 미전송)와 다른 기존 결정은 유지한다.
