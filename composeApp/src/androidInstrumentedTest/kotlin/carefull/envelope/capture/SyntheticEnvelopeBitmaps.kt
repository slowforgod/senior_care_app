package carefull.envelope.capture

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** 센티널 규칙(T4 §7)의 합성 약봉투 글자. 비트맵은 시험 안에서 메모리로만 그린다(파일 fixture·실제 환자명 없음). */
val SENTINEL_LINES = listOf("케어풀센티넬QX7", "1일 3회 3일분", "식후 30분", "1회 5ml 냉장보관")

fun drawEnvelope(lines: List<String> = SENTINEL_LINES, width: Int = 1200, height: Int = 900, textSize: Float = 64f): Bitmap {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(Color.WHITE)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; this.textSize = textSize }
    lines.forEachIndexed { i, s -> canvas.drawText(s, 60f, 60f + textSize + i * textSize * 1.8f, paint) }
    return bitmap
}

fun rotate(bitmap: Bitmap, degrees: Float): Bitmap =
    Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)

/**
 * [upright]를 EXIF 방향 [exif](3=180°, 6=시계 90°로 세워 보기, 8=반시계 90°)로 저장한 JPEG처럼 만든다: 픽셀은 반대로 돌려
 * 저장하고 태그를 붙인다(메모리 안에서만; ExifInterface의 스트림 저장은 파일이 필요해 JPEG APP1을 직접 끼운다).
 */
fun encodeJpegWithExif(upright: Bitmap, exif: Int): ByteArray {
    val stored = when (exif) {
        1 -> upright
        3 -> rotate(upright, 180f)
        6 -> rotate(upright, -90f)
        8 -> rotate(upright, 90f)
        else -> error("unsupported exif $exif")
    }
    val jpeg = ByteArrayOutputStream().also { stored.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    val tagged = insertOrientation(jpeg, exif)
    check(ExifInterface(ByteArrayInputStream(tagged)).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) == exif)
    return tagged
}

/** SOI 바로 뒤에 Orientation 하나만 담은 APP1(Exif, big-endian TIFF) 세그먼트를 끼운다. */
private fun insertOrientation(jpeg: ByteArray, orientation: Int): ByteArray {
    val tiff = byteArrayOf(
        'M'.code.toByte(), 'M'.code.toByte(), 0, 42, 0, 0, 0, 8, // header, IFD0 at 8
        0, 1, // one entry
        0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, orientation.toByte(), 0, 0, // Orientation SHORT 1
        0, 0, 0, 0, // next IFD
    )
    val payload = "Exif".encodeToByteArray() + byteArrayOf(0, 0) + tiff
    val len = payload.size + 2
    val app1 = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (len shr 8).toByte(), (len and 0xFF).toByte()) + payload
    return jpeg.copyOfRange(0, 2) + app1 + jpeg.copyOfRange(2, jpeg.size)
}
