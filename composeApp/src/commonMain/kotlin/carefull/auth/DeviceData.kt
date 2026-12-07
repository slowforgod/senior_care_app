package carefull.auth

/**
 * The user's records kept on this device (MVP §6.9.1, §7.1): conditions, medication schedules and records, Q&A
 * history and its profile, and the scheduled dose notifications. Withdrawal erases them after the server has deleted
 * the account; logout keeps them.
 */
interface DeviceData {
    /** False when the encrypted store is not open: withdrawal is refused before anything is deleted on the server. */
    fun available(): Boolean

    /** Erases every record and cancels every pending dose notification. Throws when any part could not be erased. */
    suspend fun eraseAll()

    /**
     * Whose records the device holds (cloud-history review F2). An unbound store is bound to [accountRef] (its server
     * restore then pending) and is [DeviceClaim.Ours]; a store bound to another account is [DeviceClaim.OtherAccount]
     * and nothing of it may be shown, changed or sent for [accountRef] until it is erased. An erase left unfinished
     * ([eraseUnfinished], review F9) is finished first, whichever account this is. Throws when the store is not open
     * or cannot be read, or the unfinished erase still fails (review F11: no session is kept without the check).
     */
    suspend fun claim(accountRef: String): DeviceClaim

    /**
     * True when an erase started and did not finish (the app was killed, or a step failed): nothing of the store is sent
     * until [eraseAll] finishes it (review F9). False when the store is not open. Throws when it cannot be read.
     */
    suspend fun eraseUnfinished(): Boolean
}

enum class DeviceClaim { Ours, OtherAccount }
