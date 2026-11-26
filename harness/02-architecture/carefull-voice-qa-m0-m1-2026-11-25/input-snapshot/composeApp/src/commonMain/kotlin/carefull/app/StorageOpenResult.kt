package carefull.app

import carefull.data.CareRepository
import carefull.platform.PersistenceFailure

/** What a platform opener hands to the app. There is no third outcome: a failure never turns into another graph. */
sealed interface StorageOpenResult {
    class Ready(
        val repository: CareRepository,
        /** SQLCipher version string; logged as part of the graph marker (never keys, paths or payload). */
        val cipherVersion: String,
        val close: () -> Unit,
    ) : StorageOpenResult

    class Unavailable(val failure: PersistenceFailure) : StorageOpenResult
}

/** Log marker that makes the composed graph observable in tests/logs. Never contains keys, paths, record ids or payload. */
fun graphMarker(mode: GraphMode, schemaVersion: Int, cipherVersion: String) =
    "GRAPH_MARKER mode=$mode schema=$schemaVersion cipher=$cipherVersion"
