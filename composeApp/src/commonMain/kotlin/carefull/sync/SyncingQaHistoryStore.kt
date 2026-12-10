package carefull.sync

import carefull.qa.history.QaHistoryStore
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * The Q&A store the screens use, with a sync request after each change the server must follow (a deleted turn,
 * deleted turns, changed conditions). The store itself queues the work in the same transaction; this only asks
 * [CloudSync] to send it now.
 */
@OptIn(ExperimentalTime::class)
class SyncingQaHistoryStore(private val inner: QaHistoryStore, private val changed: () -> Unit) : QaHistoryStore by inner {
    override suspend fun deleteTurn(id: String) {
        inner.deleteTurn(id)
        changed()
    }

    override suspend fun deleteAllTurns(now: Instant) {
        inner.deleteAllTurns(now)
        changed()
    }

    override suspend fun setConditions(codes: Set<String>, now: Instant) {
        inner.setConditions(codes, now)
        changed()
    }
}
