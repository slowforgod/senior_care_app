# T5 — 화면 흐름과 ViewModel 상태 기계 (약봉투 촬영·확인·알람 설정·관리)

```text
Task / Scope reference: carefull-pill-envelope-ocr-2026-12-09 / Architecture / part T5
  scope: harness/01-planning/carefull-pill-envelope-ocr-2026-12-09/scope.md (D1–D15, AC-01..25 고정)
  담당 AC: AC-01 02 03 05 06 07 08 09 13 (주), AC-12(시작일 화면)·AC-17·18·19(목록·삭제 UI)·AC-10(식사 시간 변경 안내 문구)·AC-21(사진 폐기 시점의 UI 쪽 규칙)
  기준 우선순위: docs/ux/시니어-UX-UI-지침.md > harness/UI_degin/design-draft.md. 코드 없음(설계 문서만).
Base: 9beff85 (branch arch-ocr-ux). 읽은 코드: MedicationFlowViewModel.kt, MedicationFlowScreen.kt, ui/Components.kt, CarefullFlowUITests.swift, AccessibilityTreeTest.kt.
```

## 1. Architecture

### 1.1 경계

```text
Screen (Compose, commonMain)
  └ event ──▶ EnvelopeFlowViewModel (신규, commonMain)  ── 상태: EnvelopeUiState (메모리 전용)
                 ├─ EnvelopeCapture / OcrEngine   (T4, expect/actual — 촬영·갤러리·OCR·권한)
                 ├─ EnvelopeParser                (T3, commonMain 순수 함수)
                 ├─ CareRepository.saveEnvelope / deleteEnvelope / saveMealTimes   (T2)
                 └─ MedicationAlarmCoordinator.afterSave()                         (기존)
MedicationFlowViewModel (기존) — 오늘 드실 약 결과 기록, 직접 입력 3단계 편집기, 전체 삭제. 구조 유지.
```

- **새 ViewModel 하나**(`EnvelopeFlowViewModel`)만 추가한다. 이유: 기존 `MedicationFlowViewModel`의 draft는 "저장된 일정 1개를 편집기로 되살리는(hydrate)" 가정에 묶여 있어, 약봉투별 일정에 얹으면 hydrate·`pendingSave` 규칙이 깨진다. 촬영 흐름의 상태(사진·읽은 값·단계)는 저장하지 않는 값이라 별도 객체로 두는 것이 AC-21(디스크에 남지 않음)에도 맞다. 더 작은 대안(기존 VM에 필드 추가)은 위 이유로 기각.
- 기존 규칙을 그대로 따른다: 평범한 클래스 + 주입된 `CoroutineScope`/`AppClock`/`IdGenerator`, 상태는 `StateFlow`, 저장 명령은 재시도 때 같은 `commandId`를 재사용(`pendingSave` 패턴), 오류는 `UiMessage` 종류로만 내보내고 화면이 한국어로 바꾼다. 문구에 사진·약 이름·저장소 상세를 싣지 않는다.
- **라우팅**: 지금은 `settingsOpen: Boolean` 하나(`App.kt`가 호출). `sealed interface MedicationRoute { Today, Envelope(step), Manual, EnvelopeList, EnvelopeDetail(id), PastList, MealTimes }`을 `App.kt`(또는 복약 탭 호스트)가 hoist한다. 하위 화면 왼쪽 위 "돌아가기"(지침 8)는 모든 화면 동일.
- **메모리 전용 규칙(AC-21 UI 쪽)**
  - 사진은 `EnvelopeFlowViewModel`의 private 필드(`image: EnvelopeImage?`)에만 있고, `EnvelopeUiState`에는 **다운스케일 썸네일 핸들**(`ThumbnailBitmap?`)만 노출한다. OCR 원문 줄(`List<String>`)은 파서 호출 지역 변수로만 쓰고 필드·상태·로그에 두지 않는다.
  - 약품명·시럽 ml·보관은 `EnvelopeUiState.extras`(표시 전용)에 두고 저장 명령 타입에 필드가 없다(AC-22는 T2 계약 쪽, 여기서는 "명령에 넣을 수 없는 구조"를 지킨다).
  - **`rememberSaveable`, `SavedStateHandle`, `Bundle`, 로그, 크래시 breadcrumb에 이 상태를 넣지 않는다.** 구현 체크: `EnvelopeUiState`는 `Parcelable/Serializable`이 아니다.
  - 사진 폐기(`image.release()`) 시점: ① `맞아요`를 누른 순간(확인 화면을 떠남), ② 거부 팝업의 어느 버튼이든 누른 순간(다음 동작 시작 **전에**), ③ 확인 화면·인식 중 `돌아가기`, ④ 앱이 백그라운드로 가는 순간(§3 `AppStopped`), ⑤ ViewModel 해제(`close()`). 해제 후 `thumbnail = null`.
  - 세로 방향 고정은 이 설계의 전제가 아니다. 회전·구성 변경에서도 상태는 VM에 있으므로 유지되고, Android 프로세스 종료 시에는 **복원하지 않고** 처음(`Today`)부터 시작한다(사진이 디스크로 가지 않으므로 정상).

### 1.2 화면 목록과 흐름

```text
Today ─(주) 약봉투 찍어서 알람설정하기─▶ Chooser ─ 카메라로 찍기 ─┐
  │                                         └ 갤러리에서 첨부하기 ─┤  (카메라 권한 거부 → PermissionDenied)
  │                                                                ▼
  │                                                           Recognizing ─ 실패/시간초과 ─▶ Rejected(팝업, 3버튼)
  │                                                                │ 필수값 1개 이상 읽힘                ▲ 필수값 0개
  │                                                                ▼
  │                                                            Confirm ──(고치기)── EditDoses / EditDays / EditTimings
  │                                                                │ 맞아요(필수값 모두 채워짐)
  │                       횟수 ≥ 5 또는 "N시간마다" ◀──────────────┤
  │                       → Manual(3단계 편집기, 채워서 열림)       ▼ (복약시기 둘 이상이면 TimingChoice 먼저)
  │                                                            SlotPick ─▶ MealTimes ─▶ Review ─ 저장 ─▶ Saved
  │
  ├─(보조) 직접 입력하기 ─▶ Manual(기존 3단계, 새 약봉투 일정 만들기)
  ├─ 내 약봉투 보기 ─▶ EnvelopeList ─▶ EnvelopeDetail ─ 이 약봉투 지우기 ─▶ DeleteConfirm
  │                      ├ 지난 약봉투 보기 ─▶ PastList ─▶ EnvelopeDetail(읽기)
  │                      ├ 식사·취침 시간 바꾸기 ─▶ MealTimes(단독)
  │                      └ 모든 기록 지우기(기존 전체 삭제, 이곳으로 이동)
```

화면마다 **주된 행동은 하나**(가장 크게 채운 버튼), 나머지는 테두리 버튼, 삭제는 빨간 계열(지침 1).

## 2. Screen-state table

`step` 값은 `EnvelopeStep`(sealed). 표의 "사진"은 메모리의 원본/썸네일 보유 여부.

