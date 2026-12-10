# T5 보고서: 약봉투 UI 흐름 + EnvelopeFlowViewModel

브랜치 `impl-ocr-ux` (기반 `impl-ocr-integ`), worktree `carefull-impl-ux`. 구현: Claude Sonnet 5.5. 이 보고서는 구현자의 Self-Check이며 독립 Code Review가 아니다.

## 1. 커밋

| 해시 | 내용 |
|---|---|
| 63ece14 | T5-1 ViewModel·상태·문구(C-xx)·신호, `MedicationFlowViewModel.beginEnvelopeDraft/endEnvelopeDraft/clearResult`, 상태 기계 단위 시험 40건 |
| af5616e | T5-2~7 화면(촬영·거부 팝업·확인·수정·복약시기·슬롯·식사 시간·알람 확인·시작일·저장, 목록·지난 약봉투·상세·삭제·식사 시간 단독), `MedicationHost`, App 연결, 디버그 fixture 촬영·인식, 백그라운드 신호(Android onStop, iOS scenePhase) |
| ae107bd | T5-8 XCUITest 10건·화면 캡처, 기존 UI 시험을 새 진입에 맞춤, pbxproj·생성 스크립트에 시험 파일 등록 |
| 7fc0743 | 최대 글자 시험이 화면 밖 버튼을 스크롤 후 누르도록 정리 |

HEAD = 7fc0743.

## 2. 주요 파일

- 신규 `composeApp/src/commonMain/kotlin/carefull/feature/medication/envelope/`: `EnvelopeFlowViewModel`, `EnvelopeState`, `EnvelopeLogic`, `EnvelopeCopy`, `EnvelopeSignals`, `EnvelopeScaffold`, `EnvelopeCaptureScreens`, `EnvelopeConfirmScreens`, `EnvelopeSetupScreens`, `EnvelopeManageScreens`, `MedicationHost`.
- 신규 `commonMain/.../envelope/capture/EnvelopeFixturePlatform.kt` (UI 시험용 합성 촬영·인식).
- 수정: `MedicationFlowScreen.kt`(오늘 화면 버튼, 약봉투 라벨 줄, 3단계 편집기는 "직접 입력"으로만, 단계 3의 기록 지우기 제거, 사진 채움 안내), `MedicationFlowViewModel.kt`, `ui/Components.kt`(CheckRow, FieldRow, ThumbnailBox, ReasonDialog), `app/App.kt`, `MainActivity.kt`, `DebugLaunchOptions`(debug/release 쌍), `MainViewController.kt`, `IosMedicationNotifier.kt`, `iOSApp.swift`, `ContentView.swift`, `DebugLaunch.swift`.
- 시험: `commonTest/.../envelope/EnvelopeFlowHarness.kt`, `EnvelopeFlowViewModelTest.kt`(40건), `iosAppUITests/EnvelopeFlowUITests.swift`(10건), 기존 `CarefullFlowUITests.swift` 수정. `EncryptedStoreHostedTests.swift`는 새 인자 때문에 호출만 고침.
- 빌드 파일(`composeApp/build.gradle.kts`)은 건드리지 않았다. `iosApp.xcodeproj/project.pbxproj`와 `scripts/gen-ios-project.rb`에는 시험 파일 등록만 추가했다.

## 3. 결정 반영

- D-3: 약 이름·시럽 양·보관은 읽기 전용 참고 정보("알람에는 쓰이지 않고 저장되지 않아요"). 고칠 수 있는 것은 횟수·날 수·복약시기뿐.
- D-4: 기존 일정 편집 제거. 새로 만들기만 하고, 지울 때는 약봉투 상세에서 지운다. 식사·취침 시간은 "식사·취침 시간 바꾸기"로 따로 바꾼다.
- D-11: 확인 화면에서 앱이 백그라운드로 가면 사진을 놓고 사진 선택 화면으로 돌아가 "화면을 벗어나서 사진을 지웠어요…"를 보인다. "맞아요" 이후로 돌아가면 다시 찍어야 한다.
- 사진 해제 5지점: 맞아요, 거부 팝업의 각 버튼, 돌아가기, 백그라운드, ViewModel close. 미리보기는 상태에서 같은 이벤트에 비운다.

