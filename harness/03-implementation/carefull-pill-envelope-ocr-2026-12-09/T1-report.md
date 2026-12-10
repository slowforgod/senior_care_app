# carefull-pill-envelope-ocr-2026-12-09 — Implementation T1 (계약·relay) 보고

```text
Task / Stage / Attempt: carefull-pill-envelope-ocr-2026-12-09 / Implementation / 1 / part T1
Role: Claude Opus 5.5 (스레드 세션, 직접 구현). 보조 agent 없음: 파일이 계약·relay 한 축이라 순차 구현.
Branch: arch-ocr-contract (worktree /Users/user/Desktop/harness/carefull-arch-contract)
Start: 17d5920 (arch-ocr-design 6f8e237 병합) / Commits: 2e560a2 (계약·Kotlin), 5d47eab (relay), 이 보고서 커밋
Design: harness/02-architecture/carefull-pill-envelope-ocr-2026-12-09/design.md (§2 I1–I4 우선) + parts/T1-contract-relay.md
Remote: D1·wrangler·배포 없음.
```

## 변경 요약

| 파일 | 내용 |
|---|---|
| `contracts/mvp-v1/sync-event.schema.json` | `schema_version` 1.0/1.1, 버전별 payload(`upsertPayloadV11`): `schedule_id`, `envelope_no`(1..9999), `envelope_counter`, `meal_slot` bedtime(before_meal만), after_meal offset 0 |
| `contracts/mvp-v1/fixtures/` | valid 17–29, invalid 51–70 (1.0 그대로 16/50 유지) |
| `scripts/verify-contracts.py` | AC-22 payload 필드 allowlist 검사(`PAYLOAD_FIELDS`) |
| `composeApp/.../contract/SyncEvent.kt` | `SchemaVersion`, `LEGACY_SCHEDULE_ID`, `MAX_ENVELOPE_NO`, `MealSlot.Bedtime`, payload 필드, `EnvelopeCounter`, 버전별 decode/encode/canonical, `SyncEvent.init` 버전 불변식, `effectiveScheduleId` |
| `composeApp/.../data/sql/SqlStateCodec.kt` | 저장소 v6은 1.1 필드·이벤트를 받으면 `SqlStoreException(UnsupportedSchema, "payload_needs_store_v7")`(조용히 버리지 않음). v7은 T2 |
| `composeApp/.../data/engine/CareEngine.kt` | `EnvelopeCounter` 컴파일용 최소 분기 4곳(동작 변화 없음). 다중 일정·gap 규칙은 T2 |
| `composeApp/.../feature/medication/MedicationFlowScreen.kt` | `MealSlot.Bedtime -> "취침"` |
| 테스트 3개(`MedicationAlarmTest`, `CheckinPlannerTest`, `MedicationPeriodEngineTest`) | `MealSlot.entries`로 식후 알람을 만들던 곳에서 Bedtime 제외 |
| `ContractFixtureTest.kt` | 개수 29/70, 1.1 canonical·fingerprint golden(Python 독립 계산), 레거시 귀속, AC-22 키 검사, 직접 생성 불변식 |
| `relay/src/sync.ts` | 1.0/1.1 검증, canonical에 이벤트 버전·소문자 schedule_id, **tombstone은 revision gap이어도 적용**(fence = 그 revision), `snapshot(maxSchema)` 버전 필터 |
| `relay/src/data.ts` | `GET /v1/sync/records?schema=1.1`; 없거나 모르는 값 = 1.0; 다른 쿼리 키 400 (`recordsSchema`) |
| `contracts/mvp-v1/apply-vectors.json` | relay·앱 공유 apply 사례 7개 |
| `relay/test/cloud-history.test.ts` | fixture 29/70, 1.1 canonical golden(앱과 같은 문자열), AC-22, 쿼리 파싱, vector 실행, 구버전 복원 필터·암호화·로그 |

D1 마이그레이션 파일: **만들지 않음.** T1 설계 §6대로 필요 없음(`kind`에 CHECK 없음, 새 필드는 모두 암호화된 `enc` 안, 레거시는 읽을 때 해석). 원격 적용할 것도 없다.

