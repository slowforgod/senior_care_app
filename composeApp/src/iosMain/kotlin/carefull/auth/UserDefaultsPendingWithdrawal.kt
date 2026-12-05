package carefull.auth

import platform.Foundation.NSUserDefaults

/**
 * [PendingWithdrawal] in the app's NSUserDefaults: a boolean only (no account, token or record). [synchronize] after
 * every write so the flag is on disk before `DELETE /v1/me` is sent. A debug [namespace] (UI tests) gets its own key, as
 * the session's Keychain item does; Release passes null.
 */
class UserDefaultsPendingWithdrawal(
    namespace: String?,
    private val defaults: NSUserDefaults = NSUserDefaults.standardUserDefaults,
) : PendingWithdrawal {
    val key: String = if (namespace.isNullOrBlank()) KEY else "$KEY.$namespace"

    override fun isPending(): Boolean = defaults.boolForKey(key)

    override fun mark() {
        defaults.setBool(true, forKey = key)
        defaults.synchronize()
    }

    override fun clear() {
        defaults.removeObjectForKey(key)
        defaults.synchronize()
    }

    companion object {
        const val KEY = "carefull.auth.withdrawal_pending"
    }
}
