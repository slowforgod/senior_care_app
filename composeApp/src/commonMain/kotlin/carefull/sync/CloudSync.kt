package carefull.sync

import carefull.checkin.CheckinSlot
import carefull.auth.AuthException
import carefull.auth.AuthFailure
import carefull.contract.SyncEvent
import carefull.core.json.JsonValue
import carefull.data.SyncEventStore
import carefull.qa.history.QaHistoryStore
import carefull.qa.history.QaInput
import carefull.qa.history.QaTurn
import carefull.qa.history.StoredSegment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** The server's current state for restore (GET /v1/sync/records). */
data class CloudRecords(val records: List<SyncEvent>, val tombstones: Map<String, Long>, val conditions: Set<String>)

/**
 * The relay's health-data routes (relay/src/data.ts). [carefull.auth.CloudApi] in production, fakes in tests.
 * Failures are [AuthException]; [deleteConversation] treats "not found" as done.
 */
@OptIn(ExperimentalTime::class)
interface CloudBackend {
    suspend fun accountRef(token: String): String

    /** One status per event, in order (`applied`, `duplicate`, `conflict`, `rejected_*`, `invalid`). */
    suspend fun sendEvents(token: String, events: List<SyncEvent>): List<String>
    suspend fun records(token: String): CloudRecords
    suspend fun putConditions(token: String, codes: Set<String>)
    suspend fun conversations(token: String): List<JsonValue.JObject>
    suspend fun deleteConversation(token: String, turnId: String)

    /** Every turn; with [before] (device clock) only those up to it, [sentAt] being the device's clock now. */
    suspend fun deleteAllConversations(token: String, before: Instant?, sentAt: Instant)
}

/**
 * Sends this device's records to the relay and restores them on a new device (cloud-history design §4-§6, AC-S01…S06,
 * AC-H04, AC-C01, AC-O01). Everything is driven by [request]: app start, return to the foreground, a local change.
 * One run at a time; a request during a run makes it run once more. Network, server and rate-limit failures retry
 * with backoff (1 s, 5 s, 30 s, 5 min, then every 30 min at most, with jitter) for as long as the scope lives; a
 * request during the wait (the app came back to the foreground, a new local change) ends the wait at once.
 *
 * Never runs while [blocked] (a withdrawal is in progress), while an erase of the store is unfinished
 * ([CloudLocalState.erasePending], review F9: its tombstones and deletes must never be sent) or without a live session
 * ([token]); a 401 hands the token to [onRejected] (clears the session) and stops.
 *
 * Account binding: the store syncs only with the account it is bound to ([CloudLocalState.owner], GET /v1/me
 * `account_ref`). Login binds it (AuthViewModel, through DeviceData.claim); a store still unbound here (a session
 * restored from an older build) is bound to the signed-in account. A store bound to another account sends nothing
 * (the login screen does not let a second account in without erasing the first one's records).
 *
 * Restore: binding marks the restore as pending. While it is, no care record or condition of this store is sent (the
 * queued Q&A deletes are, first, so a deleted turn is not brought back): the server's records, conditions and
 * last-7-days conversations are read and merged in first (an empty store takes them as they are; a
 * store written before the first sync merges them, CareEngine.mergeSnapshot), and only then is the restore marked
 * done. A failure or a crash part-way leaves it pending and the next run merges again (records it already has are
 * kept, so a repeat changes nothing).
 *
 * A request the relay refuses as it is (400/413, [AuthFailure.REJECTED]) is not retried: that delete, the conditions
 * push or the event is set aside and counted (`parked=`), and the rest goes on, so it never holds back dose results.
 *
 * [log] gets fixed codes and counts only, never ids or content.
 */
