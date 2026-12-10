package carefull.domain.care

import carefull.contract.MealSlot
import carefull.contract.SystemStatus
import carefull.contract.UserResult
import carefull.core.hash.Sha256
import carefull.domain.alarm.AlarmSetting
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Synthetic actor for every internal record (no auth, no real UID, no Google data). */
const val DEVELOPER_FIXTURE_ACTOR = "developer_fixture"

private val operationIdShape = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

private fun requireOperationId(id: String) {
    if (!operationIdShape.matches(id)) throw carefull.domain.alarm.DomainValidationException("operation_id_invalid")
}

/** One atomic user action. The same command object is reused when retrying the same action. */
sealed interface CareCommand {
    val operationId: String
    val expectedGeneration: Long
    val occurredAt: Instant

    /** Stable text of every field that defines the command body (used for retry vs. conflict detection). */
    fun canonicalBody(): String

    fun fingerprint(): String = Sha256.hexDigest(canonicalBody().encodeToByteArray())
}

/** Medication period: alarms run every day from [startDate] through [endDate] (inclusive); null [endDate] = no end. */
data class MedicationPeriod(val startDate: LocalDate, val endDate: LocalDate?) {
    init {
        if (endDate != null && endDate < startDate) throw carefull.domain.alarm.DomainValidationException("period_end_before_start")
    }

    operator fun contains(date: LocalDate): Boolean = date >= startDate && (endDate == null || date <= endDate)
}

/**
 * Saves meals + alarms. With a [period] (the app's path since 2026-12-02) the alarms run every day of the period:
 * occurrences are materialized for [scheduleDate] (today) and the next day inside the period, and meals/alarms/future
 * occurrences that are no longer part of the schedule are removed. Without a period only [scheduleDate] is planned
 * (the original single-day contract, kept for existing callers and tests).
 */
@OptIn(ExperimentalTime::class)
data class SaveScheduleCommand(
    override val operationId: String,
    override val expectedGeneration: Long,
    override val occurredAt: Instant,
    val scheduleDate: LocalDate,
    val zone: TimeZone,
    val meals: Map<MealSlot, LocalTime>,
    val alarms: List<AlarmSetting>,
    val period: MedicationPeriod? = null,
) : CareCommand {
    init { requireOperationId(operationId) }

    override fun canonicalBody(): String =
        "save|$operationId|$expectedGeneration|$occurredAt|$scheduleDate|${zone.id}|" +
            meals.entries.sortedBy { it.key.wire }.joinToString(",") { "${it.key.wire}=${it.value}" } + "|" +
            alarms.joinToString(",") { it.toString() } +
            (period?.let { "|period=${it.startDate}..${it.endDate ?: "open"}" } ?: "")
}

@OptIn(ExperimentalTime::class)
data class RecordResultCommand(
    override val operationId: String,
    override val expectedGeneration: Long,
    override val occurredAt: Instant,
    val occurrenceRecordId: String,
    val result: UserResult,
) : CareCommand {
    init { requireOperationId(operationId) }

    override fun canonicalBody(): String = "result|$operationId|$expectedGeneration|$occurredAt|$occurrenceRecordId|${result.wire}"
}

/** App start / foreground maintenance of a period schedule (see `CareEngine.refreshOccurrences`). */
@OptIn(ExperimentalTime::class)
data class RefreshOccurrencesCommand(
    val operationId: String,
    val occurredAt: Instant,
    val zone: TimeZone,
    /** null = unknown / not asked yet (statuses are left as they are). */
    val notificationsAllowed: Boolean?,
) {
    init { requireOperationId(operationId) }
}

/** A result chosen on a notification action for the alarm [alarmKey] that fired at [firedAt]. */
@OptIn(ExperimentalTime::class)
data class RecordAlarmResultCommand(
    val operationId: String,
    val occurredAt: Instant,
    val alarmKey: String,
    val firedAt: Instant,
    val zone: TimeZone,
    val result: UserResult,
) {
    init { requireOperationId(operationId) }
}

@OptIn(ExperimentalTime::class)
data class DeleteAllCommand(
    override val operationId: String,
    override val expectedGeneration: Long,
    override val occurredAt: Instant,
) : CareCommand {
    init { requireOperationId(operationId) }

    override fun canonicalBody(): String = "delete_all|$operationId|$expectedGeneration|$occurredAt"
}

data class MutationReceipt(
    val operationId: String,
    val generationAfter: Long,
    val changedRecordIds: List<String>,
)

enum class RejectionReason {
    GenerationMismatch, CommandConflict, ValidationFailed, RecordNotFound, RecordTerminated,
}

sealed interface MutationResult {
    data class Success(val receipt: MutationReceipt) : MutationResult
    data class Rejected(val reason: RejectionReason, val code: String) : MutationResult
}

/** Storage/platform failure (commit failed, cancelled before commit). Distinct from a rule rejection. */
class PersistenceException(val stage: String, cause: Throwable? = null) : Exception("persistence failure at $stage", cause)

data class MealEntry(val recordId: String, val slot: MealSlot, val localTime: LocalTime, val zone: TimeZone, val revision: Long)

data class AlarmEntry(val recordId: String, val setting: AlarmSetting, val zone: TimeZone, val revision: Long)

@OptIn(ExperimentalTime::class)
data class OccurrenceEntry(
    val recordId: String,
    val scheduledAt: Instant,
    val zone: TimeZone,
    val systemStatus: SystemStatus,
    val userResult: UserResult?,
    val revision: Long,
    val alarmRecordId: String?,
    val mealDate: LocalDate?,
)

data class CareSnapshot(
    val generation: Long,
    val meals: List<MealEntry>,
    val alarms: List<AlarmEntry>,
    val occurrences: List<OccurrenceEntry>,
    val period: MedicationPeriod? = null,
) {
    companion object {
        val Empty = CareSnapshot(0, emptyList(), emptyList(), emptyList())
    }
}
