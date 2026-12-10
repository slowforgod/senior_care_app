package carefull.envelope.capture

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 사진 수명의 단일 소유자(T4 §3.1). 상태는 Empty → Holding(photo) → Recognized(photo, ocrText) → Empty이고, 사진을 들고
 * 있는 동안에만 [PhotoPrivacyShield]가 engage 상태다. 사진은 최대 1장.
 *
 * 호출자(T5 ViewModel)는 확인 화면을 떠날 때·거부 팝업 버튼·뒤로·화면 해제·로그아웃에서 반드시 [release]를 부른다(AC-03,
 * AC-21). 이 세션은 더 이르게 놓는 경우도 처리한다: 새 촬영 전, 인식 결과가 없거나(0줄) 실패했을 때(거부 팝업에는 사진이
 * 쓰이지 않는다), 해제 뒤에 도착한 사진·인식 결과. 메인 스레드에서 쓰는 것을 전제로 한다(Compose ViewModel).
 */
class EnvelopePhotoSession(private val platform: EnvelopePlatform) {
    var photo: EnvelopePhoto? = null
        private set
    var ocrText: EnvelopeOcrText? = null
        private set

    private val busy = Mutex()

    /** [release]마다 늘어난다. 기다리는 동안 값이 바뀌면 그사이 도착한 결과는 버린다. */
    private var generation = 0L

    suspend fun cameraAccess(): CameraAccess = platform.source.cameraAccess()

    suspend fun requestCameraAccess(): CameraAccess = platform.source.requestCameraAccess()

    fun openAppSettings() = platform.source.openAppSettings()

    /** 새 사진을 받기 전에 기존 사진을 놓는다. 카메라·Picker가 떠 있는 동안의 두 번째 탭은 `Failed(Busy)`. */
    suspend fun capture(): CaptureOutcome = acquire { platform.source.capture() }

    suspend fun pick(): CaptureOutcome = acquire { platform.source.pickFromGallery() }

    private suspend fun acquire(open: suspend () -> CaptureOutcome): CaptureOutcome {
        if (!busy.tryLock()) return CaptureOutcome.Failed(CaptureFailure.Busy)
        try {
            release()
            val started = generation
            val outcome = open()
            if (outcome !is CaptureOutcome.Photo) return outcome
            if (generation != started) {
                outcome.photo.release()
                return CaptureOutcome.Cancelled
            }
            photo = outcome.photo
            platform.shield.engage()
            return outcome
        } finally {
            busy.unlock()
        }
    }

    /**
     * 들고 있는 사진을 읽는다. 사진이 없으면 IllegalStateException. 결과가 없거나(0줄)·실패·[RECOGNITION_TIMEOUT_MS] 초과면
     * 사진을 바로 놓는다. 인식 중 [release]되면 결과를 버리고 `Failed(EngineError)`를 돌려준다(호출자는 이미 떠났다).
     */
    suspend fun recognize(): OcrOutcome {
        val held = checkNotNull(photo) { "no photo to recognize" }
        val started = generation
        val outcome = try {
            withTimeoutOrNull(RECOGNITION_TIMEOUT_MS) { platform.recognizer.recognize(held) }
                ?: OcrOutcome.Failed(OcrFailure.Timeout)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            OcrOutcome.Failed(OcrFailure.EngineError) // 예외 메시지(OCR 텍스트가 섞일 수 있음)는 버린다
        }
        if (generation != started || photo !== held) {
            if (outcome is OcrOutcome.Recognized) outcome.text.clear()
            return OcrOutcome.Failed(OcrFailure.EngineError)
        }
        return when {
            outcome is OcrOutcome.Recognized && outcome.text.readingRows().isNotEmpty() -> {
                ocrText = outcome.text
                outcome
            }
            outcome is OcrOutcome.Recognized -> {
                outcome.text.clear()
                release()
                OcrOutcome.NoText
            }
            else -> {
                release()
                outcome
            }
        }
    }

    /** photo.release + ocrText.clear + shield.disengage. 멱등. */
    fun release() {
        generation++
        val held = photo
        val text = ocrText
        photo = null
        ocrText = null
        text?.clear()
        if (held != null) {
            held.release()
            platform.shield.disengage()
        }
    }

    companion object {
        /** 인식 시간 제한(Intel 에뮬레이터 여유, T4 §2.2). */
        const val RECOGNITION_TIMEOUT_MS = 20_000L
    }
}
