package carefull.qa.history

import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** How the question was asked (spec §9: voice answers are read automatically, text answers only on request). */
enum class QaInput(val wire: String) {
    VOICE("voice"), TEXT("text");

    companion object {
        fun fromWire(s: String): QaInput = entries.firstOrNull { it.wire == s } ?: throw IllegalArgumentException("qa input")
    }
}

/**
 * One stored answer sentence (spec §6 `AnswerSegment`, storage form). A fixed notice keeps only its qa-rules code
 * (`dose_change`, `out_of_scope`, …) so revised wording applies to old turns too; its text is resolved on display.
 */
sealed interface StoredSegment {
    /** [sourceLabel] is the display label `질병관리청 · <문서명> · <개정일>` built when the answer was shown. */
    data class Sourced(val text: String, val chunkIds: List<String>, val sourceLabel: String) : StoredSegment
    data class General(val text: String) : StoredSegment
    data class Fixed(val noticeCode: String) : StoredSegment
}

/** S14 record. Only on the device, encrypted, excluded from backup, never part of `sync-event` (spec §10.8). */
@OptIn(ExperimentalTime::class)
data class QaTurn(
    val id: String,
    val createdAt: Instant,
    val question: String,
    val input: QaInput,
    val segments: List<StoredSegment>,
    /** Pipeline outcome code, e.g. `completed`, `refused`, `blocked`, `emergency`, `out_of_scope`, `unavailable`. */
    val outcome: String,
    val rulesVersion: String,
    val bundleSha256: String,
    /**
     * Set for a morning/evening check-in exchange (`checkin_morning` / `checkin_night`); [question] is then the user's
     * reply and [prompt] the question the app asked. Null for an ordinary question (and for rows saved before schema v6).
     */
    val origin: String? = null,
    val prompt: String? = null,
) {
    /**
     * A check-in exchange that was not a question to the Q&A (the everyday reply, or an emergency stop): it never goes
     * into the context sent with the next `/v1/ask` question (docs/checkin-plan.md §3: no medical answer unprompted).
     */
    val checkinOnly: Boolean get() = origin != null && outcome in CHECKIN_ONLY_OUTCOMES

    companion object {
        /** Outcome of a check-in exchange the relay (or the device) answered with the everyday reply. */
        const val CHECKIN_OUTCOME = "checkin"
        private val CHECKIN_ONLY_OUTCOMES = setOf(CHECKIN_OUTCOME, "emergency")
    }
}

/** `qa_profile` row: interest per topic, from the `field` of retrieved chunks (spec §10.8). */
@OptIn(ExperimentalTime::class)
data class TopicInterest(val topic: String, val count: Long, val lastAt: Instant)

/** `qa_profile` row: a chunk cited by a sourced sentence; only the top [QaRetention.MAX_CHUNKS] are kept. */
@OptIn(ExperimentalTime::class)
data class CitedChunk(val chunkId: String, val count: Long, val lastAt: Instant)

/** What survives deleting conversations. No question or answer text is ever in here. */
data class QaProfile(val topics: List<TopicInterest>, val chunks: List<CitedChunk>) {
    companion object {
        val Empty = QaProfile(emptyList(), emptyList())
    }
}

@OptIn(ExperimentalTime::class)
object QaRetention {
    /** Conversation retention: 7 days + manual delete (2026-11-25, MVP §11-12). */
    val TURN_RETENTION = 7.days
    const val MAX_CHUNKS = 20

    fun cutoff(now: Instant): Instant = now - TURN_RETENTION
}

/**
 * Device-only Q&A history. Every call is one transaction; storage failures throw
 * [carefull.domain.care.PersistenceException] (or [carefull.data.sql.StorageUnavailableException]).
 * "Delete all data" on the care repository also wipes everything here in the same transaction.
 */
@OptIn(ExperimentalTime::class)
interface QaHistoryStore {
    /** Newest first. Turns older than the retention window are not returned even before they are purged. */
    suspend fun turns(now: Instant): List<QaTurn>

    /**
     * Saves [turn] and, in the same transaction, counts [retrievedTopics] (one per retrieved chunk's topic) and the
     * chunk ids cited by its sourced segments into the profile.
     */
    suspend fun saveTurn(turn: QaTurn, retrievedTopics: List<String>)

    suspend fun deleteTurn(id: String)
    /** [now]: when the user deleted them (the server copy is deleted up to this time, cloud-history). */
    suspend fun deleteAllTurns(now: Instant)

    /** Deletes turns created before [QaRetention.cutoff]; returns how many. Run at app start and once a day. */
    suspend fun purgeExpired(now: Instant): Int

    suspend fun profile(): QaProfile
    suspend fun deleteTopic(topic: String)
    suspend fun deleteCitedChunk(chunkId: String)
    suspend fun clearProfile()

    /** Registered condition codes (e.g. "hypertension"); device only, never sent (T-LLM-1). */
    suspend fun conditions(): Set<String>
    suspend fun setConditions(codes: Set<String>, now: Instant)
}