## Self-Check (마지막 코드 변경 후 실행)

| 명령 | 결과 |
|---|---|
| `python3 scripts/verify-contracts.py` | exit 0, `schemas=1 valid=29 invalid=70 failures=0` |
| `cd relay && npx tsc --noEmit -p .` | exit 0 |
| `cd relay && npm test` | exit 0, tests 187, pass 179, fail 0, skipped 8 (기존 skip: `build/app-assets` 없는 RAG golden 8개, sync와 무관) |
| `./gradlew --no-daemon :composeApp:iosX64Test --rerun` | 615 tests, 611 pass, 4 fail: `qa.*` 4개 모두 `missing or empty: build/app-assets/rag-golden.json` 등 이 worktree에 RAG 자산이 없어서 실패(환경) |
| 자산 연결 후 `./gradlew --no-daemon :composeApp:iosX64Test --rerun --tests 'carefull.qa.*'` | exit 0, 239 tests, 0 fail. → 전체 615개 통과로 판단 (`build/app-assets/rag*`를 main checkout으로 symlink, gitignore 경로) |
| `ANDROID_HOME=~/Library/Android/sdk ./gradlew --no-daemon :composeApp:testDebugUnitTest --rerun` | exit 0, 506 tests, 0 fail |
| `git diff --check` | 이상 없음 |

`ContractFixtureTest` 13/13 (iosX64). 실행 환경: macOS, 로컬, 네트워크·Simulator·원격 D1 사용 없음. 빌드는 `/private/tmp/carefull-sim.lock` 잠금 아래에서 실행.
relay `node_modules`는 main checkout과 lockfile이 같아 symlink(gitignore)로 사용.

## AC 대조 (T1 범위)

| AC | 상태 | 근거 |
|---|---|---|
| AC-11 (wire: offset 0, 취침) | DONE (계약) | fixture 18–20·60–61, 양쪽 codec. 시각 계산은 T2 |
| AC-17 (번호 비재사용) | PARTIAL | `envelope_counter` 계약·relay 저장·복원 완료. 다음 번호 계산은 T2 |
| AC-19, AC-24 (약봉투별 삭제·복원) | PARTIAL | 서버 쪽 완료: 순서대로 tombstone 적용, 다른 약봉투·식사 시각 유지, 이력 삭제, gap tombstone 적용(vector). 앱 `DeleteScheduleCommand`·복원은 T2 |
| AC-20, AC-25 (레거시·구버전) | PARTIAL | 서버: 1.0 계속 수락, 1.0↔1.1 같은 레코드 갱신, 구버전 복원은 1.0만. 앱 v7 이전은 T2 |
| AC-22 (약품명·ml·보관 없음) | DONE (계약) | schema allowlist 검사, fixture 65–68 거부(schema·Kotlin·relay), encode 키 검사 |

## 추천안으로 정한 것

- T1-D1 = design D-8: 번호 비재사용은 `envelope_counter` 레코드.
- T1-D2 = design D-9: 구버전(1.0) 계속 수락, 복원은 버전별 필터, 최소 버전 강제 없음.
- 새 이벤트 기본 버전을 당장 1.1로 바꾸지 않고 1.0으로 둠: 지금 엔진이 `schedule_id`를 모르므로 1.1로 쓰면 모든 저장이 깨진다. T2가 1.1을 명시한다.
- 저장소 v6이 1.1 필드를 받으면 거부(fail-closed). 조용히 버리면 약봉투 구분이 사라진다.
- `?schema=` 외 쿼리는 400.

## 잔여 위험·인계

- T2: 저장소 v7, `CareEngine.applyRemote` gap 규칙(apply-vectors.json 사용), 1.1 기록, 복원 schedule별 연결, `AuthApi.records()`에 `?schema=1.1`. **이 셋이 들어가기 전에 relay만 배포해도 안전**(서버가 더 관대해질 뿐, 기존 앱 동작 동일).
- 독립 Code Review 전이다(개인정보·삭제·동기화 diff라 Opus 5.5 리뷰 대상).
