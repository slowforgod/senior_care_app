@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package carefull.envelope.capture

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.create
import platform.Foundation.NSData
import platform.UIKit.UIImageJPEGRepresentation
import platform.UIKit.UIImageOrientation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** AC-06(썸네일 공급)·회전 정규화(T4 §2.1, §7). 합성 이미지를 메모리에서 만들고 파일을 쓰지 않는다. */
class IosImageNormalizerTest {
    @Test
    fun exifRotatedJpegIsNormalizedUpright() {
        val upright = drawEnvelope(width = 1200.0, height = 900.0)
        for (exif in listOf(1, 3, 6, 8)) {
            val photo = assertNotNull(IosImageNormalizer.fromEncoded(encodeJpegWithExif(upright, exif)), "exif $exif")
            assertEquals(1200, photo.pixelWidth, "exif $exif width")
            assertEquals(900, photo.pixelHeight, "exif $exif height")
            assertEquals(UIImageOrientation.UIImageOrientationUp, photo.uprightImage.imageOrientation)
            photo.release()
        }
    }

    @Test
    fun largeImagesAreScaledToTheLongSideLimitAndPreviewTo1280() {
        val big = drawEnvelope(width = 4000.0, height = 1000.0, fontSize = 120.0)
        val photo = assertNotNull(IosImageNormalizer.fromEncoded(UIImageJPEGRepresentation(big, 0.9)!!))
        assertEquals(EnvelopePhoto.NORMALIZED_MAX_PIXELS, photo.pixelWidth)
        assertEquals(750, photo.pixelHeight)
        assertEquals(EnvelopePhoto.PREVIEW_MAX_PIXELS, photo.preview.width)
        assertEquals(320, photo.preview.height)
    }

    @Test
    fun smallImagesAreNotUpscaled() {
        val small = drawEnvelope(width = 800.0, height = 600.0, fontSize = 40.0)
        val photo = assertNotNull(IosImageNormalizer.fromEncoded(UIImageJPEGRepresentation(small, 0.9)!!))
        assertEquals(800, photo.pixelWidth)
        assertEquals(600, photo.pixelHeight)
        assertEquals(800, photo.preview.width)
    }

    @Test
    fun cameraImageOrientationIsAppliedByRedrawing() {
        val upright = drawEnvelope(width = 1200.0, height = 900.0)
        // 카메라 UIImage는 센서 방향 픽셀 + imageOrientation(.right = 세로로 든 iPhone)으로 온다
        val sensor = rotated(upright, UIImageOrientation.UIImageOrientationLeft)
        val fromCamera = platform.UIKit.UIImage.imageWithCGImage(sensor.CGImage, 1.0, UIImageOrientation.UIImageOrientationRight)
        val photo = assertNotNull(IosImageNormalizer.fromCamera(fromCamera))
        assertEquals(1200, photo.pixelWidth)
        assertEquals(900, photo.pixelHeight)
    }

    @Test
    fun undecodableBytesGiveNull() {
        val junk = "not an image".encodeToByteArray()
        val data = junk.usePinned { NSData.create(bytes = it.addressOf(0), length = junk.size.toULong()) }
        assertNull(IosImageNormalizer.fromEncoded(data))
        assertNull(IosImageNormalizer.fromEncoded(NSData()))
    }

    @Test
    fun releasedPhotoRefusesPreviewAndImage() {
        val photo = assertNotNull(IosImageNormalizer.fromEncoded(UIImageJPEGRepresentation(drawEnvelope(), 0.9)!!))
        photo.release()
        photo.release()
        assertTrue(photo.isReleased)
        assertFailsWith<IllegalStateException> { photo.preview }
        assertFailsWith<IllegalStateException> { photo.uprightImage }
    }
}