| step | 화면(제목) | 보이는 것 | 주 버튼(채움) | 보조 | 사진 | 빠져나가는 조건 |
|---|---|---|---|---|---|---|
| `Closed` | 복약 `Today` | 오늘 드실 약 카드, 알림 거부 배너(기존), 하단 진입 버튼들 | `약봉투 찍어서 알람설정하기` | `직접 입력하기`, `내 약봉투 보기` | 없음 | 버튼 |
| `Chooser` | 약봉투 사진 | "약봉투의 글자가 잘 보이게 찍어 주세요." "사진은 기기 안에서만 읽고 저장하지 않아요." | `카메라로 찍기` | `갤러리에서 첨부하기`, `직접 입력하기` | 없음 | 선택, 돌아가기 → `Closed` |
| `Capturing(source)` | (시스템 카메라/Photo Picker가 위에 뜸) | 앱 화면은 Chooser 그대로 두고 버튼 비활성 | – | – | 없음→있음 | `Captured`→`Recognizing`, `Cancelled`→`Chooser`(말 없이), `PermissionDenied`→`PermissionDenied`, `CameraUnavailable`→`PermissionDenied(noCamera)`, `Failed`→`Rejected(Unreadable)` |
| `PermissionDenied(canAskAgain, noCamera)` | 카메라를 쓸 수 없어요 | 이유 한 문장(§6), 설정에서 켜는 방법 | `설정 열기`(카메라 없음이면 숨김) | `갤러리에서 첨부하기`, `직접 입력하기` | 없음 | `설정 열기`→앱 설정, 돌아오면(`AppStarted`) 권한 재확인→허용이면 `Chooser`(안내 한 줄), 아니면 그대로 |
| `Recognizing` | 사진 읽는 중 | "사진을 읽고 있어요. 잠깐만 기다려 주세요." (글자만, 깜빡임 없음) | – | `그만두기` | 있음 | OCR 결과→`Confirm`/`Rejected`, 20초 시간 초과→`Rejected(Timeout)`, `그만두기`·백그라운드→사진 폐기 후 `Chooser` |
| `Rejected(reason)` | (팝업, 아래 화면은 Chooser 배경) | D15 문구 **정확히**(§6 C-30). 이유가 읽기 실패/시간 초과/사진 열기 실패이면 둘째 문장만 다름(§6) | `다시 찍기` | `다른 사진 고르기`, `직접 입력하기` | **즉시 폐기** | 세 버튼, 돌아가기 키 = `Chooser`로(일정·알람 없음) |
| `Confirm` | 사진에서 읽은 내용 | 썸네일, 필수 3행, 참고 행들, 빈칸 안내, 복약시기 여러 개 안내 | `맞아요`(필수 빈칸 있으면 비활성 + 이유 글) | `사진 다시 고르기`(아래 R) | 있음 | `맞아요`→사진 폐기 후 다음 단계, 행 탭→`Edit*`, 돌아가기→사진 폐기 후 `Chooser` |
| `EditDoses` | 하루에 먹는 횟수 | 기존 `DoseCountStep`의 큰 숫자와 `한 번 줄이기/늘리기`(1..6) | `확인`(값 반영 후 Confirm) | `돌아가기` | 있음 | 확인/돌아가기→`Confirm` |
| `EditDays` | 먹는 날 수 | 숫자 입력(기존 `LabeledField` 숫자판 + `확인`), "예시: 일주일 동안 먹으면 7" | `확인` | 돌아가기 | 있음 | 1..3650 아니면 오류 글, 확인→`Confirm` |
| `EditTimings` | 약 먹는 때 | `ChoiceRow` 4개(식사 전/식사 후/식사 바로 후/자기 전) + 식사 전·후면 "분" 입력(기본값 표시) | `확인` | 돌아가기 | 있음 | →`Confirm` |
| `TimingChoice` | 복약시기가 여러 개예요 | 읽힌 복약시기를 체크 행으로 나열, 아무것도 미리 고르지 않음 | `다음`(1개 이상 골라야 활성) | `돌아가기` | **없음** | →`SlotPick` |
| `SlotPick` | 알림받을 때 | "하루 N번 드시니 알림받을 때를 골라 주세요." 슬롯 체크 행(아침/점심/저녁/자기 전) D6 기본 체크 | `다음`(1개 이상) | `돌아가기` | 없음 | →`MealTimes` |
| `MealTimes` | 식사·취침 시간 | 필요한 슬롯만. 이미 있으면 값 + "이대로 할까요?" | 있음: `이대로 할게요` / 빈 칸 있음: `다음`(모두 채워야 활성) | 있음: `시간 바꾸기` | 없음 | →`Review` |
| `Review` | 알람 확인 | 자동 라벨, 시작일(기본 오늘)+`시작일 바꾸기`, 알람 목록(시각), "오늘 이미 지난 시간" 안내 | `알람 저장하기` | `시작일 바꾸기`, `돌아가기` | 없음 | 저장 성공→`Saved`, 실패→오류 글+재시도 |
| `StartDate` | 약 먹기 시작하는 날 | 기존 `PeriodStep` 시작일 부분(하루 전/오늘/하루 뒤) | `확인` | 돌아가기 | 없음 | →`Review` |
| `Saved` | 저장했어요 | 결과 글(§6), 알림 거부 시 기존 배너+`설정 열기` | `오늘 드실 약 보기` | – | 없음(상태 전부 초기화) | →`Closed` |

**R `사진 다시 고르기`**: 확인 화면에서 사진이 잘못 찍혔을 때 `Chooser`로 가는 길. 누르면 사진·읽은 값을 버린다. 주 버튼이 아니라 테두리 버튼.

기존 편집기(`Manual`)는 §5.

## 3. ViewModel — 상태와 이벤트

### 3.1 상태

```kotlin
// 설계용 의사 코드: 이름·필드는 구현 시 이 표를 따른다. 직렬화 가능 타입으로 만들지 않는다(AC-21).
data class EnvelopeUiState(
  val step: EnvelopeStep = EnvelopeStep.Closed,
  val thumbnail: ThumbnailBitmap? = null,            // 원본 사진은 VM private 필드
  val doses: Int? = null,                            // 필수 ① 1..6, null=빈칸
  val dosesNeedFixedTimes: Boolean = false,          // 5회 이상 또는 "N시간마다"(AC-08)
  val days: Int? = null,                             // 필수 ② 1..3650, null=빈칸
  val timingsRead: List<DoseTiming> = emptyList(),   // 읽힌 복약시기(여러 개 가능, 합치지 않음)
  val timingsChosen: List<DoseTiming> = emptyList(), // 사용자가 정한 것(단일이면 읽은 것과 같음)
  val slots: Set<DoseSlot> = emptySet(),             // 체크된 슬롯
  val extras: DisplayExtras = DisplayExtras.None,    // 약품명들·시럽 ml·보관: 표시 전용
  val mealInputs: Map<MealSlot, String> = emptyMap(),
  val mealTimesMode: MealTimesMode,                  // Confirmed(이미 있음) | Editing | Missing
  val startDate: LocalDate? = null,
  val rejectReason: RejectReason? = null,            // NoMedicationInfo | Unreadable | Timeout
  val cameraDenied: CameraDenial? = null,            // canAskAgain, noCamera
  val isSaving: Boolean = false,
  val pendingDeleteId: EnvelopeId? = null,           // 약봉투 지우기 확인 중
  val success: UiMessage? = null, val error: UiMessage? = null,
) { val blankRequired: List<RequiredField> /* Doses, Days, Timing */ ; val canConfirm get() = blankRequired.isEmpty() }
```

`UiMessage`에 추가(종류만): `EnvelopeSaveSucceeded, EnvelopeSaveFailed, EnvelopeDeleteSucceeded, EnvelopeDeleteFailed, MealTimesSaved, MealTimesSaveFailed, DaysInvalid(기존 PeriodDaysInvalid 재사용 가능), SlotsNoneChosen, TimingNoneChosen, ImageCleared`.

### 3.2 이벤트(VM 공개 함수)

| 그룹 | 이벤트 | 동작 |
|---|---|---|
| 진입 | `onScanEntry()` | `Closed`→`Chooser` (저장소 준비 전/사용 불가면 무시: 기존 `isWritable()`) |
| | `onManualEntry()` | 열려 있는 촬영 상태 폐기 후 `Manual`(빈 초안) |
| 촬영 | `onCameraChosen()` / `onGalleryChosen()` | `Capturing(source)`. 카메라는 `capture(Camera)`가 권한 요청까지 포함(T4) |
| | `onCaptureOutcome(o)` | `Captured`→`Recognizing`+OCR 시작, `Cancelled`→`Chooser`, `PermissionDenied`/`CameraUnavailable`→`PermissionDenied`, `Failed`→`Rejected(Unreadable)` |
| | `onPermissionRechecked(granted)` | 설정에서 돌아왔을 때. 허용이면 `Chooser` + 안내 |
| | `openAppSettings()` | `EnvelopeCapture.openAppSettings()` |
| 인식 | `onRecognized(reading)` | 필수 3개 중 1개 이상 `Recognized`면 `Confirm`, **0개면 `Rejected(NoMedicationInfo)`** (AC-03; "필수값"=1일 횟수·일수·복약시기). 판정은 `reading.hasAnyRequired` 한 줄(T3) |
| | `onRecognitionFailed()` / `onRecognitionTimeout()` | `Rejected(Unreadable/Timeout)` |
| | `onCancelRecognition()` | 폐기 후 `Chooser` |
| 거부 | `onRejectRetake()` / `onRejectPickOther()` / `onRejectManual()` / `onRejectDismissed()` | 모두 먼저 `releaseImage()`, 그다음 각각 카메라 재시작 / 갤러리 시작 / `Manual` / `Chooser`. 일정·알람 생성 없음 |
| 확인 | `onEditField(f)` | `EditDoses/EditDays/EditTimings` |
| | `onDosesChanged(n)`, `onDaysChanged(text)`, `onTimingsEdited(list)`, `onFieldEditDone()` | 값만 바꾸고 `Confirm`으로. 빈칸은 사용자가 채울 때까지 null(기본값으로 채우지 않음: AC-05) |
| | `onConfirm()` | `canConfirm`이 아니면 **무시**(+접근성 안내용 `error` 설정 없음; 버튼이 이미 비활성). 맞으면 `releaseImage()` 후: ① `doses≥5`/`EveryHours`→`Manual(prefill)`, ② `timingsRead.size>1`→`TimingChoice`, ③ 그 외→`SlotPick`(`slots=defaultSlots(doses, timings)`) |
| | `onRetakeFromConfirm()` | `releaseImage()` 후 `Chooser` |
| 복약시기 | `onTimingToggled(t)` | 식사 기준 시기끼리는 하나만(서로 바꿈), 자기 전은 따로 체크 가능. **미리 고르지 않음** |
| | `onTimingChoiceNext()` | 0개면 `TimingNoneChosen`, 아니면 `SlotPick` |
| 슬롯 | `onSlotToggled(s)`, `onSlotsNext()` | 0개면 `SlotsNoneChosen`. 체크 수 ≠ 횟수는 막지 않고 경고 글만(§7 결정 U3) |
| 시각 | `onMealChanged(slot, text)` | 기존 `parseTime` 규칙(HH:mm) |
| | `onMealTimesAccept()` / `onMealTimesEdit()` / `onMealTimesNext()` | 이미 있는 값은 "이대로 할게요"로 통과, 바꾸기면 입력 칸, 빈 슬롯만 필수 |
| 저장 | `onStartDateShift(d)`, `onStartDateToday()` | `StartDate` 단계, 기존 `onPeriodStart*`와 같은 동작 |
| | `onSave()` | `isSaving`이면 무시. `SaveEnvelopeCommand`를 만들어(없을 때만, 재시도는 같은 command) `repository.saveEnvelope`. **이 호출 전에는 어떤 알람도 예약하지 않는다(AC-13)**: `coordinator.afterSave()`는 저장 `Success` 후 한 번만 |
| 관리 | `onOpenList()`, `onOpenPast()`, `onOpenEnvelope(id)` | 목록·상세 화면(읽기) |
| | `onRequestDeleteEnvelope(id)`, `onCancelDeleteEnvelope()`, `onConfirmDeleteEnvelope()` | 기존 전체 삭제와 같은 2단 확인. 성공 시 목록으로 |
| 수명 | `onAppStopped()` | `Recognizing`/`Confirm`/`Rejected`면 사진 폐기, 다음에 앱이 돌아오면 `Chooser`+`ImageCleared` 안내(결정 U4). `Capturing` 중에는 **폐기하지 않는다**(시스템 카메라가 앞에 있는 동안 앱이 정지될 수 있음) |
| | `onBack()` | 아래 표 |
| | `close()` | `releaseImage()`, 상태 초기화 |