## 4. 실행 결과

| 명령 | 결과 |
|---|---|
| `:composeApp:testDebugUnitTest --tests 'carefull.feature.medication.envelope.*'` | exit 0, 40건 통과 |
| `:composeApp:assembleDebug :composeApp:compileDebugAndroidTestKotlinAndroid :composeApp:testDebugUnitTest` | exit 0 (전체 단위 시험 통과) |
| `:composeApp:compileDebugKotlinAndroid :composeApp:compileReleaseKotlinAndroid` | exit 0 |
| `:composeApp:iosX64Test` (전체) | 764건 중 1건 실패: `MedicationAlarmTest.planStaysWithinTheIosBudgetForAnyMixOfEnvelopes[iosX64]` (`UncompletedCoroutinesError`). T2 소유 시험이고 이번 변경과 무관. 같은 시험만 단독 재실행하면 exit 0. 부하 중 시간 초과로 보이나 원인은 확인하지 못했다(미해결) |
| `xcodebuild … build-for-testing` (SE3 Simulator, Debug) | `TEST BUILD SUCCEEDED` (여러 번 재빌드) |
| `EnvelopeFlowUITests` 10건 (SE3) | 첫 실행 8 통과·2 실패(화면 식별자 오타 `meal_times`), 수정 후 전체 흐름 시험 통과, 화면 캡처 시험은 4개 조합 모두 통과 |
| `CarefullFlowUITests`+`CheckinFlowUITests` 30건 (SE3) | 첫 실행 22 통과·8 실패. 6건은 `Secrets.xcconfig`(git 무시 파일)가 이 worktree에 없어서 릴레이·탭이 안 뜬 환경 문제와 `dose_count_plus` 버튼이 화면 밖일 때 스크롤 없이 누르던 시험 문제. 파일을 복사하고 시험을 고친 뒤 재실행해 모두 통과 |
| 재실행 후 남은 실패 | `CheckinFlowUITests.testPopupSendShowsBubbles`, `testQuestionReplyRoutesToAsk` 2건: "relay everyday response missing / route:ask answer missing". 실제 릴레이 응답이 필요한 시험으로, 이번 변경(체크인 코드 미변경)과 무관하다고 판단하나 릴레이 상태는 확인하지 못했다 |

시험 후 Simulator의 `test.kexe` 캐시를 삭제했다. `build/app-assets`는 심볼릭 링크로만 쓰고 커밋하지 않았다. `iosApp/iosApp/Secrets.xcconfig`는 메인 worktree에서 복사했고(git 무시, 커밋 안 함) 값은 보고서에 쓰지 않는다.

## 5. 화면 캡처

경로(전부 git 무시 `build/`): `/Users/user/Desktop/harness/carefull-impl-ux/build/envelope-ux-shots/`

- 조합: `se3-default`, `se3-large`(AccessibilityXXXL), `promax-default`, `promax-large`. 각 10장: `s01-home`, `s02-chooser`, `s03-confirm`, `s04-slots`, `s05-meals`, `s06-review`, `s07-confirm-blank`, `s08-timing-choice`, `s09-reject`, `s10-denied`. 총 40장.
- 확인한 것: SE3 최대 글자에서 확인 화면은 제목·미리보기·안내 한 줄 외에는 접혀 있어 읽은 값을 보려면 스크롤해야 한다("아래에 더 있어요" 표시와 고정 하단 버튼은 보인다). 기본 크기에서는 빈칸 행이 붉은 굵은 테두리와 "빈칸 · 눌러서 채우기" 글자로 보이고 "맞아요"는 꺼져 있다.

## 6. AC 상태

