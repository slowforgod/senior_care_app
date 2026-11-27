package carefull.app

import carefull.data.CareRepository
import carefull.platform.PersistenceFailure
import carefull.qa.history.QaHistoryStore
import carefull.qa.history.UnavailableQaHistoryStore

/** What a platform opener hands to the app. There is no third outcome: a failure never turns into another graph. */
sealed interface StorageOpenResult {
    class Ready(
        val repository: CareRepository,
        /** SQLCipher version string; logged as part of the graph marker (never keys, paths or payload). */
        val cipherVersion: String,
        /** The Q&A history in the same encrypted store (the SQL store implements both); never a separate fallback. */
        val qaHistory: QaHistoryStore = repository as? QaHistoryStore ?: UnavailableQaHistoryStore,
        val close: () -> Unit,
    ) : StorageOpenResult

    class Unavailable(val failure: PersistenceFailure) : StorageOpenResult
}

/** Log marker that makes the composed graph observable in tests/logs. Never contains keys, paths, record ids or payload. */
fun graphMarker(mode: GraphMode, schemaVersion: Int, cipherVersion: String) =
    "GRAPH_MARKER mode=$mode schema=$schemaVersion cipher=$cipherVersion"
