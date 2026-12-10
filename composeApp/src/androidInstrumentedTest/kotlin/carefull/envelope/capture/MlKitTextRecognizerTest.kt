package carefull.envelope.capture

import android.graphics.Bitmap
import android.util.Log
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * AC-23(기기 내 인식, 에뮬레이터)·회전 정규화 뒤 같은 행(T4 §7). 번들 ML Kit 한국어 모델을 앱 프로세스에서 실제로 돌린다.
 * 비행기 모드 실행은 `adb shell cmd connectivity airplane-mode enable` 뒤 같은 시험으로 한다(T4 report).
 */
class MlKitTextRecognizerTest {
    private val recognizer = MlKitTextRecognizer()

    private fun jpeg(bitmap: Bitmap) = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()

    private fun recognizeRows(photo: EnvelopePhoto): List<String> = runBlocking {
        val outcome = recognizer.recognize(photo)
        assertTrue("outcome was $outcome", outcome is OcrOutcome.Recognized)
        (outcome as OcrOutcome.Recognized).text.readingRows().also { Log.i("CarefullEnvelopeTest", "envelope.ocr.rows=${it.size}") }
    }

    private fun assertSentinelSchedule(rows: List<String>) {
        val compact = rows.map { it.replace(" ", "") }
        assertTrue("rows: $rows", compact.any { "1일3회" in it && "3일분" in it })
        assertTrue("rows: $rows", compact.any { "식후30분" in it })
        assertTrue("rows: $rows", compact.any { "QX7" in it })
        val dose = compact.indexOfFirst { "1일3회" in it }
        val timing = compact.indexOfFirst { "식후30분" in it }
        assertTrue("rows: $rows", dose in 0 until timing)
    }

    @Test
    fun recognizesTheSyntheticEnvelopeRowsInReadingOrder() {
        val photo = AndroidImageNormalizer.fromEncoded(jpeg(drawEnvelope()))!!
        assertSentinelSchedule(recognizeRows(photo))
        photo.release()
    }

    @Test
    fun rotatedExifPhotosGiveTheSameRows() {
        val upright = drawEnvelope()
        for (exif in listOf(3, 6, 8)) {
            val photo = AndroidImageNormalizer.fromEncoded(encodeJpegWithExif(upright, exif))!!
            assertSentinelSchedule(recognizeRows(photo))
            photo.release()
        }
    }

    @Test
    fun blankImageGivesNoText() = runBlocking {
        val photo = AndroidImageNormalizer.fromEncoded(jpeg(drawEnvelope(lines = emptyList())))!!
        assertEquals(OcrOutcome.NoText, recognizer.recognize(photo))
        photo.release()
    }

    @Test
    fun releasedOrForeignPhotoIsAnEngineError() = runBlocking {
        val photo = AndroidImageNormalizer.fromEncoded(jpeg(drawEnvelope()))!!
        photo.release()
        assertTrue(recognizer.recognize(photo) is OcrOutcome.Failed)
        assertTrue(recognizer.recognize(FakeEnvelopePhoto("not android")) is OcrOutcome.Failed)
    }

    @Test
    fun photoReleasedDuringRecognitionIsWipedOnlyAfterTheTaskEnds() = runBlocking {
        val photo = AndroidImageNormalizer.fromEncoded(jpeg(drawEnvelope()))!!
        val session = EnvelopePhotoSession(EnvelopePlatform(StaticSource(photo), recognizer, NoShield))
        session.pick()
        val pending = async(start = CoroutineStart.UNDISPATCHED) { session.recognize() }
        session.release() // 인식 중 화면을 떠남: 크래시 없이 결과가 버려져야 한다
        assertTrue(pending.await() is OcrOutcome.Failed)
        assertTrue(photo.isReleased)
    }

    private class StaticSource(private val photo: EnvelopePhoto) : EnvelopePhotoSource {
        override suspend fun cameraAccess() = CameraAccess.Unavailable
        override suspend fun requestCameraAccess() = CameraAccess.Unavailable
        override suspend fun capture(): CaptureOutcome = CaptureOutcome.CameraUnavailable
        override suspend fun pickFromGallery(): CaptureOutcome = CaptureOutcome.Photo(photo)
        override fun openAppSettings() = Unit
    }

    private object NoShield : PhotoPrivacyShield {
        override fun engage() = Unit
        override fun disengage() = Unit
    }
}
