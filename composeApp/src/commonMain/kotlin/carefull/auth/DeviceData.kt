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
     * and nothing of it may be shown, changed or sent for [accountRef] until it is erased. A store that is not open
     * holds nothing readable: [DeviceClaim.Ours]. Throws when the store cannot be read.
     */
    suspend fun claim(accountRef: String): DeviceClaim
}

enum class DeviceClaim { Ours, OtherAccount }
