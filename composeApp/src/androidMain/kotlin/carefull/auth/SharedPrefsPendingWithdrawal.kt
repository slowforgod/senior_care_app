package carefull.auth

import android.content.Context
import carefull.auth.InMemoryPendingWithdrawal.Companion.PENDING
import carefull.auth.InMemoryPendingWithdrawal.Companion.SERVER_CONFIRMED

/**
 * [PendingWithdrawal] in the app's private SharedPreferences (excluded from backup): one integer only, no account,
 * token or record: absent = none, 1 = started, 2 = server deletion confirmed. Every write uses `commit()` so the state
 * is on disk before `DELETE /v1/me` is sent and before the device erase starts. A debug [namespace] gets its own key.
 */
class SharedPrefsPendingWithdrawal(context: Context, namespace: String?) : PendingWithdrawal {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val key: String = if (namespace.isNullOrBlank()) KEY else "$KEY.$namespace"

    override fun isPending(): Boolean = prefs.getInt(key, 0) != 0

    override fun isServerConfirmed(): Boolean = prefs.getInt(key, 0) == SERVER_CONFIRMED

    override fun mark() = write(PENDING)

    override fun markServerConfirmed() = write(SERVER_CONFIRMED)

    override fun clear() {
        prefs.edit().remove(key).commit()
    }

    private fun write(state: Int) {
        prefs.edit().putInt(key, state).commit()
    }

    companion object {
        const val PREFS = "carefull_auth_flags"
        const val KEY = "carefull.auth.withdrawal_pending"
    }
}
