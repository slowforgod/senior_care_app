# carefull-pill-envelope-ocr-2026-12-09 — Architecture (통합 설계)

```text
Task / Stage / Attempt: carefull-pill-envelope-ocr-2026-12-09 / Architecture / 1
Scope reference: harness/01-planning/carefull-pill-envelope-ocr-2026-12-09/scope.md (D1–D15, AC-01..25 고정)
Base: voice-qa-m0 9beff85
Role: 통합 담당(Claude Sonnet 5.5). 다섯 파트를 병렬 작성 후 이 문서가 합친다. 파트 문서가 각 영역의 상세 설계·테스트 매트릭스의 원본이다.
```

| 파트 | 문서 | 커밋 | 모델 | 파트 Status |
|---|---|---|---|---|
| T1 계약·relay | [parts/T1-contract-relay.md](parts/T1-contract-relay.md) | c0650e0 (arch-ocr-contract) | Opus 5.5 | READY_FOR_IMPLEMENTATION |
| T2 로컬 모델·알람·삭제 | [parts/T2-model-alarms.md](parts/T2-model-alarms.md) | b3ade4e (arch-ocr-model) | Opus 5.5 | NEEDS_CONTEXT |
| T3 파서·안전 | [parts/T3-parser-safety.md](parts/T3-parser-safety.md) | 921e0bd (arch-ocr-parser) | Opus 5.5 | NEEDS_CONTEXT |
| T4 촬영·OCR·사진 수명 | [parts/T4-platform-ocr-privacy.md](parts/T4-platform-ocr-privacy.md) | db5419d (arch-ocr-platform) | Opus 5.5 | READY (DT4-1 조건) |
| T5 UX 흐름 | [parts/T5-ux-flow.md](parts/T5-ux-flow.md) | 4b8e386 (arch-ocr-ux) | Sonnet 5.5 | READY (B1·U1~U7 확인 조건) |

모든 파트는 설계만 했고 빌드·실행 증거가 없다. 각 파트의 "확인한 사실"과 "가정[A]"은 파트 문서의 표기를 따른다.

## 1. 전체 구조

```text
촬영/갤러리 (T4 adapter, 메모리 only)
  → OcrLine 목록 → 파서 (T3, commonMain 순수 함수) → 확인 화면 (T5)
  → 슬롯·식사/취침 시각 단계 (T5) → AlarmCalculator·다중 일정 모델 (T2)
  → 저장 → sync-event 1.1 outbox (T1 계약) → relay (T1)
```

- 사진·OCR 원문은 T4 `EnvelopePhotoSession`(메모리) 밖으로 나가지 않는다. 파서·ViewModel은 텍스트 줄만 받고, 저장되는 것은 T3의
  `EnvelopeScheduleDraft`(횟수·일수·슬롯·offset)뿐이다. 약품명·시럽 ml·보관은 표시 전용 타입에 분리돼 저장·계약에 닿을 수 없다(AC-22).
- 약봉투 일정 = `schedule_id`(UUID) 단위. 식사·취침 시각은 사람 단위(D7). 알람 시점 규칙은 T2 `AlarmCalculator`가 소유한다.

## 2. 파트 간 불일치와 통합 결정

파트가 서로 다른 이름·방식을 가정한 곳을 아래처럼 고정한다. **wire 계약은 T1이 기준이고 나머지가 맞춘다.** 구현자는 이 표를 파트 문서보다 우선한다.

