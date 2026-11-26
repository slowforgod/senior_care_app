# 현재 AC 상태와 다음 제품 검증

모든 시험 방법·실패 주입·파일 순서는 [계약·시험 계획](contracts-and-test-plan.md)에 고정한다. 아래 PARTIAL/MAINTAINED는 제품 PASS가 아니다.

| AC | 현재 상태 | 증거·미실행 |
|---|---|---|
| AC-01 | MAINTAINED | Planning72 pin/승인 범위 유지; 새 제품 기능 없음 |
| AC-02 | PARTIAL | Swift x86_64 Simulator+arm64 IOS link exit0; 제품 KMP/SQLCipher/Whisper 통합 NOT_RUN |
| AC-03 | PARTIAL | 실제 Intel Simulator CoreML 앱 실행; 제품 G1/iosX64Test/Xcode tests/Android 회귀 NOT_RUN |
| AC-04 | PARTIAL | 고정 도구/source→변환/컴파일/로드 근거; 제품 installer/cinterop/failure injection NOT_RUN |
| AC-05 | PARTIAL | 원본 무결성+파생/설치 probe5파일 hash 일치; 최종 제품 app/APK 패키지/golden 제외 NOT_RUN |
| AC-06 | NOT_RUN | probe Swift 앱 HTTP 없음; 제품 Ktor closure/observer/offline 회귀 별도 |
| AC-07 | NOT_RUN | golden IDs 직접 입력; tokenizer8+138 구현 시험을 대체하지 않음 |
| AC-08 | NOT_RUN | 기존 Python BM25/golden e5 재사용; common BM25/범위/RRF 제품 시험 별도 |
| AC-09 | FAIL | 선행138 중 PASS49/FAIL89/skip0; 제품 T-RAG-3는 NOT_RUN |
| AC-10 | NOT_RUN | 제품 원본/파생 missing/corrupt/load/shape/nonfinite 부정 사례 별도 |
| AC-11 | NOT_RUN | 제품 hypertension enabled_topics/범위 회귀 별도 |
| AC-12 | NOT_RUN | 기존 Python 정렬로 비교; common 동점/IDF/순서 계약 시험 별도 |
| AC-13 | MAINTAINED | 원본/제품 변경0, public/synthetic만, 새 weights/개인 데이터/전송/참여자/배포 없음 |
| AC-14 | NOT_RUN | M1 T-RAG-1~5 동일 제품 후보+독립 Review/Basic QA 미실행 |
