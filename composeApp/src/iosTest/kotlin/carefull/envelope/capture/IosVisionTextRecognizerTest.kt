@file:OptIn(ExperimentalForeignApi::class)

package carefull.envelope.capture

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.runBlocking
import platform.UIKit.UIImageJPEGRepresentation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * AC-23(기기 내 인식, Simulator 부분)·회전 정규화 뒤 같은 행(T4 §7). Apple Vision ko-KR을 Kotlin/Native 시험 실행
 * 파일 안에서 실제로 돌린다(T4-0 probe ④). 합성 약봉투 글자만 쓴다. 비행기 모드 최종 증거는 실기기(NOT_RUN 목록).
 */
class IosVisionTextRecognizerTest {
    private val recognizer = IosVisionTextRecognizer()

    private fun recognizeRows(photo: EnvelopePhoto): List<String> = runBlocking {
        val outcome = recognizer.recognize(photo)
        assertIs<OcrOutcome.Recognized>(outcome, "outcome was $outcome")
        outcome.text.readingRows().also { println("envelope.ocr.rows=${it.size} ${it.joinToString(" | ")}") }
    }

    private fun assertSentinelSchedule(rows: List<String>) {
        val compact = rows.map { it.replace(" ", "") }
        assertTrue(compact.any { "1일3회" in it && "3일분" in it }, "rows: $rows")
        assertTrue(compact.any { "식후30분" in it }, "rows: $rows")
        assertTrue(compact.any { "QX7" in it }, "rows: $rows")
        // 위→아래 순서
        val dose = compact.indexOfFirst { "1일3회" in it }
        val timing = compact.indexOfFirst { "식후30분" in it }
        assertTrue(dose in 0 until timing, "rows: $rows")
    }

    @Test
    fun koreanIsSupported() {
        val request = platform.Vision.VNRecognizeTextRequest()
        request.revision = platform.Vision.VNRecognizeTextRequestRevision3
        request.recognitionLevel = platform.Vision.VNRequestTextRecognitionLevelAccurate
        val langs = request.supportedRecognitionLanguagesAndReturnError(null).orEmpty()
        println("vision.revision3.languages=${langs.joinToString(",")}")
        assertTrue(IosVisionTextRecognizer.KOREAN in langs)
    }

    @Test
    fun recognizesTheSyntheticEnvelopeRowsInReadingOrder() {
        val photo = assertNotNull(IosImageNormalizer.fromEncoded(UIImageJPEGRepresentation(drawEnvelope(), 0.9)!!))
        assertSentinelSchedule(recognizeRows(photo))
        photo.release()
    }

    @Test
    fun rotatedExifPhotosGiveTheSameRows() {
        val upright = drawEnvelope()
        for (exif in listOf(3, 6, 8)) {
            val photo = assertNotNull(IosImageNormalizer.fromEncoded(encodeJpegWithExif(upright, exif)))
            assertSentinelSchedule(recognizeRows(photo))
            photo.release()
        }
    }

    @Test
    fun blankImageGivesNoText(): Unit = runBlocking {
        val photo = assertNotNull(IosImageNormalizer.fromEncoded(UIImageJPEGRepresentation(drawEnvelope(lines = emptyList()), 0.9)!!))
        assertEquals<OcrOutcome>(OcrOutcome.NoText, recognizer.recognize(photo))
        photo.release()
    }

    @Test
    fun releasedOrForeignPhotoIsAnEngineErrorNotACrash(): Unit = runBlocking {
        val photo = assertNotNull(IosImageNormalizer.fromEncoded(UIImageJPEGRepresentation(drawEnvelope(), 0.9)!!))
        photo.release()
        assertIs<OcrOutcome.Failed>(recognizer.recognize(photo))
        assertIs<OcrOutcome.Failed>(recognizer.recognize(FakeEnvelopePhoto("not ios")))
    }
}
