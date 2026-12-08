package carefull.auth

import android.content.Context
import carefull.BuildConfig
import carefull.platform.AndroidHost
import com.kakao.sdk.auth.TokenManagerProvider
import com.kakao.sdk.auth.model.OAuthToken
import com.kakao.sdk.common.KakaoSdk
import com.kakao.sdk.common.model.ClientError
import com.kakao.sdk.common.model.ClientErrorCause
import com.kakao.sdk.user.UserApiClient
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Kakao login on Android (the iOS `IosKakaoLoginProvider` counterpart): the KakaoTalk app when it is installed, else the
 * Kakao account web login. The access token goes only to our relay (`/v1/auth/kakao`) and is never stored or logged.
 * Without a native app key in the build ([BuildConfig.KAKAO_NATIVE_APP_KEY]) the SDK is not initialised and login
 * reports [KakaoLoginResult.NotAvailable]. Must run on the main thread with a visible activity.
 */
class AndroidKakaoLoginProvider(context: Context) : KakaoLoginProvider {
    private val app = context.applicationContext

    override suspend fun login(): KakaoLoginResult {
        val key = BuildConfig.KAKAO_NATIVE_APP_KEY
        if (key.isBlank()) return KakaoLoginResult.NotAvailable
        val activity = AndroidHost.activity ?: return KakaoLoginResult.Failed
        if (!initialised) {
            KakaoSdk.init(app, key)
            initialised = true
        }
        val client = UserApiClient.instance
        return suspendCancellableCoroutine { cont ->
            var done = false
            fun finish(token: OAuthToken?, error: Throwable?) {
                if (done) return
                done = true
                val result = when {
                    token != null && token.accessToken.isNotBlank() -> KakaoLoginResult.Success(token.accessToken).also {
                        // the SDK keeps its own copy in its preferences; the token goes only to our relay, so drop it now
                        runCatching { TokenManagerProvider.instance.manager.clear() }
                    }
                    error is ClientError && error.reason == ClientErrorCause.Cancelled -> KakaoLoginResult.Cancelled
                    else -> KakaoLoginResult.Failed
                }
                if (cont.isActive) cont.resume(result)
            }
            if (client.isKakaoTalkLoginAvailable(activity)) {
                client.loginWithKakaoTalk(activity) { token, error ->
                    // KakaoTalk installed but not logged in there (or the app failed): fall back to the web login.
                    // A deliberate cancel ends the attempt.
                    if (token == null && !(error is ClientError && error.reason == ClientErrorCause.Cancelled)) {
                        client.loginWithKakaoAccount(activity) { t, e -> finish(t, e) }
                    } else {
                        finish(token, error)
                    }
                }
            } else {
                client.loginWithKakaoAccount(activity) { t, e -> finish(t, e) }
            }
        }
    }

    private companion object {
        @Volatile var initialised = false
    }
}
