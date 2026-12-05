package carefull.auth

sealed interface KakaoLoginResult {
    /** The Kakao access token. Sent once to our relay (`/v1/auth/kakao`) and then dropped. */
    class Success(val accessToken: String) : KakaoLoginResult {
        override fun toString() = "Success(accessToken=***)"
    }
    data object Cancelled : KakaoLoginResult
    data object Failed : KakaoLoginResult
    /** This build cannot log in with Kakao (no native app key or no "kakao<key>" URL scheme; see KakaoLoginBridge.swift). */
    data object NotAvailable : KakaoLoginResult
}

/** Platform Kakao login (KakaoTalk app or Kakao account web login). iOS: IosKakaoLoginProvider via Swift. */
fun interface KakaoLoginProvider {
    suspend fun login(): KakaoLoginResult
}
