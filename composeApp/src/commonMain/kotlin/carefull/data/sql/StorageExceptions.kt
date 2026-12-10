package carefull.data.sql

import carefull.platform.PersistenceFailure

/** What is known about the last write when storage became unusable (Architecture §5). */
enum class CommitDisposition {
    /** COMMIT/ROLLBACK outcome could not be established; the durable state must be re-read before any action. */
    Unknown,

    /** COMMIT succeeded, then the post-commit safety check failed: the data is durable but writing must stop. */
    Committed,
}

/**
 * The store may not be written any more. Not an ordinary rollback: carries only a failure code and the commit
 * disposition, never payload, SQL or keys.
 */
class StorageUnavailableException(
    val failure: PersistenceFailure,
    val commit: CommitDisposition,
    cause: Throwable? = null,
) : Exception("storage unavailable: $failure/$commit", cause)

/** An existing database is not a valid v1 store. Message is a technical code only. */
class SqlStoreException(val failure: PersistenceFailure, val code: String, cause: Throwable? = null) :
    Exception("sql store: $failure/$code", cause)