**`onBack()` 규칙**: `Chooser`→`Closed` / `PermissionDenied`→`Chooser` / `Recognizing`→사진 폐기·`Chooser` / `Rejected`→`Chooser` / `Confirm`→사진 폐기·`Chooser` / `Edit*`→`Confirm` / `TimingChoice`→`Chooser`(사진은 이미 폐기됨, 값은 버림. 이 지점에서 되돌아가려면 새로 찍어야 함: 결정 U5) / `SlotPick`→`TimingChoice` 또는(복약시기 하나) `Chooser` / `MealTimes`→`SlotPick` / `Review`→`MealTimes` / `StartDate`→`Review` / `Saved`→`Closed`.

### 3.3 전이 불변식(단위 테스트로 고정)

1. `Captured` 후 `Confirm`에 도달하려면 `reading.hasAnyRequired`가 참이어야 한다.
2. `Rejected`·`Confirm` 이탈 직후 `image == null`, `thumbnail == null`(`FakeEnvelopeImage.released == true`).
3. `SaveEnvelopeCommand`가 repository에 도달하기 전에 `FakeAlarmCoordinator`의 예약 호출 수는 0.
4. 필수 빈칸이 있으면 `onConfirm()`은 단계를 바꾸지 않는다. 파서가 `NotRead`로 준 값은 어떤 경로로도 기본값이 되지 않는다.
5. 복약시기가 둘 이상이면 `timingsChosen`은 사용자의 `onTimingToggled` 없이 비어 있다(합치지 않음).
6. 상태 클래스에 사진·OCR 줄 타입이 없다(컴파일 타임: `EnvelopeUiState`가 `ThumbnailBitmap`만 참조).

## 4. 화면별 상세

### 4.1 Today — 진입(AC-01)

현재 `알람 설정하기`/`알람 설정 바꾸기` 한 버튼을 아래로 바꾼다.

- 일정이 없을 때(빈 상태): 제목·날짜·"오늘 예정된 알람이 없어요." 바로 아래에 주 버튼 `약봉투 찍어서 알람설정하기`(64dp 이상, 채움), 보조 `직접 입력하기`(56dp 이상, 테두리). 첫 화면(SE 375×667, 가장 큰 글자)에서 두 버튼이 스크롤 없이 보여야 한다.
- 일정이 있을 때: 오늘 드실 약 카드들(위) → 같은 두 버튼 → `내 약봉투 보기`(테두리). 매일 쓰는 것을 위에, 가끔 쓰는 것을 아래(지침 5).
- 카드 한 장은 **회차 하나**(약봉투별). 약봉투가 둘 이상이면 시각 아래에 "약봉투 N" 줄을 붙인다(라벨은 T2의 `envelopeLabel`). 같은 시각 합침의 알림·재알림은 이 문서 범위 밖(AC-14·15); 카드 레이아웃만 지금 구조를 유지한다.
- `알람 설정 바꾸기`(기존 일정 편집)는 없어진다. 이유: 일정이 약봉투별이 되어 "하나를 고쳐 쓰는" 화면의 대상이 없다. 바꾸려면 `이 약봉투 지우기` 후 새로 만든다(결정 U2).
- 테스트 태그: `open_scan_entry`, `open_manual_entry`, `open_envelope_list`. **기존 `open_alarm_settings` 태그는 `open_manual_entry`로 대체**되므로 `CarefullFlowUITests.swift`의 해당 호출 갱신이 필요하다(§10 T5-7).

### 4.2 Chooser — 카메라/갤러리(AC-02)

- 제목 "약봉투 사진". 본문 두 줄(22sp): "약봉투의 글자가 잘 보이게 찍어 주세요." / "사진은 기기 안에서만 읽고 저장하지 않아요."
- 버튼 3개 세로: `카메라로 찍기`(채움), `갤러리에서 첨부하기`(테두리), `직접 입력하기`(테두리). 아이콘만인 버튼 없음. 사진 1장.
- 선택 중(`Capturing`)에는 세 버튼 모두 비활성이고 "카메라를 여는 중이에요." 글. 시스템 UI가 닫히면 결과로 전이.
- 갤러리는 권한 없이 시스템 선택기(iOS PHPicker/Android Photo Picker, T4). 갤러리에서 고른 사진도 이후 흐름은 완전히 동일.
- `OcrAvailability.Unavailable`(예: 지원되지 않는 OS 버전, T4가 판정)이면 Chooser 대신 안내 화면: "이 기기에서는 사진 읽기를 쓸 수 없어요. 직접 입력해 주세요." + `직접 입력하기`(채움). 주 진입 버튼은 숨기지 않고 눌렀을 때 이 안내가 나온다(눌러도 아무 일도 없는 버튼 금지).

### 4.3 PermissionDenied(AC-02)

- 제목 "카메라를 쓸 수 없어요". 본문 C-10. 앱 설정에서 켜는 방법 한 줄(C-11).
- 버튼: `설정 열기`(채움) / `갤러리에서 첨부하기` / `직접 입력하기`. 조용히 실패하지 않는다: 카메라 권한 거부는 **항상** 이 화면으로 온다.
- Android에서 "다시 묻지 않음"이 아닌 첫 거부(`canAskAgain=true`)는 한 번 더 시스템 요청이 가능하므로 `다시 허용 요청하기`(채움)를 `설정 열기` 대신 둔다. 이 구분은 T4가 `canAskAgain`으로 준다.
- 카메라가 없는 기기/시뮬레이터(`noCamera`): `설정 열기`를 숨기고 본문만 C-12.
- 설정에서 돌아오면(`AppStarted`/`onResume`) `onPermissionRechecked`. 허용됨→`Chooser`에 "카메라를 켰어요. 이제 찍을 수 있어요." 한 줄.

### 4.4 Recognizing / 거부 팝업(AC-03, D15)

- `Recognizing`: 글자만. 타이머나 깜빡이는 표시를 쓰지 않는다. OCR은 백그라운드에서, 20초 안에 끝나지 않으면 `Rejected(Timeout)`.
- **거부 팝업**(모달 다이얼로그, 배경 터치·시스템 뒤로 가기 = `RejectDismissed` → `Chooser`):
  - 본문(기본, `NoMedicationInfo`): "이 사진에서 복약 정보를 찾지 못했어요. 약봉투가 잘 보이게 다시 찍거나 다른 사진을 골라 주세요." — D15 문구 그대로, 한 글자도 바꾸지 않는다(테스트가 문자열 상수와 비교).
  - 버튼 세로 3개, 각 64dp 이상: `다시 찍기`(채움) / `다른 사진 고르기` / `직접 입력하기`(테두리). 순서·라벨 고정.
  - 어떤 버튼이든 사진을 먼저 버린다. `다시 찍기`는 카메라를 바로 연다(권한이 없으면 `PermissionDenied`), `다른 사진 고르기`는 갤러리를 바로 연다.
  - 읽기 실패·시간 초과·사진 열기 실패는 같은 팝업·같은 버튼에 **첫 문장만** 다르다(C-31~33). 둘째 문장과 버튼은 동일해 사용자가 할 일이 한 가지로 정리된다.
- 팝업이 뜨면 접근성 초점이 팝업 제목/본문으로 이동하고 본문이 자동으로 읽힌다(§8).

### 4.5 Confirm(AC-05·06·07)

레이아웃(위→아래, 한 화면에서 스크롤 가능, **`맞아요`는 하단에 고정**해 가장 큰 글자에서도 보임):

1. 돌아가기 / 제목 "사진에서 읽은 내용" (28sp 굵게)
2. 안내 한 줄: "사진과 맞는지 확인해 주세요. 틀린 곳은 눌러서 고쳐요."
3. **썸네일**(높이 최대 160dp, 글자 배율 1.5 이상이면 96dp). 접근성 설명: "찍은 약봉투 사진. 아래 읽은 내용과 맞는지 비교해 보세요." 사진 크게 보기 버튼은 결정 U6.
4. **필수 3행**(각 행 한 줄 전체가 눌림, 56dp 이상, 라벨 위·값 아래 세로 배치로 큰 글자에서도 안 잘림):
   - `하루에 먹는 횟수` — "3번" / 빈칸이면 "빈칸 · 눌러서 채우기"
   - `먹는 날 수` — "7일" / 빈칸 동일
   - `약 먹는 때` — "식사 후 30분" / "식사 후, 자기 전"(여러 개: 합치지 않고 나열) / 빈칸 동일
   - 빈칸 행은 굵은 빨간 테두리 **그리고** 글자("빈칸")로 표시한다(색만으로 전하지 않음, 지침 7).
   - 행 오른쪽 끝에 "고치기" 글자(`›`만 쓰지 않음).
