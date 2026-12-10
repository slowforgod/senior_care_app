# carefull-pill-envelope-ocr-2026-12-09 — Architecture part T4: 촬영·갤러리·기기 내 OCR·사진 개인정보 경계

```text
Task / Stage / Attempt: carefull-pill-envelope-ocr-2026-12-09 / Architecture / 1 — part T4 (platform OCR & privacy)
Scope reference: harness/01-planning/carefull-pill-envelope-ocr-2026-12-09/scope.md
  D1·D2·D8·D14·D15 (고정), AC-02·AC-03(사진 폐기 부분)·AC-06(썸네일 공급 부분)·AC-21·AC-23 (이 part의 소유),
  AC-22는 계약 part 소유(이 part는 사진·OCR 원문이 저장 경로에 들어가지 않는 쪽만 보장).
Role: Claude Opus 5.5, 부모가 지정한 T4 part 작성자(worktree carefull-arch-platform, branch arch-ocr-platform, base 9beff85).
  제품 코드 없음. 다른 part(T3 파서, T5 UI 등)와의 접점은 "Interface assumption"으로 이름을 고정해 둔다.
Inputs read: scope.md 전체, 02-architecture/SKILL.md, sections/review-sections.md, cloud-history design.md(형식),
  composeApp/build.gradle.kts, gradle/libs.versions.toml, androidMain(AndroidManifest.xml, AndroidHost.kt, MainActivity.kt,
  AndroidAudioCapture.kt, res/xml/*), iosMain(MainViewController.kt, IosAudioCapture.kt, IosMedicationNotifier.kt),
  iosApp(Info.plist, Config.xcconfig, iOSApp.swift, ContentView.swift, project.pbxproj), scripts/gen-ios-project.rb,
  scripts/check-network-capability.sh, scripts/ios_pktap_collector.py·ios_network_audit.py·android_installed_flow.py(머리말).
```

표기: **[V:file]** 저장소 파일·행으로 확인, **[V:doc]** 공식 문서로 확인(확인일 2026-12-09), **[A]** 추정 — 반드시
Implementation의 probe(§10 T4-0) 또는 QA로 닫는다.

---

## 1. Task / 설계 대상 고정

이 part가 정하는 것:

1. commonMain의 촬영·첨부·OCR 계약(인터페이스, 결과 타입, 사진 세션 수명)과 읽기 순서 정렬.
2. iOS adapter: 카메라 촬영, PHPicker 첨부, Apple Vision `VNRecognizeTextRequest`(ko-KR), 권한 흐름, 앱 전환 스냅샷 차단.
3. Android adapter: CameraX 촬영 화면, Photo Picker 첨부, ML Kit `text-recognition-korean`(번들 모델), 권한 흐름, 최근 앱 화면 차단.
4. 사진·OCR 원문의 수명 규칙(메모리 전용, 해제 시점)과 이를 증명하는 개인정보 시험 계획.
5. 바뀌는 M0 소유 빌드 파일 목록.

이 part가 정하지 않는 것: 파서 규칙과 필드 추출(T3), 확인 화면·거부 팝업·문구 배치(T5), 다중 일정 계약·동기화(계약
part). 거부 판정(필수값 0개) 자체는 T3 결과로 T5가 내리며, T4는 그 판정 직후 사진이 버려지는 것을 보장한다.

## 2. Architecture — 경계와 데이터 흐름

```text
T5 화면 event ─▶ T5 ViewModel ─▶ EnvelopePhotoSession (commonMain, T4) ─▶ EnvelopePhotoSource (platform actual)
                                       │                                   └ iOS: UIImagePickerController(camera) / PHPicker
                                       │                                   └ Android: EnvelopeCameraActivity(CameraX) / PickVisualMedia
                                       ├─▶ EnvelopeTextRecognizer (platform actual) — iOS Vision / Android ML Kit Korean
                                       ├─▶ PhotoPrivacyShield (platform actual) — 앱 전환 스냅샷·최근 앱 미리보기 차단
                                       └─▶ EnvelopeOcrText.readingRows(): List<String> ─▶ T3 파서 ─▶ T5 확인 화면
```

- **경계 원칙:** 사진 바이트는 platform adapter와 `EnvelopePhoto` 핸들 안에만 있다. commonMain이 보는 것은 불투명 핸들,
  화면용 `ImageBitmap` 미리보기, OCR 줄 텍스트뿐이다. 어떤 타입도 `ByteArray`·파일 경로·URI를 commonMain에 노출하지 않는다.
- **D2의 "expect/actual" 구현 방식:** 기존 코드는 플랫폼 기능을 commonMain `interface` + 플랫폼 구현 클래스 + `App(...)`
  파라미터 주입으로 잇는다(`AudioCapture` [V:file composeApp/src/commonMain/kotlin/carefull/qa/platform/AudioCapture.kt:11-18],
  `qaPlatform`·`notifier` [V:file composeApp/src/commonMain/kotlin/carefull/app/App.kt:111-135]). 카메라·Picker는 Activity와
  UIViewController가 필요해 `expect class`의 무인자 생성이 맞지 않으므로 같은 방식을 쓴다: commonMain 계약 + `actual`에
  해당하는 iosMain/androidMain 구현을 `App(envelope = …)`로 주입. D2(공통 인터페이스, 플랫폼 구현)의 내용은 그대로이고
  Kotlin 키워드 선택만 기존 관례를 따른다. 새 제품 결정 아님.
- **iOS 구현 언어:** Kotlin iosMain(UIKit·PhotosUI·Vision·ImageIO platform 라이브러리). Swift 파일을 추가하지 않는다.
  근거: 기존 Kotlin 코드가 `platform.CoreML`·`platform.AVFAudio`를 쓰지만 `gen-ios-project.rb`의 `OTHER_LDFLAGS`에는
  ComposeApp·whisper용 프레임워크만 있다 [V:file scripts/gen-ios-project.rb:116-124, composeApp/src/iosMain/kotlin/carefull/qa/platform/CoreMlTextEmbedder.kt].
  즉 시스템 프레임워크는 static Kotlin framework의 autolink로 연결되고 있다. Vision·PhotosUI·ImageIO도 같다고 본다 **[A, T4-0에서 링크로 확인]**.
- **처리 위치:** OCR·디코딩은 `Dispatchers.Default`, UI 표시(Picker·카메라 present/start)는 Main. 시간 로직 없음(Clock 불필요).

### 2.1 사진 정규화 (방향·크기·전처리)

