package carefull.auth

import carefull.auth.InMemoryPendingWithdrawal.Companion.PENDING
import carefull.auth.InMemoryPendingWithdrawal.Companion.SERVER_CONFIRMED
import platform.Foundation.NSUserDefaults

/**
 * [PendingWithdrawal] in the app's NSUserDefaults: one integer only (no account, token or record): absent = none,
 * 1 = started (server deletion unconfirmed), 2 = server deletion confirmed. [synchronize] after every write so the
 * state is on disk before `DELETE /v1/me` is sent and before the device erase starts. A debug [namespace] (UI tests)
 * gets its own key, as the session's Keychain item does; Release passes null.
 */
class UserDefaultsPendingWithdrawal(
    namespace: String?,
    private val defaults: NSUserDefaults = NSUserDefaults.standardUserDefaults,
) : PendingWithdrawal {
    val key: String = keyFor(namespace)

    override fun isPending(): Boolean = defaults.integerForKey(key) != 0L

    override fun isServerConfirmed(): Boolean = defaults.integerForKey(key) == SERVER_CONFIRMED.toLong()

    override fun mark() = write(PENDING)

    override fun markServerConfirmed() = write(SERVER_CONFIRMED)

    override fun clear() {
        defaults.removeObjectForKey(key)
        defaults.synchronize()
    }

    private fun write(state: Int) {
        defaults.setInteger(state.toLong(), forKey = key)
        defaults.synchronize()
    }

    companion object {
        const val KEY = "carefull.auth.withdrawal_pending"

        fun keyFor(namespace: String?): String = if (namespace.isNullOrBlank()) KEY else "$KEY.$namespace"
    }
}
