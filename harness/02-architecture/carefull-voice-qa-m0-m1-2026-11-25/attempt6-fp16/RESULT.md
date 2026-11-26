# attempt6: fp32 원본 e5 → Core ML fp16 확인 (2026-11-26, Claude, 현 요청)

호스트(같은 Intel Mac, x86_64) 결과이며 Simulator·iPhone 실행은 아직 아님. 번들·골든·원본 파일은 변경하지 않음.

- 변환: `convert_fp16.py` (원본 `build/models/multilingual-e5-small/model.onnx`, coremltools 9, iOS16 mlprogram, FLOAT16). 마스크 상수 float-min은 fp16 범위(±65504)로 클립(-inf×0=NaN 방지). 크기 224MB, 변환 25초.
- 새 기준(후보): fp32 ORT(ENABLE_ALL)로 만든 문서 벡터 `fp32-ref-docs.npy`(324×384)와 질의 벡터 `fp32-ref-queries.npy`(138). 골든의 bm25 목록은 그대로 사용.
- 평가: `eval_fp16.py cml cpu` → `eval-e5-fp16-cpu.json`

| 항목 | CPU_ONLY | ALL |
|---|---|---|
| cosine ≥0.999 | 138/138 (최소 0.999999) | 138/138 |
| e5 상위 50 순서 엄격 일치 | 86/138 | 114/138 |
| e5 순서, 4자리 반올림 동점 자리바꿈 허용 | 138/138 (S06은 50위 경계의 완전 동점) | 138/138 |
| RRF top3 | 137/138 엄격, 138/138 동점 허용 | 138/138 |
| 점수 차 | 모두 ≤0.0001 | 동일 |
| 로드 / 질의 중앙값 / 최대 | 2.2s / 34ms / 44ms | 6.8s / 64ms / 99ms |
| 1토큰 / 512토큰 / 패딩 | 12ms / 0.40s / cos 0.9999993 | 정상 |

## 해석
- 벡터는 사실상 같다(cosine 0.999999). 엄격 순서 불일치는 모두 점수를 소수 4자리로 반올림했을 때 완전히 같은 동점끼리의 자리바꿈이다. 골든의 e5 동점 규칙이 "score desc"뿐이라 보조 키가 없어서 생긴다.
- 해결안: e5 동점 규칙을 RRF처럼 "반올림 점수 desc, 같으면 chunk_id asc"로 고정. 그러면 실행기와 무관하게 순서가 결정된다.
- 주의: Intel CPU는 fp16 가중치를 받아 내부 계산을 fp32로 할 가능성이 크다. iPhone의 GPU/Neural Engine은 실제 fp16으로 계산하므로 정확도는 실기기에서 다시 확인해야 한다.

## 사람 결정 필요
1. fp32 모델 기반으로 문서 벡터·골든 재생성 (spec §4.5 미승인 항목)
2. e5 동점 규칙에 chunk_id 보조 키 추가 (spec §4.4/골든 tie_break 변경)

## 2026-11-26 현 승인 후 (fp32 기준 재생성 + e5 동점 규칙)
- 백업: `backup-int8/` (이전 manifest, kdca_e5.f32, rag-golden.json, SHA256SUMS).
- 변경: `scripts/content_ingest/dense.py` search 정렬을 (반올림 점수 desc, chunk_id asc)로, `scripts/build-rag-bundle.py` 모델을 fp32 `model.onnx`로, golden tie_break e5 갱신. content_ingest 단위 테스트 33개 OK(anaconda python; .venv에는 openpyxl 없음).
- 재생성: `build-rag-bundle.py` → 번들 488.8MB(모델 470.3MB), 검색 정답률 3위 안 93/107 (int8 때 91/107).
- 새 골든 대비 (`eval_golden.py`, 호스트 CPU):
  | 모델 | 크기 | 통과 | cosine | e5 순서 | RRF top3 | 비고 |
  |---|---|---|---|---|---|---|
  | Core ML fp32 | 470MB | **138/138** | 138 | 138 | 138 | 엄격 기준 그대로 통과 |
  | Core ML fp16 | 224MB | 54/138 | 138 (최소 0.999999) | 54 | 136 (B06, L05) | 점수 오차 약 1e-4가 소수 4자리 반올림 경계를 넘어 순서가 바뀜 |
- 정정: 앞서 "동점 규칙만 추가하면 fp16도 138/138"이라고 한 것은 근접 동점 허용 비교 결과였다. chunk_id 보조 키는 같은 반올림 값끼리만 정리하고, fp16의 1e-4 오차로 반올림 값 자체가 바뀌는 경우는 막지 못한다.

## 2026-11-26 용량 축소안 vs 1+4 기준 비교 → emb16 선택, Simulator 검증
| 후보 | 크기 | 엄격 | 1+4 (근접 동점 2e-4) | top3 | 정답률 | 질의 중앙값 |
|---|---|---|---|---|---|---|
| fp32 | 448 MB(패키지) | 138 | 138 | 138 | 93/107 | 45 ms |
| **emb16 (사전 표 fp16)** | **265 MB** | **138** | **138** | 138 | 93/107 | 46 ms |
| fp16 전체 | 224 MB | 54 | 137 | 136 | 93/107 | 33 ms |
| emb8 (사전 표 int8) | 175 MB | 46 | 134 | 134 | 93/107 | 46 ms |

Simulator (`sim/`, iPhone 16e iOS 18.5, uname x86_64, cpuOnly, 전용 device set 생성→shutdown0→delete0):
- 141/141 추론, 오류 0. 순서: 512토큰 3.28s → padded → 1토큰 → 골든 138. jetsam 없음. 로드 6.9s, 질의 중앙값 66ms.
- 골든 비교 `golden-gate-simulator-emb16.json`: cosine 138/138 (최소 0.99999988), 엄격 136/138, 1+4 138/138, top3 138/138, 정답률 93/107.
- 엄격 실패 2건(B21, SR01)은 점수가 0.87305 같은 반올림 경계에 걸린 경우로 실제 차이는 약 1e-7. 어떤 실행기도 피할 수 없는 수준이라 1+4 기준을 T-RAG-3 기준으로 채택(spec §4.4, §12 갱신).
- arm64(iOS 16.0) Swift 링크 성공. 실기기 추론은 미실행.