| 항목 | 결정 | 근거 |
|---|---|---|
| 방향 | OCR 전에 **항상 똑바로 세운 픽셀**로 만든다. 이후 OCR에는 회전 0/`.up`만 넘긴다. | 두 엔진의 좌표계를 같게 하고 줄 정렬을 commonMain 하나로 처리하기 위해 |
| iOS 카메라 | `UIImage`(imageOrientation 포함)를 `UIGraphicsImageRenderer`로 긴 변 ≤ 3000px에 다시 그린다(방향 반영). | 메모리 내 처리, 파일 없음 |
| iOS 갤러리 | `NSItemProvider.loadDataRepresentation(public.image)` → `NSData`(메모리) → `CGImageSourceCreateWithData` + `CGImageSourceCreateThumbnailAtIndex`(`kCGImageSourceThumbnailMaxPixelSize=3000`, `kCGImageSourceCreateThumbnailWithTransform=true`, `kCGImageSourceShouldCache=false`, `…FromImageAlways=true`). `loadFileRepresentation`은 **금지**(앱 tmp로 복사본을 만든다). | EXIF 방향 반영과 축소를 한 번에, 메모리에서 |
| Android 카메라 | CameraX `ImageCapture.takePicture(executor, OnImageCapturedCallback)` → `ImageProxy` → `toBitmap()` → `imageInfo.rotationDegrees`만큼 회전 + 긴 변 ≤ 3000px 축소 → `ImageProxy.close()`. 파일 저장 API(`OutputFileOptions`)는 **금지**. | 메모리 콜백만 파일을 만들지 않는다 |
| Android 갤러리 | `contentResolver.openInputStream(uri)`로 바이트를 메모리에 읽고(상한 30MB, 초과는 `Failed(TooLarge)`), `BitmapFactory` bounds → `inSampleSize` 디코드 → `ExifInterface(InputStream)` 방향 적용 → 긴 변 ≤ 3000px. | minSdk 26이라 `ImageDecoder`(API 28)만으로 처리 불가 [V:file composeApp/build.gradle.kts:151] |
| 크기 상한 3000px | ML Kit 권장: 글자당 최소 16×16px, 24×24px 이상은 정확도 향상이 거의 없음 [V:doc ML Kit text-recognition v2 Android]. 약봉투(세로 약 18cm, 본문 약 3mm)가 화면의 절반만 차도 3000px에서 글자 약 25px. 메모리 3000×2250×4 ≈ 27MB 일시 사용. | 업스케일은 하지 않는다 |
| 미리보기 | 같은 정규화 이미지에서 긴 변 1280px `ImageBitmap`을 만든다(확인 화면 썸네일·확대 보기, AC-06). iOS는 메모리 내 JPEG 인코딩(`UIImageJPEGRepresentation`) → `org.jetbrains.skia.Image.makeFromEncoded` → `toComposeImageBitmap()`; Android는 `Bitmap.asImageBitmap()`. | 파일 없이 Compose에 표시 |
| 전처리 | 그레이스케일·이진화·대비 보정·회전 재시도 **없음**. 0줄이면 그대로 `NoText`. | 두 엔진이 자체 전처리를 하고, 실패는 D15 거부 팝업(`다시 찍기`)이 처리한다. 재시도는 시간만 늘린다 |
| 줄 순서 | 엔진 출력 순서를 믿지 않는다. commonMain `orderReadingRows`: 상자 세로 중심이 같은 행(중앙 줄 높이의 0.5배 이내)으로 묶고, 행은 위→아래, 행 안은 왼→오른쪽, 같은 행 텍스트는 공백 하나로 잇는다. | `1일 3회`·`3일분`처럼 한 행이 여러 상자로 나뉘는 경우를 T3가 한 줄로 받게 하려고 |

### 2.2 OCR 엔진 설정

- **iOS:** `VNRecognizeTextRequest`, `revision = VNRecognizeTextRequestRevision3`, `recognitionLevel = .accurate`,
  `recognitionLanguages = ["ko-KR", "en-US"]`(ml·mL 등 라틴 단위), `usesLanguageCorrection = true`(기본값; 숫자 오교정이
  T3 fixture probe에서 확인되면 false로 바꾸는 것은 Implementation 튜닝 항목), `VNImageRequestHandler(cgImage, orientation=.up)`.
  실행 전 `supportedRecognitionLanguages`에 `ko-KR`이 없으면 `Failed(Unsupported)`.
  - Revision3 가용성: iOS 16.0+ [V:doc developer.apple.com/documentation/vision/vnrecognizetextrequestrevision3].
    한국어 지원은 Revision3에서 추가됨(WWDC22 "What's new in Vision") [V:doc]. 프로젝트 배포 대상은 **iOS 16.0**
    [V:file iosApp/iosApp.xcodeproj/project.pbxproj:441,487,518,549,691,731; scripts/gen-ios-project.rb의 `new_target(..., '16.0')`].
    → **배포 대상 변경 불필요.** iOS 16 미만 분기 코드도 불필요(설치 자체가 안 됨).
  - 각 observation의 `topCandidates(1).first.string`과 `boundingBox`(왼쪽 아래 원점)를 왼쪽 위 원점 0..1로 바꿔 `OcrLine`으로.
    신뢰도는 버린다(추측값 없음 규칙은 T3가 판정).
- **Android:** `TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())`,
  `InputImage.fromBitmap(uprightBitmap, 0)`. 결과 `Text.textBlocks[].lines[]`의 `text`·`boundingBox`를 이미지 크기로 나눠 정규화.
  recognizer는 세션마다 만들고 `close()`한다(상주 메모리 회피).
  - 번들 artifact `com.google.mlkit:text-recognition-korean:16.0.1`, minSdk 23 이상 [V:doc ML Kit v2 Android]. 프로젝트 minSdk 26 [V:file composeApp/build.gradle.kts:151] → 충족.
  - **Play Services 방식(`play-services-mlkit-text-recognition-korean`)은 쓰지 않는다.** 그 방식은 모델을 Play Services로
    내려받고 첫 사용 시 다운로드 전 요청은 결과가 없다 [V:doc]. scope 제약과 AC-23 위반.
- **시간 제한:** 인식 20초(Intel 에뮬레이터 여유). 초과·엔진 오류·`Unsupported`는 `OcrOutcome.Failed` → T5가 D15 거부 팝업으로
  보낸다(문구 추가 없음; D15의 "흐린 경우 포함"에 해당하는 처리). 사진은 같은 규칙으로 폐기.
- **취소:** 사용자가 인식 중 떠나면 코루틴 취소. iOS는 `VNRequest.cancel()`. ML Kit `Task`는 취소 API가 없으므로 결과를
  무시하고, **Bitmap은 Task 완료 콜백 뒤에만 recycle**(사용 중 해제로 인한 크래시 방지). 해제 요청은 `released` 플래그로 기록.

## 3. Contracts — commonMain 계약 (T4 소유)

패키지 `carefull.envelope.capture` (새 패키지, commonMain). 모든 이름은 아래와 같이 고정하고 T3·T5는 이 이름을 쓴다.

