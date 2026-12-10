package carefull.envelope.capture

import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CompletableDeferred

/**
 * 합성 사진·인식 결과만 쓰는 가짜 플랫폼(이미지 fixture 파일 없음). T5 ViewModel 시험도 이 가짜를 쓴다.
 * 각 호출 결과는 큐로 정하고, [captureGate]/[recognizeGate]를 주면 그 시점까지 호출이 멈춘다(동시 탭·이탈 시험용).
 */
class FakeEnvelopePhoto(val label: String) : EnvelopePhoto {
    var releaseCount = 0
        private set
    override val isReleased: Boolean get() = releaseCount > 0
    override val preview: ImageBitmap
        get() {
            check(!isReleased) { "photo released" }
            error("FakeEnvelopePhoto has no pixels") // 이 시험들은 미리보기를 그리지 않는다
        }

    override fun release() {
        releaseCount++
    }
}

class FakeEnvelopePhotoSource : EnvelopePhotoSource {
    var access: CameraAccess = CameraAccess.Granted
    val captureResults = ArrayDeque<CaptureOutcome>()
    val pickResults = ArrayDeque<CaptureOutcome>()
    var captureGate: CompletableDeferred<Unit>? = null
    var captureCalls = 0
        private set
    var pickCalls = 0
        private set
    var settingsOpened = 0
        private set

    override suspend fun cameraAccess(): CameraAccess = access
    override suspend fun requestCameraAccess(): CameraAccess = access
    override suspend fun capture(): CaptureOutcome {
        captureCalls++
        captureGate?.await()
        return captureResults.removeFirst()
    }

    override suspend fun pickFromGallery(): CaptureOutcome {
        pickCalls++
        return pickResults.removeFirst()
    }

    override fun openAppSettings() {
        settingsOpened++
    }
}

class FakeTextRecognizer : EnvelopeTextRecognizer {
    val results = ArrayDeque<OcrOutcome>()
    var gate: CompletableDeferred<Unit>? = null
    val seen = mutableListOf<EnvelopePhoto>()

    override suspend fun recognize(photo: EnvelopePhoto): OcrOutcome {
        seen += photo
        gate?.await()
        return results.removeFirst()
    }
}

class FakePrivacyShield : PhotoPrivacyShield {
    var engaged = false
        private set
    var engageCount = 0
        private set
    var disengageCount = 0
        private set

    override fun engage() {
        if (!engaged) engageCount++
        engaged = true
    }

    override fun disengage() {
        if (engaged) disengageCount++
        engaged = false
    }
}

class FakeEnvelopePlatform(
    val fakeSource: FakeEnvelopePhotoSource = FakeEnvelopePhotoSource(),
    val fakeRecognizer: FakeTextRecognizer = FakeTextRecognizer(),
    val fakeShield: FakePrivacyShield = FakePrivacyShield(),
) {
    val platform = EnvelopePlatform(fakeSource, fakeRecognizer, fakeShield)
}

/** 센티널 규칙(T4 §7): 약품명 자리 고유 토큰과 일정·표시 전용 값. */
const val SENTINEL_DRUG = "케어풀센티넬QX7"

fun sentinelRows(): List<RecognizedRow> = listOf(
    RecognizedRow(SENTINEL_DRUG, OcrBox(0.1f, 0.10f, 0.6f, 0.14f)),
    RecognizedRow("1일 3회 3일분", OcrBox(0.1f, 0.30f, 0.5f, 0.34f)),
    RecognizedRow("식후 30분", OcrBox(0.1f, 0.40f, 0.4f, 0.44f)),
    RecognizedRow("1회 5ml 냉장보관", OcrBox(0.1f, 0.50f, 0.5f, 0.54f)),
)
