# 어르신 진료 후 케어 서비스 설계 명세

## 1. 승인된 설계 요약

이 서비스는 의사 진료 후 어르신이 측정값·복약·생활 상태를 기록하고 다음 진료를 준비하도록 돕는 비공개 연구용 Android 앱이다. 첫 MVP는 고혈압과 당뇨병 흐름을 개발자 검증용으로 준비하며, AI는 진단·위험도 확정·처방 변경을 수행하지 않는다. 실제 참여자 노출은 기관의 연구윤리·IRB 판단과 적용 동의 절차, 질병별 전문가 검토를 마친 뒤에만 가능하다.

상세 요구사항은 다음 문서를 함께 사용하되, 충돌 시 아래 소유 문서가 우선한다.

- [MVP 요구사항](../../product/MVP-요구사항.md)
- [고혈압·당뇨병 케어 흐름](../../product/고혈압-당뇨병-케어-흐름.md)
- [데이터·모델·RAG·실험 구현 순서](../../research/데이터-모델-RAG-실험-구현-순서.md)

| 주제 | 소유 문서 |
|---|---|
| 제품 요구사항, 지원 상태, 개인정보·보존·삭제, 제외 범위 | `docs/product/MVP-요구사항.md` |
| 화면 단계, 분기, 예외 처리, 질문 구성 | `docs/product/고혈압-당뇨병-케어-흐름.md` |
| JSON 계약, enum, RAG 평가, 연구 프로토콜 | `docs/research/데이터-모델-RAG-실험-구현-순서.md` |
| 시스템 seam, 도메인 객체, 출시 게이트 | 이 문서 |
| 작업 순서, 파일 경로, 테스트 단계 | `docs/superpowers/plans/2026-09-19-elderly-post-visit-care-mvp.md` |

## 2. 시스템 경계

```text
Galaxy Android 앱
  ├─ Credential Manager + Firebase Auth
  ├─ 온디바이스 한국어 STT / 텍스트 폴백
  ├─ 온디바이스 OCR / 직접 수정·입력 폴백
  ├─ Room 암호화 저장소 + 동기화 큐
  ├─ 알림, 확인 UI, 오프라인 기록
  └─ 진료요약·케어 카드 화면
             │ HTTPS + Firebase ID token
             ▼
응용 서버
  ├─ 사용자 내부 UUID 매핑과 접근 제어
  ├─ 교체 가능한 발화 구조화 모델
  ├─ DocumentSanitizer: 외부 전송 전 필드 최소화·허용 목록 검사
  ├─ JSON Schema 검증
  ├─ 승인 문서의 정적·발췌형 카드와 향후 RAG 정책 게이트
  ├─ 고정형·적응형 질문 선택
  ├─ 진료 준비 요약 생성
  └─ 가명화된 실험 이벤트
             │
             ▼
데이터 저장소
  ├─ 사용자 확정 건강 기록
  ├─ 버전 고정 RAG 문서와 승인 레지스트리
  ├─ 모델·프롬프트 버전
  └─ 가명화된 평가 이벤트
```

## 3. 핵심 설계 결정

### 3.1 구조화 모델과 의료 지식의 분리

구조화 모델은 발화에서 사실 후보만 추출한다. 실제 참여자 문서의 OCR 전문은 첫 달에 서버 또는 외부 모델 제공자에게 전송하지 않고 온디바이스 확인·직접 입력으로 처리하며, 확인 화면 종료 뒤에는 원문 전문을 폐기하고 최소 후보·확정 필드만 암호화 저장한다. 의료 지식은 승인된 RAG에서만 제공하며, 첫 달에는 정적·발췌형 카드와 출처 표시만 검증한다. RAG 검색 실패 시 의료 지식 fine-tuned 소형 모델이 대신 답하지 않는다.

### 3.2 후보와 확정 기록의 분리

모든 AI 결과는 `candidate` 상태로 생성한다. 음성은 후보 입력·수정에만 사용하고, 사용자가 큰 글자 화면의 확정 버튼을 누른 결과만 확인 기록 저장소에 쓴다. 후보 저장소와 확인 기록 저장소는 분리하며, 후보 데이터는 케어·요약·적응형 질문 선택에 사용하지 않는다. 후보 원문, 모델 버전, 사용자의 수정 내역을 추적한다.

### 3.3 질병별 독립 출시 게이트

고혈압과 당뇨병은 합성 데이터에서 아래 첫 세 조건을 검증하면 `validation_only`가 된다. 실제 참여자용 `supported` 전환에는 모든 조건과 연구 참여 전제조건이 필요하다.

- 승인 RAG 자료와 이용 조건 등록
- 허용·금지 답변 유형 정의
- 정적·발췌형 카드의 출처 표시와 UI 통합 테스트 통과
- 질문 목록 전문가 검토
- 안전 규칙과 고정 문구 전문가 검토
- 기관의 연구윤리·IRB 판단 기록과 적용 동의 절차 완료

### 3.4 오프라인 우선 기록

