package carefull.envelope.capture

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import carefull.platform.AndroidHost
import carefull.platform.AndroidPermissions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.InputStream

/**
 * Android 촬영·첨부(T4 §5.2). 카메라는 앱 안 [EnvelopeCameraActivity](CameraX, 메모리 콜백), 갤러리는 시스템 Photo Picker
 * (`PickVisualMedia(ImageOnly)`, 저장소 권한 없음, Android 10 이하에서는 androidx가 `ACTION_OPEN_DOCUMENT`로 대체). 고른 사진은
 * `content://` 스트림을 메모리로 한 번 읽고(상한 30MB) 바이트를 0으로 지운다. `takePersistableUriPermission`·파일·`MediaStore`
 * 쓰기 없음.
 */
class AndroidEnvelopePhotoSource(private val context: Context) : EnvelopePhotoSource {
    override suspend fun cameraAccess(): CameraAccess {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) return CameraAccess.Unavailable
        val permission = AndroidPermissions.CAMERA
        return when {
            AndroidHost.isGranted(context, permission) -> CameraAccess.Granted
            // 한 번 물었고 시스템이 다시 묻지 않으면("다시 묻지 않음"·두 번 거부) 설정에서만 켤 수 있다
            AndroidPermissions.asked(context, permission) && !AndroidHost.shouldAskAgain(permission) -> CameraAccess.Denied
            else -> CameraAccess.NotDetermined
        }
    }

    override suspend fun requestCameraAccess(): CameraAccess {
        val now = cameraAccess()
        if (now != CameraAccess.NotDetermined) return now
        AndroidPermissions.markAsked(context, AndroidPermissions.CAMERA)
        return if (AndroidHost.request(AndroidPermissions.CAMERA)) CameraAccess.Granted else CameraAccess.Denied
    }

    override suspend fun capture(): CaptureOutcome {
        when (requestCameraAccess()) {
            CameraAccess.Granted -> Unit
            CameraAccess.Unavailable -> return CaptureOutcome.CameraUnavailable
            else -> return CaptureOutcome.CameraDenied
        }
        val host = AndroidHost.activity ?: return CaptureOutcome.Cancelled
        // 기다리는 동안만 사진을 받는다. 결과가 무엇이든, 취소(메인 화면 재생성 등)여도 한 칸에 사진이 남지 않는다(F3).
        EnvelopeCaptureHandoff.open()
        val taken = try {
            val result = AndroidHost.startForResult(Intent(host, EnvelopeCameraActivity::class.java))
            when (result?.resultCode) {
                Activity.RESULT_OK -> EnvelopeCaptureHandoff.take()
                EnvelopeCameraActivity.RESULT_CAMERA_UNAVAILABLE -> return CaptureOutcome.CameraUnavailable
                EnvelopeCameraActivity.RESULT_CAPTURE_FAILED -> return CaptureOutcome.Failed(CaptureFailure.DecodeFailed)
                else -> return CaptureOutcome.Cancelled
            }
        } finally {
            EnvelopeCaptureHandoff.close()
        }
        val (bitmap, rotation) = taken ?: return CaptureOutcome.Failed(CaptureFailure.DecodeFailed)
        var normalizing = false
        try {
            return withContext(Dispatchers.Default) {
                normalizing = true // fromCamera wipes the bitmap itself
                AndroidImageNormalizer.fromCamera(bitmap, rotation)?.let { CaptureOutcome.Photo(it) }
                    ?: CaptureOutcome.Failed(CaptureFailure.DecodeFailed)
            }
        } finally {
            if (!normalizing) AndroidImageNormalizer.wipe(bitmap) // cancelled before the hand-over
        }
    }

    override suspend fun pickFromGallery(): CaptureOutcome {
        val uri = AndroidHost.pickImage() ?: return CaptureOutcome.Cancelled
        return withContext(Dispatchers.IO) {
            val bytes = try {
                readCapped(uri)
            } catch (e: TooLargeException) {
                return@withContext CaptureOutcome.Failed(CaptureFailure.TooLarge)
            } catch (e: FileNotFoundException) {
                return@withContext CaptureOutcome.Failed(CaptureFailure.SourceUnavailable) // 클라우드 원본 오프라인 등
            } catch (e: Exception) {
                return@withContext CaptureOutcome.Failed(CaptureFailure.SourceUnavailable)
            } ?: return@withContext CaptureOutcome.Failed(CaptureFailure.SourceUnavailable)
            try {
                withContext(Dispatchers.Default) { AndroidImageNormalizer.fromEncoded(bytes) }
                    ?.let { CaptureOutcome.Photo(it) } ?: CaptureOutcome.Failed(CaptureFailure.DecodeFailed)
            } finally {
                bytes.fill(0)
            }
        }
    }

    override fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        val host = AndroidHost.activity
        if (host != null) host.startActivity(intent) else context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** [uri]를 메모리로 읽는다. [MAX_GALLERY_BYTES]를 넘으면 [TooLargeException]. 중간 버퍼는 0으로 지운다. */
    private fun readCapped(uri: Uri): ByteArray? {
        val stream: InputStream = context.contentResolver.openInputStream(uri) ?: return null
        val out = WipingBuffer()
        val chunk = ByteArray(64 * 1024)
        try {
            stream.use { input ->
                while (true) {
                    val n = input.read(chunk)
                    if (n < 0) break
                    if (out.size() + n > MAX_GALLERY_BYTES) throw TooLargeException()
                    out.write(chunk, 0, n)
                }
            }
            return out.toByteArray()
        } finally {
            chunk.fill(0)
            out.wipe()
        }
    }

    private class TooLargeException : Exception()

    /** 내부 배열을 지울 수 있는 ByteArrayOutputStream. */
    private class WipingBuffer : ByteArrayOutputStream() {
        fun wipe() {
            buf.fill(0)
            reset()
        }
    }

    companion object {
        /** 갤러리 원본 상한 30MB(T4 §2.1). */
        const val MAX_GALLERY_BYTES = 30 * 1024 * 1024
    }
}

/** Android 약봉투 플랫폼 묶음(`App(envelope = { AndroidEnvelopePlatform.create(context) })`). */
object AndroidEnvelopePlatform {
    fun create(context: Context): EnvelopePlatform =
        EnvelopePlatform(AndroidEnvelopePhotoSource(context.applicationContext), MlKitTextRecognizer(), AndroidPhotoPrivacyShield())
}