| # | 불일치 | 통합 결정 |
|---|---|---|
| I1 | T2는 `label_number`·period `record_id`를 일정 id로·서버가 `next_label_number` 반환 가정. T1은 `schedule_id`(UUID)·`envelope_no`·`envelope_counter` 레코드 | **T1 채택.** T2의 `label_number`는 로컬 컬럼명으로 둘 수 있으나 wire는 `envelope_no`. `schedule_id = derivedUuid(operationId,"schedule")`, 번호 비재사용은 `envelope_counter`(T1-D1). T2의 "서버 next_label_number" 가정은 삭제 |
| I2 | T2는 레거시 일정 id를 period `record_id` 규칙으로 도출. T1은 예약값 `LEGACY_SCHEDULE_ID` | **T1 채택.** 로컬 v7 마이그레이션도 기존 일정을 `LEGACY_SCHEDULE_ID`·`envelope_no=1`로 옮긴다. 기기·서버가 코드 상수로 같은 id를 얻는다 |
| I3 | T2 §2.2의 "restore가 next_label_number 반환" / T1은 복원 snapshot에 `envelope_counter` 레코드 포함 | T1 방식. T2는 `envelope_counter` 레코드를 로컬 `store_meta.next_label_number`의 동기화 대응으로 처리 |
| I4 | T2-Q7(서버가 revision gap tombstone 수용)과 T1 §4.4 | 같은 결정이다. T1 §4.4 규칙을 서버·`CareEngine.applyRemote`에 함께 적용(T1 task 4, T2 task에 앱 쪽). 기존 전체 삭제 결함(서버 사본이 남을 수 있음)도 이 변경으로 고쳐진다 |
| I5 | T3 파서 입력 `List<OcrLine(text)>` / T4 `EnvelopeTextParser.parse(rows: List<String>)` | **T3 소유 이름 채택**: `parse(lines: List<OcrLine>)`. T4 `ReadingOrder`는 `List<OcrLine>`을 만든다. `hasAnyRequired`는 T3 결과의 거부 판정 필드로 둔다(AC-03) |
| I6 | T3: 취침 알람 = `Relative(BeforeMeal, Bedtime, 30)` / T1 표: `before_meal`+`bedtime` 허용, `after_meal`+`bedtime` 거부 | 일치. 그대로 |
| I7 | T3 "부모→T5": 결과를 ViewModel 메모리에만, 확인 화면 불변식 I1~I9 / T5 §3.3 불변식 1~6 | T5는 T3 I1~I9를 §3.3에 모두 매핑했는지 구현 전 대조한다(T5-1 완료 조건에 추가) |
| I8 | T4: 사진 해제 5개 시점을 T5가 지킴 / T5: 사진은 VM private 필드·썸네일만 state | 일치. T5-1 테스트에 5개 시점 각각 해제 단언 |
| I9 | T2는 다중 envelope 알림 합치기를 소유 / T5 B2는 "약봉투 N" 줄만 추가 | T2 소유로 확정. T5 오늘 드실 약 카드는 T2 모델의 `schedule_id`별 회차를 읽기만 한다 |
| I10 | T4 `App(envelope = …)` 파라미터가 T5보다 먼저 병합돼야 함 | 구현 순서(§4)에 반영 |
| I11 | T5 U2: "알람 설정 바꾸기" 제거(삭제 후 재생성) / scope에 기존 일정 편집 언급 없음 | 아래 §3 결정 D-4. 추천대로면 T2 `AlarmSettings` 편집 경로 불필요 |

## 3. 현이 정해야 할 결정 (추천안으로 진행 가능, 위험 큰 순)

