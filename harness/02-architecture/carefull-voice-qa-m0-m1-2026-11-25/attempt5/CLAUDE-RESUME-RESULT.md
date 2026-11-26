# M0 attempt5 Claude 이어받기 결과 (2026-11-26)

판정: **기술 검증 FAIL 재현 (spec §4.5)**. M0 제품 구현·M1은 보류. 기준·골든·원본은 변경하지 않음.

## 실행한 것
1. `run_host_prefix.py` 경계 검사 보강(hidden shape (1,len,384)·fp32·유한값 아니면 BOUNDARY_FAIL).
2. 새 변환 모델 `e5-fused-faithful.mlpackage`(hash 확인, tree 일치) 호스트 CoreML CPU_ONLY 실행, 골든 앞 12문항.
   - 결과: **4/12 PASS**, 실패 B02 B05 B06 B07 B09 B10 B11 B12. 최소 cosine 0.99744, e5 점수 최대 오차 0.0066.
   - 로드 177.8s, 질의당 약 3.2s. 경계 실패 없음. 앞 12문항 실패로 shape/512 단계는 스크립트 규칙대로 미실행.
   - 원본: `host-prefix-results.json`, `host-prefix.claude1.log`.
3. 기준 자체의 재현 가능성 확인 (`claude-gate-stability-probe.py` → `claude-gate-stability-results.json`, 같은 Intel Mac, 기존 .venv ORT):
   | 비교 | 전체 통과 /138 | cosine 통과 | e5 순서 | RRF top3 | 최소 cosine |
   |---|---|---|---|---|---|
   | 같은 int8 모델, ORT DISABLE_ALL vs 골든 | 54 | 92 | 54 | 124 | 0.99710 |
   | 같은 int8 모델, ORT ENABLE_BASIC vs 골든 | 54 | 92 | 54 | 124 | 0.99710 |
   | fp32 원본 모델, ORT DISABLE_ALL vs ENABLE_ALL (각자 문서 벡터) | 137 | 138 | 137 | 138 | 0.9999998 |
   | fp32 ALL vs int8 골든 | 0 | 0 | 0 | 62 | 0.98849 |

## 해석
- int8 동적 양자화 그래프는 연산 순서의 미세 차이가 양자화 반올림에서 증폭된다. ORT 자신도 그래프 최적화 수준만 바꾸면 138문항 중 54개만 통과한다(attempt4 CoreML 49개와 같은 수준).
- 따라서 현재 기준은 "Intel AVX2 + ORT 1.23.2 extended/all 융합 경로"의 비트 재현을 요구한다. Core ML뿐 아니라 iPhone(ARM) ORT, Android ONNX도 같은 기준을 통과하기 어렵다. 비트 재현을 더 쫓는 것은 권하지 않는다.
- fp32 모델은 실행 설정이 달라도 138개 중 137개가 기준을 통과한다(1개는 e5 50위 안 근접 동점 자리바꿈). fp32 기준이면 Core ML 변환이 기준을 만족할 가능성이 높다(미검증).
- 성능: 현재 int8 모사 변환은 가중치 470MB fp32, 질의 3~5초로 ≤100ms 목표와 거리가 멀다.

## 사람 결정이 필요한 것 (spec §4.5: 새 모델·reference 재생성·기준 완화는 미승인)
1. (추천) fp32 e5를 Core ML로 표준 변환하고 문서 벡터·골든을 같은 fp32 모델로 재생성. 수치 기준은 유지, 동점(점수 차 ≤1e-3) 자리바꿈만 허용. int8 대비 RRF top3가 138개 중 76개에서 달라지므로 검색 품질 평가 재실행 필요.
2. int8 유지 + 기준을 검색 품질 중심으로 재정의.
3. int8 비트 재현 계속 (비추천).

자원: 이번 실행은 호스트 프로세스 1개만 사용, 종료(exit 1 = PREFIX_FAILED). Simulator 생성·실행 없음. 커밋 없음.
