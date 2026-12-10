package carefull.envelope.capture

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint

/**
 * UI 시험용 가짜 촬영·인식(카메라 없이 약봉투 흐름 전체를 돌린다). 디버그 호스트만 만든다: iOS는 `Platform.isDebugBinary`일 때
 * `-CAREFULL_TEST_ENVELOPE <scenario>`로, Android는 debug 변형의 intent extra `carefull.test_envelope`로. Release 호스트는
 * 이 파일의 시나리오 이름을 한 번도 전달하지 않는다(ML Kit·Vision은 쓰지 않고, 사진은 합성 비트맵이며 어느 것도 저장하지 않는다).
 */
object EnvelopeFixturePlatform {
    /** 시나리오 → 인식되는 줄. 줄 형식은 T3 파서 fixture(F01·A13 등)를 따른다. */
    fun rowsFor(scenario: String): List<String>? = when (scenario) {
        "full" -> listOf("가상시럽", "1일 3회 식후 30분 7일분", "1회 5ml", "냉장보관")
        "nominutes" -> listOf("1일 3회 식후 7일분")
        "blank" -> listOf("식후 30분")
        "multi" -> listOf("1일 3회", "아침 저녁 식후 30분", "취침전", "7일분")
        "manual" -> listOf("1일 5회 식후 30분", "3일분")
        "conflict" -> listOf("1. 테스트정10밀리그램", "식후 30분", "2. 예시캡슐", "식후 1시간", "1일 3회 3일분")
        "reject", "denied" -> listOf("카페 ○○", "아메리카노 1", "합계 ₩0")
        else -> null
    }

    /** [scenario]를 모르면 null(호출한 쪽은 실제 플랫폼을 쓴다). `denied`는 카메라만 막힌 기기. */
    fun create(scenario: String): EnvelopePlatform? {
        val lines = rowsFor(scenario) ?: return null
        val denied = scenario == "denied"
        return EnvelopePlatform(FixtureSource(denied), FixtureRecognizer(lines), FixtureShield())
    }

    private class FixturePhoto : EnvelopePhoto {
        private var released = false
        override val isReleased: Boolean get() = released
        private val bitmap: ImageBitmap = ImageBitmap(360, 240).also { b ->
            val canvas = Canvas(b)
            canvas.drawRect(0f, 0f, 360f, 240f, Paint().apply { color = Color(0xFFF2EAD8) })
            val ink = Paint().apply { color = Color(0xFF444444) }
            for (i in 0 until 6) canvas.drawRect(24f, 28f + 34f * i, 24f + 220f - 20f * (i % 3), 40f + 34f * i, ink)
        }
        override val preview: ImageBitmap
            get() { check(!released) { "photo released" }; return bitmap }
        override fun release() { released = true }
    }

    private class FixtureSource(private val denied: Boolean) : EnvelopePhotoSource {
        override suspend fun cameraAccess() = if (denied) CameraAccess.Denied else CameraAccess.Granted
        override suspend fun requestCameraAccess() = cameraAccess()
        override suspend fun capture(): CaptureOutcome = if (denied) CaptureOutcome.CameraDenied else CaptureOutcome.Photo(FixturePhoto())
        override suspend fun pickFromGallery(): CaptureOutcome = CaptureOutcome.Photo(FixturePhoto())
        override fun openAppSettings() = Unit
    }

    private class FixtureRecognizer(private val lines: List<String>) : EnvelopeTextRecognizer {
        override suspend fun recognize(photo: EnvelopePhoto): OcrOutcome =
            OcrOutcome.Recognized(EnvelopeOcrText(lines.mapIndexed { i, t -> RecognizedRow(t, OcrBox(0.1f, 0.1f + 0.08f * i, 0.8f, 0.14f + 0.08f * i)) }))
    }

    private class FixtureShield : PhotoPrivacyShield {
        override fun engage() = Unit
        override fun disengage() = Unit
    }
}
