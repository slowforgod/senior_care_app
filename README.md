# Carefull — 시니어 복약·건강 정보 도우미

고령 사용자를 위한 모바일 앱입니다. **약봉투를 찍으면 복약 알람이 만들어지고**, **음성으로 건강을 물으면 승인된 공공 자료(KDCA 국가건강정보포털)를 근거로 짧게 답해** 줍니다.
Kotlin Multiplatform(Compose)으로 iOS·Android를 함께 만들고, 서버는 Cloudflare Workers 하나입니다.

> 이 저장소는 졸업 프로젝트 산출물입니다. 의료 행위·진단·처방을 하지 않으며, 답변은 일반 건강 정보 안내입니다.

## 현재 상태

| 기능 | 상태 |
|---|---|
| 카카오 로그인, 대화·복약 기록 서버 동기화(암호화) | 구현됨 (`main`) |
| 음성 질문 → 건강 정보 답변(STT, 서버 RAG, LLM, TTS) | 구현됨 (`main`) |
| 복약 알람(직접 입력), 아침·저녁 몸 상태 체크인 | 구현됨 (`main`) |
| **약봉투 촬영·갤러리 첨부 → 알람 설정(기기 내 OCR)** | 구현·Basic QA 통과 후보. 검토 대기 중이라 별도 브랜치 `candidate/pill-envelope-ocr` |

---

## 1. 약봉투를 찍으면 알람이 설정되는 방법

사진과 OCR은 **기기 안에서만** 처리하고, 인식이 끝나면 버립니다. 서버·OpenAI로 보내지 않고, 약 이름도 저장하지 않습니다(알람은 시간 정보만 가집니다).

```mermaid
flowchart TD
    A["복약 탭<br/>'약봉투 찍어서 알람설정하기'"] --> B{"촬영 또는<br/>갤러리에서 첨부"}
    B --> C["기기 내 OCR<br/>iOS: Apple Vision (ko-KR)<br/>Android: ML Kit Korean"]
    C --> D["규칙 기반 파서<br/>(commonMain)"]
    D --> E{"복약 정보를<br/>하나라도 찾았나?"}
    E -- 아니오 --> X["거부 팝업<br/>다시 찍거나 다른 사진 선택<br/>또는 직접 입력하기"]
    E -- 예 --> F["확인 화면<br/>사진과 인식값을 나란히 표시"]
    F --> G["사용자가 확인·수정<br/>1일 횟수 · 일수 · 복약시기<br/>(못 읽은 필수값은 빈칸, 진행 불가)"]
    G --> H["식사·취침 시각 정하기<br/>(모든 약봉투가 공유)"]
    H --> I["알람 시각 계산"]
    I --> J["저장 → 로컬 알림 예약<br/>iOS 알림 · Android AlarmManager"]
```

- **무엇을 읽나**: 1일 횟수, 일수, 복약시기(식전·식후·식후 즉시·취침전), 인쇄된 투약표(투약량·횟수·일수). 시럽 1회 ml, 보관(냉장/실온), 약품명은 확인 화면에 보여주기만 하고 저장하지 않습니다.
- **알람 시각 규칙**: 식전 = 식사 30분 전, 식후 = 식사 30분 후, 식후 즉시 = 식사 시각, 취침전 = 취침 30분 전. 약봉투에 분 단위 숫자가 있으면(예: 식후 1시간) 그 값을 씁니다. 응답이 없으면 10분마다 다시 알립니다.
- **안전 장치**: 자동 저장 없음(항상 사람이 확인), 횟수·일수·복약시기를 못 읽으면 추측하지 않고 빈칸으로 두며, 복약시기가 여러 개면 합치지 않고 사용자가 고릅니다. 읽기 어려우면 `직접 입력하기`로 갑니다.
- **여러 약봉투**: 약봉투마다 일정이 따로 생기고(`약봉투 N · M월 D일부터 K일`), 같은 시각이면 알림은 한 번으로 합쳐집니다. 기간이 끝나면 알람만 멈추고 기록은 남으며, 약봉투별·전체 삭제가 가능합니다.

설계 근거: `harness/01-planning/carefull-pill-envelope-ocr-2026-12-09/scope.md`.

---

## 2. 건강 질문에서 정보를 제공하는 방법

핵심 원칙: **모델이 의학 지식을 지어내지 않습니다.** 답은 검색으로 찾은 KDCA 문서 문단만 근거로 만들고, 문장마다 출처를 붙이며, 검사를 통과한 문장만 사용자에게 나갑니다(실패하면 닫는 방식, fail-closed).