5. 복약시기가 둘 이상이면 해당 행 아래 고정 안내: "복약시기가 여러 개예요. 맞아요를 누르면 알람 받을 때를 직접 골라요."(AC-07)
6. **참고 행들**(읽힌 것만, 글처럼 보이는 행, 탭 불가): `약 이름`(여러 개면 줄바꿈 목록), `1회 시럽 양`, `보관 방법` 앞에 작은 제목 "참고용이에요. 알람에는 쓰이지 않고 저장되지 않아요." 읽지 못한 참고 값은 행을 만들지 않는다(필수가 아니므로 진행을 막지 않음, D10).
7. 하단 고정 영역: 빈칸이 있으면 이유 글 "빈칸 N개를 채우면 누를 수 있어요." + 비활성 `맞아요`; 없으면 활성 `맞아요`(채움 64dp) + `사진 다시 고르기`(테두리).

**AC-05의 "`다음`"은 이 화면에서 `맞아요`이다**(D10·AC-06의 확인 버튼과 같은 버튼). 비활성 상태는 흐리게만 표현하지 않고 이유 글을 같은 영역에 둔다. 이후 단계의 진행 버튼은 `다음`.

**참고 값의 "탭해서 고치기"(AC-06 "각 값은 탭해서 고칠 수 있다")**: 약 이름·시럽 ml·보관은 저장되지 않고 알람에 쓰이지 않으므로 고쳐도 결과가 같다. 기본 설계는 **필수 3값과 분 값만 탭해서 고치고, 참고 값은 읽기 전용**으로 둔다. AC-06 문구와의 차이는 결정 U1로 올린다. 현이 "모든 값을 고치게"를 원하면 참고 행도 같은 행 모양+문자 입력 화면(`EditExtra`, 메모리만)으로 열면 되며 비용이 작다.

**수정 화면**(`EditDoses/EditDays/EditTimings`): 한 화면에 한 가지. 기존 컴포넌트 재사용: 횟수는 `DoseCountStep`의 큰 숫자+줄이기/늘리기, 일수는 `LabeledField`(숫자판 `확인` 버튼 포함, 지침 2의 "예시:"를 칸 밖에), 복약시기는 `ChoiceRow`. 1..6 밖의 읽은 횟수(예: 8)는 `doses=null`(빈칸) + `dosesNeedFixedTimes=true` 처리하고 Confirm에 "하루 6번보다 많아요. 맞아요를 누르면 시간을 직접 정해요."를 보여 준다(AC-08).

### 4.6 TimingChoice(AC-07)

- 제목 "복약시기가 여러 개예요". 본문 "알람 받을 때를 직접 골라 주세요. 읽은 내용을 하나로 합치지 않아요."
- 읽힌 복약시기마다 한 줄 전체가 눌리는 체크 행(`CheckRow`: 체크 표시 + "선택됨"/"선택 안 됨" 글자). **아무것도 미리 체크하지 않는다.** 식사 기준 시기(식전/식후/식후 바로)는 서로 배타(하나 고르면 다른 식사 기준 체크가 풀림, 그 사실을 한 줄로 알림: "식사 기준은 하나만 고를 수 있어요."), 자기 전은 독립.
- `다음`은 1개 이상 골라야 활성. 비활성이면 이유 글 "하나 이상 골라 주세요."

### 4.7 SlotPick(AC-08)

- 제목 "알림받을 때". 본문 "하루 N번 드시니 알림받을 때를 골라 주세요."(N=확인한 횟수)
- 체크 행 4개: `아침`, `점심`, `저녁`, `자기 전`. 각 행에 선택한 복약시기를 글로 덧붙임(예: "아침 · 식사 후 30분", "자기 전 · 자기 30분 전"). D6 기본 체크: 1회 아침 / 2회 아침·저녁 / 3회 아침·점심·저녁 / 4회 아침·점심·저녁·자기 전 / 자기 전뿐이면 자기 전 하나. 기본 계산은 순수 함수(`defaultSlots`, T2/T3 소유) 호출 결과를 그대로 표시한다.
- 체크 수와 횟수가 다르면 비차단 안내: "N번 드시는데 M개를 골랐어요. 맞으면 다음을 눌러 주세요."(결정 U3).
- 5회 이상·시간 간격 표기는 이 화면에 오지 않고 `onConfirm`에서 `Manual(prefill)`로 간다(§5).

### 4.8 MealTimes(AC-09, AC-10 안내)

- **필요한 슬롯만** 보여 준다: 고른 슬롯 → 식사 시각(아침/점심/저녁) 또는 취침 시각.
- 모든 필요한 시각이 이미 있으면: 제목 "식사·취침 시간", 시각 목록(예: 아침 08:00, 자기 전 22:30), 그 아래 바로 질문 "이대로 할까요?"와 답 버튼 `이대로 할게요`(채움) / `시간 바꾸기`(테두리).
- 없는 시각이 있으면: 없는 슬롯만 입력 칸(기존 `LabeledField` 텍스트, 칸 밖 "예시: 아침 8시는 08:00"). 이미 있는 슬롯은 위에 글로 보여 준다. `다음`은 모두 유효해야 활성.
- `시간 바꾸기` 또는 이 시각을 쓰는 약봉투가 이미 있으면 안내 한 줄: "이 시간을 쓰는 다른 약봉투 K개의 아직 안 울린 알람도 같이 바뀌어요. 이미 기록한 것은 그대로예요."(AC-10)
- 입력 규칙은 기존 `parseTime`(`HH:mm`, 0..23/0..59). 틀리면 기존 `MealTimeInvalid`.
- 목록의 `식사·취침 시간 바꾸기`에서도 같은 화면을 단독으로 연다(저장은 `saveMealTimes`, T2).

### 4.9 Review와 저장(AC-12, AC-13)

- 제목 "알람 확인". 자동 라벨(T2 `envelopeLabel`: `약봉투 N · M월 D일부터 K일`), 시작일 줄(`시작일: 12월 9일 (수) · 오늘`, 기본 오늘), `시작일 바꾸기`(→`StartDate`).
- 알람 목록: 시각 줄들("08:30 · 아침 식사 후"). 오늘 이미 지난 시각이 있으면 그 줄 아래 "오늘은 이미 지나서 알람이 울리지 않아요."(AC-12).
- 주 버튼 `알람 저장하기`. **이 버튼을 누르기 전까지 알람은 하나도 예약되지 않는다(AC-13)**; `Review` 이전 어떤 단계도 repository 쓰기나 `afterSave()`를 호출하지 않는다.
- 저장 중: 버튼 글자 "저장 중…", 비활성(기존 방식). 실패(`SaveFailed`): 화면에 빨간 글+글자 "저장하지 못했어요. 다시 해 주세요." 같은 command로 재시도. `GenerationMismatch`(`Stale`): 기존 메시지. `StorageUnavailable`: 기존 메시지, 모든 컨트롤 비활성.
- 저장 성공 → `Saved`: "저장했어요. 알람은 12월 9일부터 울려요."(시작일 기준) + 기존 알림 거부 배너(`notificationsDenied`)와 `설정 열기`. 알림 권한 요청은 지금처럼 저장 직후 `afterSave()`가 한다.

### 4.10 목록·상세·삭제(AC-17·18·19, UI만)

- `EnvelopeList`("내 약봉투"): 진행 중 약봉투를 한 줄 한 행(라벨 + "12월 15일까지"/"끝나는 날 없음"), 행을 누르면 상세. 빈 상태: "아직 약봉투가 없어요." + `약봉투 찍어서 알람설정하기`. 아래에 `지난 약봉투 보기`(N개), `식사·취침 시간 바꾸기`, 맨 아래 `모든 기록 지우기`(기존 2단 확인 그대로 이전: 이유는 이제 편집기 3단계 화면은 새 약봉투를 만드는 곳이라 전체 삭제가 어울리지 않기 때문; 결정 U7).
- `PastList`("지난 약봉투"): 종료일이 지난 약봉투. 행: 라벨 + "12월 15일에 끝났어요". 빈 상태: "지난 약봉투가 없어요."
- `EnvelopeDetail`: 라벨, 기간, 알람 시각들, 복용 기록(`statusLabel` 그대로, 날짜별), 맨 아래 `이 약봉투 지우기`(빨간 테두리). 지난 약봉투 상세도 같은 화면(알람 영역은 "끝났어요").
- **삭제 확인**(지침 9, 기존 전체 삭제와 같은 구조): `이 약봉투 지우기` → 같은 화면 안에서 설명 "약봉투 2의 일정, 알람, 복용 기록이 지워져요. 식사·취침 시간과 다른 약봉투는 그대로예요. 되돌릴 수 없어요." + `약봉투 2 지우기`(빨간 채움) + `취소`. 성공 "약봉투 2를 지웠어요." 후 목록으로, 실패 "지우지 못했어요. 다시 해 주세요."
- 라벨 번호는 다시 쓰지 않으므로(AC-17) 지운 뒤 목록이 `약봉투 1`, `약봉투 3`처럼 보일 수 있다. 화면은 그대로 보여 준다.
- 서버 tombstone 동기화·오프라인 지연은 T2/T6 소유. 이 화면은 로컬 삭제 성공 기준으로 결과를 알리고 동기화 상태를 따로 말하지 않는다(기존 전체 삭제와 동일).

