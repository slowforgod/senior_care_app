package carefull.envelope.capture

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * T4 §2.1 사진 정규화(Android). 결과는 똑바로 세운 ARGB_8888 픽셀, 긴 변 ≤ [EnvelopePhoto.NORMALIZED_MAX_PIXELS](업스케일
 * 없음), 미리보기 긴 변 ≤ [EnvelopePhoto.PREVIEW_MAX_PIXELS]. 전부 메모리에서 처리하며 파일·`cacheDir`를 쓰지 않는다.
 * `ImageDecoder`(API 28+)는 minSdk 26이라 쓰지 않는다. 전처리(그레이스케일·이진화·재시도)는 하지 않는다.
 */
object AndroidImageNormalizer {
    /** CameraX `ImageProxy.toBitmap()` 결과와 `rotationDegrees` → 정규화 사진. [source]는 여기서 지우고 recycle한다. */
    fun fromCamera(source: Bitmap, rotationDegrees: Int): AndroidEnvelopePhoto? = try {
        val matrix = Matrix().apply { if (rotationDegrees % 360 != 0) postRotate(rotationDegrees.toFloat()) }
        build(source, matrix)
    } catch (e: OutOfMemoryError) {
        null
    } finally {
        wipe(source)
    }

    /**
     * 갤러리 바이트(JPEG/PNG/HEIC 등, EXIF 방향 포함) → 정규화 사진. 디코드할 수 없으면 null. [bytes]는 호출자가 다 쓴 뒤
     * 0으로 지운다(여기서는 읽기만 한다).
     */
    fun fromEncoded(bytes: ByteArray): AndroidEnvelopePhoto? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            null
        } else {
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize(max(bounds.outWidth, bounds.outHeight))
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inMutable = true // 다 쓴 뒤 eraseColor로 지울 수 있게
            }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            if (decoded == null) {
                null
            } else {
                try {
                    build(decoded, exifMatrix(bytes))
                } finally {
                    wipe(decoded)
                }
            }
        }
    } catch (e: OutOfMemoryError) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }

    /** 2의 거듭제곱 중, 줄인 뒤에도 긴 변이 정규화 상한 이상으로 남는 가장 큰 값(최종 크기 맞춤은 행렬이 한다). */
    internal fun sampleSize(longSide: Int): Int {
        var sample = 1
        while (longSide / (sample * 2) >= EnvelopePhoto.NORMALIZED_MAX_PIXELS) sample *= 2
        return sample
    }

    private fun exifMatrix(bytes: ByteArray): Matrix {
        val m = Matrix()
        val orientation = try {
            ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (e: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
        }
        return m
    }

    /** [source]에 방향 행렬과 축소를 적용해 새 비트맵을 만든다. [source]는 건드리지 않는다(호출자가 지운다). */
    private fun build(source: Bitmap, orientation: Matrix): AndroidEnvelopePhoto? {
        val rotatedSwap = run {
            val pts = floatArrayOf(source.width.toFloat(), source.height.toFloat())
            orientation.mapVectors(pts)
            kotlin.math.abs(pts[0]).roundToInt() to kotlin.math.abs(pts[1]).roundToInt()
        }
        val (w, h) = rotatedSwap
        val scale = fitScale(w, h, EnvelopePhoto.NORMALIZED_MAX_PIXELS)
        val matrix = Matrix(orientation).apply { if (scale < 1f) postScale(scale, scale) }
        val upright = copyArgb(Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true), source)
        val previewScale = fitScale(upright.width, upright.height, EnvelopePhoto.PREVIEW_MAX_PIXELS)
        val preview = if (previewScale < 1f) {
            Bitmap.createScaledBitmap(
                upright,
                max(1, (upright.width * previewScale).roundToInt()),
                max(1, (upright.height * previewScale).roundToInt()),
                true,
            )
        } else {
            upright.copy(Bitmap.Config.ARGB_8888, true)
        }
        return AndroidEnvelopePhoto(upright, preview)
    }

    /** `createBitmap`은 변환이 없으면 [source] 자체를 돌려준다: 그때는 복사본을 만들어 [source]를 지울 수 있게 한다. */
    private fun copyArgb(result: Bitmap, source: Bitmap): Bitmap =
        if (result === source || result.config != Bitmap.Config.ARGB_8888) {
            result.copy(Bitmap.Config.ARGB_8888, true).also { if (result !== source) wipe(result) }
        } else {
            result
        }

    private fun fitScale(w: Int, h: Int, maxPixels: Int): Float {
        val longSide = max(w, h)
        return if (longSide > maxPixels) maxPixels.toFloat() / longSide else 1f
    }

    /** 우리가 소유한 비트맵을 0으로 지우고 놓는다(T4 §4.1). */
    internal fun wipe(bitmap: Bitmap) {
        if (bitmap.isRecycled) return
        if (bitmap.isMutable) bitmap.eraseColor(0)
        bitmap.recycle()
    }
}

/**
 * 정규화된 사진(메모리). [bitmap]은 OCR이, [preview]는 확인 화면이 쓴다. ML Kit 작업은 취소할 수 없으므로 인식 중
 * [release]되면 해제를 기록만 하고, 마지막 사용([endUse])이 끝난 뒤에 지운다(사용 중 recycle로 인한 크래시 방지).
 *
 * T5 주의: release 뒤 미리보기 비트맵은 recycle된다. 그 뒤 프레임에서 그리지 않도록 썸네일 상태를 같은 이벤트에서
 * null로 바꾸고, 사진에 퇴장 애니메이션을 걸지 않는다.
 */
class AndroidEnvelopePhoto internal constructor(bitmap: Bitmap, previewBitmap: Bitmap) : EnvelopePhoto {
    private val lock = Any()
    private var bitmap: Bitmap? = bitmap
    private var previewBitmap: Bitmap? = previewBitmap
    private var image: ImageBitmap? = previewBitmap.asImageBitmap()
    private var users = 0
    private var released = false

    override val preview: ImageBitmap get() = synchronized(lock) { checkNotNull(image.takeUnless { released }) { "envelope photo released" } }
    override val isReleased: Boolean get() = synchronized(lock) { released }

    val width: Int get() = synchronized(lock) { checkNotNull(bitmap).width }
    val height: Int get() = synchronized(lock) { checkNotNull(bitmap).height }

    /** OCR이 쓰는 동안 붙든다. 이미 해제됐으면 null. 반드시 [endUse]로 짝을 맞춘다. */
    internal fun beginUse(): Bitmap? = synchronized(lock) {
        if (released) null else bitmap?.also { users++ }
    }

    internal fun endUse() {
        synchronized(lock) {
            users--
            if (!(released && users == 0)) return
        }
        wipeAll()
    }

    override fun release() {
        synchronized(lock) {
            if (released) return
            released = true
            image = null
            if (users > 0) return
        }
        wipeAll()
    }

    private fun wipeAll() {
        val (b, p) = synchronized(lock) {
            val pair = bitmap to previewBitmap
            bitmap = null
            previewBitmap = null
            pair
        }
        b?.let(AndroidImageNormalizer::wipe)
        p?.let(AndroidImageNormalizer::wipe)
    }
}
