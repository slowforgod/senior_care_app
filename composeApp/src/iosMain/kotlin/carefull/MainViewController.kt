package carefull

import androidx.compose.runtime.remember
import androidx.compose.ui.window.ComposeUIViewController
import carefull.app.App
import carefull.app.graphMarker
import carefull.platform.IosMedicationNotifier
import carefull.platform.IosStorage
import carefull.platform.StorageFaultInjector
import carefull.qa.integration.IosQaPlatform
import carefull.auth.AuthApi
import carefull.auth.AuthBackend
import carefull.auth.AuthException
import carefull.auth.AuthFailure
import carefull.auth.ConsentItem
import carefull.auth.InMemorySessionStore
import carefull.auth.Me
import carefull.auth.SessionStore
import carefull.auth.StoredSession
import carefull.auth.liveToken
import carefull.auth.AuthViewModel
import carefull.auth.IosKakaoLoginProvider
import carefull.auth.KeychainSessionStore
import carefull.auth.SessionRejections
import carefull.qa.llm.relayHttpClient
import platform.Foundation.NSDate
import platform.Foundation.NSLog
import platform.Foundation.timeIntervalSince1970

/**
 * The installed app's entry point: the encrypted device store is the only graph. [namespace], [faults] and
 * [fakeSession] are passed only by the debug host (Swift `#if DEBUG`); the Release host passes null / false. [relayUrl]
 * and [relayToken] (voice Q&A relay) come from the build's Info.plist (Secrets.xcconfig) in every configuration.
 *
 * [namespace] also separates the login session's Keychain item, so a UI test never sees a real session left on the
 * Simulator. [fakeSession] (UI tests of the signed-in screens, `-CAREFULL_TEST_SESSION 1`): the login gate starts from
 * a seeded in-memory session and an auth relay that is never reached (as on an offline start); Q&A requests send the
 * build's install token instead of a session, so the relay is never shown the fake session.
 */
fun MainViewController(
    namespace: String?,
    faults: StorageFaultInjector?,
    relayUrl: String? = null,
    relayToken: String? = null,
    fakeSession: Boolean = false,
) = ComposeUIViewController {
    // Every controller (recreated view, second scene) claims the process-wide store instead of opening its own; the
    // claim ends when this controller's composition is disposed, and the store closes only after the last claim.
    val lease = remember { IosStorage.lease(namespace, faults) }
    val sessions: SessionStore = remember {
        if (fakeSession) InMemorySessionStore(StoredSession(FAKE_SESSION_TOKEN, Long.MAX_VALUE, "테스트")) else KeychainSessionStore.forNamespace(namespace)
    }
    // One relay config for Q&A and login; without a relay there is nothing to log in to, so the app opens as before.
    val relay = remember {
        IosQaPlatform.relayConfig(
            relayUrl,
            relayToken,
            sessionToken = { if (fakeSession) null else sessions.liveToken(nowMs()) },
            onSessionRejected = { if (sessions.clearIfToken(it)) SessionRejections.shared.publish() },
        )
    }
    App(
        openStorage = { lease.get() },
        releaseStorage = { IosStorage.release(lease) },
        log = { marker -> NSLog(marker.replace("%", "%%")) }, // K/N varargs cannot carry a Kotlin String for %@
        qaPlatform = { IosQaPlatform.create(relay) },
        notifier = IosMedicationNotifier,
        authViewModel = relay?.let { config ->
            { scope, deviceData ->
                AuthViewModel(
                    backend = if (fakeSession) UnreachableAuthBackend else AuthApi(config, relayHttpClient()),
                    store = sessions,
                    kakao = IosKakaoLoginProvider(),
                    nowMs = ::nowMs,
                    scope = scope,
                    deviceData = deviceData,
                    rejections = SessionRejections.shared.events,
                )
            }
        },
    )
}

private fun nowMs(): Long = (NSDate().timeIntervalSince1970 * 1000).toLong()

private const val FAKE_SESSION_TOKEN = "debug-ui-test-session"

/** [MainViewController] `fakeSession` only: every account call fails as if offline, so nothing reaches the relay. */
private object UnreachableAuthBackend : AuthBackend {
    override suspend fun login(kakaoAccessToken: String, consentVersion: String, items: Collection<ConsentItem>) = unreachable()
    override suspend fun me(sessionToken: String): Me = unreachable()
    override suspend fun logout(sessionToken: String) = unreachable()
    override suspend fun withdraw(sessionToken: String): Boolean = unreachable()
    private fun unreachable(): Nothing = throw AuthException(AuthFailure.NETWORK)
}
