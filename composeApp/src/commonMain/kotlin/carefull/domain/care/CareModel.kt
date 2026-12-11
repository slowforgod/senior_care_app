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

/** Most running schedules (end date absent or not before today) at once (D7, checked by the engine). */
const val MAX_RUNNING_SCHEDULES = 5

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
 * Which medication schedule a record belongs to (multi-schedule 2026-12-11). [Legacy] is the original schedule from
 * before several schedules existed: its records carry no `schedule_id` on the wire and keep their old logical keys, and
 * it is always shown as "일정 1". [Id] is a schedule created since then (lowercase uuid, the wire `schedule_id`).
 */
sealed interface ScheduleId {
    data object Legacy : ScheduleId

    data class Id(val uuid: String) : ScheduleId {
        init {
            if (!scheduleUuidShape.matches(uuid)) throw carefull.domain.alarm.DomainValidationException("schedule_id_invalid")
        }
    }

    companion object {
        /** The wire value (null = absent = [Legacy]). */
        fun of(wire: String?): ScheduleId = if (wire == null) Legacy else Id(wire)
    }
}

private val scheduleUuidShape = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

/** The wire `schedule_id` of [ScheduleId] (null for the original schedule). */
val ScheduleId.wire: String? get() = (this as? ScheduleId.Id)?.uuid

/**
 * Saves one medication schedule (meals are person-level and shared). With a [period] (the app's path since 2026-12-02)
 * the alarms run every day of the period: occurrences are materialized for [scheduleDate] (today) and the next day
 * inside the period, and that schedule's alarms and future unanswered occurrences that are no longer part of it are
 * removed; other schedules and meal times are never removed by a save. [scheduleId] null = a new schedule (id derived
 * from the operation id, next display number); otherwise that schedule is changed. Without a period only
 * [scheduleDate] is planned in the original schedule (the original single-day contract, kept for existing tests).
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
    val scheduleId: ScheduleId? = null,
) : CareCommand {
    init { requireOperationId(operationId) }

    override fun canonicalBody(): String =
        "save|$operationId|$expectedGeneration|$occurredAt|$scheduleDate|${zone.id}|" +
            meals.entries.sortedBy { it.key.wire }.joinToString(",") { "${it.key.wire}=${it.value}" } + "|" +
            alarms.joinToString(",") { it.toString() } +
            (period?.let { "|period=${it.startDate}..${it.endDate ?: "open"}" } ?: "") +
            (scheduleId?.let { "|schedule=${it.wire ?: "legacy"}" } ?: "")
}

/**
 * "이 일정 알람 지우기" (D2): the schedule's period and alarms and its occurrences that have not rung yet and were not
 * answered are tombstoned; answered or past occurrences stay as history. Meal times are not touched.
 */
@OptIn(ExperimentalTime::class)
data class DeleteScheduleCommand(
    override val operationId: String,
    override val expectedGeneration: Long,
    override val occurredAt: Instant,
    val scheduleId: ScheduleId,
) : CareCommand {
    init { requireOperationId(operationId) }

    override fun canonicalBody(): String = "delete_schedule|$operationId|$expectedGeneration|$occurredAt|${scheduleId.wire ?: "legacy"}"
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

/**
 * A result chosen on a notification action for the time slot [slotKey] (the request id's alarm key, e.g.
 * `alarm:fixed_time:08:00`) that fired at [firedAt]. Recorded on every not yet answered dose of that slot (design §5.3).
 */
@OptIn(ExperimentalTime::class)
data class RecordAlarmResultCommand(
    val operationId: String,
    val occurredAt: Instant,
    val slotKey: String,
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
    /** The schedule of the result payload. Not in [CareSnapshot.schedules] = a deleted schedule ("지운 일정"). */
    val scheduleId: ScheduleId = ScheduleId.Legacy,
)

/**
 * One medication schedule as the screen and the notification planner see it. [no] is the display number ("일정 N"),
 * never an identity (two schedules can share it after a merge). [period] is null only for the original schedule saved
 * through the single-day contract (no period record; nothing is planned for it). [ended] = the end date is before today.
 */
data class ScheduleView(
    val id: ScheduleId,
    val no: Int,
    val period: MedicationPeriod?,
    val alarms: List<AlarmEntry>,
    val ended: Boolean,
)

data class CareSnapshot(
    val generation: Long,
    val meals: List<MealEntry>,
    val occurrences: List<OccurrenceEntry>,
    /** By display number, then id. A schedule id without a period record (an orphan after a merge) is not listed. */
    val schedules: List<ScheduleView> = emptyList(),
) {
    companion object {
        val Empty = CareSnapshot(0, emptyList(), emptyList())
    }
}
