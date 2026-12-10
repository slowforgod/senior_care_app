package carefull.envelope.capture

import android.app.Activity
import android.os.Build
import android.view.WindowManager
import carefull.platform.AndroidHost
import java.lang.ref.WeakReference

/**
 * 사진을 들고 있는 동안 최근 앱 화면 미리보기에 약봉투가 남지 않게 한다(T4 §4.2, D-13/DT4-3 (b)): API 33+는
 * `setRecentsScreenshotEnabled(false)`(사용자 스크린샷·QA screencap은 그대로 가능), API 26–32는 `FLAG_SECURE`.
 * 메인 스레드 전용. engage/disengage는 멱등.
 */
class AndroidPhotoPrivacyShield(private val activity: () -> Activity? = { AndroidHost.activity }) : PhotoPrivacyShield {
    private var shielded: WeakReference<Activity>? = null

    val isEngaged: Boolean get() = shielded != null

    override fun engage() {
        if (shielded != null) return
        val target = activity() ?: return
        protect(target, true)
        shielded = WeakReference(target)
    }

    override fun disengage() {
        val target = shielded?.get()
        shielded = null
        if (target != null) protect(target, false)
    }

    companion object {
        /** 카메라 화면처럼 처음부터 끝까지 보호할 activity에도 같은 방식을 쓴다. */
        fun protect(activity: Activity, on: Boolean) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                activity.setRecentsScreenshotEnabled(!on)
            } else if (on) {
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }
}