기록 작업은 로컬 트랜잭션을 먼저 완료하고 동기화 이벤트를 생성한다. `event_id`는 재시도 멱등 키이고, `record_id`와 단조 증가 `revision`은 수정 이력의 키다. 서버는 같은 `event_id`를 한 번만 처리하고 다음 유효 revision만 적용한다. 삭제 tombstone은 대기 이벤트를 취소하고 서버가 늦게 도착한 이벤트를 거부하게 한다. RAG와 새 요약 생성처럼 서버가 필요한 기능은 오프라인 상태에서 명확히 보류하며, 이미 저장한 케어 카드·요약은 읽기 전용으로 열 수 있다.

### 3.5 최소 개인정보

Google 계정 정보와 건강 데이터 식별자를 분리한다. 원음은 저장하지 않고, 미확정 원본 이미지는 촬영 시각부터 최대 24시간, 확정 이미지는 기본 7일 후 삭제한다. 앱 시작 시 만료·고아 이미지를 함께 정리한다. 연구·학습·외부 처리업체 전송 동의는 서비스 이용 동의와 분리한다. 외부 처리업체가 정해지기 전에는 실제 참여자 데이터를 그 경로로 보내지 않는다. Android 백업·기기 이전 규칙은 건강 데이터와 이미지를 명시적으로 제외한다.

## 4. 주요 도메인 객체

| 객체 | 핵심 필드 |
|---|---|
| `UserAccount` | internal_user_id, firebase_uid_hash, lock_method |
| `CareEpisode` | episode_id, start_date, optional_visit_date, status |
| `Diagnosis` | raw_name, normalized_code, support_state, confirmation |
| `SourceDocument` | source_document_id, type, local_uri, captured_at, retention_until, status |
| `ExtractionCandidate` | candidate_id, source, fields, model_version, needs_confirmation |
| `MedicationOrder` | drug_name_raw, dose, frequency, timing, period, prn, instruction_raw |
| `MedicationEvent` | scheduled_at, user_result, system_status, confirmed_at |
| `Measurement` | record_id, revision, type, values, unit, measured_at, context, confirmed_at |
| `DailyObservation` | meal, hydration, sleep, energy, discomfort, recorded_at |
| `CareQuestion` | source_module, required, variant, shown_at, answered_at |
| `RagSource` | source_id, disease, version, license, allowed_topics, approval |
| `VisitSummary` | source_record_ids, excluded_ids, user_note, generated_version |
| `ExperimentEvent` | pseudonymous_id, phase, event_type, latency, shown_count, answered_count, skipped_count |

## 5. API 경계

- `POST /v1/structure/utterance`: 인식문을 구조화 후보로 변환
- `POST /v1/structure/document`: 합성 문서 또는 승인된 최소 필드 payload를 문서 후보로 변환. 첫 달 실제 참여자 OCR 전문에는 사용하지 않음
- `POST /v1/sync/events`: `event_id`, `record_id`, `revision`을 가진 확인 기록을 멱등 동기화
- `POST /v1/rag/query`: 질병별 자유 질의 출시 게이트 통과 뒤의 허용 질문 검색
- `GET /v1/care-plan/{episodeId}`: 버전 고정 케어 카드 조회
- `GET /v1/questions/{episodeId}`: 당일 질문 집합 조회
- `POST /v1/summaries`: 확정 기록에서 진료 요약 생성
- `POST /v1/experiments/events`: 가명화된 실험 이벤트 적재
- `DELETE /v1/episodes/{episodeId}`: 인증·재확인 뒤 연관 데이터 삭제

모든 개인 API는 Firebase ID token을 검증한 뒤 내부 사용자 UUID로 권한을 확인한다.

## 6. 실패 시 기본 동작

- 모델 출력이 스키마에 맞지 않음: 후보를 저장하지 않고 수동 입력 제공
- 발화가 모호함: 선택지를 보여주고 임의 실행하지 않음
- RAG 근거 부족, 정책·검색·수용 기준 오류: 답변 보류와 coverage gap 기록
- 네트워크 실패: 허용 기록은 로컬 큐에 저장, 서버 기능은 재시도 안내
- 알림 실패: 복약 결과와 구분된 시스템 상태 저장
- 문서·직접 입력 충돌: 복수 진단 또는 오류 여부 확인
- 삭제 실패: 일부 삭제를 성공으로 표시하지 않고 재시도 가능한 작업 상태 유지
- 전문가 승인 안전 규칙이 비활성: 응급 미감지 고지와 규칙과 독립적인 의료기관·119 연락 동작을 표시

## 7. 검증 기준

- 요구사항 추적표로 모든 MVP 요구사항을 테스트나 수동 검증 항목에 연결한다.
- 구조화 모델은 고정 평가셋에서 기준 모델과 fine-tuned 모델을 같은 지표로 비교한다.
- RAG 자유 질의는 근거 검색, 인용, 금지 답변 차단, 검색 실패 보류, 오류 시 fail-closed를 질병별로 평가한 뒤에만 활성화한다. 첫 달 카드는 발췌형·출처 표시만 검증한다.
- 앱은 공식 단말에서 온디바이스 한국어 지원 검사, 오프라인 기록, `event_id` 중복 방지와 revision 수정, tombstone 차단, 자동 삭제, Android 백업 제외를 검증한다.
- 사용자 연구 결과는 단일 참여자 탐색적 교차 사례로만 해석하며, 가명화가 익명화를 뜻하지 않음을 고지한다.