![건강 질문 처리 흐름](docs/diagrams/health-question-flow.png)

```mermaid
flowchart TD
    M["마이크 녹음"] --> STT["POST /v1/transcribe<br/>OpenAI gpt-4o-mini-transcribe<br/>원음은 변환 직후 폐기"]
    T["글자 입력"] --> N
    STT --> N["POST /v1/ask<br/>① 정규화"]
    N --> EM{"② 응급 표현?"}
    EM -- 예 --> S1["고정 안전 안내문만 표시<br/>(119·위기 안내), 종료"]
    EM -- 아니오 --> RF{"③ 거절 대상?<br/>진단·처방·용량 변경 등"}
    RF -- 예 --> S2["고정 거절 문구, 종료"]
    RF -- 아니오 --> DE["④ 비식별 처리<br/>이름·전화번호 등 제거"]
    DE --> RAG["⑤ 서버 RAG 검색<br/>bge-m3 임베딩(Workers AI)<br/>KDCA 문서 문단 상위 3개"]
    RAG --> LLM["⑥ LLM 답변 생성 (gpt-6-luna)<br/>검색된 문단만 근거, 2~4문장 대화체"]
    LLM --> OC["⑦ 출력 검사 (문장 단위)<br/>근거 있는 문장 = 출처 라벨<br/>근거 없는 일반 문장 = '일반적인 정보로는,'<br/>위반 시 차단"]
    OC --> UI["⑧ 화면에 문장 표시 + 출처"]
    UI --> TTS["POST /v1/speech<br/>ElevenLabs로 문장별 읽어주기<br/>(실패·오프라인이면 기기 음성)"]
    OC --> H[("대화 기록<br/>서버 DB에 암호화 저장, 7일 후 삭제")]
```

1. **듣기**: 음성은 서버를 거쳐 OpenAI 음성 인식으로 글자가 되고, 원음은 저장하지 않습니다. 오프라인이면 글자 입력을 씁니다.
2. **먼저 막기**: 응급 표현(피를 토함·혈변·약물 과다복용·자해 표현 등)은 모델을 부르기 전에 고정된 안전 안내만 보여주고 끝냅니다. 진단을 요구하거나 약을 바꾸라는 식의 요청은 정해진 거절 문구로 답합니다.
3. **근거 찾기**: 질문에서 개인 식별 정보를 지운 뒤, 국가건강정보포털(KDCA) 문서 6개 질환(고혈압·당뇨병·이상지질혈증·뇌졸중·골다공증·편도염)에서 관련 문단 3개를 의미 검색(bge-m3)으로 찾습니다.
4. **답 만들기**: LLM은 찾은 문단만 보고 짧은 대화체 답을 만듭니다. 사용자의 질환 정보나 계정 정보는 LLM에 보내지 않습니다.
5. **검사 후 전달**: 문장 단위로 출처·금지 표현을 검사하고, 통과한 문장만 화면과 음성으로 나갑니다. 근거가 없는 문장은 "일반적인 정보로는,"으로 시작해 구분하고, 검사에 걸리면 답 대신 안내문을 보여줍니다.
6. **기록**: 사용자가 본 질문과 검사 통과 문장만 암호화해 7일간 보관합니다. 서버 로그에는 질문·답변 본문을 남기지 않습니다.

---

## 3. 전체 파이프라인

### 기술 구성

![기술 구성(계층)](docs/diagrams/tech-stack.png)

### 검색 자료가 만들어지는 과정

![RAG 자료 처리 과정](docs/diagrams/rag-data-pipeline.png)

### 검색 자료의 구조

![RAG 자료 구조](docs/diagrams/rag-data-model.png)

### 요청 흐름

