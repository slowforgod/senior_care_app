import Foundation
import ComposeApp
import KakaoSDKCommon
import KakaoSDKAuth
import KakaoSDKUser

/// Kakao login for the Kotlin side (carefull.auth.IosKakaoLogin). Kotlin calls `starter` on the main thread and gets
/// exactly one callback: the Kakao access token, or nil and whether the user cancelled. The token goes only to our
/// relay (/v1/auth/kakao) and is never stored or logged here. No app key in the build, or no registered URL scheme
/// "kakao<key>" for Kakao to return through: nothing is installed and the login button reports that login is not
/// available (instead of a login that can never come back to the app).
enum KakaoLoginBridge {
    static func install() {
        let key = (Bundle.main.object(forInfoDictionaryKey: "KakaoNativeAppKey") as? String ?? "")
            .trimmingCharacters(in: .whitespaces)
        guard !key.isEmpty, !key.hasPrefix("$("), registeredUrlSchemes().contains("kakao" + key) else { return }
        KakaoSDK.initSDK(appKey: key)
        IosKakaoLogin.shared.starter = { onResult in
            let completion: (OAuthToken?, Error?) -> Void = { token, error in
                if let token = token {
                    _ = onResult(token.accessToken, KotlinBoolean(value: false))
                } else {
                    _ = onResult(nil, KotlinBoolean(value: isCancel(error)))
                }
            }
            if UserApi.isKakaoTalkLoginAvailable() {
                UserApi.shared.loginWithKakaoTalk(completion: completion)
            } else {
                UserApi.shared.loginWithKakaoAccount(completion: completion)
            }
        }
    }

    /// The KakaoTalk app returns here through kakao{app key}://oauth (SwiftUI .onOpenURL, main actor).
    @MainActor
    static func handleOpenUrl(_ url: URL) {
        if KakaoSDKAuth.AuthApi.isKakaoTalkLoginUrl(url) {
            _ = KakaoSDKAuth.AuthController.handleOpenUrl(url: url)
        }
    }

    private static func registeredUrlSchemes() -> [String] {
        let types = Bundle.main.object(forInfoDictionaryKey: "CFBundleURLTypes") as? [[String: Any]] ?? []
        return types.flatMap { $0["CFBundleURLSchemes"] as? [String] ?? [] }
    }

    private static func isCancel(_ error: Error?) -> Bool {
        guard case .ClientFailed(let reason, _)? = error as? SdkError, case .Cancelled = reason else { return false }
        return true
    }
}
