package carefull.app

import carefull.auth.DeviceClaim
import carefull.auth.DeviceData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin

/**
 * The app's [DeviceData] port over the opened store [S] (App.kt), kept apart from Compose so its order is testable.
 * [opened] completes with the store, or null when it could not be opened.
 *
 * [eraseAll] (review R5-1): waits for the store to finish opening (a withdrawal resumed at start runs before the
 * screens exist), then [stopScreens] (shows the "opening" phase: the screens and the alarm upkeep leave the composition
 * and the running phase's scope is returned), cancels that scope and waits for its coroutines, so an answer or a
 * conditions save still in flight lands before the erase and not after it, then [forgetMemory] (per-user state kept
 * outside the phase, review R6-2), then [erase], then [rebuild] a fresh phase over what is left (also after a failed
 * erase).
 */
internal class PhasedDeviceData<S : Any>(
    private val opened: Deferred<S?>,
    private val stopScreens: () -> CoroutineScope?,
    private val forgetMemory: () -> Unit,
    private val erase: suspend (S) -> Unit,
    private val rebuild: (S) -> Unit,
    /** Binds an unbound store to the account (true) or tells it belongs to another account (false). */
    private val bind: suspend (S, String) -> Boolean = { _, _ -> true },
) : DeviceData {
    @Suppress("OPT_IN_USAGE")
    override fun available(): Boolean = opened.isCompleted && opened.getCompleted() != null

    override suspend fun claim(accountRef: String): DeviceClaim {
        val store = opened.await() ?: return DeviceClaim.Ours
        return if (bind(store, accountRef)) DeviceClaim.Ours else DeviceClaim.OtherAccount
    }

    override suspend fun eraseAll() {
        val store = opened.await() ?: throw IllegalStateException("store not open")
        stopScreens()?.coroutineContext?.get(Job)?.cancelAndJoin()
        try {
            forgetMemory()
            erase(store)
        } finally {
            rebuild(store)
        }
    }
}
