import json,statistics
from pathlib import Path
O=Path(__file__).resolve().parent
b=json.loads((O/'frozen-baseline-comparison.json').read_text())['summary'];c=json.loads((O/'coreml-comparison.json').read_text())['summary'];r=json.loads((O/'simulator-results.json').read_text());release=json.loads((O/'resource-release.json').read_text())
times=[i['seconds'] for i in r['items'] if not i['key'].startswith('shape/') and 'seconds'in i];median=statistics.median(times)
status='NEEDS_CHANGES' if c['passed']!=138 else 'PENDING_FINAL_INTEGRITY'
rows=[('AC-01','MAINTAINED','Planning72 pin/승인 범위 유지; 새 제품 기능 없음'),('AC-02','PARTIAL','Swift x86_64 Simulator+arm64 IOS link exit0; 제품 KMP/SQLCipher/Whisper 통합 NOT_RUN'),('AC-03','PARTIAL','실제 Intel Simulator CoreML 앱 실행; 제품 G1/iosX64Test/Xcode tests/Android 회귀 NOT_RUN'),('AC-04','PARTIAL','고정 도구/source→변환/컴파일/로드 근거; 제품 installer/cinterop/failure injection NOT_RUN'),('AC-05','PARTIAL','원본 무결성+파생/설치 probe5파일 hash 일치; 최종 제품 app/APK 패키지/golden 제외 NOT_RUN'),('AC-06','NOT_RUN','probe Swift 앱 HTTP 없음; 제품 Ktor closure/observer/offline 회귀 별도'),('AC-07','NOT_RUN','golden IDs 직접 입력; tokenizer8+138 구현 시험을 대체하지 않음'),('AC-08','NOT_RUN','기존 Python BM25/golden e5 재사용; common BM25/범위/RRF 제품 시험 별도'),('AC-09','FAIL' if c['passed']!=138 else 'PROBE_PASS',f"선행138 중 PASS{c['passed']}/FAIL{c['failed']}/skip0; 제품 T-RAG-3는 NOT_RUN"),('AC-10','NOT_RUN','제품 원본/파생 missing/corrupt/load/shape/nonfinite 부정 사례 별도'),('AC-11','NOT_RUN','제품 hypertension enabled_topics/범위 회귀 별도'),('AC-12','NOT_RUN','기존 Python 정렬로 비교; common 동점/IDF/순서 계약 시험 별도'),('AC-13','MAINTAINED','원본/제품 변경0, public/synthetic만, 새 weights/개인 데이터/전송/참여자/배포 없음'),('AC-14','NOT_RUN','M1 T-RAG-1~5 동일 제품 후보+독립 Review/Basic QA 미실행')]
matrix='# 현재 AC 상태와 다음 제품 검증\n\n모든 시험 방법·실패 주입·파일 순서는 [계약·시험 계획](contracts-and-test-plan.md)에 고정한다. 아래 PARTIAL/MAINTAINED는 제품 PASS가 아니다.\n\n| AC | 현재 상태 | 증거·미실행 |\n|---|---|---|\n'+'\n'.join('| '+ ' | '.join(x)+' |' for x in rows)+'\n';(O/'ac-matrix.md').write_text(matrix)
text=f'''# M0 Architecture attempt4 resume1 handoff

Task `carefull-voice-qa-m0-m1-2026-11-25` / M0 Architecture / attempt4 resume1. Agent `/root/coreml_architecture_resume`, previous `/root/coreml_architecture`; 요청/적용 `gpt-6.1-sol/high`, native carefull_architecture 생성 응답·역할 고정 설정 근거. 부모는 `gpt-6.1-terra/UNVERIFIED`, 조정만 수행했다. 이전 agent usage-limit 안내 `5:31 AM`의 timezone은 미상이며 인증/모델 전환 없음.

**Status: {status}. 선행 수치 후보 FAIL이며 M0 Implementation/M1은 보류한다.** 기술 가능성 전체가 불가능하다는 판정은 아니다. 필수 미결정 제품 선택이나 새 승인 질문은 없다. 사용자의 계속 진행 승인도 reference/골든/threshold/G1을 변경하지 않는다.

재개 전에 elevated pgrep와 booted simctl을 확인해 이전 실행자와 겹치는 프로세스·기기가 없음을 확인했다. 이전 attempt3 후보357/Planning72(역사 root4 snapshot mapping 포함) drift0, 이전 attempt4의17개 파일을 사전 고정했다. 이번 산출물은 `attempt4/resume1/`에만 썼다. 원본/source/모델/tokenizer/벡터/golden/Python reference/Planning/제품 코드·설정·이전 보고서 변경 및 commit 없음.

| 실행 | exit / count / skip | 관찰 |
|---|---|---|
| 이전 attempt4 변환 | 0 /1226 nonconstant+284 constants /0 | 인접 U8S8 pair signed16 saturation→int32 sum/correction; 동일 원본 weights |
| fresh CoreML compiler | 0 /1 /0 | 첫 실행 앱 compile exit 후처리 오류는 별도 보존; fresh tree와 실제 tree를 동일 bytes라 하지 않음 |
| Swift native links | 0 /2 targets /0 | IOSSIMULATOR x86_64+IOS arm64, minOS16.0/SDK26.5; 기기 추론 아님 |
| 설치 probe asset integrity | 0 /5 files /0 | 실제 설치된 모델 tree와 실행 로컬 tree hash 일치 |
| 실제 Intel CoreML inference | signal9 /{len(r['items'])} published /golden skip0 | golden138+shape1 완료, shape512 중 jetsam(generic) 종료·padded NOT_RUN; CPU_ONLY/uname x86_64 |
| 기존 ONNX CPU baseline | 이전0 /138 PASS /0 | source/golden/기준 hash 불변, 재생성·수정 없음; 이번 재실행 아님 |
| CoreML 수치·순위 비교 | {0 if c['passed']==138 else 1} /138 /0 | PASS{c['passed']}, FAIL{c['failed']}, not_run{c['not_run']} |
| bounded ORT optimization differential | 0 /48 cases /0 | 첫12개×disabled/basic/extended/all, default만 골든 경로; baseline 변경 아님 |
| bounded fusion differential | 0 /60 cases /0 | 첫12개×5개 fusion 제외; 원인 분리 probe이며 제품 시험 아님 |
| 자원 반환 | {0 if release['released'] else 1} /전용1기기 /0 | 초기 terminate는120s timeout 보존, 이후 shutdown0/delete0/pgrep1; resource-release*.json |

수치: min cosine **{c['min_cosine']}**, cosine PASS{c['cosine_passed']}/138, e5 ID 순서 PASS{c['e5_order_passed']}/138, RRF ID 순서 PASS{c['rrf_order_passed']}/138, e5 score PASS{c['e5_score_passed']}/138, 최대 e5 score 절대차 {c['max_e5_score_abs']}, RRF {c['max_rrf_score_abs']}. 동일한138개 actual vector를 보존된 ONNX baseline vector에 직접 비교한 결과는 cosine PASS{b['cosine_passed']}/138, min{b['min_cosine']}이며 `frozen-baseline-comparison.json`에 있다. baseline을 재추론·갱신하지 않았다. 모든 실패 ID·문항별 결과는 `coreml-comparison.json`에 있다. load {r.get('loadSeconds')}s, 질의 median {median}s/max {max(times)}s로 ≤100ms 측정 목표를 충족하지 않았다. 성능 문제를 정확도 기준 완화 근거로 쓰지 않는다.

F-01 blocking: pair saturation만 추가한 현재 MIL lowering이 고정 ONNX Runtime 기본 optimized 경로의 수치와 순위를 보존하지 못한다. 첫12개 differential에서 B01은 MatMulScaleFusion 제외 시 CoreML과 일치하고, B06은 LayerNormFusion 제외 시 일치했다. 최적화/fusion 연산 순서 차이와 quantization 이후 확대를 분리해야 한다. 모든 문항의 원인을 하나로 확정하거나 LayerNorm/float 오차만으로 전체 실패를 설명하지 않는다. ORT 기본 경로와 골든은 그대로 유지한다.

F-02 실행 공백: shape512 추론 중 OS가 signal9로 종료했다. `owned-app-termination.log`는 launchd tuple(1,1,9), RBS domain jetsam(1)/code generic(1)을 기록한다. 정확한 resource trigger는 UNKNOWN이며 OOM이나 제품 회귀로 단정하지 않는다. shape512는 BLOCKED/UNVERIFIED, padded는 NOT_RUN이다. 모든138개 golden 결과는 종료 전 원본 bytes로 보존했다. polling driver만 SIGINT로 멈췄고 exit130이다. sample exit0이지만 call graph가 비어 있어 실행 위치 근거로 쓰지 않는다.

Probe bookkeeping 결함도 숨기지 않았다: 초기 zsh readonly 변수 때문에 실행 앱의 첫 compiler exit가 기록되지 않았고, 별도 fresh compile exit0과 두 tree hash 관계를 남겼다. 동일한 MIL/weights/metadata/analytics4개와 서로 다른 coremldata.bin1개를 구분했다(차이 원인 UNKNOWN). vtool 다중 입력 exit1은 각각 단일 입력 exit0으로 보완했다. 이 두 오류를 제품 FAIL이나 compiler 미지원으로 분류하지 않는다.

계약/실패/수명·개인정보: [설계](design.md), [고정 계약·구현 순서·시험 계획](contracts-and-test-plan.md), [AC-01~14 현재 상태](ac-matrix.md). 결과/로그/환경은 build-results/followup, simulator-commands, raw simulator-results, comparison, diagnostics, installed/derived manifest, resource-release에 연결된다. 최종 후보 hash·파일수·무결성 검사건수는 `candidate-manifest.json`/`final-validation.json`이 정본이다. venv/module caches/삭제한 Simulator state/manifest 자기참조는 후보에서 제외한다. 무결성 PASS는 수치 PASS와 별개다.

다음 담당은 같은 task의 **M0 Architecture gpt-6.1-sol/high**다. 기본 ORT fused graph/intermediate를 기준으로 동일 source의 MatMulScale/LayerNorm/quantization rounding 및 잔여 fused 연산을 분리한 새 후보를 만든 뒤 실제 Intel138+shape+두 target을 다시 실행한다. 완전 성공 후에만 I1 native/provenance → I2 KMP/cinterop/Ktor → I3 Xcode → I4 최종 package/notices → I5 좁은 정책/context → I6 Self-Check/독립 Review/Basic QA 순서다. 제품 G1, iosX64Test, C ABI/Kotlin interop, SQLCipher/Whisper 통합, Android regression, observer, backup/restore, signed hardware inference, 독립 Review/Basic QA, 참여자/공개 배포는 NOT_RUN이다.
'''
(O/'handoff.md').write_text(text)
print('wrote handoff/ac matrix',status,c['passed'],c['failed'])
