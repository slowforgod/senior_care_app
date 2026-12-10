# carefull-pill-envelope-ocr-2026-12-09 — Implementation T4 보고 (촬영·갤러리·기기 내 OCR·사진 수명)

```text
Task / Stage / Attempt: carefull-pill-envelope-ocr-2026-12-09 / Implementation / 1 — part T4
Worktree / branch: /Users/user/Desktop/harness/carefull-impl-platform / impl-ocr-platform (base arch-ocr-design 6f8e237)
Role: Claude Opus 5.5, T4 구현 담당(빌드 파일 단독 소유). push·PR 없음.
Inputs: design.md(§2 I5·I8·I10, §3 D-1·D-13 추천안 채택), parts/T4-platform-ocr-privacy.md, scope.md AC-02/03/21/23,
  03-implementation/SKILL.md, memory carefull-android.md·carefull-disk-bloat.md
```

## Status

**READY_FOR_REVIEW — 단, Android OCR은 NOT release-ready(D-1).** commonMain·iOS·Android adapter 모두 구현·커밋, 기기 시험 통과.
D-1 probe 결과 `transport-backend-cct`를 빼면 ML Kit 인식 자체가 깨져(`NoClassDefFoundError: …/cct/CCTDestination`) 제외하지 않았다.
그래서 ML Kit 사용 통계(`FIREBASE_ML_SDK` 이벤트)가 `firebaselogging.googleapis.com`으로 올라가며(HTTP 200 관찰), 이 상태로는 Android
약봉투 OCR을 연구 참여자에게 배포할 수 없다. 해결(고지·동의 문구, 다른 엔진, 또는 통계 차단 방법)은 현의 결정이 필요하다.
(1차 시도는 공용 lock이 1시간 넘게 stale해 BLOCKED였고, 부모가 소유자 없음을 확인해 지운 뒤 재개했다. 이번엔 lock을 trap으로 해제.)

## Commit range

`6f8e237..HEAD` (branch impl-ocr-platform)

| 커밋 | 내용 |
|---|---|
| d48cc0c | commonMain 계약·`EnvelopePhotoSession`·`orderReadingRows`·가짜 플랫폼·시험(T4-1) |
| 19778e3 | `App(envelope=…)` 파라미터(기본 null, T4-2) |
| 2cb1c95 | iOS adapter 4종(Normalizer·Vision·PhotoSource·Shield) + iosTest(T4-3) |
| c8421bf | `MainViewController` 배선, `NSCameraUsageDescription`(gen-ios-project.rb) + 프로젝트 재생성(T4-3) |
| d77fdec | `scripts/envelope_privacy_probe.py`(T4-5 일부) |
| cd62b89 | 이 보고서 1차(부분) |
| d0e938a | Android 의존성(CameraX 1.5.3 ×4, exifinterface 1.4.2, mlkit text-recognition-korean 16.0.1)·manifest(CAMERA, camera.any 선택, `EnvelopeCameraActivity`)·network check 허용 목록(CAMERA), D-1 결과 주석(T4-4) |
| f8ada5a | Android adapter 5종 + `AndroidHost`·`MainActivity` 배선 + androidInstrumentedTest(T4-4) |
| 5b0d62a | probe 수정: `adb shell run-as`의 안쪽 명령을 한 문자열로 전달(이전엔 adb가 인자를 다시 쪼개 `find`가 빈 목록 → 항상 UNKNOWN), 빈 컨테이너를 정상 목록으로 처리, 예상 밖 줄은 UNKNOWN |
| (다음) | 이 보고서 갱신 |

## Files

commonMain (`composeApp/src/commonMain/kotlin/carefull/envelope/capture/`)
- `EnvelopeCapture.kt` — §3 계약(CameraAccess, CaptureOutcome, CaptureFailure, EnvelopePhoto, EnvelopePhotoSource, OcrBox,
  **RecognizedRow**, OcrOutcome, OcrFailure, EnvelopeOcrText, EnvelopeTextRecognizer, PhotoPrivacyShield, EnvelopePlatform).
- `EnvelopePhotoSession.kt` — 사진 1장의 단일 소유자, Mutex(Busy), generation(해제 뒤 도착 결과 폐기), 인식 20초 제한.
- `ReadingOrder.kt` — `orderReadingRows(List<RecognizedRow>): List<String>`.
- `app/App.kt` — `envelope: (() -> EnvelopePlatform)? = null`(아직 읽는 화면 없음).