## 5. 기존 3단계 편집기 재사용(AC-01 보조, AC-08)

- `Manual`은 기존 `AlarmSettingsScreen`(1/3 약 먹는 기간 → 2/3 하루에 몇 번 → 3/3 알림받을 시간, 마지막에 `저장`)을 재사용한다. 변경은 둘:
  1. **저장 결과가 "일정 대체"가 아니라 "새 약봉투 추가"**: `SaveScheduleCommand` 대신 T2의 `SaveEnvelopeCommand`를 만든다(고정 시각 알람들 + 기간). 3단계 화면 하단의 `기록 지우기` 영역은 빼고 목록 화면으로 옮긴다.
  2. **채워서 열기**: `MedicationFlowViewModel.beginEnvelopeDraft(prefill: DraftPrefill?)`가 hydrate를 건너뛰고 빈/채운 draft를 만든다. `DraftPrefill(startDate=오늘, days: Int?, doseCount: Int?)`. 촬영 경로에서 횟수 5 이상이면 `doseCount=읽은 값(최대 6)`, 시각 칸은 비우고 3단계로 바로 가지 않고 1/3부터 시작한다(사용자가 채운 값을 확인할 수 있도록; 읽은 날 수는 1/3에 채워짐). 읽은 횟수가 6 초과/"N시간마다"면 `doseCount=null`.
- 편집기에는 "사진에서 읽은 값으로 채웠어요. 맞는지 확인해 주세요." 한 줄을 1/3 상단에 보여 준다(촬영 경로일 때만).
- 직접 입력 경로(AC-01)의 약봉투 라벨은 기간 입력에 따라 `약봉투 N · …K일` / `… (종료일 없음)`.
- 기존 `UiMessage.TimesIncomplete`, `TimesDuplicate`, `FixedTimeInvalid`, `PeriodDaysInvalid` 그대로.

## 6. 한국어 문구표 (해요체, 질문형 버튼·제목 없음)

| ID | 위치 | 문구 |
|---|---|---|
| C-01 | Today 주 버튼 | 약봉투 찍어서 알람설정하기 |
| C-02 | Today 보조 버튼 | 직접 입력하기 |
| C-03 | Today 목록 진입 | 내 약봉투 보기 |
| C-04 | Today 빈 상태 | 오늘 예정된 알람이 없어요. (기존) |
| C-05 | Chooser 제목 | 약봉투 사진 |
| C-06 | Chooser 안내 | 약봉투의 글자가 잘 보이게 찍어 주세요. / 사진은 기기 안에서만 읽고 저장하지 않아요. |
| C-07 | Chooser 버튼 | 카메라로 찍기 · 갤러리에서 첨부하기 · 직접 입력하기 |
| C-08 | 카메라 여는 중 | 카메라를 여는 중이에요. (갤러리: 사진을 고르는 중이에요.) |
| C-09 | 읽기 불가 기기 | 이 기기에서는 사진 읽기를 쓸 수 없어요. 직접 입력해 주세요. |
| C-10 | PermissionDenied 본문 | 카메라 사용을 허용하지 않아서 사진을 찍을 수 없어요. |
| C-11 | PermissionDenied 방법 | 설정에서 카메라를 켜거나, 앨범에서 사진을 골라 주세요. |
| C-12 | 카메라 없음 | 이 기기에서는 카메라를 쓸 수 없어요. 앨범에서 사진을 골라 주세요. |
| C-13 | PermissionDenied 버튼 | 설정 열기 · 다시 허용 요청하기 · 갤러리에서 첨부하기 · 직접 입력하기 |
| C-14 | 권한 복귀 | 카메라를 켰어요. 이제 찍을 수 있어요. |
| C-20 | Recognizing | 사진을 읽고 있어요. 잠깐만 기다려 주세요. |
| C-21 | Recognizing 버튼 | 그만두기 |
| C-30 | **거부 팝업(D15, 고정)** | 이 사진에서 복약 정보를 찾지 못했어요. 약봉투가 잘 보이게 다시 찍거나 다른 사진을 골라 주세요. |
| C-31 | 거부(읽기 실패) | 사진을 읽지 못했어요. 약봉투가 잘 보이게 다시 찍거나 다른 사진을 골라 주세요. |
| C-32 | 거부(시간 초과) | 사진을 읽는 데 너무 오래 걸렸어요. 약봉투가 잘 보이게 다시 찍거나 다른 사진을 골라 주세요. |
| C-33 | 거부(사진 열기 실패) | 이 사진을 열지 못했어요. 다시 찍거나 다른 사진을 골라 주세요. |
| C-34 | 거부 팝업 버튼 | 다시 찍기 · 다른 사진 고르기 · 직접 입력하기 |
| C-40 | Confirm 제목 | 사진에서 읽은 내용 |
| C-41 | Confirm 안내 | 사진과 맞는지 확인해 주세요. 틀린 곳은 눌러서 고쳐요. |
| C-42 | 필수 행 라벨 | 하루에 먹는 횟수 · 먹는 날 수 · 약 먹는 때 |
| C-43 | 빈칸 | 빈칸 · 눌러서 채우기 |
| C-44 | 값 표기 | 3번 · 7일 · 식사 전 · 식사 후 · 식사 바로 후 · 자기 전 · 식사 후 30분 · 자기 30분 전 |
| C-45 | 복약시기 여러 개 | 복약시기가 여러 개예요. 맞아요를 누르면 알람 받을 때를 직접 골라요. |
| C-46 | 참고 영역 제목 | 참고용이에요. 알람에는 쓰이지 않고 저장되지 않아요. |
| C-47 | 참고 행 라벨 | 약 이름 · 1회 시럽 양 · 보관 방법 (값: 5ml · 냉장 · 실온) |
| C-48 | 빈칸 이유 | 빈칸 N개를 채우면 누를 수 있어요. |
| C-49 | 확인 버튼 | 맞아요 |
| C-50 | 사진 다시 | 사진 다시 고르기 |
| C-51 | 6번 초과 | 하루 6번보다 많아요. 맞아요를 누르면 시간을 직접 정해요. |
| C-52 | 사진 접근성 설명 | 찍은 약봉투 사진. 아래 읽은 내용과 맞는지 비교해 보세요. |
| C-60 | 수정 화면 제목 | 하루에 먹는 횟수 · 먹는 날 수 · 약 먹는 때 |
| C-61 | 일수 오류 | 며칠 동안 드시는지 1부터 3650 사이 숫자로 적어 주세요. |
| C-62 | 일수 예시 | 예시: 일주일 동안 먹으면 7 |
| C-70 | TimingChoice 제목/본문 | 복약시기가 여러 개예요 / 알람 받을 때를 직접 골라 주세요. 읽은 내용을 하나로 합치지 않아요. |
| C-71 | 배타 안내 | 식사 기준은 하나만 고를 수 있어요. |
| C-72 | 미선택 | 하나 이상 골라 주세요. |
| C-73 | 체크 행 상태 | 선택됨 · 선택 안 됨 |
| C-80 | SlotPick 제목/본문 | 알림받을 때 / 하루 N번 드시니 알림받을 때를 골라 주세요. |
| C-81 | 수 불일치 | N번 드시는데 M개를 골랐어요. 맞으면 다음을 눌러 주세요. |
| C-82 | 슬롯 라벨 | 아침 · 점심 · 저녁 · 자기 전 |
| C-83 | 다음 | 다음 |
| C-90 | MealTimes 제목 | 식사·취침 시간 |
| C-91 | 이미 있음 | 이대로 할까요? → 이대로 할게요 / 시간 바꾸기 |
| C-92 | 예시 | 예시: 아침 8시는 08:00, 밤 10시 30분은 22:30 |
| C-93 | 다른 약봉투 영향 | 이 시간을 쓰는 다른 약봉투 K개의 아직 안 울린 알람도 같이 바뀌어요. 이미 기록한 것은 그대로예요. |
| C-94 | 시각 오류 | 시간을 08:00처럼 시와 분으로 적어 주세요. (기존 `MealTimeInvalid`) |
| C-100 | Review 제목 | 알람 확인 |
| C-101 | 시작일 | 시작일: 12월 9일 (수) · 오늘 / 시작일 바꾸기 |
| C-102 | 지난 시각 | 오늘은 이미 지나서 알람이 울리지 않아요. |
| C-103 | 저장 | 알람 저장하기 / 저장 중… |
| C-104 | 저장 성공 | 저장했어요. 알람은 12월 9일부터 울려요. |
| C-105 | 저장 실패 | 저장하지 못했어요. 다시 해 주세요. (기존 `SaveFailed`) |
| C-106 | Saved 버튼 | 오늘 드실 약 보기 |
| C-110 | 목록 제목/빈 | 내 약봉투 / 아직 약봉투가 없어요. |
| C-111 | 지난 약봉투 | 지난 약봉투 보기 · 지난 약봉투 · 지난 약봉투가 없어요. · 12월 15일에 끝났어요 |
| C-112 | 목록 행 | 약봉투 1 · 12월 9일부터 7일 / 12월 15일까지 (또는 끝나는 날 없음) |
| C-113 | 삭제 진입 | 이 약봉투 지우기 |
| C-114 | 삭제 확인 | 약봉투 2의 일정, 알람, 복용 기록이 지워져요. 식사·취침 시간과 다른 약봉투는 그대로예요. 되돌릴 수 없어요. |
| C-115 | 삭제 확인 버튼 | 약봉투 2 지우기 / 취소 |
| C-116 | 삭제 결과 | 약봉투 2를 지웠어요. / 지우지 못했어요. 다시 해 주세요. |
| C-117 | 전체 삭제 | 모든 기록 지우기 (기존 문구·확인 그대로) |
| C-120 | 백그라운드 폐기 | 화면을 벗어나서 사진을 지웠어요. 다시 찍거나 골라 주세요. |
| C-121 | 저장소 사용 불가 | 기존 `StorageUnavailable` 문구 |
| C-122 | 알림 거부 | 기존 `notifications_denied` 문구와 `설정 열기` |