```kotlin
/** 카메라 권한 상태. Restricted(iOS 자녀 보호 등)는 UI에서 Denied와 같게 다룬다. */
enum class CameraAccess { Granted, NotDetermined, Denied, Restricted, Unavailable }

sealed interface CaptureOutcome {
    class Photo(val photo: EnvelopePhoto) : CaptureOutcome
    data object Cancelled : CaptureOutcome            // 사용자가 카메라/Picker를 닫음 → 진입 화면 그대로
    data object CameraDenied : CaptureOutcome         // AC-02: 설정 열기 안내 + 갤러리 + 직접 입력
    data object CameraUnavailable : CaptureOutcome    // 카메라 없음(iOS Simulator 포함): 갤러리 + 직접 입력
    class Failed(val reason: CaptureFailure) : CaptureOutcome
}
enum class CaptureFailure { DecodeFailed, TooLarge, SourceUnavailable /* 클라우드 원본 오프라인 등 */, Busy }

/** 메모리에만 있는 사진 한 장. 소유자는 반드시 release()를 부른다. release 후 preview 접근은 IllegalStateException. */
interface EnvelopePhoto {
    val preview: ImageBitmap          // 긴 변 1280px, 확인 화면 표시용 (AC-06)
    val isReleased: Boolean
    fun release()                     // 멱등. 플랫폼 버퍼를 놓고(Android는 eraseColor 후 recycle) 참조를 끊는다.
}

interface EnvelopePhotoSource {
    suspend fun cameraAccess(): CameraAccess
    suspend fun requestCameraAccess(): CameraAccess   // NotDetermined일 때만 시스템 프롬프트
    suspend fun capture(): CaptureOutcome             // 권한 확인 포함; 거부면 CameraDenied를 돌려준다(조용히 실패하지 않음)
    suspend fun pickFromGallery(): CaptureOutcome      // 권한 없음: iOS PHPicker, Android PickVisualMedia(ImageOnly), 1장
    fun openAppSettings()                              // iOS UIApplicationOpenSettingsURLString, Android ACTION_APPLICATION_DETAILS_SETTINGS
}

data class OcrBox(val left: Float, val top: Float, val right: Float, val bottom: Float)   // 0..1, 왼쪽 위 원점
data class OcrLine(val text: String, val box: OcrBox)

sealed interface OcrOutcome {
    class Recognized(val text: EnvelopeOcrText) : OcrOutcome
    data object NoText : OcrOutcome
    class Failed(val reason: OcrFailure) : OcrOutcome
}
enum class OcrFailure { Unsupported, Timeout, EngineError }

class EnvelopeOcrText(lines: List<OcrLine>) {
    fun readingRows(): List<String>   // §2.1 줄 순서 규칙 (orderReadingRows). T3 입력.
    fun clear()                       // 내부 리스트 참조를 끊는다
}

interface EnvelopeTextRecognizer { suspend fun recognize(photo: EnvelopePhoto): OcrOutcome }

/** 사진을 들고 있는 동안 OS가 화면을 저장하지 못하게 한다. engage/disengage는 짝을 이루고 멱등. */
interface PhotoPrivacyShield { fun engage(); fun disengage() }

class EnvelopePlatform(val source: EnvelopePhotoSource, val recognizer: EnvelopeTextRecognizer, val shield: PhotoPrivacyShield)
```

### 3.1 `EnvelopePhotoSession` — 사진 수명의 단일 소유자 (commonMain, T4)

```kotlin
class EnvelopePhotoSession(private val platform: EnvelopePlatform) {
    val photo: EnvelopePhoto?                       // 최대 1장
    suspend fun capture(): CaptureOutcome           // 새 사진을 받기 전에 기존 사진을 release
    suspend fun pick(): CaptureOutcome
    suspend fun recognize(): OcrOutcome             // photo가 없으면 IllegalStateException
    fun release()                                   // photo.release + ocrText.clear + shield.disengage, 멱등
}
```

상태: `Empty → Holding(photo) → Recognized(photo, ocrText) → Empty`. `Holding`/`Recognized`에서만 `shield.engage()` 상태.
`capture()/pick()`이 `Photo`가 아닌 결과를 돌려주면 상태는 `Empty`로 남는다.

### 3.2 Interface assumption — T3 (파서)

- T3 진입점을 **`EnvelopeTextParser.parse(rows: List<String>): EnvelopeParseResult`**로 가정한다. 입력은
  `EnvelopeOcrText.readingRows()` 그대로. T3는 `OcrLine`/`OcrBox`에 의존하지 않는다(좌표 정렬은 T4가 끝냄).
- `EnvelopeParseResult`는 **표시 전용 필드(약품명, 시럽 ml, 보관)와 일정 필드(1일 횟수, 일수, 복약시기, 분 offset)를 타입으로
  분리**하고, 확인 화면을 떠날 때 넘기는 값은 일정 필드만 담은 **`EnvelopeScheduleDraft`**라고 가정한다. 표시 전용 필드가
  `EnvelopeScheduleDraft`·저장 모델·sync-event에 들어갈 경로가 타입상 없어야 AC-21/22가 구조로 보장된다.
- 거부 판정은 **`EnvelopeParseResult.hasAnyRequired: Boolean`**(필수값 하나라도 인식) — T5가 false면 D15 팝업.
- T3의 이름이 다르면 부모가 통합 문서에서 맞춘다. 의미(행 문자열 입력, 표시/일정 분리)는 T4의 개인정보 경계 전제다.

### 3.3 Interface assumption — T5 (UI가 촬영을 구동)

- T5 ViewModel이 `EnvelopePhotoSession` 하나를 소유한다. `App(...)`에 **`envelope: (() -> EnvelopePlatform)? = null`** 파라미터를
  T4가 추가하고(null이면 주 버튼 대신 직접 입력만 — 테스트·미배선 빌드), T5가 이를 받아 세션을 만든다.
- T5는 다음 시점에 **반드시 `session.release()`**를 부른다(AC-21, AC-03):
  1. 확인 화면 `맞아요` — `EnvelopeScheduleDraft`를 만든 **직후, 식사·취침 시각 단계로 가기 전**.
  2. 확인 화면의 뒤로/닫기, 시스템 뒤로 제스처.
  3. 거부 팝업의 `다시 찍기`·`다른 사진 고르기`·`직접 입력하기` — **버튼 동작(재촬영·Picker·편집기 이동) 전에**.
  4. 인식 실패(`OcrOutcome.Failed`) 팝업의 모든 버튼(같은 팝업을 쓰므로 3과 동일).
  5. ViewModel `onCleared`/composition dispose, 로그아웃·전체 삭제로 화면이 사라질 때.
- T5는 사진·`EnvelopeOcrText`·표시 전용 필드를 **`rememberSaveable`·`SavedStateHandle`·Bundle·로그 marker·예외 메시지·저장소**에
  넣지 않는다(Android 저장 상태는 프로세스 종료 시 시스템이 디스크에 보관할 수 있다). 현재 commonMain에 `rememberSaveable`
  사용은 없다 [V:file grep 결과 0건].
- 권한 거부 화면(AC-02): `CameraDenied` → "카메라를 쓸 수 없어요" 안내 + `설정 열기`(`openAppSettings`) + `갤러리에서 첨부하기` +
  `직접 입력하기`. `CameraUnavailable` → 설정 버튼 없이 나머지 둘. 문구·배치는 T5/시니어 UX 지침 소관.
- Android 카메라 화면(`EnvelopeCameraActivity`)의 레이아웃은 T4가 만들되 버튼 문구(`찍기`, `취소`)와 안내 문장은 T5 문구표를
  따른다(글자 크기·터치 목표는 시니어 UX 지침). iOS는 시스템 카메라 UI(시스템 언어로 `다시 찍기`/`사진 사용`)를 쓴다.

## 4. Failure handling / Data lifecycle

### 4.1 사진·OCR 원문의 수명 (AC-21, AC-03)

