# Voice QA M0 Architecture — Core ML attempt3

**Status: NEEDS_CHANGES.** iOS Core ML 선행 변환·컴파일·로드·실제 Intel simulator 추론은 실행했지만, 고정 골든138문항의 수치 동등성은 **0/138 PASS, 138 FAIL**, skip0이다. M0 제품 Implementation과 M1을 열지 않는다. 구체 실패는 수치 기준 미달이며 현재 환경 차단이 아니다.

현재 설계·출처/가중치·모듈 계약·실패 처리·수명·구현 순서·AC 행렬·실행 결과의 정본은 [attempt3/design.md](attempt3/design.md), 인계는 [handoff.md](handoff.md), 문항별 결과는 [attempt3/coreml-comparison.json](attempt3/coreml-comparison.json)이다. [attempt3/commands.md](attempt3/commands.md)에 실제 명령과 probe/product 구분을 남겼다.

원본 Python CPU 재추론은 같은 골든 **138/138 PASS**였다. fp32 matmul을 이용한 현재 Core ML lowering은 원본 int8 kernel 결과를 보존하지 못했다. U8S8 pair-saturation 경로의 실제 차이를 확인한 bounded 진단이 있으며 전체 차이의 유일한 원인이라고 주장하지 않는다. faithful integer lowering/custom layer의 추가 검증이 필요하다. 새로운 모델/weights/reference 재생성·threshold/G1 완화·iOS ORT 자동 회귀는 하지 않았다.

이전 Architecture attempt2 문서/후보/최종 검증은 [attempt3/prior-design.md](attempt3/prior-design.md) 등 `prior-*`에 보존했다. 종전 iOS ORT archive 획득 전제는 사용자 승인으로 대체된 역사 기록이다. SQLCipher/Whisper/Ktor/기존 회귀 계약은 현재 설계에 다시 명시했다.
