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
import carefull.auth.AuthViewModel
import carefull.auth.IosKakaoLoginProvider
import carefull.auth.KeychainSessionStore
import carefull.auth.SessionRejections
import carefull.qa.llm.relayHttpClient
import platform.Foundation.NSDate
import platform.Foundation.NSLog
import platform.Foundation.timeIntervalSince1970

/**
 * The installed app's entry point: the encrypted device store is the only graph. [namespace] and [faults] are passed
 * only by the debug host (Swift `#if DEBUG`); the Release host passes null for both. [relayUrl] and [relayToken]
 * (voice Q&A relay) come from the build's Info.plist (Secrets.xcconfig) in every configuration.
 */
fun MainViewController(
    namespace: String?,
    faults: StorageFaultInjector?,
    relayUrl: String? = null,
    relayToken: String? = null,
) = ComposeUIViewController {
    // Every controller (recreated view, second scene) claims the process-wide store instead of opening its own; the
    // claim ends when this controller's composition is disposed, and the store closes only after the last claim.
    val lease = remember { IosStorage.lease(namespace, faults) }
    // One relay config for Q&A and login; without a relay there is nothing to log in to, so the app opens as before.
    val relay = remember { IosQaPlatform.relayConfig(relayUrl, relayToken) }
    App(
        openStorage = { lease.get() },
        releaseStorage = { IosStorage.release(lease) },
        log = { marker -> NSLog(marker.replace("%", "%%")) }, // K/N varargs cannot carry a Kotlin String for %@
        qaPlatform = { IosQaPlatform.create(relay) },
        notifier = IosMedicationNotifier,
        authViewModel = relay?.let { config ->
            { scope ->
                AuthViewModel(
                    backend = AuthApi(config, relayHttpClient()),
                    store = KeychainSessionStore(),
                    kakao = IosKakaoLoginProvider(),
                    nowMs = { (NSDate().timeIntervalSince1970 * 1000).toLong() },
                    scope = scope,
                    rejections = SessionRejections.shared.events,
                )
            }
        },
    )
}