| 단계 | 사진 바이트 | OCR 원문 | 저장 경로 |
|---|---|---|---|
| 촬영/선택 | 플랫폼 메모리(iOS `UIImage`/`NSData`, Android `ImageProxy`/`ByteArray`) → 정규화 직후 원본 참조 해제·`ByteArray.fill(0)` | — | 없음 |
| 인식 | 정규화 이미지(≤3000px) + 미리보기(≤1280px) | `EnvelopeOcrText` | 없음 |
| 확인 화면 | 미리보기 표시 | 파서 결과(표시 필드 포함) 화면 상태 | 없음 |
| 확인 화면 이탈·거부 팝업 버튼 | `release()`: Android `eraseColor(0)`+`recycle()`, iOS 참조 해제 | `clear()`, 화면 상태에서 표시 필드 제거 | 없음 |
| 이후 | 없음 | 없음 | `EnvelopeScheduleDraft`(일정 필드)만 다음 단계로 |

"메모리에서 해제"의 판정 범위: **앱이 들고 있는 참조가 0**이 되는 것(단위 시험으로 판정). Kotlin `String`·iOS 이미지
버퍼의 물리적 0 채우기는 보장할 수 없으므로 주장하지 않는다(우리가 소유한 `ByteArray`·`Bitmap`만 지운다; 기존
`PcmBuffer.wipe` 원칙과 같다 [V:file AudioCapture.kt:42-46]).

### 4.2 경로별 금지와 보장

| 경로 | iOS | Android |
|---|---|---|
| 임시 파일 | `loadFileRepresentation`·`UIImageWriteToSavedPhotosAlbum`·`write(to:)` 금지. `UIImagePickerController` 사진 모드가 tmp에 파일을 남기는지 **[A]** → 컨테이너 diff로 확인 | `OutputFileOptions`·`ACTION_IMAGE_CAPTURE`(EXTRA_OUTPUT 파일 필요, 외부 카메라 앱이 자체 앨범에 저장할 수 있음) 금지. `cacheDir` 미사용 |
| 사진 앨범 | `NSPhotoLibraryAddUsageDescription`를 **넣지 않는다** → 앨범 쓰기는 앱이 할 수 없음(실수 방지 장치) | `MediaStore` 쓰기 없음, 저장소 권한 없음 |
| 로그 | `log` marker에는 코드만(`envelope.capture.photo`, `envelope.ocr.rows=12`). 텍스트·크기 외 값 금지. 예외 메시지에 OCR 텍스트 금지 | 동일(`Log.i("CarefullGraph", …)` 경로 [V:file MainActivity.kt:76]) |
| 백업 | 파일을 만들지 않으므로 대상 없음 | 동일. ML Kit 부속 DB가 생기면 `databases/`에 생기며 이미 백업 제외 [V:file res/xml/backup_rules.xml:7, data_extraction_rules.xml:5,11] |
| 크래시 리포트 | 저장소에 크래시 SDK 없음 [V:file grep crashlytics/sentry/firebase/MetricKit 0건]. OS 크래시 로그는 스택만 | 동일. 네이티브 tombstone 메모리 덤프는 잔여 위험으로 기록 |
| 화면 스냅샷 | 앱 전환기 스냅샷이 앱 컨테이너(`Library/SplashBoard/Snapshots`)에 남는다 **[A]** → `IosPhotoPrivacyShield`: 세션이 사진을 들고 있는 동안 `UIApplicationWillResignActiveNotification`에서 key window 위에 불투명 cover `UIView`를 동기적으로 붙이고 `DidBecomeActive`에서 뗀다(Compose 재구성을 기다리지 않음) | `AndroidPhotoPrivacyShield`: API 33+ `Activity.setRecentsScreenshotEnabled(false)`, API 26–32 `FLAG_SECURE`(DT4-3). `EnvelopeCameraActivity`도 같은 처리 |
| outbox·DB | T4는 저장소 API를 받지 않는다(의존성 없음). 구조 보장은 §3.2 타입 분리 + §7 sweep 시험 | 동일 |
| 네트워크 | Vision은 기기 내. adapter 소스에 네트워크 심볼 없음(`check-network-capability.sh sources`가 자동 검사 [V:file scripts/check-network-capability.sh:44-]) | ML Kit 번들 모델은 기기 내 인식. **단, ML Kit SDK는 진단·사용 통계(기기 정보, 앱 정보, 이미지 형식·해상도 같은 API 설정, 입출력 크기, 오류 코드)를 HTTPS로 Google에 보낸다** [V:doc developers.google.com/ml-kit/android-data-disclosure]. 사진·텍스트 전송 여부는 그 문서에 명시가 없다 → DT4-1 |
| 저장된 화면 상태 | §3.3 규칙 | §3.3 규칙. `MainActivity`는 회전 등 설정 변경에 재생성되지 않음 [V:file AndroidManifest.xml:33] |
| 클립보드·키보드 | 복사 버튼 없음. 약품명 수정 필드는 자동 고침 끔(`KeyboardOptions(autoCorrectEnabled=false)`) — IME 학습 사전은 앱이 완전히 막을 수 없는 잔여 위험(T5 리뷰 항목) | 동일 |

### 4.3 실패 경로

| 상황 | 결과 | UI(T5) |
|---|---|---|
| 카메라 권한 NotDetermined | `requestCameraAccess()` 시스템 프롬프트 | — |
| 거부/제한(이전 거부 포함) | `CameraDenied` | AC-02 안내 화면(설정 열기·갤러리·직접 입력) |
| Android "다시 묻지 않음" | `AndroidHost.request`가 false, `shouldAskAgain` false [V:file AndroidHost.kt:48-50] → `CameraDenied` | 동일(설정 열기만 유효) |
| 카메라 없음(iOS Simulator: `isSourceTypeAvailable(.camera)` false, 후면 카메라 없는 Android) | `CameraUnavailable` | 갤러리·직접 입력 |
| 카메라/Picker 닫기 | `Cancelled` | 진입 화면 그대로 |
| 디코드 실패·HEIC 미지원 기기·30MB 초과 | `Failed(DecodeFailed/TooLarge)` | D15 거부 팝업과 같은 버튼 세트(사진 없음) |
| 클라우드 전용 사진 + 오프라인(iCloud/Google Photos 원본 없음) | `Failed(SourceUnavailable)` — 원본 다운로드는 OS Picker가 하며 앱은 네트워크를 쓰지 않는다 | 동일 |
| 인식 0줄 | `NoText` | D15 거부 팝업 |
| 엔진 오류·20초 초과·ko-KR 미지원 | `OcrOutcome.Failed` | D15 거부 팝업 |
| 인식 중 앱 이탈 | 코루틴 취소, 결과 폐기, `release()` | — |
| 두 번 탭(동시 capture) | 세션 Mutex, 두 번째는 `Failed(Busy)` 무시 | — |
| 메모리 부족 | 정규화 실패 → `Failed(DecodeFailed)` | 동일 |

## 5. 플랫폼 상세

### 5.1 iOS (iosMain, Kotlin)

