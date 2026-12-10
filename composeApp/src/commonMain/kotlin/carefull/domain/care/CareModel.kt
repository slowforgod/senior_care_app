package carefull.domain.care

import carefull.contract.MealSlot
import carefull.contract.SystemStatus
import carefull.contract.UserResult
import carefull.core.hash.Sha256
import carefull.domain.alarm.AlarmSetting
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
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
 * Saves one pill envelope (약봉투): its period, alarms and the meal/bedtime times they use. [scheduleId] null makes a
 * new envelope (next unused number); otherwise that envelope's alarms and period are replaced (its alarms and future
 * unanswered doses that are no longer part of it are removed). Occurrences are materialized for [scheduleDate] (today)
 * and the next day inside the period, never in the past. Meal/bedtime times are the person's (D7): [meals] are
 * upserted and every envelope's future unanswered doses on a changed slot are recalculated; other meal times stay.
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
    val period: MedicationPeriod,
    /** The envelope to replace; null = a new envelope. */
    val scheduleId: String? = null,
) : CareCommand {
    init { requireOperationId(operationId) }

    override fun canonicalBody(): String =
        "save|$operationId|$expectedGeneration|$occurredAt|$scheduleDate|${zone.id}|" +
            meals.entries.sortedBy { it.key.wire }.joinToString(",") { "${it.key.wire}=${it.value}" } + "|" +
            alarms.joinToString(",") { it.toString() } +
            "|period=${period.startDate}..${period.endDate ?: "open"}" +
            (scheduleId?.let { "|schedule=${it.lowercase()}" } ?: "")
}

/**
 * Changes only the person's meal/bedtime times (AC-10): every envelope's future, unanswered doses on a changed slot get
 * the new time (a new time already past removes that dose); answered or past doses never change.
 */
@OptIn(ExperimentalTime::class)
data class SaveMealTimesCommand(
    override val operationId: String,
    override val expectedGeneration: Long,
    override val occurredAt: Instant,
    val zone: TimeZone,
    val meals: Map<MealSlot, LocalTime>,
) : CareCommand {
    init {
        requireOperationId(operationId)
        if (meals.isEmpty()) throw carefull.domain.alarm.DomainValidationException("meal_times_empty")
    }

    override fun canonicalBody(): String =
        "meals|$operationId|$expectedGeneration|$occurredAt|${zone.id}|" +
            meals.entries.sortedBy { it.key.wire }.joinToString(",") { "${it.key.wire}=${it.value}" }
}

/**
 * `이 약봉투 지우기` (AC-19): the envelope's period, alarms and every dose record (answered and past ones too) are
 * tombstoned in one transaction; meal/bedtime times and the other envelopes stay. Its number is never used again.
 */
@OptIn(ExperimentalTime::class)
data class DeleteScheduleCommand(
    override val operationId: String,
    override val expectedGeneration: Long,
    override val occurredAt: Instant,
    val scheduleId: String,
) : CareCommand {
    init { requireOperationId(operationId) }

    override fun canonicalBody(): String = "delete_schedule|$operationId|$expectedGeneration|$occurredAt|${scheduleId.lowercase()}"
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
 * A result chosen on a notification action that fired at [firedAt]. [alarmKeys] are the alarms the notification
 * announced (all of one envelope: merged notifications of several envelopes have no buttons, pill-envelope D-7); the
 * same result is recorded on each, in one transaction. A key from before the multi-envelope update
 * (`alarm:after_meal:breakfast`) still resolves when exactly one envelope has that alarm.
 */
@OptIn(ExperimentalTime::class)
data class RecordAlarmResultCommand(
    val operationId: String,
    val occurredAt: Instant,
    val alarmKeys: List<String>,
    val firedAt: Instant,
    val zone: TimeZone,
    val result: UserResult,
) {
    init {
        requireOperationId(operationId)
        if (alarmKeys.isEmpty() || alarmKeys.any { it.isEmpty() }) throw carefull.domain.alarm.DomainValidationException("alarm_keys_empty")
    }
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

/** One alarm of an envelope. [key] is its local alarm key (notification and dose link), [scheduleId] its envelope. */
data class AlarmEntry(
    val recordId: String,
    val setting: AlarmSetting,
    val zone: TimeZone,
    val revision: Long,
    val scheduleId: String,
    val key: String,
)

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
    /** The envelope this dose belongs to (a v1.0 record: the legacy envelope `약봉투 1`). */
    val scheduleId: String? = null,
)

enum class EnvelopeStatus { Upcoming, Active, Ended }

/**
 * One pill envelope (약봉투): its own period and alarms, numbered `약봉투 N` ([labelNumber], never reused, AC-17).
 * Meal/bedtime times are the person's and live in [CareSnapshot.meals]. No medicine name or other envelope text exists
 * anywhere in the model (AC-22).
 */
data class EnvelopeEntry(
    val scheduleId: String,
    val labelNumber: Int,
    val period: MedicationPeriod,
    val zone: TimeZone,
    val alarms: List<AlarmEntry>,
    val periodRecordId: String,
    val periodRevision: Long,
) {
    /** Upcoming before its start, Ended after its end date (alarms stop; it stays under "지난 약봉투" with its records). */
    fun status(today: LocalDate): EnvelopeStatus = when {
        today < period.startDate -> EnvelopeStatus.Upcoming
        period.endDate != null && today > period.endDate -> EnvelopeStatus.Ended
        else -> EnvelopeStatus.Active
    }

    /**
     * A dose of this envelope may ring on [today]: up to the day after its end date, because the last night's dose can
     * ring after midnight (bedtime 00:00–03:59 belongs to the night before, D-6; an after-dinner alarm can cross
     * midnight). Which doses ring is still decided per dose by its meal date being in [period].
     */
    fun mayRingOn(today: LocalDate): Boolean = period.endDate == null || today <= period.endDate.plus(1, DateTimeUnit.DAY)
}

/** Label text is made on the device from the number and the period, never stored or sent (D4). */
object EnvelopeLabels {
    /** `약봉투 2 · 12월 9일부터 7일` / `약봉투 2 · 12월 9일부터 (종료일 없음)`. */
    fun full(e: EnvelopeEntry): String {
        val start = e.period.startDate
        val from = "${short(e)} · ${start.month.ordinal + 1}월 ${start.day}일부터"
        val end = e.period.endDate ?: return "$from (종료일 없음)"
        return "$from ${start.daysUntil(end) + 1}일"
    }

    /** `약봉투 2` (notifications, lock screen). */
    fun short(e: EnvelopeEntry): String = short(e.labelNumber)

    fun short(labelNumber: Int): String = "약봉투 $labelNumber"
}

data class CareSnapshot(
    val generation: Long,
    val meals: List<MealEntry>,
    /** Envelopes by [EnvelopeEntry.labelNumber]. */
    val envelopes: List<EnvelopeEntry>,
    val occurrences: List<OccurrenceEntry>,
    /** The number the next new envelope gets (`약봉투 N`): never one used before, 1 again after `전체 삭제`. */
    val nextLabelNumber: Int = 1,
) {
    /** Every envelope's alarms. */
    val alarms: List<AlarmEntry> get() = envelopes.flatMap { it.alarms }

    fun envelope(scheduleId: String): EnvelopeEntry? = envelopes.firstOrNull { it.scheduleId == scheduleId.lowercase() }

    companion object {
        val Empty = CareSnapshot(0, emptyList(), emptyList(), emptyList())
    }
}
