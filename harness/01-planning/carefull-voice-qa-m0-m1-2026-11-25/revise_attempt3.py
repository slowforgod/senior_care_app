"""Approved Planning revision only. No conversion, inference, network or product writes."""
from pathlib import Path
import json,hashlib,difflib
p=Path(__file__).resolve().parent
old=(p/'attempt3-prior/planning/scope.md').read_text()
spec_before=(p/'attempt3-prior/spec.before.md').read_text();spec=spec_before
replacements=[]
def rep(before,after):
 global spec
 assert spec.count(before)==1, before[:100]
 spec=spec.replace(before,after);replacements.append({'before':before,'after':after})
rep('앱 시작 시(또는 첫 질의 전) `manifest.json`의 sha256과 대조한다. 불일치면 질의응답을 끈다.','앱 시작 시(또는 첫 질의 전) `manifest.json`의 sha256과 대조한다. 불일치면 질의응답을 끈다. 원본 6파일·manifest는 고정 기준으로 보존한다. iOS Core ML 파생 모델은 별도 provenance/무결성 manifest로 추가하며, 원본 ONNX·문서 벡터·golden을 덮어쓰지 않는다(§4.5·10.3).')
rep('ONNX가 필요한 부분은 플랫폼 테스트(`iosX64Test`, 이후 Android)에서 돌린다.','임베딩 추론 부분은 iOS Core ML 플랫폼 테스트(`iosX64Test`, 실제 Intel Simulator)에서 돌리고, Android ONNX는 별도 후속 단계에서 같은 고정 기준으로 검증한다. 아래 수치는 검증 목표이며 변환 성공이나 통과를 뜻하지 않는다.')
start=spec.index('### 4.5 모델 형식과 iOS 실행 가능 여부');end=spec.index('\n## 5.',start)
rep(spec[start:end],'''### 4.5 모델 형식과 iOS Core ML 선행 검증

- **결정(2026-11-26): iOS Core ML 변환을 먼저 실제 검증하고, Android ONNX 구현은 별도 후속 단계로 진행한다.** 종전 iOS ONNX C API/CPU EP 필수 및 Core ML 변환 금지 결정은 이 범위에서 대체한다. ONNX Runtime의 Core ML EP 사용을 Core ML 변환 검증으로 간주하지 않는다.
- 고정 기준은 기존 `model_int8_pc.onnx`(동적 int8 채널별 양자화), tokenizer, 324×384 문서 벡터, 138문항 `rag-golden.json`과 Python reference다. `DynamicQuantizeLinear`·`MatMulInteger` 등 실제 그래프의 변환 지원 여부는 **미검증**이다. 지원되지 않는 변환을 성공한다고 가정하지 않는다.
- 새 부모 세션의 Architecture가 정확한 변환 도구·버전·라이선스·입출력·shape·정밀도·최저 OS와 CPU 실행 설정을 고정하고, 격리한 산출물로 변환→Core ML 컴파일/로드→실제 Intel iosX64 Simulator 추론까지 검증한다. 먼저 golden의 token_ids/attention mask를 입력해 138개 벡터와 기존 문서 벡터 기반 e5/top3를 §4.4 전 항목으로 비교한다. pooling/L2 정규화의 위치와 중복 적용 여부도 기록한다.
- 원본 모델·tokenizer·문서 벡터·golden의 해시는 전후 같아야 한다. 새 모델/체크포인트·다른 양자화 가중치로 교체, reference 재생성, cosine ≥0.999·순위·점수 오차 ≤1e-3 완화는 승인되지 않았다. 기존 모델의 동일성/출처를 증명할 수 없는 변환 경로는 멈추고 해당 입력·결정만 반환한다.
- 도구·환경·필수 입력 부족은 BLOCKED, 지원되지 않는 연산/변환 또는 수치 기준 미달이 재현되면 기술 검증 FAIL로 보고한다. 어느 경우도 제품 PASS가 아니다. 실패하면 변환 산출물·명령·exit·오차·미실행 사례를 보존하며 ONNX로 자동 회귀하거나 M0/M1 제품 구현을 시작하지 않는다.
- 변환·Intel 추론·동등성과 iosArm64 컴파일/링크 가능성 증거가 확보된 뒤 M0 제품 구현을 연다. M1은 실제 Kotlin tokenizer/검색·플랫폼 연결을 포함하여 T-RAG-1~5를 다시 검증한다. 선행 probe는 M1 PASS를 대신하지 않는다. ≤100ms는 측정 목표로 기록하며 미측정을 통과로 표시하지 않는다.
''')
rep('OrtTextEmbedder (onnxruntime C API cinterop)','CoreMlTextEmbedder (Core ML 브리지; 선행 검증 후 계약 확정)')
rep('- 외부 바이너리(whisper.cpp, onnxruntime)는 SQLCipher와 같은 방식으로: 공식 배포본을 버전 고정 + sha256 검증 스크립트(`scripts/setup-whisper-ios.sh`, `scripts/setup-onnxruntime-ios.sh`)로 `build/third-party/`에 받고, 해시 불일치 시 빌드 실패.','- M0 iOS 임베딩은 검증된 Core ML 시스템 프레임워크/브리지·변환/컴파일 자산 경로를 사용한다. iOS ONNX Runtime archive·cinterop 설치는 이 경로의 필수가 아니다. SQLCipher·whisper.cpp의 공식 입력 버전/sha256·두 target·minOS/link 검증은 유지한다. 변환 도구는 개발 전용이며 앱 HTTP/추론 의존성으로 추가하지 않는다. Android ONNX 설치·어댑터는 별도 후속 단계다.')
rep('- `docs/third-party-notices.md`에 추가: whisper.cpp (MIT), OpenAI Whisper 가중치 (MIT), ONNX Runtime (MIT), multilingual-e5-small (MIT), Ktor (Apache-2.0).','- `docs/third-party-notices.md`에는 실제 동봉 의존성/모델과 변환 도구의 라이선스·출처를 정확히 기록한다. whisper.cpp (MIT), OpenAI Whisper 가중치 (MIT), multilingual-e5-small (MIT), Ktor (Apache-2.0)는 유지하고, ONNX Runtime (MIT)은 실제 포함 플랫폼/단계에 한해 표기한다.')
start=spec.index('### 10.3 ONNX Runtime (e5 임베딩)');end=spec.index('\n### 10.4',start)
rep(spec[start:end],'''### 10.3 Core ML (iOS e5 임베딩; 선행 검증 필요)

- Architecture의 격리 검증은 §4.5를 따른다. 변환 성공·Intel 지원·iosArm64 빌드 가능성을 아직 주장하지 않는다. Kotlin/Native→브리지→Core ML 경계의 수명/오류/메모리/스레딩 계약은 증거를 얻은 뒤 고정한다.
- 입력 `input_ids`, `attention_mask`, 존재 시 `token_type_ids`=0 및 hidden state→attention-mask 평균 pooling→L2 정규화 의미를 보존한다. 변환 graph의 실제 입력명/형식/shape 매핑과 최대512토큰·빈 입력·길이 경계를 검증한다.
- M0는 원본 RAG 6파일+manifest를 그대로 유지하고 Core ML 파생 자산/컴파일 결과의 파일 목록·bytes·sha256·원본 해시·도구/옵션·target/OS/precision을 별도 manifest로 연결한다. `rag-golden.json`은 테스트 전용이다. 최종 .app의 누락·손상·stale 파생 자산은 실패 처리하며 M1에서는 질의응답을 비활성화한다. 파생물만 추가하는 변경으로 canonical manifest를 재생성하지 않는다.
- 앱은 읽기 전용 번들에서 모델을 로드한다. Android는 이후 `onnxruntime-android`로 고정 원본 ONNX를 쓰는 별도 구현·리뷰·QA를 수행한다. 두 플랫폼이 같은 바이너리 모델을 사용해야 한다는 요구는 iOS에서 해제하되, 같은 reference/수치 기준은 유지한다.
''')
rep('| T-RAG-3 | ONNX 질의 벡터 코사인 ≥ 0.999, e5·top3 일치 | iosX64Test |','| T-RAG-3 | Core ML 질의 벡터 코사인 ≥ 0.999, e5·top3 순위 일치·점수 오차 ≤1e-3 (138문항 전수) | 실제 Intel iosX64Test; Android ONNX는 별도 후속 |')
rep('| M0 | 빌드 기반 | `iosArm64` 대상, onnxruntime·whisper.cpp 설치 스크립트(해시 고정), 번들 리소스 복사, Ktor 의존성 | iosX64·iosArm64 빌드 통과 |','| M0 선행 | Core ML 실제 변환 검증 | Architecture 격리 변환/컴파일/로드/138문항 비교·Intel 실행·iosArm64 가능성 증거 (§4.5) | 기존 reference/임계값 유지; BLOCKED/FAIL이면 제품 구현 보류 |\n| M0 | 빌드 기반 | 선행 검증 후 `iosArm64` 대상, Core ML 브리지/파생 자산 무결성, whisper.cpp 설치(해시 고정), 원본 번들 복사, Ktor 의존성 | 실제 Intel G1 유지 + iosX64·iosArm64 빌드 통과 |')
rep('| 이후 | Android | `androidMain` 4개 구현(Whisper JNI, onnxruntime-android, AudioRecord, TextToSpeech) | 빌드 + 자동 테스트 (MVP §11-14 결정) |','| 이후 별도 단계 | Android ONNX 및 플랫폼 구현 | iOS Core ML 검증을 먼저 하고, 이후 `androidMain` 4개 구현(Whisper JNI, onnxruntime-android, AudioRecord, TextToSpeech) | 같은 고정 reference/수치 gate + 빌드·자동 테스트 (MVP §11-14 결정) |')
spec+='\n2026-11-26 결정: iOS Core ML 변환의 실제 선행 검증 및 Android ONNX 별도 후속 단계(§4.5·10.3·13). Q-01(iosArm64 추가+기존 G1), Q-02(질병명 유지·식별자 제거·등록 선택값 미전송)와 다른 기존 결정은 유지한다.\n'
Path('docs/voice-qa-pipeline-spec.md').write_text(spec)
(p/'spec.attempt3.diff').write_text(''.join(difflib.unified_diff(spec_before.splitlines(True),spec.splitlines(True),fromfile='spec.before.attempt3',tofile='spec.attempt3')))
sha=lambda path:hashlib.sha256(Path(path).read_bytes()).hexdigest()
(p/'approved-changes.attempt3.json').write_text(json.dumps({'attempt':3,'decision':'iOS Core ML validation first; Android ONNX separate later stage','changes':[{'path':'docs/voice-qa-pipeline-spec.md','snapshot':str((p/'attempt3-prior/spec.before.md').relative_to(Path.cwd())),'before_sha256':sha(p/'attempt3-prior/spec.before.md'),'after_sha256':sha('docs/voice-qa-pipeline-spec.md'),'replacements':replacements,'append':'\n2026-11-26 결정: iOS Core ML 변환의 실제 선행 검증 및 Android ONNX 별도 후속 단계(§4.5·10.3·13). Q-01(iosArm64 추가+기존 G1), Q-02(질병명 유지·식별자 제거·등록 선택값 미전송)와 다른 기존 결정은 유지한다.\n'}],'MVP':'No textual amendment needed: existing MVP does not mandate ONNX/Core ML; platform/privacy/AC unchanged'},ensure_ascii=False,indent=2)+'\n')
header='''# 음성 질의응답 M0·M1 Planning — Core ML 선행 검증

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
'''
rows=[line for line in old.splitlines() if line.startswith('| AC-')]
changes={
'AC-02':'| AC-02 | iosX64와 기존 G1을 유지하고 iosArm64 기기 framework가 빌드된다. SQLCipher/Whisper와 Core ML 브리지·자산이 대상/최저 OS/링크를 만족한다 | M0 / Q-01·§10.2 / 선행 두 target 가능성 probe 후 제품 두 대상 빌드 exit0. 교차 컴파일은 G1 대체 불가 |',
'AC-04':'| AC-04 | iOS 임베딩 필수 의존성은 ONNX Runtime archive/cinterop 대신 검증된 Core ML 시스템 프레임워크·브리지와 변환 자산이다. SQLCipher/whisper.cpp 및 변환 도구/입력은 실제 출처·버전·해시·라이선스를 고정하고 손상/누락/캐시 실패를 숨기지 않는다 | M0 / §4.5·10.2~3 / 개발 변환 도구와 앱 의존성 분리, 정상/손상·캐시 사례. Android ORT는 후속 pin. 설치/획득 환경 차단과 무결성 FAIL 분리 |',
'AC-05':'| AC-05 | 원본 RAG 6파일+manifest는 bytes/SHA 그대로 앱에 보존하고, 검증된 Core ML 파생/컴파일 자산과 별도 provenance/무결성 manifest를 추가한다. 원본 canonical manifest를 고치지 않는다. 최종 .app의 파생물도 bytes/SHA·target과 일치하며 누락/복사 실패/stale를 차단한다. golden은 앱에서 제외한다 | M0 / §4.1·10.3 / 입력 디렉터리만 아닌 최종 패키지 목록·해시. Android 기존 빌드 자산 회귀 유지. Whisper 모델은 M4 |',
'AC-09':'| AC-09 | 검증된 Core ML iOS 경로에서 138개 질의의 attention-mask 평균 pooling·L2 정규화 벡터가 기존 Python query_vector와 각각 cosine **≥0.999**이다. 기존 324×384 문서 벡터로 계산한 e5 상위50과 RRF top3의 chunk_id 순서가 같고 각 점수 절대차 **≤1e-3**이다 | M1 / T-RAG-3·§4.4·10.3 / 실제 Intel iosX64Test 전수; 선행 검증에서도 같은 138건 비교. ONNX Runtime Core ML EP·CPU fallback 성공은 이 경로 검증 대체 불가 |',
'AC-10':'| AC-10 | 정상 원본/파생 manifest이면 로드되며 각 원본/파생 파일 SHA 불일치·누락·호환 불가·로드 실패면 검색 결과 없이 질의응답 비활성 결과를 반환한다. 오류를 빈 검색 성공으로 바꾸지 않는다 | M1 / T-RAG-4·§4.1·10.3 / 정상+파일별 손상·누락 및 파생 manifest binding 실패. 제품 오류 UI는 M6 |',
'AC-13':'| AC-13 | 선행 probe와 M0/M1 모두 새 사용자 데이터 수집·외부 전송·보존 변경·참여자 활성화·배포·새 모델이 없다. 기존 합성 golden/공공 자산만 사용한다. 고혈압 외 기능·M2~M7·Android adapter는 이번에 구현하지 않는다 | 전 단위 / 기존 개인정보 경계 / diff·의존성·리소스·실제 호출 경계. Android ONNX는 이후 별도 단계 |'
}
rows=[changes.get(line.split('|')[1].strip(),line) for line in rows]
body='\n'.join(rows)+'''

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

'''
# Preserve approved Q1/Q2, future human work, privacy text, and historical check evidence verbatim.
kept=old[old.index('## 승인된 결정과 문서 변경'):old.index('## 다음 세션 재개 진입점')]
kept=kept.replace('## 검증 계획·증거(시도별 구분)','## 이전 시도 검증 증거(역사 기록; 현재 결과 아님)')
footer='''
## 이번 시도 검증·후보와 다음 세션

수정 전 Planning attempt2 manifest SHA `e1af48ba61e5c4c386bb361b0c389c30d39c6c28e610773fde82234a1403cb78`: **26/26**, Architecture attempt2 manifest SHA `9fb654e06a9f92ed74571beca90c6ff2369ee69d4eaba3ced87e6c5ceddc95e8`: **324/324**, 모두 drift0/exit0. Architecture의 기존 8/8 integrity 결과도 보존했으며 제품 수치/변환 PASS가 아니다. immutable 이전 manifest/scope/spec/MVP/design/handoff/validation은 `attempt3-prior/`, 해시 인덱스는 `attempt3-precheck.json`에 있다. 이전 후보가 가리키는 scope/spec의 현재 변경은 frozen before로, 나머지 파일은 원래 위치로 검사한다.

현재 baseline은 HEAD `1dfb70f2fa446a392947d31b2fb445b20bdd8b4a` + 기존 dirty/untracked + 이전 승인 변경이며 HEAD diff만으로 후보를 재구성하지 않는다. 초기 전체 git 상태는 `attempt3-prior/git-status.txt`에 보존했다. 변경은 scope/spec와 Planning 증거뿐이며 `approved-changes.attempt3.json`/`spec.attempt3.diff`가 before→승인 변경→after를 연결한다. MVP bytes는 그대로다. 입력 자산/기준 구현은 `baseline-manifest.json`과 기존 Architecture input manifest로 고정하며 재생성/참조 추론을 실행하지 않았다.

재현: `python3 harness/01-planning/carefull-voice-qa-m0-m1-2026-11-25/validate_attempt3.py`. 최종 문서/보존/범위/manifest 검사 결과는 `planning-validation.attempt3.json`, 새 후보는 `candidate-manifest.json`이다. 검사 통과는 문서·무결성만 의미한다. 변환·Core ML/ONNX inference·제품 build/test·실제 Intel G1·iosArm64 framework·Android regression·참여자/배포는 이번 단계 **NOT_RUN**이다. 세부 도구 로그/환경·exit/건수는 다음 실제 실행 담당이 기록한다.

결정 로그: (D3-01) 사용자 승인 iOS Core ML 먼저 실제 검증, Android ONNX 별도 후속. (D3-02) 종전 iOS ONNX C API 필수/Core ML 금지와 B-01 재시도 우선 순서 대체. (D3-03) reference·모델·golden·수치·Q-01/Q-02와 나머지 범위 유지. (D3-04) MVP 변경 불필요, spec 종속 문장만 정합화. (D3-05) 실제 선행 검증은 새 Architecture 담당, 제품 코드는 그 후 Implementation 담당. 기술 불확실성은 검증할 대상이며 Planning 미결정 제품 선택으로 취급하지 않는다.

다음 부모는 이 scope/새 manifest를 확인해 새 Architecture 역할과 파일·격리 빌드/Simulator 실행 소유권을 배정한다. 이 세션에서는 다음 단계를 실행하지 않는다. **READY는 배포 승인이나 Core ML 변환 성공 판정이 아니다.**
'''
(p/'scope.md').write_text(header+body+kept+footer)
# Existing size estimate is now explicitly conditional on conversion measurement.
old_size='- 모델 파일은 앱 번들에 동봉(다운로드 서버 없음). 앱 크기 예상: e5 118 MB + 토크나이저 17 MB + Whisper 약 190 MB ≈ 330 MB. ad-hoc/TestFlight 범위에서 허용.'
new_size='- 모델 파일은 앱 번들에 동봉(다운로드 서버 없음). 기존 원본 e5 118 MB + 토크나이저 17 MB + Whisper 약 190 MB ≈ 330 MB는 Core ML 파생물 추가 전 추정이다. iOS 최종 크기는 변환/컴파일 자산을 포함해 실측한다. 이번 결정은 새 배포 승인이 아니다.'
assert spec.count(old_size)==1
# Keep the replacement ledger in execution order, before its recorded final append.
spec=spec.replace(old_size,new_size);replacements.append({'before':old_size,'after':new_size})
Path('docs/voice-qa-pipeline-spec.md').write_text(spec)
(p/'spec.attempt3.diff').write_text(''.join(difflib.unified_diff(spec_before.splitlines(True),spec.splitlines(True),fromfile='spec.before.attempt3',tofile='spec.attempt3')))
a=json.loads((p/'approved-changes.attempt3.json').read_text());a['changes'][0]['replacements']=replacements;a['changes'][0]['after_sha256']=sha('docs/voice-qa-pipeline-spec.md');(p/'approved-changes.attempt3.json').write_text(json.dumps(a,ensure_ascii=False,indent=2)+'\n')
