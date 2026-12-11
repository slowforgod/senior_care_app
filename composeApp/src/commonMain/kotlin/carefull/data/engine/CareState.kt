package carefull.data.engine

import carefull.contract.SyncEvent
import carefull.contract.SyncPayload
import carefull.core.hash.Sha256
import carefull.domain.care.MutationReceipt
import kotlinx.datetime.LocalDate
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Internal occurrence link (not part of the wire contract). */
data class OccurrenceMeta(val alarmKey: String, val mealDate: LocalDate, val zoneId: String)

@OptIn(ExperimentalTime::class)
data class RecordCurrent(
    val recordId: String,
    val revision: Long,
    val payload: SyncPayload,
    val logicalKey: String?,
    val meta: OccurrenceMeta?,
    val updatedAt: Instant,
)

@OptIn(ExperimentalTime::class)
data class HistoryEntry(val recordId: String, val revision: Long, val payload: SyncPayload, val actor: String, val at: Instant)

/** Receipts hold identity + fingerprint only, never a copy of the payload. */
data class EventReceipt(val fingerprint: String, val recordId: String, val revision: Long)

data class CommandReceipt(val commandFingerprint: String, val receipt: MutationReceipt)

/** Everything the care engine reads and writes in one transaction. Immutable: a transition is a new value. */
@OptIn(ExperimentalTime::class)
data class CareState(
    val generation: Long = 0,
    val records: Map<String, RecordCurrent> = emptyMap(),
    val history: List<HistoryEntry> = emptyList(),
    val eventReceipts: Map<String, EventReceipt> = emptyMap(),
    val commandReceipts: Map<String, CommandReceipt> = emptyMap(),
    val outbox: List<SyncEvent> = emptyList(),
    /** record_id -> last revision at the time of deletion (permanent fence). */
    val fences: Map<String, Long> = emptyMap(),
) {
    companion object {
        val Empty = CareState()
    }
}

/** The wire `schedule_id` of a payload (null = the original schedule; meal times belong to no schedule). */
internal fun scheduleIdOf(p: SyncPayload): String? = when (p) {
    is SyncPayload.MedicationPeriod -> p.scheduleId
    is SyncPayload.AlarmRelative -> p.scheduleId
    is SyncPayload.AlarmFixed -> p.scheduleId
    is SyncPayload.MedicationResult -> p.scheduleId
    is SyncPayload.MealTime -> null
}

/**
 * Local logical-key prefix of a schedule's period and alarm records (design §4.1, never on the wire): the original
 * schedule keeps its old keys (`period`, `alarm:…`, `occ:alarm:…`), schedule `s` uses `s:<id>:period`, `s:<id>:alarm:…`
 * and `occ:s:<id>:alarm:…`, so a v6 store needs no rewrite.
 */
internal fun schedulePrefix(scheduleId: String?): String = if (scheduleId == null) "" else "s:$scheduleId:"

/**
 * Whether [key] is a logical key whose schedule prefix matches [scheduleId] (period, alarm or occurrence keys only).
 * Meal keys and keys of another schedule are not.
 */
internal fun keyMatchesSchedule(key: String, scheduleId: String?): Boolean {
    val rest = key.removePrefix("occ:")
    return if (scheduleId == null) !rest.startsWith("s:") else rest.startsWith(schedulePrefix(scheduleId))
}

/** Deterministic UUID from (operationId, label) so a retried command regenerates identical ids. */
internal fun derivedUuid(operationId: String, label: String): String {
    val hex = Sha256.hexDigest("$operationId|$label".encodeToByteArray()).substring(0, 32).toCharArray()
    hex[12] = '5'
    hex[16] = "89ab"[hex[16].digitToInt(16) and 3]
    val s = hex.concatToString()
    return "${s.substring(0, 8)}-${s.substring(8, 12)}-${s.substring(12, 16)}-${s.substring(16, 20)}-${s.substring(20, 32)}"
}