새 파일:
- `carefull/envelope/capture/IosEnvelopePhotoSource.kt` — `AVCaptureDevice.authorizationStatusForMediaType(AVMediaTypeVideo)` /
  `requestAccessForMediaType`; 카메라는 `UIImagePickerController(sourceType = .camera, mediaTypes = [public.image], allowsEditing = false)`,
  갤러리는 `PHPickerViewController(PHPickerConfiguration(filter = .images, selectionLimit = 1))`. present 대상은 key window의
  최상위 presented controller(Compose `ComposeUIViewController` 위). delegate는 `NSObject` 하위 Kotlin 클래스, 콜백 뒤 즉시 dismiss·
  delegate 참조 해제. `openAppSettings`는 기존 `IosMedicationNotifier.openSettings` 방식 [V:file IosMedicationNotifier.kt:187-190]에서
  URL만 `UIApplicationOpenSettingsURLString`으로.
- `IosImageNormalizer.kt` — §2.1의 축소·방향 반영·미리보기 생성.
- `IosVisionTextRecognizer.kt` — §2.2.
- `IosPhotoPrivacyShield.kt` — §4.2.
- `MainViewController.kt` 수정: `App(..., envelope = { IosEnvelopePlatform.create() })`.

사실·근거:
- PHPicker: iOS 14+ [V:doc developer.apple.com/documentation/photosui/phpickerviewcontroller]. 시스템이 앱 위에 따로 그리는
  out-of-process UI라 사진 라이브러리 권한 없이 고른 항목만 받는다(WWDC20 "Meet the new Photos picker") [V:doc; 프롬프트가 뜨지 않는 것은 T4-0 probe에서 확인].
- 카메라 사용에는 `NSCameraUsageDescription`이 필요하다(없으면 접근 시 앱 종료) — Apple 정책 [V:doc developer.apple.com/documentation/bundleresources/information-property-list/nscamerausagedescription].
- iOS Simulator에는 카메라가 없다 → 촬영 경로는 실기기(iPhone)에서만 시험. 갤러리 경로는 Simulator에서 `xcrun simctl addmedia`로
  합성 사진을 넣어 시험.
- Vision이 x86_64 Simulator 안의 Kotlin/Native 테스트 실행 파일에서 한국어 인식을 하는지 **[A]** → T4-0 probe. 안 되면 Vision 시험은
  iosApp 호스트 테스트(XCTest)나 실기기로 옮긴다.

### 5.2 Android (androidMain)

android-support 코드와의 접점:
- `AndroidHost.attach()`가 Activity `onCreate`에서 result launcher를 등록하는 구조다 [V:file AndroidHost.kt:27-31, 53-71].
  여기에 **`PhotoPickerPrompter`**(`ActivityResultContracts.PickVisualMedia`)와 **`CameraCapturePrompter`**(`StartActivityForResult` →
  `EnvelopeCameraActivity`)를 `PermissionPrompter`와 같은 Mutex·`CompletableDeferred` 패턴으로 추가한다. `MainActivity`는 이미
  `AndroidHost.attach(this)`를 부르므로 [V:file MainActivity.kt:44] 수정은 `App(envelope = …)` 한 줄.
- `AndroidPermissions`에 `CAMERA = Manifest.permission.CAMERA` 추가 [V:file AndroidHost.kt:74-89].
- `androidx.activity` 1.10.1이 이미 있어 Photo Picker 계약을 그대로 쓴다(필요 1.7.0+) [V:file gradle/libs.versions.toml `androidxActivity = "1.10.1"`; V:doc Android photo picker].

새 파일:
- `carefull/envelope/capture/AndroidEnvelopePhotoSource.kt`, `EnvelopeCameraActivity.kt`(CameraX `PreviewView` + 큰 `찍기`/`취소`,
  후면 카메라, 결과는 Intent가 아니라 **프로세스 내 한 칸 handoff 객체**로 전달 — Binder 1MB 한계와 Intent 직렬화 회피),
  `AndroidImageNormalizer.kt`, `MlKitTextRecognizer.kt`, `AndroidPhotoPrivacyShield.kt`.

Photo Picker 사실: 권한 없이 고른 항목만 받는다. Android 11+(모듈 업데이트 기기)에서 시스템 picker, 아니면 androidx가
`ACTION_OPEN_DOCUMENT`로 대체한다 [V:doc]. Android 4.4–10 기기용 backport 모듈을 Play Services로 설치하게 하는 manifest
`ModuleDependencies` 항목은 **넣지 않는다**(`ACTION_OPEN_DOCUMENT` 대체로 기능이 충분하고, Play Services 모듈 설치를
유발하지 않기 위해). 둘 다 `content://` URI를 돌려주며 앱은 스트림을 메모리로 읽는다. `takePersistableUriPermission` 호출 금지.

카메라: CameraX(`camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-view`). 최신 안정판은 1.7.0(2026-11-18)이나
1.5 계열부터 `compileSdk 35`를 요구했고 1.7 계열은 더 높은 compileSdk를 요구할 수 있다 [V:doc developer.android.com/jetpack/androidx/releases/camera].
프로젝트는 `compileSdk = 35`, AGP 8.13.2 [V:file composeApp/build.gradle.kts:147; libs.versions.toml]. → **AAR metadata의
`minCompileSdk ≤ 35`인 가장 새 안정판을 고정**하고 `./gradlew :composeApp:checkDebugAarMetadata`로 확인(DT4-4).
`ResolutionSelector`로 4:3 약 5MP 선호(정규화 3000px에 충분, 12MP 비트맵 48MB 회피).

ML Kit 앱 크기: 번들 모델은 스크립트·ABI마다 약 4MB [V:doc]. 현재 `abiFilters`가 없으므로 [V:file build.gradle.kts:149-164]
universal debug APK는 4개 ABI × 약 4MB ≈ **+16MB [A: 산술]**, Play 배포(App Bundle ABI 분할)는 기기당 약 +4MB. CameraX 몇 MB 미만 **[A]**.
T4-0에서 `assembleDebug` APK 크기 전후와 `apkanalyzer`로 실측해 기록한다. ABI 축소는 이번 범위에서 하지 않는다(DT4-5).

권한·manifest(androidMain/AndroidManifest.xml, android-support 파일):
```xml
<!-- 약봉투 촬영: 앱 안 CameraX로 메모리에서만 찍는다. 저장소 권한은 쓰지 않는다(Photo Picker). -->
<uses-permission android:name="android.permission.CAMERA" />
<uses-feature android:name="android.hardware.camera.any" android:required="false" />
<activity android:name="carefull.envelope.capture.EnvelopeCameraActivity" android:exported="false"
          android:screenOrientation="portrait" android:theme="@android:style/Theme.Material.NoActionBar" />
```
`READ_MEDIA_IMAGES`·`READ_EXTERNAL_STORAGE`는 넣지 않는다. 라이브러리가 병합하는 권한은 `check-network-capability.sh
android-manifest` 허용 목록이 잡는다 [V:file scripts/check-network-capability.sh:39] — CAMERA를 허용 목록에 추가해야 하고,
ML Kit/datatransport가 다른 권한을 병합하면 실패로 드러난다(T4-0에서 확인).

## 6. Dependencies