```mermaid
flowchart LR
    subgraph APP["모바일 앱 (Kotlin Multiplatform + Compose)"]
        UI["시니어 UI<br/>큰 글씨 · 큰 버튼"]
        OCR["약봉투 OCR · 파서<br/>(기기 내)"]
        ALM["복약 알람<br/>로컬 알림"]
        CHK["아침·저녁 체크인"]
        DB[("로컬 DB<br/>SQLCipher 암호화")]
        UI --> OCR --> ALM
        UI --> CHK
        ALM --> DB
        CHK --> DB
    end

    subgraph SRV["Cloudflare Workers (relay)"]
        AUTH["/v1/auth/kakao<br/>카카오 토큰 검증 · 세션"]
        ASK["/v1/ask<br/>규칙 검사 → RAG → LLM → 출력 검사"]
        STTR["/v1/transcribe"]
        TTSR["/v1/speech"]
        SYNC["/v1/sync/events<br/>복약 기록 동기화"]
        D1[("D1 데이터베이스<br/>계정 · 동의 · 암호화된 기록")]
        AI["Workers AI<br/>bge-m3 임베딩"]
    end

    KAKAO["카카오 로그인"]
    OAI["OpenAI<br/>STT · LLM"]
    EL["ElevenLabs<br/>TTS"]
    KDCA[("KDCA 건강 문서<br/>사전 처리된 검색 데이터")]

    UI -- 로그인 --> KAKAO
    UI --> AUTH
    UI -- 음성 --> STTR --> OAI
    UI -- 질문 --> ASK
    ASK --> AI
    ASK --> KDCA
    ASK --> OAI
    ASK --> D1
    UI -- 읽어주기 --> TTSR --> EL
    DB <-- 동기화 --> SYNC --> D1
    AUTH --> D1
```

| 구성 | 사용 기술 |
|---|---|
| 앱 | Kotlin Multiplatform, Compose Multiplatform, iOS(SwiftUI 호스트)·Android, SQLCipher |
| 로그인 | 카카오 로그인 → 서버가 토큰 검증 후 자체 세션 발급 (카카오 회원번호·닉네임만 저장) |
| 서버 | Cloudflare Workers + D1 (`relay/`), 요청·응답 본문 무로그 |
| 음성 인식 | OpenAI `gpt-4o-mini-transcribe` |
| 검색 | BM25 + bge-m3 임베딩(Workers AI), 현재 설정은 dense, 상위 3개 |
| 답변 생성 | OpenAI `gpt-6-luna` |
| 읽어주기 | ElevenLabs `eleven_flash_v2_5` (실패 시 기기 TTS) |
| 근거 자료 | KDCA 국가건강정보포털 문서(출처·라이선스는 `research/정보-출처-레지스트리.md`) |

### 개인정보 요약
- 약봉투 사진·OCR 결과: 기기 안에서만 처리, 저장·전송 없음. 약 이름은 저장하지 않음.
- 음성 원본: 서버에서 글자로 바꾼 뒤 폐기.
- 대화 기록: 서버 DB에 암호화 저장, 7일 보존. 복약 기록은 암호화 동기화.
- 탈퇴(`DELETE /v1/me`): 서버의 사용자 데이터를 모두 지우고 카카오 연결도 끊습니다.
- 비밀값(API 키, 서버 시크릿)은 저장소에 없습니다. `relay/.dev.vars.example`, `iosApp/iosApp/Secrets.xcconfig.example`을 참고해 로컬에서 채웁니다(루트 `.env`는 올리지 않습니다).

---

## 저장소 구조

```text
composeApp/        공통(Kotlin) + Android·iOS 소스, 화면·알람·체크인·QA 규칙·동기화
iosApp/            iOS 호스트 앱(Xcode 프로젝트는 scripts/gen-ios-project.rb로 생성)
relay/             Cloudflare Worker: 로그인, /v1/ask(RAG·LLM·검사), STT, TTS, 동기화, D1 마이그레이션
contracts/         동기화 이벤트 계약(JSON Schema)
product/           제품 요구사항(MVP-요구사항.md)
research/          정보 출처 레지스트리, 연구윤리·동의 절차, 평가 세트
docs/              음성 질의응답 명세, Android 설정, 체크인 계획, 빌드 환경, 시험 증거
harness/           단계별(기획→설계→구현→리뷰→QA) 작업 문서와 작업 기록
scripts/           빌드·검증·콘텐츠 수집 스크립트
```

## 빌드·실행

```bash
# 비밀값 파일 만들기 (.env → 각 플랫폼 설정, git 제외 파일)
sh scripts/write-ios-secrets.sh
sh scripts/write-android-secrets.sh

# Android
ANDROID_HOME=~/Library/Android/sdk ./gradlew :composeApp:assembleDebug

# iOS: scripts/gen-ios-project.rb로 Xcode 프로젝트 생성 후 iosApp 열기
# 서버
cd relay && npm install && npm test
```

자세한 설정은 `docs/android-setup.md`, `docs/build-toolchain.md`, `relay/README.md`를 보세요.

> 참고: `docs/voice-qa-pipeline-spec.md`는 초기(온디바이스 Whisper·기기 RAG) 설계가 남아 있습니다. 문서 맨 앞 §0a의 표가 본문보다 우선하며, 현재 구조는 이 README의 그림이 기준입니다.
