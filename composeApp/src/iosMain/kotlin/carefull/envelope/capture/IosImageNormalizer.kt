@file:OptIn(ExperimentalForeignApi::class)

package carefull.envelope.capture

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.cinterop.CValue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.ptr
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.kCFBooleanFalse
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.CoreGraphics.CGImageGetHeight
import platform.CoreGraphics.CGImageGetWidth
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSize
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSNumber
import platform.ImageIO.CGImageSourceCreateThumbnailAtIndex
import platform.ImageIO.CGImageSourceCreateWithData
import platform.ImageIO.kCGImageSourceCreateThumbnailFromImageAlways
import platform.ImageIO.kCGImageSourceCreateThumbnailWithTransform
import platform.ImageIO.kCGImageSourceShouldCache
import platform.ImageIO.kCGImageSourceShouldCacheImmediately
import platform.ImageIO.kCGImageSourceThumbnailMaxPixelSize
import platform.UIKit.UIGraphicsImageRenderer
import platform.UIKit.UIGraphicsImageRendererFormat
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.posix.memcpy
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * T4 §2.1 사진 정규화(iOS). 모든 결과는 똑바로 세운(`.up`) 픽셀, 긴 변 ≤ [EnvelopePhoto.NORMALIZED_MAX_PIXELS](업스케일
 * 없음), 미리보기는 긴 변 ≤ [EnvelopePhoto.PREVIEW_MAX_PIXELS]. 전부 메모리에서 처리하며 파일을 만들지 않는다.
 * 전처리(그레이스케일·이진화·재시도)는 하지 않는다.
 */