| AC | 상태 | 근거 |
|---|---|---|
| AC-01 진입 | DONE | 오늘 화면 두 버튼·"내 약봉투 보기", XCUITest |
| AC-02 촬영·갤러리·권한 | DONE(fixture) / UNVERIFIED(실기기) | VM 시험 + 합성 카메라. 진짜 카메라·권한은 실기기 필요 |
| AC-03 거부 팝업 | DONE | D15 문구 일치 시험(VM·XCUITest), 버튼 3개 고정, 일정·알람 미생성 |
| AC-05 출처 표시·빈칸 | DONE | VM·XCUITest |
| AC-06 확인 화면·사진 미리보기 | DONE(fixture) | 실제 사진 비트맵은 실기기 필요 |
| AC-07 복약시기 여러 개 | DONE | 합치지 않고 미리 고르지 않음 |
| AC-08 슬롯 제안 | DONE | D6 기본값을 "기본으로 골랐어요"로 밝힘 |
| AC-09 식사 시간 | DONE | 알고 있는 시각은 한 번만 묻고 없는 것만 입력 |
| AC-13 저장 전 미예약 | DONE | VM 시험(저장 전 알림 호출 없음) |
| AC-17 목록·번호 | DONE | 번호 재사용 없음 시험 |
| AC-18 지난 약봉투 | PARTIAL | VM 시험으로 확인, XCUITest 화면 시험은 없음 |
| AC-19 삭제 | DONE | 확인 후 삭제, 다른 약봉투 유지 |
| 사진 해제(AC-21 일부) | PARTIAL | 5지점 VM 시험과 iOS 백그라운드 XCUITest는 통과. Android onStop 연결은 컴파일만 확인 |

## 7. 편차와 열린 항목

1. **fixture가 commonMain에 있다.** Kotlin/Native에는 빌드 유형별 소스 세트가 없어 `EnvelopeFixturePlatform`을 공용 코드에 두고, iOS는 `Platform.isDebugBinary`와 `-CAREFULL_TEST_ENVELOPE`, Android는 debug 변형 intent extra(`carefull.test_envelope`)로만 켠다. Release 프레임워크에 시나리오 문자열과 합성 사진 코드가 남으므로 Code Review에서 확인이 필요하다.
2. **Android 에뮬레이터 UI 시험은 실행하지 않았다(NOT_RUN).** 설계의 Android 시험은 컴파일만 확인했고, Android fixture 주입과 onStop 연결은 에뮬레이터에서 확인하지 못했다.
3. **시스템 뒤로가기(Android)는 화면별로 처리하지 않았다.** commonMain에 BackHandler가 없어 화면의 "← 돌아가기" 버튼만 동작한다. 뒤로가기 키는 앱을 닫는다. 필요하면 후속 항목.
4. **SE3 최대 글자의 확인 화면**은 값이 첫 화면에 다 보이지 않는다(스크롤 필요). 하단 버튼 고정 때문이며, 지침 5와의 절충을 디자인 검토에서 판단할 필요가 있다.
5. **직접 입력 편집기**(기존 3단계)는 새 약봉투를 만드는 용도로만 남았고, `creatingNew` 플래그가 꺼져 있을 때의 기존 동작은 기존 VM 시험이 그대로 지킨다.
6. **약봉투 상세의 복용 기록**은 최근 30건만 표시한다.
7. T3 `SlotSuggester`·`PillAlarmMapping`을 그대로 쓰고 ViewModel이 T4 `readingRows()`를 `OcrLine`으로 옮긴 뒤 OCR 줄을 즉시 지운다(`EnvelopeOcrText.isCleared` 시험 있음).

## 8. 실기기가 필요한 것

- 진짜 카메라 촬영·갤러리·카메라 권한 거절/재허용(설정 앱 왕복), 사진 비트맵 표시.
- 실제 약봉투 사진에 대한 OCR 정확도와 파싱 결과.
- iOS 앱 전환기·화면 캡처 가림(`PhotoPrivacyShield`), Android `FLAG_SECURE`와 최근 앱 화면.
- 시스템 카메라가 앞에 있는 동안의 `onStop`/scenePhase 거동(앱 정지 무시 규칙).
- Android 에뮬레이터/기기 UI 시험(위 2번).
