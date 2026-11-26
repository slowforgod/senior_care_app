package carefull.platform

/** Why the encrypted store cannot be used. Every case is fail-closed: no plaintext, no memory fallback, no reset. */
enum class PersistenceFailure {
    KeyMissing, KeyAccessFailed, UnwrapFailed, CipherUnavailable, DatabaseReadFailed, BackupExclusionFailed, UnsupportedSchema,

    /** The store directory/file cannot be prepared or is not a recognizable fresh location. */
    StoreLocationFailed,
}

sealed interface KeyResult {
    /** Raw database secret. Held only as long as needed to open the database. */
    class Secret(val bytes: ByteArray) : KeyResult
    class Failed(val failure: PersistenceFailure, val osStatus: Int? = null) : KeyResult
}
