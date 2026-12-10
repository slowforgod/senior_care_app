@file:OptIn(ExperimentalForeignApi::class)

package carefull.envelope.capture

import kotlinx.cinterop.ExperimentalForeignApi

import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationWillResignActiveNotification
import platform.UIKit.UIColor
import platform.UIKit.UIView
import platform.UIKit.UIViewAutoresizingFlexibleHeight
import platform.UIKit.UIViewAutoresizingFlexibleWidth
import platform.UIKit.UIWindow
import platform.darwin.NSObjectProtocol

/**
 * 사진을 들고 있는 동안 앱 전환기 스냅샷(앱 컨테이너 `Library/SplashBoard`)에 약봉투가 남지 않게 한다(T4 §4.2).
 * engage 상태에서 `willResignActive`가 오면 key window 위에 불투명 cover를 동기적으로 붙이고(Compose 재구성을 기다리지
 * 않음) `didBecomeActive`에서 뗀다. 메인 스레드 전용. engage/disengage는 멱등.
 */
class IosPhotoPrivacyShield : PhotoPrivacyShield {
    private var observers: List<NSObjectProtocol> = emptyList()
    private var cover: UIView? = null

    val isEngaged: Boolean get() = observers.isNotEmpty()
    val isCovering: Boolean get() = cover != null

    override fun engage() {
        if (observers.isNotEmpty()) return
        val center = NSNotificationCenter.defaultCenter
        val queue = NSOperationQueue.mainQueue
        observers = listOf(
            center.addObserverForName(UIApplicationWillResignActiveNotification, null, queue) { _ -> coverWindow() },
            center.addObserverForName(UIApplicationDidBecomeActiveNotification, null, queue) { _ -> uncover() },
        )
    }

    override fun disengage() {
        observers.forEach { NSNotificationCenter.defaultCenter.removeObserver(it) }
        observers = emptyList()
        uncover()
    }

    /** 시험·알림 처리기가 부른다: 지금 key window를 덮는다. */
    internal fun coverWindow() {
        if (cover != null) return
        val window = keyWindow() ?: return
        val view = UIView(frame = window.bounds).apply {
            backgroundColor = UIColor.whiteColor
            autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
            tag = COVER_TAG
        }
        window.addSubview(view)
        cover = view
    }

    internal fun uncover() {
        cover?.removeFromSuperview()
        cover = null
    }

    companion object {
        /** cover view의 `tag`(UI 시험이 찾는다). */
        const val COVER_TAG = 0x0E17_C0BEL

        @Suppress("DEPRECATION")
        internal fun keyWindow(): UIWindow? {
            val app = UIApplication.sharedApplication
            return app.windows.firstOrNull { (it as? UIWindow)?.isKeyWindow() == true } as? UIWindow ?: app.keyWindow
        }
    }
}