commonTest: `OrderReadingRowsTest`(7), `EnvelopePhotoSessionTest`(15), `FakeEnvelopePlatform.kt`(T5도 쓸 가짜 + 센티널 행).

iosMain: `IosImageNormalizer.kt`(+`IosEnvelopePhoto`), `IosVisionTextRecognizer.kt`, `IosEnvelopePhotoSource.kt`
(+`IosEnvelopePlatform.create()`), `IosPhotoPrivacyShield.kt`, `MainViewController.kt`.
iosTest: `IosImageNormalizerTest`(6), `IosVisionTextRecognizerTest`(5), `SyntheticEnvelopeImages.kt`.
빌드: `scripts/gen-ios-project.rb`(+`INFOPLIST_KEY_NSCameraUsageDescription`), `iosApp.xcodeproj`(재생성 결과; 생성기가
`Package.resolved`를 지워 git에서 되살림).

androidMain: `AndroidImageNormalizer.kt`(+`AndroidEnvelopePhoto`, 사용 중 해제 지연), `MlKitTextRecognizer.kt`,
`AndroidEnvelopePhotoSource.kt`(+`AndroidEnvelopePlatform.create(context)`), `EnvelopeCameraActivity.kt`(+`EnvelopeCaptureHandoff`),
`AndroidPhotoPrivacyShield.kt`; `platform/AndroidHost.kt`(PickVisualMedia·StartActivityForResult launcher, `AndroidPermissions.CAMERA`);
`MainActivity.kt`(`envelope = { AndroidEnvelopePlatform.create(applicationContext) }`); manifest(CAMERA, camera.any required=false,
`EnvelopeCameraActivity` exported=false); Gradle(camerax 1.5.3 ×4, exifinterface 1.4.2, mlkit text-recognition-korean 16.0.1);
`check-network-capability.sh`(android-manifest 허용 목록에 CAMERA). androidInstrumentedTest: `AndroidImageNormalizerTest`(8),
`MlKitTextRecognizerTest`(5), `SyntheticEnvelopeBitmaps.kt`.

## OCR 줄 타입 — 통합 매핑 (design I5)

T4는 `carefull.domain.pill.OcrLine`(T3 소유)을 정의하지 않는다. 엔진 상자는 T4 내부 타입
`carefull.envelope.capture.RecognizedRow(text: String, box: OcrBox)`, `OcrBox(left, top, right, bottom: Float)`(0..1, 왼쪽 위 원점)다.
T5/통합이 파서에 넘기는 한 줄:

```kotlin
val lines: List<carefull.domain.pill.OcrLine> = (outcome as OcrOutcome.Recognized).text.readingRows().map { OcrLine(it) }
```

`readingRows()`는 같은 행 상자를 공백 하나로 이은 위→아래 문자열이다(좌표 정렬은 T4에서 끝남). T3가 `OcrOutcome.Lines`를
가정한 부분(T3 §462)은 이 매핑으로 대체한다.

## Commands, exit codes, counts

