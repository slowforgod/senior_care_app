package carefull.auth

sealed interface KakaoLoginResult {
    /** The Kakao access token. Sent once to our relay (`/v1/auth/kakao`) and then dropped. */
    class Success(val accessToken: String) : KakaoLoginResult {
        override fun toString() = "Success(accessToken=***)"
    }
    data object Cancelled : KakaoLoginResult
    data object Failed : KakaoLoginResult
    /** The Kakao SDK is not in this build yet (iosApp/PROPOSED-kakao-sdk.diff). */
    data object NotAvailable : KakaoLoginResult
}

/** Platform Kakao login (KakaoTalk app or Kakao account web login). iOS: IosKakaoLoginProvider via Swift. */
fun interface KakaoLoginProvider {
    suspend fun login(): KakaoLoginResult
}
