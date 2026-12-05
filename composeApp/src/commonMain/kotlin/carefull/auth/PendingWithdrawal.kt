package carefull.auth

/**
 * A durable "withdrawal started" flag (review R5-3). [mark] is written right before `DELETE /v1/me`; [clear] after the
 * device records were erased, or when the server call failed or answered 401. A flag still set at the next start means
 * the app stopped in between (killed, crashed) or the device erase failed: [AuthViewModel.restore] finishes the
 * withdrawal before anything else. Holds no personal data (a boolean). iOS: NSUserDefaults
 * (UserDefaultsPendingWithdrawal), one key per debug namespace.
 */
interface PendingWithdrawal {
    fun isPending(): Boolean
    fun mark()
    fun clear()
}

class InMemoryPendingWithdrawal(private var pending: Boolean = false) : PendingWithdrawal {
    override fun isPending() = pending
    override fun mark() {
        pending = true
    }
    override fun clear() {
        pending = false
    }
}