@OptIn(ExperimentalTime::class)
class CloudSync(
    private val backend: CloudBackend,
    private val token: () -> String?,
    private val blocked: () -> Boolean,
    private val onRejected: (String) -> Unit,
    private val events: SyncEventStore,
    private val local: CloudLocalState,
    private val history: QaHistoryStore,
    private val now: () -> Instant,
    private val scope: CoroutineScope,
    private val onRestored: () -> Unit = {},
    private val log: (String) -> Unit = {},
    private val random: Random = Random.Default,
    private val sleep: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
    /** A data route answered 409 consent_version_outdated (review F12): the app asks for consent again. */
    private val onConsentOutdated: (String) -> Unit = {},
) {
    private val lock = Mutex()
    private var job: Job? = null
    private var again = false
    private val wake = Channel<Unit>(Channel.CONFLATED)

    /** Starts a run, or asks the running one to go once more. Never blocks the caller. */
    fun request() {
        scope.launch {
            lock.withLock {
                if (job?.isActive == true) {
                    again = true
                    wake.trySend(Unit)
                    return@launch
                }
                again = false
                job = scope.launch { loop() }
            }
        }
    }

    private suspend fun loop() {
        var failures = 0
        while (true) {
            when (runOnce()) {
                Outcome.Done -> {
                    failures = 0
                    val more = lock.withLock { again.also { again = false } }
                    if (!more) return
                }
                Outcome.Stop -> return
                Outcome.Retry -> {
                    // only a request made during the wait cuts it short (one made during the failed run does not)
                    lock.withLock { again = false }
                    wake.tryReceive()
                    waitOrWake(backoffMs(failures++, random))
                    lock.withLock { again = false }
                }
            }
        }
    }

    private suspend fun waitOrWake(ms: Long) = coroutineScope {
        val timer = async { sleep(ms) }
        select<Unit> {
            timer.onAwait { }
            wake.onReceive { }
        }
        timer.cancel()
    }

    internal enum class Outcome { Done, Retry, Stop }

    /** One full pass. Internal for tests. */
    internal suspend fun runOnce(): Outcome {
        if (blocked()) return Outcome.Stop
        val bearer = token() ?: return Outcome.Stop
        return try {
            if (local.erasePending()) {
                log("CLOUD_SYNC skip=erase_unfinished")
                return Outcome.Stop
            }
            if (!bound(bearer)) return Outcome.Stop
            // Q&A deletes first, so a restore never brings back a turn the user deleted and the server still had.
            val restoring = local.restorePending()
            // a delete the relay refuses stays queued until the restore is done, so a failed restore that runs again
            // still knows not to bring that turn back (review F11)
            val refused = sendTurnDeletes(bearer, keepRefused = restoring)
            var parked = refused.size
            if (restoring) {
                restore(bearer, refused)
                if (blocked()) return Outcome.Stop
                local.restoreDone()
                refused.forEach { local.clearTurnDelete(it) }
            }
            parked += sendConditions(bearer) + sendOutbox(bearer)
            if (parked > 0) log("CLOUD_SYNC parked=$parked")
            Outcome.Done
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthException) {
            when (e.reason) {
                AuthFailure.UNAUTHORIZED -> {
                    onRejected(bearer)
                    log("CLOUD_SYNC stop=unauthorized")
                    Outcome.Stop
                }
                AuthFailure.CONSENT_OUTDATED -> {
                    onConsentOutdated(bearer)
                    log("CLOUD_SYNC stop=consent_outdated")
                    Outcome.Stop
                }
                else -> {
                    log("CLOUD_SYNC retry=${e.reason.name.lowercase()}")
                    Outcome.Retry
                }
            }
        } catch (e: Exception) {
            // a local store failure: try again later (the store reports it to the screens itself)
            log("CLOUD_SYNC retry=store")
            Outcome.Retry
        }
    }

    /** True when this store syncs with the signed-in account; binds an unbound one (its restore is then pending). */
    private suspend fun bound(bearer: String): Boolean {
        val owner = local.owner()
        val ref = backend.accountRef(bearer)
        if (owner != null && owner != ref) {
            log("CLOUD_SYNC skip=account_mismatch")
            return false
        }
        if (blocked()) return false
        if (owner == null) local.bindOwner(ref)
        return true
    }

    /**
     * [refused]: delete items the relay refused: the turns they cover are not brought back from the server copy
     * (review F11), as the user deleted them on this device.
     */
    private suspend fun restore(bearer: String, refused: List<String>) {
        // Read everything first: a failed read leaves the device untouched and the next run starts the restore over.
        val server = backend.records(bearer)
        val conversations = backend.conversations(bearer)
        if (blocked()) return
        val restored = events.restoreSnapshot(server.records, server.tombstones)
            ?: events.mergeSnapshot(server.records, server.tombstones, now())
        if (local.conditionsMarker() == null && history.conditions().isEmpty() && server.conditions.isNotEmpty()) {
            local.restoreConditions(server.conditions, now())
        }
        // Turns the device already has are not saved again (the deletes it queued were sent before this read).
        val known = history.turns(now()).map { it.id.lowercase() }.toSet()
        val refusedIds = refused.filter { CloudLocalState.deleteAllCutoff(it) == null }.map { it.lowercase() }.toSet()
        val refusedUpTo = refused.mapNotNull { CloudLocalState.deleteAllCutoff(it) }.maxOrNull()
        var turns = 0
        for (obj in conversations) {
            val turn = turnFromServer(obj) ?: continue
            if (turn.id.lowercase() in known) continue
            if (turn.id.lowercase() in refusedIds || (refusedUpTo != null && turn.createdAt <= refusedUpTo)) continue
            try {
                history.saveTurn(turn, emptyList())
                turns++
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // one unreadable turn does not stop the rest
            }
        }
        log("CLOUD_SYNC restored records=$restored turns=$turns")
        onRestored()
    }

    /** Runs one server request; a [AuthFailure.REJECTED] answer returns false (the caller sets the item aside). */
    private suspend fun accepted(call: suspend () -> Unit): Boolean = try {
        call()
        true
    } catch (e: AuthException) {
        if (e.reason != AuthFailure.REJECTED) throw e
        false
    }

    /**
     * Sends the queued Q&A deletes; returns the items the relay refused. A refused item is cleared from the queue all the
     * same (it would be refused again), except with [keepRefused] (the caller clears it after the restore).
     */
    private suspend fun sendTurnDeletes(bearer: String, keepRefused: Boolean): List<String> {
        val parked = mutableListOf<String>()
        for (item in local.pendingTurnDeletes()) {
            val cutoff = CloudLocalState.deleteAllCutoff(item)
            val sent = when {
                cutoff == null -> accepted { backend.deleteConversation(bearer, item) }
                cutoff == Instant.DISTANT_FUTURE -> accepted { backend.deleteAllConversations(bearer, null, now()) }
                else -> {
                    val sentAt = now()
                    accepted { backend.deleteAllConversations(bearer, minOf(cutoff, sentAt), sentAt) }
                }
            }
            if (!sent) parked += item
            if (sent || !keepRefused) local.clearTurnDelete(item)
        }
        return parked
    }

    private suspend fun sendConditions(bearer: String): Int {
        val marker = local.conditionsMarker() ?: return 0
        val sent = accepted { backend.putConditions(bearer, history.conditions()) }
        local.clearConditionsMarker(marker)
        return if (sent) 0 else 1
    }

    private suspend fun sendOutbox(bearer: String): Int {
        var applied = 0
        var dropped = 0
        var parked = 0
        // after a refused batch, events go one by one so only the event the relay refuses is set aside
        var size = BATCH
        while (true) {
            if (blocked()) break
            val batch = events.pending(size)
            if (batch.isEmpty()) break
            val statuses = try {
                backend.sendEvents(bearer, batch)
            } catch (e: AuthException) {
                if (e.reason != AuthFailure.REJECTED) throw e
                if (batch.size > 1) {
                    size = 1
                    continue
                }
                parked++
                events.acknowledge(setOf(batch.single().eventId))
                continue
            }
            if (statuses.size != batch.size) throw AuthException(AuthFailure.PROTOCOL)
            // Every status is final for its event: applied/duplicate are on the server; the others will never be
            // accepted as they are (counted, content never logged).
            statuses.forEach { if (it == "applied" || it == "duplicate") applied++ else dropped++ }
            events.acknowledge(batch.map { it.eventId }.toSet())
        }
        if (applied + dropped > 0) log("CLOUD_SYNC sent=$applied dropped=$dropped")
        return parked
    }

    companion object {
        const val BATCH = 50
        private val STEPS_MS = longArrayOf(1_000, 5_000, 30_000, 300_000)
        private const val CAP_MS = 30 * 60_000L

        /** 1 s, 5 s, 30 s, 5 min, then 30 min; each with up to +25 % jitter. */
        fun backoffMs(failures: Int, random: Random): Long {
            val base = if (failures < STEPS_MS.size) STEPS_MS[failures] else CAP_MS
            return base + random.nextLong(0, base / 4 + 1)
        }

        /**
         * A server turn (GET /v1/conversations) as a device turn: the lines the user saw become segments, the source
         * label is rebuilt from the stored source metadata. Null for a turn without anything to show.
         */
        fun turnFromServer(obj: JsonValue.JObject): QaTurn? {
            val m = obj.members
            val id = (m["turn_id"] as? JsonValue.JString)?.value ?: return null
            val createdMs = (m["created_at"] as? JsonValue.JNumber)?.lexeme?.toLongOrNull() ?: return null
            val question = (m["question"] as? JsonValue.JString)?.value ?: return null
            val outcome = when (val o = (m["outcome"] as? JsonValue.JString)?.value) {
                "answered" -> "completed"
                "refused", "emergency", "out_of_scope", "blocked", "incomplete", QaTurn.CHECKIN_OUTCOME -> o
                else -> return null
            }
            // A check-in reply (relay `checkin: {slot, prompt}`, docs/checkin-plan.md §4): the question the app asked.
            val checkin = (m["checkin"] as? JsonValue.JObject)?.members?.let { c ->
                val slot = CheckinSlot.fromWire((c["slot"] as? JsonValue.JString)?.value)
                val prompt = (c["prompt"] as? JsonValue.JString)?.value?.takeIf { it.isNotBlank() }
                if (slot != null && prompt != null) slot to prompt else null
            }
            if (outcome == QaTurn.CHECKIN_OUTCOME && checkin == null) return null
            val lines = (m["lines"] as? JsonValue.JArray)?.items?.mapNotNull { (it as? JsonValue.JObject)?.members } ?: return null
            val sources = lines.firstOrNull { (it["t"] as? JsonValue.JString)?.value == "sources" }
                ?.let { (it["chunks"] as? JsonValue.JArray)?.items?.mapNotNull { c -> (c as? JsonValue.JObject)?.members } }
                .orEmpty()
            fun str(map: Map<String, JsonValue>, key: String) = (map[key] as? JsonValue.JString)?.value
            var segments = mutableListOf<StoredSegment>()
            for (line in lines) {
                when (str(line, "t")) {
                    "stop" -> (line["notice"] as? JsonValue.JObject)?.members?.let { n -> str(n, "code")?.let { segments += StoredSegment.Fixed(it) } }
                    "sourced" -> {
                        val text = str(line, "text") ?: continue
                        val ids = (line["ids"] as? JsonValue.JArray)?.items?.mapNotNull { (it as? JsonValue.JString)?.value }.orEmpty()
                        val source = sources.firstOrNull { str(it, "id") == ids.firstOrNull() }
                        val label = if (source == null) "질병관리청" else
                            listOfNotNull(str(source, "publisher"), str(source, "title"), str(source, "updated")).joinToString(" · ")
                        segments += StoredSegment.Sourced(text, ids, label)
                    }
                    "general" -> str(line, "text")?.let { segments += StoredSegment.General(it) }
                    "refuse" -> str(line, "type")?.let { segments = mutableListOf(StoredSegment.Fixed(it)) }
                    "notice" -> str(line, "code")?.let { segments += StoredSegment.Fixed(it) }
                }
            }
            if (segments.isEmpty()) return null
            return QaTurn(
                id, Instant.fromEpochMilliseconds(createdMs), question, QaInput.TEXT, segments, outcome, RESTORED, RESTORED,
                checkin?.first?.origin, checkin?.second,
            )
        }

        /** rules_version / bundle_sha256 of a restored turn (the server copy does not carry them). */
        const val RESTORED = "restored"
    }
}