| ID | 질문 | 추천 | 출처 |
|---|---|---|---|
| D-1 | **ML Kit Android SDK가 진단·사용 통계를 Google에 HTTPS로 보낸다**(기기·앱 정보, 이미지 형식·해상도, 오류 코드; 사진·텍스트 전송 여부는 문서에 명시 없음). D1("외부 전송 없음")·연구윤리 문구와 충돌 가능 | 구현 첫 probe(T4-0)에서 `transport-backend-cct` 제외 후 패킷 캡처로 전송 사라지는지 확인. 깨지면 통계 전송을 수용하고 고지 문구를 현이 승인. 닫히기 전까지 참여자 배포 빌드에 Android OCR 제외 | T4 DT4-1 |
| D-2 | D15 "복약 정보 하나도 없음 → 거부"에서 '8시간마다·필요시·격일·1일 5회 이상'도 '1일 횟수를 찾음'으로 칠까 | 칠 것(확인 화면 후 직접 입력으로 안내) | T3-Q1 |
| D-3 | AC-06 "모든 값 탭해 고치기": 약품명·시럽 ml·보관은 저장·알람과 무관 | 읽기 전용(표시만). 필수 3값(횟수·일수·복약시기)만 탭해 고침. AC-06 문구 개정 | T5 U1 |
| D-4 | 기존 일정 수정("알람 설정 바꾸기") 제거, 수정 = 약봉투 삭제 후 재생성. 식사·취침 시각만 따로 변경 | 제거(범위 단순). 현 확인 필요한 UX 변경 | T5 U2 |
| D-5 | 하루 서로 다른 알람 시각 상한 24개(iOS 대기 알림 64개 계산의 전제), 초과 저장은 거부 | 24 | T2-Q2 |
| D-6 | 취침 시각 00:00~03:59는 전날 밤으로 계산(체크인 04:00 규칙과 동일) | 채택 | T2-Q3 |
| D-7 | 합쳐진(2개 이상) 알림에는 버튼 없음, 탭하면 오늘 드실 약. 단일 약봉투 알림은 지금처럼 버튼 | 채택 | T2-Q1 |
| D-8 | 번호: 약봉투별 삭제 후 번호 유지, 전체 삭제 후 1부터. 첫 동기화 전 기기 약봉투+서버 약봉투가 둘 다 있으면 둘 다 유지하고 기기 쪽을 서버 번호 뒤로 재번호(기존 "기기 일정이 이긴다" 규칙 폐기) | 채택 | T2-Q5·Q6, T1-D1 |
| D-9 | 구버전 앱(1.0)은 계속 수락하고 복원은 버전별 필터, 최소 버전 강제 없음. 참여자 기기를 새 버전으로 올리는 운영 절차 | 채택 | T1-D2 |
| D-10 | 슬롯 단어(아침·저녁·자기 전)가 약봉투에 있어도 v1은 D6 기본 슬롯만 | 채택 | T3-Q2 |
| D-11 | 촬영 값 확인 후 재촬영 시 이미 고친 값은 버림(경고 먼저). 확인 화면에서 앱이 백그라운드로 가면 사진 폐기. `맞아요` 후 뒤로 가면 재촬영 | 채택 | T3-Q7, T5 U4·U5 |
| D-12 | 파서 범위 한도: 횟수 1..6, 일수 1..365, 분 1..240, 시럽 0.5..50ml. 실기기 인식률 80%/필드는 보고만(릴리스 차단 아님), 오인식 wrong-Read 0이 합격 조건 | 채택 | T3-Q4·Q5 |
| D-13 | iOS 카메라 권한 문구(DT4-2), Android 최근 앱 미리보기 차단 방식(DT4-3: API33+ 최근앱 차단, 26–32 FLAG_SECURE) | 채택, 문구는 H2와 함께 현 승인 | T4 |
| D-14 | 7일 이상 앱을 안 열면 끝난 약봉투 알림이 남는 위험 수용(현재 단일 일정과 동일) | 수용 | T2-Q8 |
| D-15 | 실제 약봉투 형식 대조(H-T3-1)는 저장소 밖에서 현이 눈으로. fixture 목록 보강용이며 설계를 막지 않음 | fixture 작성 전 | T3 |

D-1은 개인정보 경계라 승인 전에는 Android OCR을 배포 빌드에 넣지 않는다. 나머지는 추천대로 구현을 시작해도 되고, 다르게 고르면 해당 파트 문서의 한 곳만 바뀐다. 진행 중 확인 후 현이 정하는 사람 승인 항목은 scope의 H2(MVP 개정 문안)와 H1의 IRB 보고 여부로 그대로 남는다.

## 4. 통합 구현 순서 (의존 그래프)

1. **T1-1·2 계약 타입** (`SyncEvent.kt`, schema, fixtures): 가장 먼저 병합. 나머지가 이 타입 위에서 시작한다.
2. 병렬 가능(서로 파일 분리, 계약 병합 후):
   - T1-3~5 relay 검증·apply·복원 필터
   - T3 파서: 모델·정규화·fixture·파서 (commonMain `domain/pill/*`, 계약과 독립)
   - T4-0 probe(임시 브랜치) → T4-1 commonMain 세션·인터페이스
