# 재검토 사용량 한도 대체 인계 메모 — 2026-10-12

작업: `carefull-offline-storage-2026-10-10` · Run `run_c2861e351585` · Task `task_9a4ac90ed544`  
근거 규칙: `AGENTS.md` "사용량 한도 시 모델 대체" (사용자 지시로 2026-10-12 추가, 같은 날 사용자가 Opus 5.5 대체를 명시 요청)

## 대체 사유

- 지정: Codex GPT-5.6 Sol (Dispatch `ctx_e35dfd153a10`, terminal `term_098857b9-d80e-4758-9b43-1f0c1bc07fcb`, 2026-10-12 22:30 KST 시작).
- 한도 증거: terminal 표시 "…purchase more credits or try again at Oct 13th, 2026 1:28 AM". 마지막 transcript 기록 22:43 KST(도구 결과), 이후 `worker_done` 없음. 대체 판단 시각 약 23:30 KST, 재시도까지 약 2시간.
- 대체: Claude Opus 5.5 (`--agent claude`), Claude 구독 인증 `claude.ai`/firstParty/pro, API 결제 환경변수 미설정 확인.
- 잔여 위험: 구현(Claude Sonnet 5.5)과 같은 제공자의 모델로 검토함. 독립 교차 검토가 약해진다.

## Codex 부분 진행 (완료 판정 아님 — 대체 검토자가 직접 재확인)

산출 파일: `re-review.md`와 `evidence/re-review/`는 작성되지 않았다. 아래는 transcript에서 추출한 중간 판단이다.

1. CR-01~05: "실제 코드·호출부·회귀 테스트를 대조했고 저장소 소유권과 SQLCipher 검증 경계는 실제 wiring까지 확인, 다섯 수정은 설계 의도와 맞는다"고 중간 판단. **CR-06의 종결 여부는 언급이 없다.**
2. 후보 finding A (AC-05 통합 checkpoint): 사람에게 collector 시작을 알리기 전 **설치 앱의 정확한 바이트 동일성 확인**이 빠져 있다는 의심. 구체적 위치·재현은 기록되지 않았다.
3. 후보 finding B (malformed `FINAL.json`): `scripts/ios_ac05_session.py evaluate`가 내용 `{`인 `FINAL.json`에서 `INCOMPLETE`/exit 3이 아니라 `JSONDecodeError` 예외로 exit 1 종료. 재현:
   ```
   임시 dir에 session/ (빈 capture.txt, FINAL.json="{"), marks.json="{}" 생성 후
   python3 -I scripts/ios_ac05_session.py evaluate --session <session> --marks <marks> --evidence-dir <evidence>
   → rc=1, durable_evidence_created=False, stderr JSONDecodeError
   ```
4. 중간 결론: "제품 경로 CR01–05는 닫혔으나 AC05 하네스에 재현 가능한 계약 위반 두 건 → NEEDS_CHANGES로 수렴". 보고서 작성 직전에 한도로 중단.
5. 확인된 환경·정합성 (22:41 KST): HEAD `1dfb70f2…`, branch main, x86_64, macOS 26.6.2, Xcode 26.5 (17F42), Java 21.0.12.1, Python 3.14.6, bash 5.3.12. 후보 목록 SHA `c854922637f3…` manifest 170/170 일치, python/bash 구문·diff-check rc 0. 대상 시험 `test_ac05_harness.py` 일부 클래스 통과, 기존 결과 host 96·iosX64 153 실패 0 확인.
6. 참고: Codex가 zsh 특수변수 `path` 재사용으로 일시 "170개 불일치"를 출력했으나 검증 명령 오류였고 재실행에서 0 불일치. 후보 문제 아님.

## 대체 검토자 지시

- 원래 Task spec의 범위·소유권·수용 기준을 그대로 따른다. 단 spec의 "You are Codex GPT-5.6 Sol", "model downgrade/menu switching 금지 시 blocked" 문장은 이 대체 배정으로 갱신된다: 담당 모델은 **Claude Opus 5.5**이며 이를 이유로 BLOCKED 보고하지 않는다.
- 위 부분 진행은 참고용이다. CR-01~06 모두와 checklist·AC-01~15를 직접 판정한다. 특히 CR-06과 finding A의 근거를 구체화하거나 기각한다.
- `re-review.md`에 지정/실제 모델, 대체 사유, 위 잔여 위험을 기록한다.