| 의존성 | 신규/기존 | 선택 근거 | 대안 |
|---|---|---|---|
| Apple Vision, PhotosUI, UIKit, ImageIO, AVFoundation(권한 조회) | 시스템, 신규 사용 | D2, 앱 크기 0 | VisionKit `DataScannerViewController`(iOS 16, A12+ 기기 제한·실시간 UI라 썸네일 대조 흐름과 다름) — 미채택 |
| `com.google.mlkit:text-recognition-korean:16.0.1` | 신규 | D2, 번들 모델(네트워크 다운로드 없음) [V:doc] | Play Services 방식 — scope 제약으로 제외 |
| `androidx.camera:*` (버전 DT4-4) | 신규 | 메모리 콜백 촬영(`OnImageCapturedCallback`), 기기별 Camera2 차이 흡수 | `ACTION_IMAGE_CAPTURE`(파일 필요·외부 앱 저장 위험), Camera2 직접(코드량) — 미채택 |
| `androidx.exifinterface:exifinterface` | 신규(CameraX가 이미 끌어오는지 T4-0 확인, 그렇다면 명시 선언만) | 갤러리 JPEG의 EXIF 방향을 `InputStream`에서 읽기 | `ImageDecoder`(API 28+만) |
| `androidx.activity` Photo Picker | 기존 1.10.1 | — | — |

## 7. Test matrix (AC → 시험·명령·플랫폼)

명령 전제: Intel 호스트, iOS 자동 시험은 iosX64 Simulator [V:file build.gradle.kts:57-58]. Android는 `ANDROID_HOME=~/Library/Android/sdk`.
commonTest는 `iosX64Test`와 `connectedDebugAndroidTest`(srcDir 공유 [V:file build.gradle.kts:109]) 양쪽에서 돈다.

**센티널 규칙:** 모든 개인정보 시험의 합성 약봉투 텍스트에 약품명 자리 고유 토큰 `케어풀센티넬QX7`과 `1일 3회 3일분 식후 30분 1회 5ml 냉장보관`을
넣는다. 합성 이미지는 시험 안에서 메모리로 그린다(iOS `NSString.drawInRect`/CoreGraphics, Android `Canvas.drawText`) — 이미지
fixture 파일·실제 환자명 없음(scope 제약 135행).

| AC | 시험 | 명령 | 플랫폼 |
|---|---|---|---|
| AC-02 (권한) | `EnvelopePhotoSessionTest`: fake source가 `CameraDenied`/`CameraUnavailable`/`Cancelled`를 돌려줄 때 세션 `Empty`, shield 미engage | `./gradlew :composeApp:iosX64Test --tests '*EnvelopePhotoSession*'` | commonTest |
| AC-02 (권한, 실제) | Android: `adb shell pm revoke carefull.foundation.dev android.permission.CAMERA` 후 주 버튼 → 안내 화면 3버튼; `pm grant` 후 카메라 화면 진입. iOS 실기기: 설정에서 카메라 끔 → 안내 화면 | `scripts/android_installed_flow.py envelope-permission`(시나리오 추가), iOS 수동 체크리스트 | 에뮬레이터, iPhone |
| AC-02 (갤러리) | 합성 이미지를 갤러리에 넣고 Picker로 선택 → 확인 화면에 센티널 표시 | iOS: `xcrun simctl addmedia <sim> build/test-fixtures/envelope-synthetic.png` + `xcodebuild test -only-testing:iosAppUITests/EnvelopeFlowUITests`; Android: `adb push` 후 `MediaStore` 등록, uiautomator 시나리오 | Simulator, 에뮬레이터 |
| AC-03 (폐기) | `EnvelopePhotoSessionTest`: 사진 보유 상태에서 `release()` 후 `photo.isReleased`, `ocrText` 비움, shield disengage, 두 번째 `release()` 무해; `capture()` 재호출 시 이전 사진 release 먼저. T5의 팝업 3버튼 각각이 `release()`를 부르는지는 T5 ViewModel 시험이 fake session 호출 횟수로 판정(T5 소유, 이 표에서 연결만) | 위 commonTest | commonTest |
| AC-03 (실제) | Android 에뮬레이터 카메라(가상 장면, 약봉투 글자 없음)로 촬영 → 거부 팝업 → 각 버튼 → 컨테이너 diff 무변화 | `scripts/envelope_privacy_probe.py android --flow camera-reject` | 에뮬레이터 |
| AC-06 (썸네일 공급) | 정규화 결과 미리보기 긴 변 ≤ 1280, 원본 방향 반영 | iOS `IosImageNormalizerTest`(EXIF orientation=6 JPEG를 `CGImageDestination`→`NSMutableData`로 메모리 생성), Android `AndroidImageNormalizerTest`(instrumented) | Simulator, 에뮬레이터 |
| AC-21 (경로 구조) | `OrderReadingRowsTest`(정렬 규칙), `EnvelopePrivacySweepTest`: fake recognizer가 센티널 행을 돌려주는 전체 흐름(T5 VM 포함, 저장까지) 후 **실제 SQL 저장 adapter의 모든 테이블·모든 텍스트/BLOB 열과 outbox payload**에서 센티널·`5ml`·`냉장` 부재 | `./gradlew :composeApp:iosX64Test`, `./gradlew :composeApp:connectedDebugAndroidTest` | commonTest(암호화 저장소 양쪽) |
| AC-21 (컨테이너 diff) | 흐름 전후 파일 목록(경로·크기·mtime·sha256) diff. 새로 생기거나 바뀐 파일은 허용 목록(암호화 DB/WAL, ML Kit 부속 파일 — T4-0에서 확정)만, 그리고 그 모든 파일에 센티널 평문·JPEG(`FFD8FF`)/PNG/HEIC(`ftypheic`) 시그니처 부재. 앨범 항목 수 전후 동일 | 새 `scripts/envelope_privacy_probe.py ios|android` — iOS: `xcrun simctl get_app_container <sim> carefull.foundation.dev data` + 기기 `Media/DCIM` 수; Android: `adb shell run-as carefull.foundation.dev find /data/data/carefull.foundation.dev -type f`, `/sdcard/Android/data/carefull.foundation.dev`, `content query --uri content://media/external/images/media` 수 | Simulator, 에뮬레이터, 실기기 1회 |
| AC-21 (로그) | 흐름 중 로그에 센티널 부재 | iOS: `xcrun simctl spawn <sim> log show --last 5m --predicate 'process == "iosApp"'`; Android: `adb logcat -d` 전체 grep | 동일 |
| AC-21 (스냅샷) | 확인 화면에서 홈으로 → 앱 전환기 미리보기가 cover/빈 화면. iOS는 shield가 resign-active에서 cover를 붙이는지 UI 시험 + 컨테이너 `Library/SplashBoard` 스냅샷 갱신 후 앱 전환기 육안 확인; Android `dumpsys activity recents`/`adb shell screencap`(API 33+는 screencap 가능, recents만 비활성) | `EnvelopeFlowUITests.testSnapshotShield`, 수동 | Simulator, 에뮬레이터 |
| AC-21 (네트워크) | 흐름 구간(주 버튼 → 거부 팝업 또는 `맞아요` 직전)의 앱 패킷 0. iOS: 기존 `scripts/ios_pktap_collector.py`(현이 sudo로 실행) 세션. Android: `emulator -tcpdump <pcap>`로 기동 후 구간 필터. ML Kit 통계 전송이 보이면 DT4-1 결정대로 판정 | `ios_pktap_collector.py` + 검증 스크립트, `envelope_privacy_probe.py android --pcap` | Simulator, 에뮬레이터 |
| AC-21 (정적) | adapter 소스에 네트워크 심볼 없음, 병합 manifest 권한 허용 목록, iOS 이미지 네트워크 import 없음 | `scripts/check-network-capability.sh sources`, `android-manifest`, `ios-symbols` | 빌드 |
| AC-23 | 비행기 모드에서 합성 이미지 인식 → 센티널·`1일 3회` 행 포함. Android: `adb shell cmd connectivity airplane-mode enable` 후 `MlKitTextRecognizerTest`(instrumented, 합성 Bitmap). iOS: `IosVisionTextRecognizerTest`(Simulator, 호스트 네트워크 차단 상태)와 **iPhone 실기기 비행기 모드에서 갤러리·촬영 각 1회**(최종 증거) | `connectedDebugAndroidTest --tests '*MlKitTextRecognizer*'`, `iosX64Test --tests '*IosVisionTextRecognizer*'`, 실기기 체크리스트 | 에뮬레이터, Simulator, iPhone |
| (회전) | 90/180/270° 합성 입력이 정규화 후 같은 행을 낸다 | 두 Normalizer 시험 | Simulator, 에뮬레이터 |

