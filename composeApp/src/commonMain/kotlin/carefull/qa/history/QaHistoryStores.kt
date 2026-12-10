package carefull.qa.history

import carefull.data.sql.CommitDisposition
import carefull.data.sql.StorageUnavailableException
import carefull.platform.PersistenceFailure
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Behind a failed store open: nothing is kept, every call refuses (the screen shows history as unavailable). */
@OptIn(ExperimentalTime::class)
object UnavailableQaHistoryStore : QaHistoryStore {
    private fun refuse(): Nothing =
        throw StorageUnavailableException(PersistenceFailure.DatabaseReadFailed, CommitDisposition.Unknown)

    override suspend fun turns(now: Instant): List<QaTurn> = refuse()
    override suspend fun saveTurn(turn: QaTurn, retrievedTopics: List<String>) = refuse()
    override suspend fun deleteTurn(id: String) = refuse()
    override suspend fun deleteAllTurns(now: Instant) = refuse()
    override suspend fun purgeExpired(now: Instant): Int = refuse()
    override suspend fun profile(): QaProfile = refuse()
    override suspend fun deleteTopic(topic: String) = refuse()
    override suspend fun deleteCitedChunk(chunkId: String) = refuse()
    override suspend fun clearProfile() = refuse()
    override suspend fun conditions(): Set<String> = refuse()
    override suspend fun setConditions(codes: Set<String>, now: Instant) = refuse()
}

/** Tests and explicit demos only; same rules as the SQL store, nothing persisted. */
@OptIn(ExperimentalTime::class)
class InMemoryQaHistoryStore : QaHistoryStore {
    private val lock = Mutex()
    private val turns = mutableListOf<QaTurn>()
    private val topics = mutableMapOf<String, TopicInterest>()
    private val chunks = mutableMapOf<String, CitedChunk>()
    private var registered = emptySet<String>()

    override suspend fun conditions(): Set<String> = lock.withLock { registered }
    override suspend fun setConditions(codes: Set<String>, now: Instant) = lock.withLock { registered = codes.toSet() }

    override suspend fun turns(now: Instant): List<QaTurn> = lock.withLock {
        val cutoff = QaRetention.cutoff(now)
        turns.filter { it.createdAt >= cutoff }.sortedWith(compareByDescending<QaTurn> { it.createdAt }.thenBy { it.id })
    }

    override suspend fun saveTurn(turn: QaTurn, retrievedTopics: List<String>) = lock.withLock {
        require(turn.id.isNotBlank() && turns.none { it.id == turn.id }) { "qa turn id" }
        turns += turn
        for (t in retrievedTopics.filter { it.isNotBlank() }) {
            val prev = topics[t]
            topics[t] = TopicInterest(t, (prev?.count ?: 0) + 1, turn.createdAt)
        }
        val cited = turn.segments.filterIsInstance<StoredSegment.Sourced>().flatMap { it.chunkIds }
        for (id in cited) {
            val prev = chunks[id]
            chunks[id] = CitedChunk(id, (prev?.count ?: 0) + 1, turn.createdAt)
        }
        if (cited.isNotEmpty()) {
            val keep = sortedChunks().take(QaRetention.MAX_CHUNKS).map { it.chunkId }.toSet()
            chunks.keys.retainAll(keep)
        }
    }

    override suspend fun deleteTurn(id: String) = lock.withLock { turns.removeAll { it.id == id }; Unit }
    override suspend fun deleteAllTurns(now: Instant) = lock.withLock { turns.clear() }
    override suspend fun purgeExpired(now: Instant): Int = lock.withLock {
        val cutoff = QaRetention.cutoff(now)
        val before = turns.size
        turns.removeAll { it.createdAt < cutoff }
        before - turns.size
    }

    override suspend fun profile(): QaProfile = lock.withLock {
        QaProfile(
            topics.values.sortedWith(compareByDescending<TopicInterest> { it.count }.thenByDescending { it.lastAt }.thenBy { it.topic }),
            sortedChunks(),
        )
    }

    override suspend fun deleteTopic(topic: String) = lock.withLock { topics.remove(topic); Unit }
    override suspend fun deleteCitedChunk(chunkId: String) = lock.withLock { chunks.remove(chunkId); Unit }
    override suspend fun clearProfile() = lock.withLock { topics.clear(); chunks.clear() }

    /** "Delete all data" in demo graphs. */
    suspend fun wipeAll() = lock.withLock { turns.clear(); topics.clear(); chunks.clear() }

    private fun sortedChunks() =
        chunks.values.sortedWith(compareByDescending<CitedChunk> { it.count }.thenByDescending { it.lastAt }.thenBy { it.chunkId })
}