3. T2: 로컬 v7 마이그레이션 → AlarmCalculator/Bedtime·offset 0 → 다중 일정 CareEngine·삭제 → 알림 합치기·iOS/Android notifier (T1 apply vector 사용).
4. T4 `App(envelope=…)` 파라미터 병합 → T5-1~2(가짜 사용, 병렬 가능) → T5-3~6 화면 → T5-7 기존 UI 테스트 경로 갱신 → T5-8 실제 구현 연결.
5. T4 플랫폼 adapter(iOS Vision/PHPicker/카메라, Android CameraX/PhotoPicker/ML Kit), 개인정보 probe 스크립트.
6. 통합 Self-Check → Code Review(개인정보·삭제·동기화 diff는 Opus 5.5) → Basic QA(실기기 카메라·airplane mode 포함).

공유 파일 충돌 주의: `Components.kt`, `MedicationFlowScreen.kt`, `App.kt`(T4·T5), `CareEngine.kt`(T1 앱 쪽 gap 규칙·T2), M0 소유 빌드 파일(T4: `libs.versions.toml`, `composeApp/build.gradle.kts`, `scripts/gen-ios-project.rb`, 재생성된 pbxproj)은 파트별 task를 순차 병합한다.

## 5. AC → 담당 파트·검증

| AC | 담당 | 검증 위치 |
|---|---|---|
| 01, 05, 06, 07, 08, 09, 13 | T5 (T3 값 모델) | T5 §11 UI·단위 테스트 |
| 02, 21, 23 | T4 (T5 해제 시점) | T4 개인정보 테스트(컨테이너 diff, DB/outbox 덤프, 패킷 캡처, airplane) |
| 03 | T3 판정(`hasAnyRequired`) + T5 팝업 + T4 해제 | T3 fixture N01–N12, T5 팝업 테스트 |
| 04 | T3 | T3 fixture 25종×변형, wrong-Read 0 게이트 |
| 10, 11, 12, 14, 15, 16, 17, 18, 19, 20 | T2 (T5 화면) | T2 테스트 매트릭스, iOS 64개 상한 계산 테스트 |
| 22, 24, 25 | T1 (T2 앱 쪽) | T1 계약·fixture 테스트(valid 29/invalid 70 목표), 복원·tombstone 시험 |

각 AC의 상세 명령·플랫폼은 해당 파트의 Test matrix를 따른다. Android Gradle 테스트 태스크명(`testDebugUnitTest` 등)은 가정이며 첫 구현에서 `./gradlew tasks`로 확인한다.

## 6. 위험·한계 (통합 관점)

- 설계 단계라 빌드·테스트·기기 실행 증거가 없다. Vision ko-KR이 iosX64 테스트 실행 파일에서 도는지, ML Kit이 만드는 파일, APK 크기 증가(추정 약 +16MB 유니버설 디버그), iOS 대기 알림 64개 상한 재확인은 구현 초기 probe로 닫는다.
- 파서 형식 목록은 일반 지식 기반이며 실제 약봉투 표본이 저장소에 없다(D-15).
- 파트 간 이름 가정이 많다. §2 표가 우선하고, 구현 첫 task(T1-2 타입 병합) 직후 각 파트가 자기 가정 이름을 실제 타입으로 맞췄는지 확인한다.
- iOS 최소 버전은 배포 타깃이 이미 16.0이라 변경 없음(T4, Apple 문서 기준). 

## Decisions / Remaining blockers

- 막는 결정: **D-1(ML Kit 통계 전송)** 은 참여자 배포 전에 닫혀야 한다. 구현 시작은 막지 않는다.
- T2·T3의 NEEDS_CONTEXT는 §2 통합 결정(I1~I4)과 D-2·D-5~D-8로 해소된다. 현이 추천과 다르게 고르면 해당 파트만 수정한다.

## Status

READY_FOR_IMPLEMENTATION — 조건: 위 §2 통합 결정 적용, D-1 외 결정은 추천안으로 진행. D-1·D-3·D-4(UX·범위 변경)는 현 확인 권장.
빌드·실기기 동작 증거 없음.
