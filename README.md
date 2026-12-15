# Carefull — 시니어 복약·건강 정보 도우미

고령 사용자를 위한 모바일 앱입니다. **복약 시간을 입력하면 알람으로 알려 주고**, **음성으로 건강을 물으면 승인된 공공 자료(KDCA 국가건강정보포털)를 근거로 짧게 답해** 줍니다.
Kotlin Multiplatform(Compose)으로 iOS·Android를 함께 만들고, 서버는 Cloudflare Workers 하나입니다.

> 이 저장소는 졸업 프로젝트 산출물입니다. 의료 행위·진단·처방을 하지 않으며, 답변은 일반 건강 정보 안내입니다.

## 현재 상태

| 기능 | 상태 |
|---|---|
| 카카오 로그인, 대화·복약 기록 서버 동기화(암호화) | 구현됨 (`main`) |
| 음성 질문 → 건강 정보 답변(STT, 서버 RAG, LLM, TTS) | 구현됨 (`main`) |
| 복약 알람(직접 입력), 아침·저녁 몸 상태 체크인 | 구현됨 (`main`) |

---

## 1. 복약 알람을 설정하는 방법

복약 탭에서 사용자가 직접 입력합니다. 복약 일정은 **여러 개**(진행 중 5개까지) 둘 수 있고, 일정마다 기간·하루 횟수·알림 시각이 따로입니다. 일정 하나를 정하는 화면은 한 화면에 한 가지만 묻는 3단계입니다. 알람은 시간 정보만 가지며 약 이름·용량은 저장하지 않습니다.

![복약 알람 구조](docs/diagrams/medication-alarm-structure.png)

```mermaid
flowchart TD
    A["복약 탭 · 내 복약 일정<br/>일정 N · M월 D일부터 K일"] --> B["새 복약 일정 추가 / 고치기"]
    B --> C["1/3 약 먹는 기간<br/>시작일 · 며칠 동안 또는 종료일 없음"]
    C --> D["2/3 하루에 몇 번<br/>(최대 6번)"]
    D --> E["3/3 알림받을 시간<br/>횟수만큼 시각 입력"]
    E --> F["저장 → 목록으로 돌아감 → 로컬 알림 예약<br/>iOS 알림 · Android AlarmManager"]
    F --> G["알림에서 바로 기록<br/>약 먹음 · 약 안 먹음 · 기억이 안남"]
```

- **일정 목록**: 일정마다 카드(이름·알림 시각, `고치기`, `이 일정 알람 지우기`)가 있고, 끝난 일정은 "끝난 일정"으로 접혀 내려갑니다. 진행 중 일정이 5개면 추가 대신 안내가 나옵니다.
- **같은 시각은 알림 하나**: 두 일정이 같은 시각이면 알림이 한 번 울리고 "약 드실 시간이에요 (일정 1·일정 2)"처럼 일정 번호만 보여 줍니다(약 이름 없음). 알림의 버튼은 그 시각에 아직 답하지 않은 일정에 같은 결과를 기록하고, 앱에서 이미 따로 답한 일정은 바꾸지 않습니다.
- **다시 알림**: 셋 중 하나를 누르기 전까지 10분마다 다시 알립니다. 같은 시각의 일정 중 답하지 않은 일정이 남아 있을 때만, 그 일정만 적어 알립니다.
- **기간 종료**: 종료일이 지나면 그 일정의 알람을 해제하고(앱을 열 때 적용되므로, 종료일 없는 일정과 같은 시각이면 앱을 열기 전까지 대체 매일 알람이 울릴 수 있고, 같은 시각에 진행 중인 일정과 나중에 시작하는 종료일 없는 일정이 있으면 시작 전에도 "약 드실 시간이에요"로 울릴 수 있습니다), 종료일 전날 "일정 N 복약 기간이 내일 끝나요"를 일정마다 한 번 알립니다.
- **일정 지우기**: `이 일정 알람 지우기`는 그 일정의 알람과 아직 오지 않은 시간을 지우고, 오늘 목록에서도 뺍니다. 지금까지 남긴 복용 기록은 앱 안에 저장돼 있습니다.
- **모든 기록 지우기**: 목록 맨 아래에서 복약 일정, 식사 시간, 복용 기록을 한 번에 지울 수 있습니다.
- **iOS 알림 상한**: 대기 알림 64개를 넘지 않도록 시각마다 알림 하나(매일 반복 또는 날짜별)를 만들고, 일정이 곧 끝나거나 시작하는 시각만 날짜별로 둡니다.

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
        ALM["복약 알람<br/>로컬 알림"]
        CHK["아침·저녁 체크인"]
        DB[("로컬 DB<br/>SQLCipher 암호화")]
        UI --> ALM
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
- 복약 알람: 시간 정보만 저장. 약 이름·용량은 수집하지 않음.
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