| 명령 | 환경 | 결과 |
|---|---|---|
| `./gradlew :composeApp:iosX64Test --tests 'carefull.envelope.*'` (lock 안, 23:47–23:51) | Intel Mac, iosX64 Simulator | exit 0, **33 tests, 0 failures, 0 skipped** (Session 15, Order 7, IosImageNormalizer 6, IosVision 5) |
| 같은 명령, commonMain만(23:14–23:19) | 동일 | exit 0, 22 tests |
| `xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -configuration Debug -destination 'platform=iOS Simulator,id=CEB78CCC-…(iPhone 17 Pro, iOS 26.5)' -derivedDataPath build/ios-derived build` | 동일 | exit 0, `** BUILD SUCCEEDED **` (log `build/xcode-t4.log`, git-ignored) |
| `scripts/check-network-capability.sh ios-linkage` | 위 앱 | exit 0 |
| `scripts/check-network-capability.sh ios-symbols` | 위 앱 | **exit 1 — 기존 결함, T4 무관**: `iosApp.debug.dylib`의 `NWPathMonitor`/`nw_path_monitor_*`(IosNetworkMonitor, base 6f8e237에 이미 있음; `sources` 모드에는 허용 규칙이 있으나 `ios-symbols`에는 없음). T4 소스에 `nw_`/`NWPath` 0건 |
| `PlistBuddy Print :NSCameraUsageDescription` / `NSPhotoLibraryUsageDescription` / `NSPhotoLibraryAddUsageDescription` | 위 앱 Info.plist | 문구 있음 / Does Not Exist / Does Not Exist |
| `python3 scripts/envelope_privacy_probe.py selftest` | host | exit 0 (센티널 UTF-8/UTF-16LE, JPEG/PNG/HEIC 시그니처, diff 허용 목록·앨범 수 양성/음성 대조) |
| `git diff --check` | 작업 트리 | clean |
| `build_variants.sh`/`build_b.sh` (lock 안, 01:23–01:30): 변형 A(현재)·B(`configurations.configureEach { exclude(transport-backend-cct) }` 임시 추가 후 원복)·base 6f8e237 `assembleDebug`+`assembleDebugAndroidTest`, `dependencies --configuration debugRuntimeClasspath`, `checkDebugAarMetadata` | Intel Mac, AGP 8.13.2, compileSdk 35 | 모두 exit 0 (첫 시도 시험 코드 컴파일 오류 1건 수정; B 첫 시도는 exclude 문법 오류로 스크립트 수정 후 성공) |
| `emu_session.sh` / `emu_session2.sh` (lock 안, 01:36–01:46 / 01:55–02:01) | 에뮬레이터 Medium_Phone_API_36(google_apis_playstore x86_64), `-no-snapshot -tcpdump` | 아래 표. 두 세션 모두 trap으로 에뮬레이터 종료·lock 해제 확인 |
| `am instrument` 변형 A | 동일 | `MlKitTextRecognizerTest` **OK (5)**, `AndroidImageNormalizerTest` **OK (8)**, `EnvelopePhotoSessionTest` **OK (15)**, `OrderReadingRowsTest` **OK (7)** |
| `am instrument` 변형 B | 동일 | `MlKitTextRecognizerTest` **5 중 4 실패** — 전부 `NoClassDefFoundError: Lcom/google/android/datatransport/cct/CCTDestination;` (`TextRecognition.getClient` 안), Normalizer OK (8) |
| 비행기 모드(`cmd connectivity airplane-mode enable`, `airplane_mode_on=1`) 변형 A `MlKitTextRecognizerTest` | 동일 | **OK (5)** — 기기 내 인식(AC-23 에뮬레이터 증거) |
| `envelope_privacy_probe.py snapshot/diff/logs android` (수정 뒤) | 동일 | 빈 설치 → OCR 시험 뒤 diff exit 0(새 파일: `databases/com.google.android.datatransport.events`(+journal), `shared_prefs/com.google.mlkit.internal.xml`; 센티널·이미지 시그니처 0), 로그 2,414줄 센티널 0(exit 0). 양성 대조(`files/pc.txt`에 센티널) → exit 1 |
| 세션 끝 검사(lock 안): `check-network-capability.sh sources`, `assembleDebug assembleRelease`, `android-manifest`, `testDebugUnitTest` | host | 모두 exit 0 (sources 허용 hit 68, debug·release 병합 manifest 검토 권한 안, 단위 시험 통과) |

시험 실행 후 Simulator `data/Library/Caches/test.kexe` 캐시는 생기지 않았다(확인 후 정리할 것 없음).

## T4-0 probe 관찰

