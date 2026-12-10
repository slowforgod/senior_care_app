package carefull.envelope.capture

import androidx.compose.ui.graphics.ImageBitmap

/*
 * 약봉투 촬영·첨부·기기 내 OCR의 공통 계약(T4 §3). 사진 바이트는 플랫폼 adapter와 [EnvelopePhoto] 핸들 안에만 있다.
 * commonMain이 보는 것은 불투명 핸들, 화면용 [ImageBitmap] 미리보기, OCR 줄 텍스트뿐이며 어떤 타입도 바이트 배열·파일
 * 경로·URI를 내보내지 않는다(AC-21). 사진과 OCR 원문은 저장·로그·전송하지 않는다.
 */

/** 카메라 권한 상태. Restricted(iOS 자녀 보호 등)는 UI에서 Denied와 같게 다룬다. */
enum class CameraAccess { Granted, NotDetermined, Denied, Restricted, Unavailable }

sealed interface CaptureOutcome {
    class Photo(val photo: EnvelopePhoto) : CaptureOutcome

    /** 사용자가 카메라/Picker를 닫음(또는 그동안 세션이 해제됨) → 진입 화면 그대로. */
    data object Cancelled : CaptureOutcome

    /** AC-02: 설정 열기 안내 + 갤러리 + 직접 입력. */
    data object CameraDenied : CaptureOutcome

    /** 카메라 없음(iOS Simulator 포함): 갤러리 + 직접 입력. */
    data object CameraUnavailable : CaptureOutcome

    class Failed(val reason: CaptureFailure) : CaptureOutcome
}

enum class CaptureFailure { DecodeFailed, TooLarge, /** 클라우드 원본 오프라인 등 */ SourceUnavailable, Busy }

/** 메모리에만 있는 사진 한 장. 소유자는 반드시 [release]를 부른다. release 후 [preview] 접근은 IllegalStateException. */
interface EnvelopePhoto {
    /** 긴 변 최대 [PREVIEW_MAX_PIXELS], 확인 화면 표시용(AC-06). */
    val preview: ImageBitmap
    val isReleased: Boolean

    /** 멱등. 플랫폼 버퍼를 놓고(Android는 eraseColor 후 recycle) 참조를 끊는다. */
    fun release()

    companion object {
        /** OCR에 넘기는 정규화 이미지의 긴 변 상한(업스케일 없음). */
        const val NORMALIZED_MAX_PIXELS = 3000

        /** 미리보기 긴 변 상한. */
        const val PREVIEW_MAX_PIXELS = 1280
    }
}

interface EnvelopePhotoSource {
    suspend fun cameraAccess(): CameraAccess

    /** NotDetermined일 때만 시스템 프롬프트를 띄운다. */
    suspend fun requestCameraAccess(): CameraAccess

    /** 권한 확인 포함; 거부면 [CaptureOutcome.CameraDenied]를 돌려준다(조용히 실패하지 않음). */
    suspend fun capture(): CaptureOutcome

    /** 권한 없이 쓰는 시스템 Picker(iOS PHPicker, Android PickVisualMedia ImageOnly), 1장. */
    suspend fun pickFromGallery(): CaptureOutcome

    fun openAppSettings()
}

/** 정규화 이미지 기준 0..1, 왼쪽 위 원점. */
data class OcrBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val centerY: Float get() = (top + bottom) / 2f
    val height: Float get() = bottom - top
}

/**
 * OCR 엔진이 낸 글자 상자 한 개(엔진의 "줄"). 파서(T3 `carefull.domain.pill.OcrLine(text)`)와 이름이 겹치지 않도록 따로
 * 둔다. 파서에는 [EnvelopeOcrText.readingRows]의 문자열을 `OcrLine(text)`로 감싸 넘긴다(통합 시 매핑 한 줄).
 */
data class RecognizedRow(val text: String, val box: OcrBox)

sealed interface OcrOutcome {
    class Recognized(val text: EnvelopeOcrText) : OcrOutcome
    data object NoText : OcrOutcome
    class Failed(val reason: OcrFailure) : OcrOutcome
}

enum class OcrFailure { Unsupported, Timeout, EngineError }

/** 한 사진의 OCR 결과(메모리 전용). 확인 화면을 떠나면 [clear]로 참조를 끊는다. */
class EnvelopeOcrText(rows: List<RecognizedRow>) {
    private var rows: List<RecognizedRow>? = rows.toList()

    val isCleared: Boolean get() = rows == null

    /** T4 §2.1 줄 순서 규칙([orderReadingRows]). 파서(T3) 입력. clear 후에는 빈 목록. */
    fun readingRows(): List<String> = rows?.let(::orderReadingRows) ?: emptyList()

    /** 내부 리스트 참조를 끊는다. 멱등. Kotlin String의 물리적 0 채우기는 보장하지 않는다(T4 §4.1). */
    fun clear() {
        rows = null
    }
}

interface EnvelopeTextRecognizer {
    suspend fun recognize(photo: EnvelopePhoto): OcrOutcome
}

/** 사진을 들고 있는 동안 OS가 화면을 저장하지 못하게 한다(앱 전환 스냅샷·최근 앱 미리보기). 짝을 이루고 멱등. */
interface PhotoPrivacyShield {
    fun engage()
    fun disengage()
}

class EnvelopePlatform(val source: EnvelopePhotoSource, val recognizer: EnvelopeTextRecognizer, val shield: PhotoPrivacyShield)
