package carefull.envelope.capture

import android.graphics.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream

/** AC-06(썸네일 공급)·회전 정규화(T4 §2.1, §7). 합성 비트맵을 메모리에서 만들고 파일을 쓰지 않는다. */
class AndroidImageNormalizerTest {
    private fun jpeg(bitmap: Bitmap) = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()

    @Test
    fun exifRotatedJpegIsNormalizedUpright() {
        val upright = drawEnvelope(width = 1200, height = 900)
        for (exif in listOf(1, 3, 6, 8)) {
            val photo = AndroidImageNormalizer.fromEncoded(encodeJpegWithExif(upright, exif))
            assertNotNull("exif $exif", photo)
            photo!!
            assertEquals("exif $exif width", 1200, photo.width)
            assertEquals("exif $exif height", 900, photo.height)
            photo.release()
        }
    }

    @Test
    fun largeImagesAreScaledToTheLongSideLimitAndPreviewTo1280() {
        val photo = AndroidImageNormalizer.fromEncoded(jpeg(drawEnvelope(width = 4000, height = 1000, textSize = 120f)))!!
        assertEquals(EnvelopePhoto.NORMALIZED_MAX_PIXELS, photo.width)
        assertEquals(750, photo.height)
        assertEquals(EnvelopePhoto.PREVIEW_MAX_PIXELS, photo.preview.width)
        assertEquals(320, photo.preview.height)
        photo.release()
    }

    @Test
    fun smallImagesAreNotUpscaled() {
        val photo = AndroidImageNormalizer.fromEncoded(jpeg(drawEnvelope(width = 800, height = 600, textSize = 40f)))!!
        assertEquals(800, photo.width)
        assertEquals(600, photo.height)
        assertEquals(800, photo.preview.width)
        photo.release()
    }

    @Test
    fun cameraBitmapIsRotatedByItsRotationDegreesAndWiped() {
        val sensor = rotate(drawEnvelope(width = 1200, height = 900), -90f) // 세로로 든 휴대폰: 센서 픽셀은 옆으로 누워 있다
        val photo = AndroidImageNormalizer.fromCamera(sensor, 90)!!
        assertEquals(1200, photo.width)
        assertEquals(900, photo.height)
        assertTrue("camera source bitmap is recycled", sensor.isRecycled)
        photo.release()
    }

    @Test
    fun sampleSizeKeepsAtLeastTheNormalizedLongSide() {
        assertEquals(1, AndroidImageNormalizer.sampleSize(3000))
        assertEquals(1, AndroidImageNormalizer.sampleSize(5999))
        assertEquals(2, AndroidImageNormalizer.sampleSize(6000))
        assertEquals(4, AndroidImageNormalizer.sampleSize(12000))
    }

    @Test
    fun undecodableBytesGiveNull() {
        assertNull(AndroidImageNormalizer.fromEncoded("not an image".encodeToByteArray()))
        assertNull(AndroidImageNormalizer.fromEncoded(ByteArray(0)))
    }

    @Test
    fun releaseRecyclesAndRefusesPreview() {
        val photo = AndroidImageNormalizer.fromEncoded(jpeg(drawEnvelope()))!!
        photo.release()
        photo.release()
        assertTrue(photo.isReleased)
        try {
            photo.preview
            fail("preview after release")
        } catch (expected: IllegalStateException) {
        }
        assertNull(photo.beginUse())
    }

    @Test
    fun releaseDuringUseWaitsForTheLastUser() {
        val photo = AndroidImageNormalizer.fromEncoded(jpeg(drawEnvelope()))!!
        val inUse = photo.beginUse()!!
        photo.release()
        assertTrue(photo.isReleased)
        assertTrue("bitmap must stay valid while OCR uses it", !inUse.isRecycled)
        photo.endUse()
        assertTrue(inUse.isRecycled)
    }
}
