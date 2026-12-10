package carefull.envelope.capture

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.Size
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding

/**
 * 앱 안 약봉투 촬영 화면(T4 §5.2). CameraX 후면 카메라의 메모리 콜백(`OnImageCapturedCallback`)만 쓴다: 파일 저장 API
 * (`OutputFileOptions`)·외부 카메라 앱(`ACTION_IMAGE_CAPTURE`)·`cacheDir`는 쓰지 않는다. 결과 비트맵은 Intent가 아니라 프로세스 안
 * 한 칸 [EnvelopeCaptureHandoff]로 넘긴다(Binder 1MB 한계·직렬화 회피). 문구는 T5 문구표(`찍기`, `취소`), 글자·버튼 크기는
 * 시니어 UX 지침(글자 24sp 이상, 버튼 높이 64dp 이상). 화면 내내 최근 앱 미리보기를 막는다.
 */
class EnvelopeCameraActivity : ComponentActivity() {
    private var capture: ImageCapture? = null
    private var shutter: Button? = null
    private var taking = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AndroidPhotoPrivacyShield.protect(this, true)
        EnvelopeCaptureHandoff.clear()
        setResult(RESULT_CANCELED)

        val preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
        val hint = TextView(this).apply {
            text = "약봉투의 글자가 잘 보이게 찍어 주세요."
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val take = bigButton("찍기", filled = true) { takePicture() }.also { shutter = it }
        val cancel = bigButton("취소", filled = false) { finish() }
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(16))
            addView(take, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12) })
            addView(cancel, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            addView(hint, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(FrameLayout(context).apply { addView(preview, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) },
                LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(buttons, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }
        setContentView(root)
        bindCamera(preview)
    }

    private fun bindCamera(previewView: PreviewView) {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = try {
                future.get()
            } catch (e: Exception) {
                finishWith(RESULT_CAMERA_UNAVAILABLE)
                return@addListener
            }
            if (isFinishing || isDestroyed) return@addListener
            val selector = CameraSelector.DEFAULT_BACK_CAMERA
            if (!provider.hasCamera(selector)) {
                finishWith(RESULT_CAMERA_UNAVAILABLE)
                return@addListener
            }
            // 4:3 약 5MP 선호: 정규화 3000px에 충분하고 12MP 비트맵(48MB)을 피한다.
            val resolution = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(ResolutionStrategy(Size(2592, 1944), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                .build()
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val still = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setResolutionSelector(resolution)
                .build()
            try {
                provider.unbindAll()
                provider.bindToLifecycle(this, selector, preview, still)
                capture = still
            } catch (e: Exception) {
                finishWith(RESULT_CAMERA_UNAVAILABLE)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun takePicture() {
        val still = capture ?: return
        if (taking) return
        taking = true
        shutter?.isEnabled = false
        still.takePicture(ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val bitmap: Bitmap? = try {
                    image.toBitmap()
                } catch (e: Exception) {
                    null
                }
                val rotation = image.imageInfo.rotationDegrees
                image.close()
                if (bitmap == null) {
                    finishWith(RESULT_CAPTURE_FAILED)
                } else {
                    EnvelopeCaptureHandoff.put(bitmap, rotation)
                    finishWith(RESULT_OK)
                }
            }

            override fun onError(exception: ImageCaptureException) {
                finishWith(RESULT_CAPTURE_FAILED)
            }
        })
    }

    private fun finishWith(code: Int) {
        setResult(code)
        finish()
    }

    private fun bigButton(label: String, filled: Boolean, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
        typeface = Typeface.DEFAULT_BOLD
        minHeight = dp(64)
        minimumHeight = dp(64)
        setTextColor(if (filled) Color.BLACK else Color.WHITE)
        setBackgroundColor(if (filled) Color.WHITE else Color.DKGRAY)
        setOnClickListener { onClick() }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        const val RESULT_CAMERA_UNAVAILABLE = RESULT_FIRST_USER + 1
        const val RESULT_CAPTURE_FAILED = RESULT_FIRST_USER + 2
    }
}

/**
 * 카메라 화면 → 호출자 사이의 프로세스 내 한 칸. 호출자는 [open]으로 기다림을 알리고, RESULT_OK면 [take] 한 번으로 꺼내 가며,
 * 무슨 일이 있어도(다른 결과·취소·예외) `finally`에서 [close]한다. 기다리는 호출자가 없을 때 들어온 사진(메인 화면이 다시
 * 만들어져 결과를 받을 쪽이 없어진 경우 등)은 받자마자 지우고, [close]는 남은 사진을 지운다. 앱이 멈출 때는 [clearIfIdle]
 * (safety review 2026-12-10, F3). 카메라 화면도 시작할 때 [clear]한다.
 */
internal open class CaptureHandoff<T : Any>(private val wipe: (T) -> Unit) {
    private var item: T? = null
    private var rotation = 0
    private var waiting = false

    @Synchronized fun open() {
        clear()
        waiting = true
    }

    @Synchronized fun put(b: T, degrees: Int) {
        clear()
        if (!waiting) {
            wipe(b)
            return
        }
        item = b
        rotation = degrees
    }

    @Synchronized fun take(): Pair<T, Int>? {
        val b = item ?: return null
        item = null
        return b to rotation
    }

    @Synchronized fun close() {
        waiting = false
        clear()
    }

    @Synchronized fun clear() {
        item?.let(wipe)
        item = null
    }

    /** The app stopped: a photo nobody waits for is wiped (the main screen also stops while the camera covers it). */
    @Synchronized fun clearIfIdle() {
        if (!waiting) clear()
    }
}

internal object EnvelopeCaptureHandoff : CaptureHandoff<Bitmap>(AndroidImageNormalizer::wipe)
