package carefull

import androidx.compose.runtime.remember
import androidx.compose.ui.window.ComposeUIViewController
import carefull.app.App
import carefull.app.graphMarker
import carefull.envelope.capture.EnvelopeFixturePlatform
import carefull.envelope.capture.IosEnvelopePlatform
import carefull.platform.IosMedicationNotifier
import carefull.platform.IosStorage
import carefull.platform.StorageFaultInjector
import carefull.qa.integration.IosQaPlatform
import carefull.auth.AuthApi
import carefull.auth.CloudApi
import carefull.app.CloudWiring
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
import carefull.auth.InMemoryPendingWithdrawal
import carefull.auth.PendingWithdrawal
import carefull.auth.UserDefaultsPendingWithdrawal
import carefull.auth.SessionRejections
import carefull.qa.llm.relayHttpClient
import platform.Foundation.NSDate
import platform.Foundation.NSLog
import platform.Foundation.NSUUID
import platform.Foundation.timeIntervalSince1970

/**
 * The installed app's entry point: the encrypted device store is the only graph. [namespace], [faults] and
 * [fakeSession] are passed only by the debug host (Swift `#if DEBUG`); the Release host passes null / false. [relayUrl]
 * and [relayToken] (voice Q&A relay) come from the build's Info.plist (Secrets.xcconfig) in every configuration.
 *
 * [namespace] also separates the login session's Keychain item, so a UI test never sees a real session left on the
 * Simulator. [fakeSession] (UI tests of the signed-in screens, `-CAREFULL_TEST_SESSION 1`): the login gate starts from
 * a seeded in-memory session and an auth relay that is never reached (as on an offline start); Q&A requests send the
 * build's install token instead of a session, so the relay is never shown the fake session. It is honoured only in a
 * debug Kotlin binary ([Platform.isDebugBinary]); the token is a random UUID made at run time and the backend an
 * anonymous object, so the Release framework carries no fake-session literal or type name (review R5-4).
 */
@OptIn(kotlin.experimental.ExperimentalNativeApi::class)
fun MainViewController(
    namespace: String?,
    faults: StorageFaultInjector?,
    relayUrl: String? = null,
    relayToken: String? = null,
    fakeSession: Boolean = false,
    checkinInFakeSession: Boolean = false,
    envelopeFixture: String? = null,
) = ComposeUIViewController {
    // Every controller (recreated view, second scene) claims the process-wide store instead of opening its own; the
    // claim ends when this controller's composition is disposed, and the store closes only after the last claim.
    val lease = remember { IosStorage.lease(namespace, faults) }
    val fake = fakeSession && Platform.isDebugBinary
    val sessions: SessionStore = remember {
        if (fake) InMemorySessionStore(StoredSession(NSUUID().UUIDString(), Long.MAX_VALUE, "테스트")) else KeychainSessionStore.forNamespace(namespace)
    }
    val pendingWithdrawal: PendingWithdrawal = remember {
        if (fake) InMemoryPendingWithdrawal() else UserDefaultsPendingWithdrawal(namespace)
    }
    // One relay config for Q&A and login; without a relay there is nothing to log in to, so the app opens as before.
    val relay = remember {
        IosQaPlatform.relayConfig(
            relayUrl,
            relayToken,
            sessionToken = { if (fake) null else sessions.liveToken(nowMs()) },
            onSessionRejected = { if (sessions.clearIfToken(it)) SessionRejections.shared.publish() },
            onConsentOutdated = { SessionRejections.shared.publishConsentOutdated(it) },
        )
    }
    App(
        openStorage = { lease.get() },
        releaseStorage = { IosStorage.release(lease) },
        log = { marker -> NSLog(marker.replace("%", "%%")) }, // K/N varargs cannot carry a Kotlin String for %@
        qaPlatform = { IosQaPlatform.create(relay) },
        notifier = IosMedicationNotifier,
        checkinEnabled = !fake || (checkinInFakeSession && Platform.isDebugBinary),
        envelope = { envelopeFixture?.takeIf { Platform.isDebugBinary }?.let(EnvelopeFixturePlatform::create) ?: IosEnvelopePlatform.create() }, // a fake-session UI-test launch: no question over the screens, no check-in requests, unless `-CAREFULL_TEST_CHECKIN 1` (check-in UI tests)
        // Cloud sync (cloud-history) only with a real session: a fake-session build never reaches the relay's data routes.
        cloud = relay?.takeIf { !fake }?.let { config ->
            CloudWiring(
                backend = CloudApi(config, relayHttpClient()),
                token = { sessions.liveToken(nowMs()) },
                blocked = { pendingWithdrawal.isPending() },
                onRejected = { if (sessions.clearIfToken(it)) SessionRejections.shared.publish() },
                onConsentOutdated = { SessionRejections.shared.publishConsentOutdated(it) },
            )
        },
        authViewModel = relay?.let { config ->
            { scope, deviceData ->
                AuthViewModel(
                    // fake session only: every account call fails as if offline, so nothing reaches the relay
                    backend = if (fake) {
                        object : AuthBackend {
                            override suspend fun login(kakaoAccessToken: String, consentVersion: String, items: Collection<ConsentItem>) = throw AuthException(AuthFailure.NETWORK)
                            override suspend fun me(sessionToken: String): Me = throw AuthException(AuthFailure.NETWORK)
                            override suspend fun logout(sessionToken: String) = throw AuthException(AuthFailure.NETWORK)
                            override suspend fun withdraw(sessionToken: String): Boolean = throw AuthException(AuthFailure.NETWORK)
                        }
                    } else {
                        AuthApi(config, relayHttpClient())
                    },
                    store = sessions,
                    kakao = IosKakaoLoginProvider(),
                    nowMs = ::nowMs,
                    scope = scope,
                    deviceData = deviceData,
                    pending = pendingWithdrawal,
                    rejections = SessionRejections.shared.events,
                    consentOutdated = SessionRejections.shared.consentOutdated,
                )
            }
        },
    )
}

private fun nowMs(): Long = (NSDate().timeIntervalSince1970 * 1000).toLong()