## 8. Implementation tasks (의존 순서)

| # | 내용 | 파일 | 완료 조건 |
|---|---|---|---|
| T4-0 | **probe**(제품 커밋 전, 결과를 Implementation 기록에 남김): ① ML Kit+CameraX 추가 후 `:composeApp:dependencies --configuration debugRuntimeClasspath` 트리, 병합 manifest 권한, `check-network-capability.sh sources/android-manifest` 결과; ② APK 크기 전후; ③ 에뮬레이터 pcap으로 OCR 직후·다음 실행 시 ML Kit 통계 전송 관찰; DT4-1 권고안(`transport-backend-cct` 제외) 적용 시 인식이 되는지와 전송이 사라지는지; ④ Vision ko-KR이 iosX64 테스트 실행 파일에서 동작하는지; ⑤ Vision/PhotosUI autolink; ⑥ PHPicker 프롬프트 없음, `UIImagePickerController` 촬영 후 컨테이너 tmp 변화 | 임시 브랜치 | 6개 항목 각각 관찰값 기록. ③이 DT4-1 결정을 닫는다 |
| T4-1 | commonMain 계약·세션·줄 정렬·fake platform·시험 | `commonMain/kotlin/carefull/envelope/capture/{EnvelopeCapture.kt, EnvelopePhotoSession.kt, ReadingOrder.kt}`, `commonTest/.../envelope/capture/{EnvelopePhotoSessionTest.kt, OrderReadingRowsTest.kt, FakeEnvelopePlatform.kt}` | iosX64Test 통과, commonMain에 플랫폼 타입 없음 |
| T4-2 | `App(envelope=…)` 파라미터 추가(null 기본) — T5보다 먼저 병합 | `commonMain/.../app/App.kt` | 기존 시험 무변화 |
| T4-3 | iOS adapter 4종 + `MainViewController` 배선 + `NSCameraUsageDescription` + 프로젝트 재생성 | `iosMain/.../envelope/capture/*.kt`, `iosMain/.../MainViewController.kt`, `scripts/gen-ios-project.rb`, `iosApp/iosApp.xcodeproj/project.pbxproj`(재생성 결과), `iosTest/.../{IosVisionTextRecognizerTest,IosImageNormalizerTest}.kt` | iosX64Test 통과, Simulator 앱 빌드, `check-network-capability.sh ios-symbols` 통과 |
| T4-4 | Android adapter 5종 + `AndroidHost` launcher + manifest + Gradle | `androidMain/.../envelope/capture/*.kt`, `androidMain/.../platform/AndroidHost.kt`, `androidMain/.../MainActivity.kt`, `androidMain/AndroidManifest.xml`, `composeApp/build.gradle.kts`, `gradle/libs.versions.toml`, `androidInstrumentedTest/.../{MlKitTextRecognizerTest,AndroidImageNormalizerTest}.kt` | `assembleDebug`·`connectedDebugAndroidTest` 통과, `checkDebugAarMetadata` 통과 |
| T4-5 | 검사 스크립트 갱신·개인정보 probe 스크립트 | `scripts/check-network-capability.sh`(CAMERA 허용, DT4-1 결과 반영), `scripts/envelope_privacy_probe.py`(신규), `scripts/android_installed_flow.py`(시나리오 `envelope-permission`) | 각 모드가 깨끗한 후보에서 exit 0, 센티널을 일부러 파일로 쓴 음성 대조(positive control)에서 exit 1 |
| T4-6 | T5 병합 후 `EnvelopePrivacySweepTest`, UI 시험(`EnvelopeFlowUITests`) | `commonTest/.../envelope/EnvelopePrivacySweepTest.kt`, `iosApp/iosAppUITests/EnvelopeFlowUITests.swift`(gen 스크립트에 등록) | §7 표 전 항목 실행 결과 |

### 8.1 바뀌는 M0 소유 빌드 파일 (정확한 목록)

M0 스레드가 소유하는 빌드 설정은 `composeApp/build.gradle.kts`, `gradle/libs.versions.toml`, `iosApp/`, `scripts/gen-ios-project.rb`다.
이 part가 바꾸는 것:

1. `gradle/libs.versions.toml` — `[versions]`에 `mlkitTextKorean = "16.0.1"`, `camerax = "<DT4-4 고정값>"`, `androidxExifinterface = "<T4-0 확인값>"`;
   `[libraries]`에 `mlkit-text-korean`, `androidx-camera-core`, `androidx-camera-camera2`, `androidx-camera-lifecycle`, `androidx-camera-view`,
   `androidx-exifinterface`.
2. `composeApp/build.gradle.kts` — `androidMain.dependencies`(현재 98-105행)에 위 6개 추가. DT4-1 권고 채택 시
   `implementation(libs.mlkit.text.korean) { exclude(group = "com.google.android.datatransport", module = "transport-backend-cct") }`.
   iOS 쪽 Gradle 변경 없음(cinterop·linkerOpts 불필요 — 시스템 프레임워크).
3. `scripts/gen-ios-project.rb` — 앱 target 설정 블록(현재 119-120행 옆)에
   `s['INFOPLIST_KEY_NSCameraUsageDescription'] = '<DT4-2 문구>'`; UI 시험 파일 `EnvelopeFlowUITests.swift` 등록.
4. `iosApp/iosApp.xcodeproj/project.pbxproj` — 3의 재생성 결과만(Debug·Release 두 곳에 키 추가, 손으로 고치지 않음).
   `IPHONEOS_DEPLOYMENT_TARGET = 16.0` **변경 없음**. `iosApp/iosApp/Info.plist`·`Config.xcconfig` **변경 없음**.
   `NSPhotoLibraryUsageDescription`·`NSPhotoLibraryAddUsageDescription` **추가하지 않음**.

