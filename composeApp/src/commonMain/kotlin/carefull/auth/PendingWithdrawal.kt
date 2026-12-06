package carefull.auth

/**
 * A durable "withdrawal started" flag (reviews R5-3, R6-1). [mark] is written right before `DELETE /v1/me`;
 * [markServerConfirmed] right after that call succeeded (the only proof that the server account is gone); [clear] after
 * the device records were erased, or when the server call failed or answered 401. A flag still set at the next start
 * means the app stopped in between (killed, crashed) or the device erase failed: [AuthViewModel.restore] finishes the
 * withdrawal before anything else and words its notice from [isServerConfirmed]. Holds no personal data (a state
 * number). iOS: NSUserDefaults (UserDefaultsPendingWithdrawal), one key per debug namespace.
 */
interface PendingWithdrawal {
    fun isPending(): Boolean

    /** True only after [markServerConfirmed] since the last [mark]; false when not pending. */
    fun isServerConfirmed(): Boolean
    fun mark()
    fun markServerConfirmed()
    fun clear()
}

class InMemoryPendingWithdrawal(private var state: Int = NONE) : PendingWithdrawal {
    override fun isPending() = state != NONE
    override fun isServerConfirmed() = state == SERVER_CONFIRMED
    override fun mark() {
        state = PENDING
    }
    override fun markServerConfirmed() {
        state = SERVER_CONFIRMED
    }
    override fun clear() {
        state = NONE
    }

    companion object {
        const val NONE = 0
        const val PENDING = 1
        const val SERVER_CONFIRMED = 2
    }
}