숫자가 들어간 문구(N, M, K, 날짜)는 값 치환 함수로 만들고, 문구 상수는 기존 `messageText`처럼 한 파일에 모아 테스트가 같은 상수를 참조한다(C-30은 D15 원문과 문자열 동일성 테스트).

## 7. 오류·빈 상태 요약

| 상황 | 화면 동작 | 데이터 |
|---|---|---|
| 카메라 권한 거부 | `PermissionDenied`(조용한 실패 없음) | 없음 |
| 카메라 없음 | 같은 화면, `설정 열기` 숨김 | 없음 |
| 카메라/갤러리 취소 | `Chooser`로 말 없이 복귀 | 없음 |
| 사진 열기 실패, OCR 실패, 시간 초과 | 거부 팝업(C-31~33) | 사진 폐기 |
| 필수값 0개 | 거부 팝업(C-30) | 사진 폐기, 일정 없음 |
| 필수값 일부 | `Confirm`, 빈칸 표시 + `맞아요` 비활성 | 기본값 없음 |
| 백그라운드로 감 | 사진 폐기, 돌아오면 `Chooser`+C-120 | 폐기 |
| 저장소 준비 전/사용 불가 | 진입 버튼 비활성, 기존 안내 | 쓰기 없음 |
| 저장 실패 | `Review`에 글 오류, 같은 command로 재시도 | 알람 예약 없음 |
| `GenerationMismatch` | 기존 `Stale` 문구, 다시 확인 | command 폐기 |
| 알림 거부 | `Saved`/`Today`에 기존 배너 + `설정 열기` | 일정은 저장됨 |
| 약봉투 없음(목록) | C-110 빈 상태 + 주 버튼 | – |
| 지난 약봉투 없음 | C-111 빈 상태 | – |
| 삭제 실패 | 같은 화면 글 오류 + 다시 누르기 | 없음 |
| 기록 많음(상세) | 스크롤 + 기존 `MoreBelowHint` | – |

오프라인: 촬영·인식·확인·저장은 모두 기기 안에서 끝나므로 오프라인 전용 화면이 없다(서버 동기화는 기존처럼 나중에).

## 8. 접근성: 큰 글씨, VoiceOver, TalkBack, Dynamic Type

- **글자·터치**(지침 6): 본문 22sp 이상, 최소 18sp, 제목 28sp 굵게, 누르는 행 56dp 이상(`heightIn(min=)`, 고정 높이 금지), 주 버튼 64dp 이상, 간격 12dp 이상. 기기 글자 배율 최대(iOS Dynamic Type 접근성 최대, Android fontScale 2.0)에서 글이 잘리거나 겹치지 않는다.
- **큰 글자 대응 규칙**: ① 라벨·값을 **세로**로 쌓는다(좌우 배치 금지). ② 버튼은 세로 배치(가로 나열 금지, 단 기존 `이전 단계/다음 단계`처럼 2개 가로는 글자 배율 1.35 이상에서 세로로 바꾼다). ③ 썸네일은 배율 1.5 이상에서 96dp로 줄인다. ④ `Confirm`의 `맞아요`와 이유 글은 하단 고정, 나머지는 스크롤하며 스크롤이 있으면 "아래에 더 있어요"(`MoreBelowHint`). ⑤ 거부 팝업은 높이가 화면을 넘으면 내부 스크롤, 버튼은 항상 접근 가능.
- **SE 3세대(375×667pt)·가장 큰 글자**에서 확인 화면: 제목, 안내, 필수 첫 행, `맞아요` 영역이 스크롤 없이 보일 것(나머지 행은 스크롤). 거부 팝업의 세 버튼은 팝업 내부 스크롤로 모두 닿을 것.
- **VoiceOver/TalkBack**
  - 모든 눌리는 행은 하나의 접근성 요소(`mergeDescendants`)로 "라벨, 값, 눌러서 고치기" 순서로 읽히고 `Role.Button`. 빈칸 행: "먹는 날 수, 빈칸, 채워야 해요, 눌러서 채우기". 체크 행: `Role.Checkbox` + 상태 "선택됨/선택 안 됨"(글자와 일치).
  - 비활성 `맞아요`는 `disabled` 상태이며 상태 설명에 이유("빈칸 2개를 먼저 채워 주세요")가 들어간다. 이유 글이 같은 영역에 있어 초점 이동으로 읽힌다.
  - 단계가 바뀌면 새 화면 제목으로 접근성 초점을 옮긴다(`LaunchedEffect(step)`로 제목에 포커스). 거부 팝업이 뜨면 초점이 팝업 제목으로 가고 본문이 읽힌다. 팝업 뒤 화면은 접근성 트리에서 제외(모달).
  - 오류·저장 결과 글은 `liveRegion=Polite`.
  - 썸네일: 설명 글(C-52). 장식이 아니라 비교 대상이므로 숨기지 않는다.
  - 입력 칸은 기존 `LabeledField`처럼 칸 자체에 접근성 이름을 단다(D-01 회귀 방지). 숫자판에는 `확인` 버튼.
  - 약봉투 라벨은 읽기 쉬운 형태("약봉투 1, 12월 9일부터 7일")로 읽히도록 구두점 `·`을 쉼표로 읽게 한다.
- **동작 줄이기·깜빡임 없음**: 진행 표시를 글로만 하고, 자동 넘김·타이머로 화면이 바뀌지 않는다(시간 초과 20초 후 거부 팝업만 예외, 글로 알림).
- **키보드**: 숫자·시간 입력 중 키보드가 입력 칸을 가리지 않는다(기존 `settings` 규칙 유지).

## 9. Contracts / Failure handling

### 9.1 Interface assumptions (다른 part가 이 이름으로 제공해야 하며, 다르면 통합 시 이 문서의 호출 이름만 바꾼다)

**T2 — 다중 일정 모델·저장**
- `value class EnvelopeId(val value: String)`
- `data class EnvelopeSummary(val id: EnvelopeId, val number: Int, val period: MedicationPeriod, val alarms: List<AlarmEntry>, val status: EnvelopeStatus /* Active | Past */)`; `CareSnapshot.envelopes: List<EnvelopeSummary>`; `OccurrenceEntry.envelopeId: EnvelopeId`
- `fun envelopeLabel(e: EnvelopeSummary): String` — D4 자동 라벨(`약봉투 N · M월 D일부터 K일` / `… (종료일 없음)`)의 **단일 출처**. 이 문서의 라벨은 모두 이 함수 결과를 쓴다.
- `data class SaveEnvelopeCommand(val commandId: String, val expectedGeneration: Long, val at: Instant, val today: LocalDate, val zone: TimeZone, val period: MedicationPeriod, val alarms: List<EnvelopeAlarm>, val meals: Map<MealSlot, LocalTime>)` / `suspend fun CareRepository.saveEnvelope(c): MutationResult`. `EnvelopeAlarm`은 고정 시각 또는 (슬롯, 기준 시기, 분 offset 0..1440) — **약품명·ml·보관 필드가 없다**.
- `data class DeleteEnvelopeCommand(commandId, expectedGeneration, at, envelopeId)` / `deleteEnvelope`; `data class SaveMealTimesCommand(commandId, expectedGeneration, at, meals: Map<MealSlot, LocalTime>)` / `saveMealTimes`.
- `MealSlot.Bedtime`, `defaultSlots(doses: Int, timings: List<DoseTiming>): Set<DoseSlot>`(D6 표).
- AC-10(시각 변경 시 미래 회차 재계산)·AC-11·AC-14~16은 T2/알림 part 소유; T5는 호출과 안내 문구만 가진다.