M0 소유가 아니지만 바뀌는 설정: `composeApp/src/androidMain/AndroidManifest.xml`(android-support), `scripts/check-network-capability.sh`.
백업 규칙 파일(`res/xml/*`)은 변경 없음(T4-0에서 ML Kit가 `files/` 아래에 무엇을 만들면 재검토).

## 9. Review items (review-sections.md 적용)

| § | 결과 | 내용 |
|---|---|---|
| 1 범위와 구조 | OK | AC-02/03/21/23 플랫폼 부분만. commonMain에 플랫폼 타입 없음(ImageBitmap은 Compose 공통 타입). 플랫폼에 닿는 기능만 adapter. 새 추상화 5개는 모두 현재 소비자(T5 VM, 두 플랫폼)가 있다 |
| 2 데이터 흐름과 상태 | OK | 세션 상태 3개, 해제 시점 목록(§3.3), 중복 탭 Mutex, 실패 결과별 UI(§4.3). 계약 기준은 Kotlin 타입(§3) |
| 3 시간과 알림 | N/A | 이 part는 알람·시간 계산을 건드리지 않는다(계약·알람 part 소관) |
| 4 저장·삭제·동기화 | OK(저장 없음) | 민감 데이터(사진·OCR 원문·약품명)의 수집 목적·위치·로그·폐기 경로를 §4에 명시. 저장 경로가 구조상 없고 sweep 시험으로 증명. revision·tombstone N/A |
| 5 보안·플랫폼 | CHANGE/UNKNOWN | 백업: 파일 미생성이 원칙, ML Kit 부속 파일은 T4-0 확인(UNKNOWN). 합성 fixture만(OK). **새 외부 전송: ML Kit 진단 통계(DT4-1, UNKNOWN→결정 필요)**. 키·암호화 N/A |
| 6 콘텐츠·출처 | N/A(부분 유사) | 출처 레지스트리 콘텐츠 없음. "음성 인식 온디바이스·원음 미전송" 항목의 사진판을 §4가 같은 기준으로 적용 |
| 7 UX와 접근성 | OK(T5와 공유) | 권한 거부·카메라 없음·오프라인 클라우드 사진·인식 실패 행동 정의. Android 카메라 화면 큰 글자·터치 목표는 시니어 UX 지침. iOS 시스템 카메라 UI의 글자 크기는 앱이 바꿀 수 없음 — T5 리뷰에서 수용 여부 확인 |
| 8 테스트와 운영 | OK | AC마다 관찰 가능한 시험, 실제 경계(Vision·ML Kit·파일 시스템·네트워크)는 Simulator/에뮬레이터/실기기. toolchain 문제(Vision이 테스트 실행 파일에서 안 됨 등)는 T4-0에서 제품 결함과 분리. iOS 촬영·비행기 모드 최종 증거는 iPhone 실기기 |

잔여 위험(수용 후보로 기록): 사용자의 직접 스크린샷(앱 밖 행동), IME 학습 사전, OS 네이티브 크래시 덤프, Kotlin `String`의
물리적 메모리 잔존, 시스템 Picker가 클라우드 원본을 받을 때의 OS 쪽 캐시(앱 컨테이너 밖).

## 10. Decisions & blockers — 필요한 결정

| # | 결정 | 선택지 | 권고 |
|---|---|---|---|
| **DT4-1** | ML Kit SDK의 진단·사용 통계 전송(기기·앱 정보, 이미지 형식·해상도, 입출력 크기, 오류 코드; HTTPS, Google) [V:doc]. 사진·텍스트는 아님으로 보이나 문서가 명시하지 않는다. D1 "서버·OpenAI로 보내지 않는다"와 연구윤리 문서의 "전송하지 않음" 문구와 충돌 가능 | (a) 수용 + 연구윤리 문서·Play 데이터 보안 양식에 고지 (b) `transport-backend-cct` 제외로 전송 차단 후 pcap으로 증명 (c) ML Kit 포기(D2 변경) | **(b)를 T4-0에서 시도**, 인식이 정상이고 pcap에 전송이 없으면 채택. 인식이 깨지면 (a)로 하고 현이 고지 문구를 승인. (c)는 D2 변경이라 권하지 않음. **현의 확인 필요**(외부 전송 = 위험 결정) |
| **DT4-2** | `NSCameraUsageDescription` 문구(App Store 심사 문구 확정은 범위 밖이지만 빌드에는 문자열이 필요) | 초안: "약봉투에 적힌 복약 방법을 읽어 알람을 맞추는 데만 씁니다. 사진은 휴대폰 안에서만 읽고 저장하거나 보내지 않습니다." | 초안으로 구현, 배포 전 현 승인(H2와 함께) |
| DT4-3 | Android 화면 스냅샷 차단 방식 | (a) 전 버전 `FLAG_SECURE`(사용자 스크린샷·adb screencap도 검게) (b) API 33+ `setRecentsScreenshotEnabled(false)`, 26–32 `FLAG_SECURE` | **(b)** — QA 스크린샷 증거를 API 36 에뮬레이터에서 얻을 수 있고 최근 앱 미리보기는 모든 버전에서 막힌다 |
| DT4-4 | CameraX 버전 | (a) `minCompileSdk ≤ 35`인 최신 안정판 고정 (b) compileSdk·AGP 상향 후 1.7.0 | **(a)** — M0 빌드 파일 변동 최소, Kakao·SQLCipher 등 기존 조합 재검증 회피 |
| DT4-5 | APK 크기(universal +약 16MB 추정) | (a) 그대로 (b) `abiFilters`로 arm64-v8a(+에뮬레이터용 x86_64)만 | **(a)** 이번 범위. 배포 형식(App Bundle) 결정 때 재검토 |

Blocker: 없음(구현 시작 가능). DT4-1은 T4-0 probe 결과와 현 확인으로 닫히며, 닫히기 전에는 Android OCR adapter를 참여자 빌드에
넣지 않는다. iOS 촬영 경로·비행기 모드 최종 증거는 iPhone 실기기가 필요하다(Simulator에 카메라 없음).

## 11. Status

`READY_FOR_IMPLEMENTATION` (이 part 범위) — 단, DT4-1은 T4-0 probe 후 현 확인으로 닫는 조건부. 빌드·실기기 동작은 아직 실행 증거 없음.
부모 통합 시 확인할 것: T3 진입점 이름(`EnvelopeTextParser.parse(rows)`, `EnvelopeParseResult.hasAnyRequired`, `EnvelopeScheduleDraft`),
T5의 `release()` 호출 시점 5개와 저장 상태 금지 규칙, `App(envelope=…)` 병합 순서(T4-2가 T5보다 먼저).

## 참고 (확인일 2026-12-09)

- ML Kit Text recognition v2 Android: https://developers.google.com/ml-kit/vision/text-recognition/v2/android
- ML Kit Android data disclosure: https://developers.google.com/ml-kit/android-data-disclosure
- VNRecognizeTextRequestRevision3: https://developer.apple.com/documentation/vision/vnrecognizetextrequestrevision3
- PHPickerViewController: https://developer.apple.com/documentation/photosui/phpickerviewcontroller
- Android photo picker: https://developer.android.com/training/data-storage/shared/photo-picker
- CameraX releases: https://developer.android.com/jetpack/androidx/releases/camera
