package carefull

import androidx.compose.runtime.remember
import androidx.compose.ui.window.ComposeUIViewController
import carefull.app.App
import carefull.app.graphMarker
import carefull.platform.IosStorage
import carefull.platform.StorageFaultInjector
import platform.Foundation.NSLog

/**
 * The installed app's entry point: the encrypted device store is the only graph. [namespace] and [faults] are passed
 * only by the debug host (Swift `#if DEBUG`); the Release host passes null for both.
 */
fun MainViewController(namespace: String?, faults: StorageFaultInjector?) = ComposeUIViewController {
    // Every controller (recreated view, second scene) claims the process-wide store instead of opening its own; the
    // claim ends when this controller's composition is disposed, and the store closes only after the last claim.
    val lease = remember { IosStorage.lease(namespace, faults) }
    App(
        openStorage = { lease.get() },
        releaseStorage = { IosStorage.release(lease) },
        log = { marker -> NSLog(marker.replace("%", "%%")) }, // K/N varargs cannot carry a Kotlin String for %@
    )
}
