package carefull.auth

import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSThread
import kotlin.coroutines.resume

/**
 * Kakao login on iOS is done by the Kakao SDK in Swift (iosApp/iosApp/KakaoLoginBridge.swift). Swift installs
 * [starter] at launch: it runs `UserApi.loginWithKakaoTalk` / `loginWithKakaoAccount` and calls back exactly once with
 * the access token, or with null and whether the user cancelled. When the build has no native app key or no registered
 * "kakao<key>" URL scheme, Swift installs nothing, [starter] stays null and login reports [KakaoLoginResult.NotAvailable].
 */
object IosKakaoLogin {
    /** `(onResult: (accessToken: String?, cancelled: Boolean) -> Unit) -> Unit`, called on the main thread. */
    var starter: ((onResult: (String?, Boolean) -> Unit) -> Unit)? = null
}

class IosKakaoLoginProvider : KakaoLoginProvider {
    override suspend fun login(): KakaoLoginResult {
        val start = IosKakaoLogin.starter ?: return KakaoLoginResult.NotAvailable
        check(NSThread.isMainThread) { "Kakao login must start on the main thread" }
        return suspendCancellableCoroutine { cont ->
            var done = false
            start { token, cancelled ->
                if (done) return@start
                done = true
                val result = when {
                    !token.isNullOrBlank() -> KakaoLoginResult.Success(token)
                    cancelled -> KakaoLoginResult.Cancelled
                    else -> KakaoLoginResult.Failed
                }
                if (cont.isActive) cont.resume(result)
            }
        }
    }
}