object IosImageNormalizer {
    /** 갤러리 바이트(JPEG/HEIC/PNG, EXIF 방향 포함) → 정규화 사진. 디코드할 수 없으면 null. */
    fun fromEncoded(data: NSData): IosEnvelopePhoto? {
        @Suppress("UNCHECKED_CAST")
        val cfData = CFBridgingRetain(data) as CFDataRef?
        val source = CGImageSourceCreateWithData(cfData, null)
        cfData?.let { CFRelease(it) }
        if (source == null) return null
        val options = CFDictionaryCreateMutable(null, 5, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
        val maxSize = CFBridgingRetain(NSNumber(int = EnvelopePhoto.NORMALIZED_MAX_PIXELS))
        try {
            CFDictionaryAddValue(options, kCGImageSourceCreateThumbnailFromImageAlways, kCFBooleanTrue)
            CFDictionaryAddValue(options, kCGImageSourceCreateThumbnailWithTransform, kCFBooleanTrue) // EXIF 방향 반영
            CFDictionaryAddValue(options, kCGImageSourceThumbnailMaxPixelSize, maxSize)
            CFDictionaryAddValue(options, kCGImageSourceShouldCache, kCFBooleanFalse)
            CFDictionaryAddValue(options, kCGImageSourceShouldCacheImmediately, kCFBooleanFalse)
            val cg = CGImageSourceCreateThumbnailAtIndex(source, 0u, options) ?: return null
            try {
                if (CGImageGetWidth(cg) == 0uL || CGImageGetHeight(cg) == 0uL) return null
                return fromUprightImage(UIImage.imageWithCGImage(cg))
            } finally {
                CGImageRelease(cg)
            }
        } finally {
            maxSize?.let { CFRelease(it) }
            options?.let { CFRelease(it) }
            CFRelease(source)
        }
    }

    /** 카메라 `UIImage`(imageOrientation 포함) → 정규화 사진. 방향은 다시 그리면서 반영된다. */
    fun fromCamera(image: UIImage): IosEnvelopePhoto? {
        val (w, h) = image.size.useContents { width to height }
        if (w <= 0.0 || h <= 0.0) return null
        // UIImage.size는 point 단위다. 픽셀 = point × scale.
        val upright = redraw(image, w * image.scale, h * image.scale, EnvelopePhoto.NORMALIZED_MAX_PIXELS) ?: return null
        return fromUprightImage(upright)
    }

    private fun fromUprightImage(upright: UIImage): IosEnvelopePhoto? {
        // 썸네일 결과도 다시 그려 방향 표시를 `.up`으로 확정한다(긴 변이 이미 상한 이하면 크기는 그대로).
        val (w, h) = upright.size.useContents { width * upright.scale to height * upright.scale }
        val normalized = if (upright.imageOrientation == platform.UIKit.UIImageOrientation.UIImageOrientationUp && upright.scale == 1.0 &&
            max(w, h) <= EnvelopePhoto.NORMALIZED_MAX_PIXELS
        ) upright else redraw(upright, w, h, EnvelopePhoto.NORMALIZED_MAX_PIXELS) ?: return null
        val preview = previewBitmap(normalized) ?: return null
        return IosEnvelopePhoto(normalized, preview)
    }

    /** 긴 변을 [maxPixels] 이하로(업스케일 없음) scale 1의 `.up` 이미지로 다시 그린다. */
    internal fun redraw(image: UIImage, pixelWidth: Double, pixelHeight: Double, maxPixels: Int): UIImage? {
        val target = fit(pixelWidth, pixelHeight, maxPixels)
        val format = UIGraphicsImageRendererFormat.preferredFormat().apply {
            scale = 1.0
            opaque = true
        }
        val renderer = UIGraphicsImageRenderer(size = target.size(), format = format)
        return renderer.imageWithActions { _ ->
            target.size().useContents { image.drawInRect(CGRectMake(0.0, 0.0, width, height)) }
        }
    }

    private class Size(val width: Double, val height: Double) {
        fun size(): CValue<CGSize> = CGSizeMake(width, height)
    }

    private fun fit(w: Double, h: Double, maxPixels: Int): Size {
        val longSide = max(w, h)
        val ratio = if (longSide > maxPixels) maxPixels / longSide else 1.0
        return Size(max(1.0, (w * ratio).roundToInt().toDouble()), max(1.0, (h * ratio).roundToInt().toDouble()))
    }

    /** 긴 변 1280px 미리보기: 메모리 내 JPEG → Skia 디코드. 쓰고 난 바이트 배열은 0으로 지운다. */
    private fun previewBitmap(normalized: UIImage): ImageBitmap? {
        val (w, h) = normalized.size.useContents { width * normalized.scale to height * normalized.scale }
        val small = redraw(normalized, w, h, EnvelopePhoto.PREVIEW_MAX_PIXELS) ?: return null
        val jpeg = UIImageJPEGRepresentation(small, 0.85) ?: return null
        val length = jpeg.length.toInt()
        if (length == 0) return null
        val bytes = ByteArray(length)
        bytes.usePinned { memcpy(it.addressOf(0), jpeg.bytes, jpeg.length) }
        return try {
            org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()
        } catch (e: Exception) {
            null
        } finally {
            bytes.fill(0)
        }
    }
}

/** 정규화된 사진(메모리). [image]는 OCR이, [preview]는 확인 화면이 쓴다. */
class IosEnvelopePhoto internal constructor(image: UIImage, preview: ImageBitmap) : EnvelopePhoto {
    private var image: UIImage? = image
    private var bitmap: ImageBitmap? = preview

    override val preview: ImageBitmap get() = checkNotNull(bitmap) { "envelope photo released" }
    override val isReleased: Boolean get() = image == null

    /** OCR용 정규화 이미지. release 후에는 IllegalStateException. */
    internal val uprightImage: UIImage get() = checkNotNull(image) { "envelope photo released" }

    internal val pixelWidth: Int get() = uprightImage.size.useContents { (width * uprightImage.scale).roundToInt() }
    internal val pixelHeight: Int get() = uprightImage.size.useContents { (height * uprightImage.scale).roundToInt() }

    /** 참조를 끊는다(이미지 버퍼의 물리적 0 채우기는 주장하지 않는다, T4 §4.1). 멱등. */
    override fun release() {
        image = null
        bitmap = null
    }
}