**T3 — 파서 결과**
```kotlin
sealed interface Field<out T> { data class Recognized<T>(val value: T) : Field<T>; data object NotRead : Field<Nothing> }
sealed interface Doses { data class PerDay(val n: Int) : Doses; data class EveryHours(val h: Int) : Doses }
enum class TimingKind { BeforeMeal, AfterMeal, AfterMealImmediately, Bedtime }
data class DoseTiming(val kind: TimingKind, val minutes: Int?)      // minutes: 약봉투에 분 값이 있을 때만
data class EnvelopeReading(
  val doses: Field<Doses>, val days: Field<Int>, val timings: List<DoseTiming> /* empty = NotRead */,
  val drugNames: List<String>, val syrupMl: Field<String>, val storage: Field<Storage /* Fridge|Room */>,
) { val hasAnyRequired: Boolean }                                      // doses·days·timings 중 하나라도 읽힘
object EnvelopeParser { fun parse(lines: List<String>): EnvelopeReading }   // 순수 함수, 추측 기본값 없음
```
**T4 — 촬영·OCR**
```kotlin
enum class CaptureSource { Camera, Gallery }
sealed interface CaptureOutcome {
  class Captured(val image: EnvelopeImage) : CaptureOutcome
  data object Cancelled : CaptureOutcome
  data class PermissionDenied(val canAskAgain: Boolean) : CaptureOutcome
  data object CameraUnavailable : CaptureOutcome
  data object Failed : CaptureOutcome
}
interface EnvelopeImage { val thumbnail: ThumbnailBitmap; fun release() }       // 메모리 전용, 파일 경로·Uri 노출 없음
interface EnvelopeCapture { fun ocrAvailability(): OcrAvailability; suspend fun capture(source: CaptureSource): CaptureOutcome; fun cameraPermission(): CameraPermission; fun openAppSettings() }
sealed interface OcrOutcome { data class Lines(val lines: List<String>) : OcrOutcome; data object Failed : OcrOutcome }
interface OcrEngine { suspend fun recognize(image: EnvelopeImage): OcrOutcome }
```
T5는 `EnvelopeImage.release()`를 위 폐기 시점에 **반드시** 호출하고(테스트 더블에서 호출 여부 검증), `lines`는 파서 호출 직후 버린다.

### 9.2 실패 처리 대응

| 실패 | UI 결과 | 데이터 결과 |
|---|---|---|
| 촬영 실패/취소/권한 | §7 | 사진 없음 |
| OCR 오류/시간 초과 | 팝업 C-31/32 | 사진 폐기 |
| 파서가 아무것도 못 읽음 | 팝업 C-30 | 사진 폐기, 일정·알람 0 |
| 저장 트랜잭션 실패(`PersistenceException`) | `Review` 오류 글, 재시도 | 알람 예약 0 |
| `StorageUnavailableException` | 기존 방식(쓰기 중단, 재시도 없음, "앱을 완전히 끄고 다시 열어 주세요") | `pending*` 폐기 |
| 알림 거부 | 저장은 성공, 배너 | 일정 있음, 알람 울리지 않음(안내) |
| 앱 종료/프로세스 종료 중 촬영 흐름 | 복원 안 함, `Today`부터 | 메모리 값 소멸(저장 안 됨) |

## 10. Dependencies / Implementation tasks

**Dependencies**: T2(모델·명령·라벨·`Bedtime`), T3(파서·`defaultSlots`), T4(캡처·OCR·권한·`openAppSettings`). T5는 세 part의 인터페이스에 대해 **가짜(fake) 구현으로 먼저 구현·테스트**하고 통합 때 연결한다. 기존 컴포넌트 재사용: `PrimaryButton/SecondaryButton/DangerButton/ChoiceRow/ScreenHeader/MoreBelowHint`, `LabeledField`, `DoseCountStep`, `PeriodStep`의 시작일 부분.

| # | 작업 | 파일(신규/변경) | 완료 조건 |
|---|---|---|---|
| T5-1 | 상태·이벤트 타입, `EnvelopeFlowViewModel`(전이·불변식 §3.3), 가짜 T2/T3/T4 | 신규 `composeApp/src/commonMain/kotlin/carefull/feature/medication/envelope/EnvelopeFlowViewModel.kt`, `EnvelopeState.kt`; 테스트 더블 `commonTest/.../envelope/Fakes.kt` | §11 단위 테스트가 통과, 불변식 1~6 |
| T5-2 | 공용 컴포넌트: `CheckRow`(체크+"선택됨" 글자), `FieldRow`(눌러 고치기·빈칸 표시), `ThumbnailBox`, `ReasonDialog`(모달 3버튼) | 변경 `composeApp/src/commonMain/kotlin/carefull/ui/Components.kt` | 큰 글자에서 잘림 없음(스크린샷), 접근성 라벨 |
| T5-3 | 촬영 흐름 화면: `Chooser`, `PermissionDenied`, `Recognizing`, 거부 팝업, `Confirm`, `Edit*` | 신규 `.../envelope/EnvelopeCaptureScreens.kt`, `EnvelopeConfirmScreen.kt` | AC-02·03·05·06 UI 테스트 |
| T5-4 | 알람 구성 화면: `TimingChoice`, `SlotPick`, `MealTimes`, `StartDate`, `Review`, `Saved` | 신규 `.../envelope/EnvelopeSetupScreens.kt` | AC-07·08·09·13 UI 테스트 |
| T5-5 | Today 진입 버튼·라우팅 hoist·편집기 prefill(`beginEnvelopeDraft`) | 변경 `MedicationFlowScreen.kt`, `MedicationFlowViewModel.kt`(prefill 한 함수 추가, hydrate 우회), `app/App.kt` | AC-01, 보조 버튼이 새 약봉투 만드는 편집기 |
| T5-6 | 목록·상세·삭제 화면(UI만) | 신규 `.../envelope/EnvelopeListScreens.kt` | AC-17·18·19(UI) 테스트; 전체 삭제가 목록으로 이전 |
| T5-7 | iOS/Android 기존 UI 테스트의 `open_alarm_settings`·`delete_all` 경로 갱신 | `iosApp/iosAppUITests/CarefullFlowUITests.swift`, `composeApp/src/androidInstrumentedTest/...` | 기존 시나리오가 새 진입으로도 통과 |
| T5-8 | 통합: fake → T2/T3/T4 실제 구현 연결, 문구 상수 파일 | 통합 시 | §11 전체 통과 |

순서: T5-1 → T5-2 → T5-3 → T5-4 → T5-5 → T5-6 → T5-7 → T5-8. T5-1~2는 T2~T4와 병렬 가능(가짜 사용). 공유 파일(`Components.kt`, `MedicationFlowScreen.kt`, `App.kt`)은 다른 part와 겹치면 순차 병합.

## 11. Test matrix (AC → 테스트, 명령, 플랫폼)

명령은 저장소 기존 방식을 따른다(`HANDOFF-senior-ui.md`의 `iosX64Test`, `xcodebuild`, 기존 `androidInstrumentedTest`). Android 명령 이름은 구현 시 `./gradlew tasks`로 확인한다(추정: `:composeApp:testDebugUnitTest`, `:composeApp:connectedDebugAndroidTest`).

| AC | 테스트 | 종류 / 명령 / 플랫폼 |
|---|---|---|
| AC-01 | `TodayEntryButtonsTest`: 일정 없음/있음 둘 다에서 `open_scan_entry`, `open_manual_entry` 존재, 라벨 문자열 일치. `직접 입력하기` → 3단계 편집기 1/3, 저장 시 새 약봉투 | UI. iOS `xcodebuild test … iPhone SE (3rd generation) -only-testing:iosAppUITests/CarefullFlowUITests/testEntryButtons`; Android instrumented |
| AC-02 | VM: `Cancelled`→`Chooser`, `PermissionDenied`→`PermissionDenied`, 설정 복귀 후 허용→`Chooser`. UI: 권한 거부 화면에 `설정 열기`·`갤러리에서 첨부하기`·`직접 입력하기`, 갤러리 사진도 확인 화면까지 같은 경로 | commonTest `./gradlew :composeApp:iosX64Test`(VM). UI는 가짜 `EnvelopeCapture` 주입(시뮬레이터에 카메라 없음). 실기기: 설정에서 카메라 끄고 거부 화면 확인(H) |
| AC-03 | VM: `hasAnyRequired=false`→`Rejected(NoMedicationInfo)`; 세 버튼 각각 `released==true`, 일정·알람 호출 0; 팝업 문구 == D15 원문 상수. 파서 쪽 fixture(영수증·빈 텍스트 등) 판정은 T3 | commonTest. UI: 팝업 제목·본문·버튼 3개 존재, 각 버튼 동작, SE3 가장 큰 글자에서 3버튼 모두 도달 |
| AC-05 | VM: 필수 3개 중 각각 빈 경우 `canConfirm=false`, `onConfirm()` 무시, 값이 기본값으로 채워지지 않음. UI: 빈칸 표시 글자 "빈칸", `맞아요` 비활성+이유 글, 채우면 활성 | commonTest + UI |
| AC-06 | UI: 썸네일 존재, 필수 3행+참고 행(약 이름·시럽·보관) 표시, 행 탭→수정 화면→값 반영, `맞아요`를 눌러야 다음 단계. `맞아요` 후 `released==true` | commonTest + UI(iOS/Android) |
| AC-07 | VM: `timingsRead.size==2`→`TimingChoice`, 미리 선택 없음, 식사 기준 배타, 0개면 `TimingNoneChosen`. UI: "복약시기가 여러 개예요" 문구와 체크 행 | commonTest + UI |
| AC-08 | VM: 횟수 1~4의 기본 슬롯(`defaultSlots` 결과 그대로 체크), 사용자가 토글 가능, 횟수 5·6·`EveryHours`→`Manual(prefill)`(시각 칸 빈 채로 1/3). UI: 슬롯 체크 상태 글자 | commonTest + UI |
| AC-09 | VM: 필요한 슬롯만 입력 요구(아침 식후만이면 아침만), 이미 있는 시각이면 입력 칸 없이 "이대로 할까요?"만, 바꾸기→칸 표시+AC-10 안내 문구 | commonTest + UI |
| AC-12(화면) | VM: 시작일 기본 오늘, `onStartDateShift`; Review에 지난 시각 안내 | commonTest(주입 `AppClock`) |
| AC-13 | VM: `Review` 전까지·저장 실패 시 `FakeAlarmCoordinator` 호출 0, `onSave` 성공 후 1회. 중간에 닫으면 repository 쓰기 0 | commonTest |
| AC-17·18·19(UI) | 목록 라벨(`envelopeLabel`), 지난 약봉투 이동·빈 상태, 삭제 2단 확인·취소·성공·실패, 번호 비재사용 표시, 전체 삭제가 목록에서 동작 | commonTest + UI |
| AC-21(UI 쪽) | VM: 폐기 시점 ①~⑤마다 `released==true`; `AppStopped` 후 `Chooser`+C-120; `EnvelopeUiState`가 `ThumbnailBitmap` 외 이미지 타입을 참조하지 않음(리플렉션 없이 컴파일 구조 + 코드 리뷰 항목). 파일·네트워크 검사는 T4/통합 QA | commonTest + 리뷰 |
| 접근성(§8) | iOS: 가장 큰 Dynamic Type에서 `Confirm`·팝업 요소 프레임 겹침/화면 밖 검사(기존 `testLargestAccessibilityTextSizeKeepsTargetsUsable` 방식), VoiceOver 라벨 문자열 검사. Android: `AccessibilityTreeTest` 방식으로 입력 칸 이름·체크 행 상태·비활성 이유 확인, fontScale 2.0 | UI + 수동 VoiceOver/TalkBack 점검(H) |