| # | 항목 | 결과 |
|---|---|---|
| ① | ML Kit+CameraX 의존성 트리, 병합 manifest 권한, network check | **확인.** camera-core **1.5.3**(minCompileSdk 35; 1.6.2·1.7.0은 36이라 DT4-4 (a)로 고정), exifinterface 1.4.2. `checkDebugAarMetadata` 통과. `text-recognition-korean:16.0.1`이 `play-services-mlkit-text-recognition-common:19.1.0` → `datatransport transport-api 2.2.1 / transport-backend-cct 2.3.3 / transport-runtime 2.2.6`, `firebase-components/encoders(-json)`을 끌어온다. 병합 debug manifest 권한: INTERNET, ACCESS_NETWORK_STATE, RECORD_AUDIO, POST_NOTIFICATIONS, RECEIVE_BOOT_COMPLETED, USE_EXACT_ALARM, **CAMERA**, DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION — 사진 읽기 권한 없음. datatransport가 `JobInfoSchedulerService` job 2개를 등록 |
| ② | APK 크기 전후 (debug, 4 ABI 범용) | base 6f8e237 **36.70 MB** → 변형 A **81.81 MB (+45.1 MB)**, 변형 B 81.94 MB. 증가분 대부분은 `libmlkit_google_ocr_pipeline.so` ABI별 6.8–11.6 MB ×4와 dex(+4.8 MB). arm64 libs만 5.19 → 16.29 MB(+11.1 MB), ML Kit 모델 assets 2.35 MB → **arm64 단일 ABI 설치 크기 증가는 약 14 MB 추정**(release·ABI 분할 미측정) |
| ③ | ML Kit 통계 전송, `transport-backend-cct` 제외 시 인식·전송 | **D-1 결론: 제외 불가.** 변형 B는 인식 4/5 시험이 `NoClassDefFoundError`로 실패(위). 변형 A는 인식할 때마다 `TransportRuntime.SQLiteEventStore: Storing event … name=FIREBASE_ML_SDK for destination cct`를 쌓고, datatransport job을 강제 실행하자 `CctTransportBackend: Making request to: https://firebaselogging.googleapis.com/v0cc/log/batch?format=json_proto3` → **`Status Code: 200` 2회**(logcat, 01:58:46–47). 이벤트 DB와 로그에 센티널(인식 텍스트)은 없음 — 내용은 SDK 사용 통계로 보이나 페이로드는 TLS라 미확인. **pcap 한계:** API 36 에뮬레이터의 `-tcpdump`에는 부팅 직후 트래픽만 잡히고(DNS는 10.0.2.3:853 DoT라 이름도 안 보임) 업로드 구간 443 패킷은 0개였다 → 이 환경에서 pcap "DNS 0건"은 전송 없음의 증거가 아니다. 전송 증거는 logcat으로 대체 |
| ④ | Vision ko-KR이 iosX64 K/N 시험 실행 파일에서 동작 | **동작함.** Revision3 지원 언어에 `ko-KR` 포함(30개 언어 출력). 합성 약봉투 4행이 `케어풀센티넬QX7 / 1일 3회 3일분 / 식후 30분 / 1회 5ml 냉장보관`으로 정확히, 위→아래 순서로 인식. EXIF 3·6·8 회전 입력도 정규화 후 같은 4행. 빈 이미지는 NoText |
| ⑤ | Vision/PhotosUI autolink | **확인.** cinterop·linkerOpts 변경 없이 `iosApp.debug.dylib`가 Vision, PhotosUI, ImageIO, AVFoundation을 링크(otool -L) |
| ⑥ | PHPicker 프롬프트 없음, `UIImagePickerController` 촬영 후 tmp 변화 | NOT_RUN — PHPicker 표시는 T5 UI가 있어야 구동 가능, 촬영은 실기기 필요 |

## AC status (T4 범위)

| AC | 상태 | 근거 |
|---|---|---|
| AC-02 | PARTIAL | 계약·세션 결과(Denied/Unavailable/Cancelled → Empty, 보호 미engage) commonTest PASS. iOS·Android 권한 조회·요청·카메라/사진 선택기 구현, `openAppSettings`. 실제 권한 거부 화면은 T5 UI 후 |
| AC-03 (폐기) | PARTIAL | 세션 수명 commonTest PASS(iOS·Android 기기에서도 15/15). Android: 인식 중 release돼도 작업이 끝난 뒤에 비트맵을 지움(`MlKitTextRecognizerTest` PASS). 팝업 버튼별 호출은 T5 |
| AC-21 | PARTIAL — **Android는 위반 위험** | 사진·텍스트 파일 저장 없음: 에뮬레이터 컨테이너 diff에 새 파일은 ML Kit/datatransport 것뿐, 센티널·이미지 시그니처 0, 로그 센티널 0. 그러나 **ML Kit 사용 통계가 Google 서버로 전송됨**(③) — 인식 텍스트는 아니지만 "외부로 보내지 않음" 문구와 충돌. iOS 패킷·스냅샷 실측은 현 실기기 NOT_RUN |
| AC-23 | PARTIAL | Android 에뮬레이터 비행기 모드 인식 PASS(5/5). iOS Vision은 Simulator PASS(네트워크 켜진 상태). 실기기 비행기 모드 촬영·갤러리는 현 NOT_RUN |
| AC-06(썸네일 공급) | DONE | iOS·Android 미리보기 ≤1280, 업스케일 없음, EXIF 1/3/6/8 방향 반영 시험 PASS |

## NOT_RUN — 현이 해야 하는 것(실기기·sudo)

1. iPhone 실기기: 카메라 촬영 1회·갤러리 1회를 **비행기 모드**에서(AC-23 최종 증거), 설정에서 카메라 끔 → 거부 안내(AC-02, T5 UI 후).
2. iPhone: 촬영 직후 앱 컨테이너 tmp 변화(`UIImagePickerController`가 파일을 남기는지, [A]) — Xcode Devices의 컨테이너 내려받기 전후 비교.
3. **D-1 결정(현):** Android ML Kit 사용 통계 전송을 (a) 참여자 고지·동의 문구로 허용할지, (b) Android OCR을 출시에서 빼거나 다른 엔진으로 바꿀지. 그 전엔 Android OCR NOT release-ready.
4. iOS 네트워크 패킷 0(AC-21): `scripts/ios_pktap_collector.py` sudo 세션(현 실행).
5. 앱 전환기 스냅샷 육안 확인(cover가 덮는지) — T5 화면 연결 후.
6. Android 실기기: 카메라 촬영(CameraX 화면) 1회·사진 선택기 1회, 최근 앱 화면 가림 확인(T5 후).
7. NSCameraUsageDescription 문구 승인(DT4-2, H2와 함께).

## Deviations

- **세션이 더 일찍 놓는다:** NoText·Failed·Timeout·빈 인식 결과에서 세션이 사진을 즉시 release(설계는 T5 팝업 버튼에서 release). 팝업은
  사진을 쓰지 않고 release가 멱등이라 T5 계약과 호환. 인식 중 release되면 결과를 버리고 `Failed(EngineError)` 반환.
- **인식 시간 제한은 세션이 건다**(`RECOGNITION_TIMEOUT_MS = 20_000`, 가상 시간 시험). 각 adapter는 취소에 반응(Vision `cancel()`,
  ML Kit 결과 무시 + 완료 뒤 비트맵 지움).
- `EnvelopeOcrText`에 `isCleared` 추가, clear 후 `readingRows()`는 빈 목록. `OcrBox`에 `centerY`/`height` 계산 속성.
- iOS cover view는 `accessibilityIdentifier` 대신 `tag = COVER_TAG`(K/N에서 프로퍼티가 해석되지 않음), 색은 흰색.
- Android 미리보기 비트맵도 release 때 지우고 recycle한다 → **T5 제약: 썸네일 상태를 같은 이벤트에서 null로 바꾸고 사진에 퇴장 애니메이션 금지**
  (recycle된 비트맵을 그리면 크래시).
- T4-5의 `android_installed_flow.py envelope-permission` 시나리오와 T4-6(sweep·UI 시험)은 T5 화면이 있어야 해 이번에 하지 않음.

## Open items

- **D-1 미해결 = Android OCR NOT release-ready.** `transport-backend-cct` 제외는 인식을 깨므로 쓸 수 없다. 남은 선택지(현 결정):
  고지·동의 문구로 허용 / Android OCR 제외 / 다른 기기 내 엔진. 제외 시도는 `configurations.configureEach { exclude(...) }`로 했고 결과는
  `build.gradle.kts` 주석에 남김.
- probe 스크립트 `pcap` 모드는 API 36 에뮬레이터 `-tcpdump`로는 앱 트래픽을 못 본다(DoT + 캡처 범위). Android 네트워크 검사는 logcat
  `TransportRuntime`·`NetworkStats` 또는 실기기 pcap으로 바꿔야 한다(QA 참고).
- `check-network-capability.sh ios-symbols`의 기존 NWPathMonitor 실패(T4 무관)는 별도 수정 필요.
- T4-5 `android_installed_flow.py envelope-permission` 시나리오와 T4-6(sweep·UI 시험, iOS 갤러리 Simulator 실행)은 T5 화면 이후.
- 실행 스크립트·로그·APK: `/private/tmp/claude-501/s/808950803237/scratchpad/t4/` (builds*.log, emu*.log, emu*.pcap, s2-*.txt, apk0/A/B).