**UI 테스트 방법**: 시뮬레이터/에뮬레이터에 카메라가 없고 OCR 결과를 통제해야 하므로, 테스트 빌드는 `-UITEST_ENVELOPE_FIXTURE=<이름>`(iOS 실행 인자)/`carefull.test_envelope_fixture`(Android intent extra)로 **가짜 `EnvelopeCapture`+가짜 OCR 줄(합성 텍스트)**을 주입한다. 픽스처: `all_fields`(전부 읽힘), `partial_days_blank`, `no_info`(거부), `multi_timing`, `doses_5`, `every_8h`, `camera_denied`, `no_camera`. 실제 환자명·병원명 없는 합성 텍스트만 쓴다. 이 주입 코드는 디버그/테스트 빌드에만 컴파일한다(릴리스 빌드에 포함 금지: 리뷰 항목).

**스크린샷 계획**(저장 위치 `build/envelope-ux-shots/`): 기기 iPhone SE 3세대(375×667), iPhone 17 Pro Max, Android 소형(360×640dp 이하)·일반 기기 × 글자 기본/최대. 각 조합에서: ① Today(일정 없음), ② Today(일정 있음), ③ Chooser, ④ PermissionDenied, ⑤ 거부 팝업, ⑥ Confirm(전부 읽힘), ⑦ Confirm(빈칸 2개, `맞아요` 비활성), ⑧ Confirm(복약시기 여러 개), ⑨ TimingChoice, ⑩ SlotPick, ⑪ MealTimes(이미 있음), ⑫ MealTimes(입력), ⑬ Review, ⑭ Saved, ⑮ 목록, ⑯ 삭제 확인, ⑰ 지난 약봉투. 가장 큰 글자의 ⑤⑥⑦⑬이 필수 합격 사진이다(잘림·겹침 없음, 주 버튼 첫 화면 안).

## 12. Review items (section 7 적용 결과)

| 항목 | 결과 |
|---|---|
| 빈 상태·로딩·저장 오류·권한 거부·오프라인 | 정의됨(§4, §7). 로딩: `Recognizing`, `저장 중…`, 불러오는 중(기존). 오프라인 전용 화면 불필요(기기 안 처리) |
| 질병 선택 건너뛰기·변경·삭제 | 질병 선택은 이번 범위 아님(N/A). 변경=약봉투 지우고 새로 만들기, 식사·취침 시간 바꾸기, 삭제 경로 있음(§4.10) |
| 큰 글자·대비·터치 목표·한국어 TTS 불가 폴백 | 큰 글자·터치·대비는 §8. TTS는 이 흐름에 쓰지 않음(N/A), 안내는 모두 화면 글 |
| 안전 고지·규칙 비의존 연락 동작 | 기존 규칙대로 복약 화면에 고정 고지를 두지 않음(지침 10), 내 정보 > 앱 사용시 유의사항 유지(변경 없음). 119 버튼 없음 |
| 잠금화면 알림 일반 문구 | 이 part 범위 밖(AC-15, 알림 part). 화면 문구에도 약품명을 알림에 쓰지 않음 |
| 의료 안전(D10) | 자동 저장 없음, 사진·값 나란히, 빈칸 진행 불가, 복약시기 합치지 않음, 약품명 미인식은 진행 허용 — 모두 §3.3 불변식과 테스트에 연결 |
| 지침 위반 점검 | 질문형 버튼·제목 없음(C-91의 "이대로 할까요?"는 바로 아래 답 버튼이 있고 AC-09가 요구), 아이콘만 버튼 없음, 눌리지 않는 참고 값은 글처럼(테두리 없음), 예시는 칸 밖 "예시:"로, 미리 채운 값은 "기본값"이라고 밝힘(분 offset 기본 30은 "기본값 30분"으로 표기) |

## 13. Decisions & blockers (필요한 결정, 권고 포함)

| # | 결정 | 권고 | 영향 |
|---|---|---|---|
| U1 | AC-06 "각 값은 탭해서 고칠 수 있다": 약 이름·시럽 ml·보관은 저장·알람에 쓰이지 않는다. 읽기 전용으로 둘지, 메모리 전용으로 고치게 할지 | **읽기 전용**(고쳐도 결과가 같고 화면이 복잡해짐). 현이 원하면 `EditExtra` 화면 1개 추가 | AC-06 문구 정정 또는 추가 화면 |
| U2 | 기존 일정의 `알람 설정 바꾸기`를 없애고 "지우고 다시 만들기"만 둘지(AC에 약봉투 편집이 없음) | **없앰**(AC 범위 유지). 식사·취침 시간만 따로 바꿀 수 있음 | 사용자가 시간만 고치려면 새로 만들어야 함 |
| U3 | 슬롯 체크 수 ≠ 하루 횟수일 때 차단 vs 경고 | **경고만**(D6: 사용자가 바꿀 수 있음). 의료 안전상 차단을 원하면 한 줄 변경 | |
| U4 | 확인 화면에서 앱이 백그라운드로 가면 사진 폐기(전화·알림 시 불편) vs 유지 | **폐기**(AC-21 엄격 해석, 앱 전환 화면에 사진이 남지 않음). 돌아오면 다시 찍기 | 사용성 약간 손해 |
| U5 | `TimingChoice`/`SlotPick`에서 뒤로 가면 사진이 이미 없으므로 `Chooser`부터 다시 | **현 설계 유지**(맞아요 후에는 사진을 들고 있지 않음, AC-21 "확인 화면을 떠나면 해제") | 값 재수정은 새로 찍기 |
| U6 | `사진 크게 보기`(확대 보기)를 넣을지 | **이번엔 제외**(썸네일 160dp 기준). 시니어가 글자를 비교하기 어렵다는 실측이 나오면 후속 | AC-06은 썸네일이면 충족 |
| U7 | `모든 기록 지우기`(전체 삭제)를 목록 화면으로 이동 | **이동**(편집기 3단계가 새 약봉투 만드는 화면이 되므로). 기존 UI 테스트 `delete_all` 경로 갱신 | AC-19 "전체 삭제는 지금처럼 동작" 유지 |
| U8 | 읽은 횟수 6 초과·시간 간격의 수동 전환 시 `doseCount` 미리 채움 규칙 | 위 §5대로(6 이하만 채움) | T2/T3와 맞춰야 함 |
| U9 | iOS 최소 버전·OCR 불가 기기의 안내(C-09) | T4 결정 필요. T5는 `OcrAvailability.Unavailable` 안내 화면만 가짐 | T4 |
| B1 | T2/T3/T4의 이름·시그니처가 §9.1과 다르면 통합 시 호출명 조정 | – | 구현 전 3개 part 대조 |
| B2 | 같은 시각 합침 알림·약봉투별 응답 UI(AC-14)와 오늘 드실 약 카드 변경 범위 | 이 문서는 카드에 "약봉투 N" 줄만 추가. 합침 알림은 알림 part | 카드 레이아웃은 같은 시각 카드가 여러 장 |

## 14. Status

`READY_FOR_IMPLEMENTATION` — **조건부**: T2/T3/T4 인터페이스 대조(B1)와 U1·U2·U3·U4·U7 확인 후. 이들은 모두 권고안으로 구현을 시작할 수 있고 현이 바꾸면 영향이 작다(한 화면 추가 또는 한 줄 변경). 코드·빌드·기기 동작은 검증하지 않았다(문서 설계만).
