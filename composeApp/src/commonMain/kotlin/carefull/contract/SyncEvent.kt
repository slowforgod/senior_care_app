package carefull.contract

import carefull.core.hash.Sha256
import carefull.core.json.JsonSyntaxException
import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Strict-contract violation. Never carries payload text, keys or SQL (privacy: error messages are technical only). */
class ContractException(val path: String, val reason: String) : Exception("$path: $reason")

const val MAX_SAFE_INTEGER = 9007199254740991L

/**
 * Reserved schedule id of the legacy envelope (`약봉투 1`): every v1.0 period/alarm/result belongs to it (pill-envelope
 * design T1 §4.6). New envelopes get their own id; the app keeps using this one for the migrated single schedule.
 */
const val LEGACY_SCHEDULE_ID = "00000000-0000-4000-8000-000000000001"

/** Largest envelope label number (`약봉투 N`) and envelope counter value. */
const val MAX_ENVELOPE_NO = 9999

/**
 * Wire version. v1.1 (2026-12-09, pill-envelope schedules) adds `schedule_id`, `envelope_no`, `envelope_counter`,
 * `meal_slot: bedtime` and after-meal offset 0. v1.0 events are still read (and accepted by the relay).
 */
enum class SchemaVersion(val wire: String) {
    V1_0("1.0"), V1_1("1.1");

    companion object {
        fun fromWire(path: String, v: String) = entries.firstOrNull { it.wire == v } ?: throw ContractException(path, "unsupported version")
    }
}

enum class MealSlot(val wire: String) {
    /** [Bedtime] is the person's bedtime (v1.1 only): meal_time and before-bedtime alarms. */
    Breakfast("breakfast"), Lunch("lunch"), Dinner("dinner"), Bedtime("bedtime");

    companion object {
        fun fromWire(path: String, v: String) = entries.firstOrNull { it.wire == v } ?: throw ContractException(path, "unknown enum")
    }
}

enum class AlarmType(val wire: String) {
    BeforeMeal("before_meal"), AfterMeal("after_meal"), FixedTime("fixed_time");

    companion object {
        fun fromWire(path: String, v: String) = entries.firstOrNull { it.wire == v } ?: throw ContractException(path, "unknown enum")
    }
}

enum class SystemStatus(val wire: String) {
    Scheduled("scheduled"), Responded("responded"), NoResponse("no_response"), NotificationFailed("notification_failed");

    companion object {
        fun fromWire(path: String, v: String) = entries.firstOrNull { it.wire == v } ?: throw ContractException(path, "unknown enum")
    }
}

enum class UserResult(val wire: String) {
    Taken("taken"), Skipped("skipped"), Unsure("unsure");

    companion object {
        fun fromWire(path: String, v: String) = entries.firstOrNull { it.wire == v } ?: throw ContractException(path, "unknown enum")
    }
}

enum class Operation(val wire: String) {
    Upsert("upsert"), DeleteTombstone("delete_tombstone");

    companion object {
        fun fromWire(path: String, v: String) = entries.firstOrNull { it.wire == v } ?: throw ContractException(path, "unknown enum")
    }
}

/** RFC3339 timestamp with the original text kept so encode never re-normalizes offset/fraction. */
@OptIn(ExperimentalTime::class)
class WireTimestamp private constructor(val raw: String, val instant: Instant) {
    override fun equals(other: Any?) = other is WireTimestamp && other.raw == raw
    override fun hashCode() = raw.hashCode()
    override fun toString() = raw

    companion object {
        private val shape = Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]{1,9})?(Z|[+-][0-9]{2}:[0-9]{2})$")

        fun parse(path: String, raw: String): WireTimestamp {
            if (!shape.matches(raw)) throw ContractException(path, "bad timestamp")
            val instant = try {
                Instant.parse(raw)
            } catch (e: IllegalArgumentException) {
                throw ContractException(path, "bad timestamp")
            }
            return WireTimestamp(raw, instant)
        }
    }
}

private val uuidShape = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
private val localTimeShape = Regex("^([01][0-9]|2[0-3]):[0-5][0-9]$")
private val zoneShape = Regex("^(UTC|[A-Za-z][A-Za-z0-9_+-]*(/[A-Za-z0-9_+-]+)+)$")

internal fun requireUuid(path: String, v: String) {
    if (!uuidShape.matches(v)) throw ContractException(path, "bad uuid")
}

internal fun requireScheduleId(path: String, v: String?) {
    if (v != null) requireUuid(path, v)
}

internal fun requireLocalTime(path: String, v: String) {
    if (!localTimeShape.matches(v)) throw ContractException(path, "bad local time")
}

private val localDateShape = Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}$")

internal fun requireLocalDate(path: String, v: String): LocalDate {
    if (!localDateShape.matches(v)) throw ContractException(path, "bad local date")
    return try {
        LocalDate.parse(v)
    } catch (e: IllegalArgumentException) {
        throw ContractException(path, "bad local date")
    }
}

internal fun requireZone(path: String, v: String) {
    if (!zoneShape.matches(v)) throw ContractException(path, "bad time zone")
    try {
        TimeZone.of(v)
    } catch (e: IllegalArgumentException) {
        throw ContractException(path, "unknown time zone")
    }
}

/**
 * Foundation upsert payloads. disease_selection / delivery_event are known later types and are rejected here.
 * `medication_period` (2026-12-02) is an additive v1.0 type: the medication period the daily alarms run in.
 * v1.1: [scheduleId] (the pill envelope) on period, alarms and results; null = a v1.0 payload of the legacy envelope.
 * Which fields a version needs is checked once, in [SyncEvent]'s init.
 */
sealed interface SyncPayload {
    /**
     * Medication period of one envelope: [startDate]..[endDate] (both local dates, inclusive); a null [endDate] means
     * "no end date". [envelopeNo] is the `약봉투 N` number (v1.1); the label text itself is never sent.
     */
    data class MedicationPeriod(
        val startDate: String,
        val endDate: String?,
        val timeZone: String,
        val scheduleId: String? = null,
        val envelopeNo: Int? = null,
    ) : SyncPayload {
        init {
            val start = requireLocalDate("payload.start_date", startDate)
            if (endDate != null && requireLocalDate("payload.end_date", endDate) < start) {
                throw ContractException("payload.end_date", "end before start")
            }
            requireZone("payload.time_zone", timeZone)
            requireScheduleId("payload.schedule_id", scheduleId)
            if (envelopeNo != null && (envelopeNo < 1 || envelopeNo > MAX_ENVELOPE_NO)) throw ContractException("payload.envelope_no", "out of range")
        }
    }

    data class MealTime(val mealSlot: MealSlot, val localTime: String, val timeZone: String) : SyncPayload {
        init {
            requireLocalTime("payload.local_time", localTime)
            requireZone("payload.time_zone", timeZone)
        }
    }

    /**
     * Before/after a meal, or before bedtime ([MealSlot.Bedtime] with [AlarmType.BeforeMeal] only). Offset 0 is
     * "right after the meal" and exists only for [AlarmType.AfterMeal] (v1.1; v1.0 needs >= 1, checked in [SyncEvent]).
     */
    data class AlarmRelative(
        val alarmType: AlarmType,
        val mealSlot: MealSlot,
        val offsetMinutes: Long,
        val timeZone: String,
        val scheduleId: String? = null,
    ) : SyncPayload {
        init {
            if (alarmType == AlarmType.FixedTime) throw ContractException("payload.alarm_type", "relative alarm needs before/after")
            if (offsetMinutes < 0 || offsetMinutes > MAX_SAFE_INTEGER) throw ContractException("payload.offset_minutes", "out of range")
            if (offsetMinutes == 0L && alarmType != AlarmType.AfterMeal) throw ContractException("payload.offset_minutes", "out of range")
            if (mealSlot == MealSlot.Bedtime && alarmType != AlarmType.BeforeMeal) throw ContractException("payload.meal_slot", "bedtime needs before_meal")
            requireZone("payload.time_zone", timeZone)
            requireScheduleId("payload.schedule_id", scheduleId)
        }
    }

    data class AlarmFixed(val localTime: String, val timeZone: String, val scheduleId: String? = null) : SyncPayload {
        init {
            requireLocalTime("payload.local_time", localTime)
            requireZone("payload.time_zone", timeZone)
            requireScheduleId("payload.schedule_id", scheduleId)
        }
    }

    data class MedicationResult(
        val scheduledAt: WireTimestamp,
        val systemStatus: SystemStatus,
        val userResult: UserResult?,
        val scheduleId: String? = null,
    ) : SyncPayload {
        init {
            if ((systemStatus == SystemStatus.Responded) != (userResult != null)) {
                throw ContractException("payload.user_result", "user_result only with responded")
            }
            requireScheduleId("payload.schedule_id", scheduleId)
        }
    }

    /** Highest envelope number used so far (v1.1, person level): numbers are not reused after a per-envelope delete. */
    data class EnvelopeCounter(val lastNumber: Int) : SyncPayload {
        init {
            if (lastNumber < 1 || lastNumber > MAX_ENVELOPE_NO) throw ContractException("payload.last_number", "out of range")
        }
    }
}

/** The envelope a payload belongs to: its v1.1 schedule id, [LEGACY_SCHEDULE_ID] for v1.0, null for person-level records. */
val SyncPayload.effectiveScheduleId: String?
    get() = when (this) {
        is SyncPayload.MedicationPeriod -> scheduleId ?: LEGACY_SCHEDULE_ID
        is SyncPayload.AlarmRelative -> scheduleId ?: LEGACY_SCHEDULE_ID
        is SyncPayload.AlarmFixed -> scheduleId ?: LEGACY_SCHEDULE_ID
        is SyncPayload.MedicationResult -> scheduleId ?: LEGACY_SCHEDULE_ID
        is SyncPayload.MealTime, is SyncPayload.EnvelopeCounter -> null
    }?.lowercase()

/**
 * A validated event: every construction path (decode or direct) runs the same invariants.
 * [schemaVersion] defaults to v1.0 until the multi-envelope engine (pill-envelope T2) writes v1.1 explicitly.
 */
data class SyncEvent(
    val eventId: String,
    val recordId: String,
    val revision: Long,
    val operation: Operation,
    val occurredAt: WireTimestamp,
    val payload: SyncPayload?,
    val schemaVersion: SchemaVersion = SchemaVersion.V1_0,
) {
    init {
        requireUuid("event_id", eventId)
        requireUuid("record_id", recordId)
        if (revision < 1 || revision > MAX_SAFE_INTEGER) throw ContractException("revision", "out of range")
        when (operation) {
            Operation.Upsert -> if (payload == null) throw ContractException("payload", "upsert needs payload")
            Operation.DeleteTombstone -> if (payload != null) throw ContractException("payload", "tombstone payload must be null")
        }
        if (payload != null) checkVersion(payload)
    }

    private fun checkVersion(p: SyncPayload) {
        val scheduleId = when (p) {
            is SyncPayload.MedicationPeriod -> p.scheduleId
            is SyncPayload.AlarmRelative -> p.scheduleId
            is SyncPayload.AlarmFixed -> p.scheduleId
            is SyncPayload.MedicationResult -> p.scheduleId
            is SyncPayload.MealTime, is SyncPayload.EnvelopeCounter -> null
        }
        val scheduled = p !is SyncPayload.MealTime && p !is SyncPayload.EnvelopeCounter
        when (schemaVersion) {
            SchemaVersion.V1_0 -> {
                if (p is SyncPayload.EnvelopeCounter) throw ContractException("payload.type", "unknown or unsupported type")
                if (scheduleId != null) throw ContractException("payload", "unknown field")
                if (p is SyncPayload.MedicationPeriod && p.envelopeNo != null) throw ContractException("payload", "unknown field")
                if (p is SyncPayload.MealTime && p.mealSlot == MealSlot.Bedtime) throw ContractException("payload.meal_slot", "unknown enum")
                if (p is SyncPayload.AlarmRelative && p.mealSlot == MealSlot.Bedtime) throw ContractException("payload.meal_slot", "unknown enum")
                if (p is SyncPayload.AlarmRelative && p.offsetMinutes < 1) throw ContractException("payload.offset_minutes", "out of range")
            }
            SchemaVersion.V1_1 -> {
                if (scheduled && scheduleId == null) throw ContractException("payload.schedule_id", "missing field")
                if (p is SyncPayload.MedicationPeriod && p.envelopeNo == null) throw ContractException("payload.envelope_no", "missing field")
            }
        }
    }

    companion object {
        /** The original wire version (kept for callers that name it). */
        const val SCHEMA_VERSION = "1.0"
    }
}

object SyncEventCodec {
    fun decode(text: String): SyncEvent {
        val root = try {
            StrictJson.parse(text)
        } catch (e: JsonSyntaxException) {
            throw ContractException("$", "not valid json")
        }
        return fromJson(root)
    }

    fun fromJson(root: JsonValue): SyncEvent {
        val obj = root as? JsonValue.JObject ?: throw ContractException("$", "expected object")
        val fields = obj.members
        requireExactKeys("$", fields.keys, ENVELOPE_KEYS, ENVELOPE_KEYS)
        val version = SchemaVersion.fromWire("schema_version", string("schema_version", fields))
        val operation = Operation.fromWire("operation", string("operation", fields))
        val payloadJson = fields.getValue("payload")
        val payload = when (operation) {
            Operation.DeleteTombstone -> {
                if (payloadJson != JsonValue.JNull) throw ContractException("payload", "tombstone payload must be null")
                null
            }
            Operation.Upsert -> decodePayload(payloadJson, version)
        }
        return SyncEvent(
            eventId = string("event_id", fields),
            recordId = string("record_id", fields),
            revision = integer("revision", fields),
            operation = operation,
            occurredAt = WireTimestamp.parse("occurred_at", string("occurred_at", fields)),
            payload = payload,
            schemaVersion = version,
        )
    }

    fun encode(event: SyncEvent): String = StrictJson.write(toJson(event))

    fun toJson(event: SyncEvent): JsonValue {
        val m = LinkedHashMap<String, JsonValue>()
        m["schema_version"] = JsonValue.JString(event.schemaVersion.wire)
        m["event_id"] = JsonValue.JString(event.eventId)
        m["record_id"] = JsonValue.JString(event.recordId)
        m["revision"] = JsonValue.JNumber(event.revision.toString())
        m["operation"] = JsonValue.JString(event.operation.wire)
        m["occurred_at"] = JsonValue.JString(event.occurredAt.raw)
        m["payload"] = event.payload?.let(::payloadJson) ?: JsonValue.JNull
        return JsonValue.JObject(m)
    }

    private val ENVELOPE_KEYS = setOf("schema_version", "event_id", "record_id", "revision", "operation", "occurred_at", "payload")

    /** v1.1 adds `schedule_id` to period/alarm/result and `envelope_no` to the period; v1.0 rejects them as unknown. */
    private fun decodePayload(json: JsonValue, version: SchemaVersion): SyncPayload {
        val obj = json as? JsonValue.JObject ?: throw ContractException("payload", "expected object")
        val f = obj.members
        val v11 = version == SchemaVersion.V1_1
        val sid = if (v11) setOf("schedule_id") else emptySet()
        fun scheduleId() = if (v11) string("payload.schedule_id", f, "schedule_id") else null
        return when (string("payload.type", f, "type")) {
            "meal_time" -> {
                requireExactKeys("payload", f.keys, setOf("type", "meal_slot", "local_time", "time_zone"), setOf("type", "meal_slot", "local_time", "time_zone"))
                SyncPayload.MealTime(
                    MealSlot.fromWire("payload.meal_slot", string("payload.meal_slot", f, "meal_slot")),
                    string("payload.local_time", f, "local_time"),
                    string("payload.time_zone", f, "time_zone"),
                )
            }
            "alarm_setting" -> decodeAlarm(f, sid, scheduleId())
            "medication_period" -> {
                val env = if (v11) setOf("envelope_no") else emptySet()
                requireExactKeys("payload", f.keys, setOf("type", "start_date", "time_zone") + sid + env, setOf("type", "start_date", "end_date", "time_zone") + sid + env)
                SyncPayload.MedicationPeriod(
                    string("payload.start_date", f, "start_date"),
                    if ("end_date" in f) string("payload.end_date", f, "end_date") else null,
                    string("payload.time_zone", f, "time_zone"),
                    scheduleId(),
                    if (v11) envelopeNumber("payload.envelope_no", f, "envelope_no") else null,
                )
            }
            "medication_result" -> {
                val status = SystemStatus.fromWire("payload.system_status", string("payload.system_status", f, "system_status"))
                val required = mutableSetOf("type", "scheduled_at", "system_status")
                if (status == SystemStatus.Responded) required += "user_result"
                required += sid
                requireExactKeys("payload", f.keys, required, required)
                SyncPayload.MedicationResult(
                    WireTimestamp.parse("payload.scheduled_at", string("payload.scheduled_at", f, "scheduled_at")),
                    status,
                    if (status == SystemStatus.Responded) UserResult.fromWire("payload.user_result", string("payload.user_result", f, "user_result")) else null,
                    scheduleId(),
                )
            }
            "envelope_counter" -> {
                if (!v11) throw ContractException("payload.type", "unknown or unsupported type")
                requireExactKeys("payload", f.keys, setOf("type", "last_number"), setOf("type", "last_number"))
                SyncPayload.EnvelopeCounter(envelopeNumber("payload.last_number", f, "last_number"))
            }
            else -> throw ContractException("payload.type", "unknown or unsupported type")
        }
    }

    private fun decodeAlarm(f: Map<String, JsonValue>, sid: Set<String>, scheduleId: String?): SyncPayload {
        val alarmType = AlarmType.fromWire("payload.alarm_type", string("payload.alarm_type", f, "alarm_type"))
        return if (alarmType == AlarmType.FixedTime) {
            val keys = setOf("type", "alarm_type", "local_time", "time_zone") + sid
            requireExactKeys("payload", f.keys, keys, keys)
            SyncPayload.AlarmFixed(string("payload.local_time", f, "local_time"), string("payload.time_zone", f, "time_zone"), scheduleId)
        } else {
            val keys = setOf("type", "alarm_type", "meal_slot", "offset_minutes", "time_zone") + sid
            requireExactKeys("payload", f.keys, keys, keys)
            SyncPayload.AlarmRelative(
                alarmType,
                MealSlot.fromWire("payload.meal_slot", string("payload.meal_slot", f, "meal_slot")),
                integer("payload.offset_minutes", f, "offset_minutes"),
                string("payload.time_zone", f, "time_zone"),
                scheduleId,
            )
        }
    }

    private fun envelopeNumber(path: String, f: Map<String, JsonValue>, key: String): Int {
        val n = integer(path, f, key)
        if (n < 1 || n > MAX_ENVELOPE_NO) throw ContractException(path, "out of range")
        return n.toInt()
    }

    private fun payloadJson(p: SyncPayload): JsonValue {
        val m = LinkedHashMap<String, JsonValue>()
        when (p) {
            is SyncPayload.MedicationPeriod -> {
                m["type"] = JsonValue.JString("medication_period")
                p.scheduleId?.let { m["schedule_id"] = JsonValue.JString(it) }
                p.envelopeNo?.let { m["envelope_no"] = JsonValue.JNumber(it.toString()) }
                m["start_date"] = JsonValue.JString(p.startDate)
                p.endDate?.let { m["end_date"] = JsonValue.JString(it) }
                m["time_zone"] = JsonValue.JString(p.timeZone)
            }
            is SyncPayload.MealTime -> {
                m["type"] = JsonValue.JString("meal_time")
                m["meal_slot"] = JsonValue.JString(p.mealSlot.wire)
                m["local_time"] = JsonValue.JString(p.localTime)
                m["time_zone"] = JsonValue.JString(p.timeZone)
            }
            is SyncPayload.AlarmRelative -> {
                m["type"] = JsonValue.JString("alarm_setting")
                p.scheduleId?.let { m["schedule_id"] = JsonValue.JString(it) }
                m["alarm_type"] = JsonValue.JString(p.alarmType.wire)
                m["meal_slot"] = JsonValue.JString(p.mealSlot.wire)
                m["offset_minutes"] = JsonValue.JNumber(p.offsetMinutes.toString())
                m["time_zone"] = JsonValue.JString(p.timeZone)
            }
            is SyncPayload.AlarmFixed -> {
                m["type"] = JsonValue.JString("alarm_setting")
                p.scheduleId?.let { m["schedule_id"] = JsonValue.JString(it) }
                m["alarm_type"] = JsonValue.JString(AlarmType.FixedTime.wire)
                m["local_time"] = JsonValue.JString(p.localTime)
                m["time_zone"] = JsonValue.JString(p.timeZone)
            }
            is SyncPayload.MedicationResult -> {
                m["type"] = JsonValue.JString("medication_result")
                p.scheduleId?.let { m["schedule_id"] = JsonValue.JString(it) }
                m["scheduled_at"] = JsonValue.JString(p.scheduledAt.raw)
                m["system_status"] = JsonValue.JString(p.systemStatus.wire)
                p.userResult?.let { m["user_result"] = JsonValue.JString(it.wire) }
            }
            is SyncPayload.EnvelopeCounter -> {
                m["type"] = JsonValue.JString("envelope_counter")
                m["last_number"] = JsonValue.JNumber(p.lastNumber.toString())
            }
        }
        return JsonValue.JObject(m)
    }

    private fun requireExactKeys(path: String, actual: Set<String>, required: Set<String>, allowed: Set<String>) {
        if (!actual.containsAll(required)) throw ContractException(path, "missing field")
        if (!allowed.containsAll(actual)) throw ContractException(path, "unknown field")
    }

    private fun string(path: String, f: Map<String, JsonValue>, key: String = path): String =
        (f[key] as? JsonValue.JString)?.value ?: throw ContractException(path, "expected string")

    private fun integer(path: String, f: Map<String, JsonValue>, key: String = path): Long {
        val lexeme = (f[key] as? JsonValue.JNumber)?.lexeme ?: throw ContractException(path, "expected integer")
        if (!Regex("^-?(0|[1-9][0-9]*)$").matches(lexeme)) throw ContractException(path, "expected integer")
        return lexeme.toLongOrNull() ?: throw ContractException(path, "integer out of range")
    }
}

/** Canonical body (event_id excluded) and its SHA-256 fingerprint for idempotency comparison. */
@OptIn(ExperimentalTime::class)
object SyncEventCanonical {
    fun body(event: SyncEvent): String {
        val sb = StringBuilder()
        sb.append("{\"occurred_at\":").append(quote(epoch(event.occurredAt.instant)))
        sb.append(",\"operation\":").append(quote(event.operation.wire))
        sb.append(",\"payload\":")
        val p = event.payload
        if (p == null) sb.append("null") else sb.append(payload(p))
        sb.append(",\"record_id\":").append(quote(event.recordId.lowercase()))
        sb.append(",\"revision\":").append(event.revision)
        sb.append(",\"schema_version\":").append(quote(event.schemaVersion.wire)).append('}')
        return sb.toString()
    }

    fun fingerprint(event: SyncEvent): String = Sha256.hexDigest(body(event).encodeToByteArray())

    /** schedule_id is compared lowercased (as record_id); absent fields (v1.0) are left out. */
    private fun sid(id: String?): Array<Pair<String, String>> = id?.let { arrayOf("schedule_id" to quote(it.lowercase())) } ?: emptyArray()

    private fun payload(p: SyncPayload): String = when (p) {
        is SyncPayload.MedicationPeriod -> obj(
            *(p.endDate?.let { arrayOf("end_date" to quote(it)) } ?: emptyArray()),
            *(p.envelopeNo?.let { arrayOf("envelope_no" to it.toString()) } ?: emptyArray()),
            *sid(p.scheduleId),
            "start_date" to quote(p.startDate), "time_zone" to quote(p.timeZone), "type" to quote("medication_period"),
        )
        is SyncPayload.MealTime -> obj(
            "local_time" to quote(p.localTime), "meal_slot" to quote(p.mealSlot.wire),
            "time_zone" to quote(p.timeZone), "type" to quote("meal_time"),
        )
        is SyncPayload.AlarmRelative -> obj(
            "alarm_type" to quote(p.alarmType.wire), "meal_slot" to quote(p.mealSlot.wire),
            "offset_minutes" to p.offsetMinutes.toString(), *sid(p.scheduleId), "time_zone" to quote(p.timeZone), "type" to quote("alarm_setting"),
        )
        is SyncPayload.AlarmFixed -> obj(
            "alarm_type" to quote("fixed_time"), "local_time" to quote(p.localTime), *sid(p.scheduleId),
            "time_zone" to quote(p.timeZone), "type" to quote("alarm_setting"),
        )
        is SyncPayload.MedicationResult -> obj(
            "scheduled_at" to quote(epoch(p.scheduledAt.instant)), *sid(p.scheduleId), "system_status" to quote(p.systemStatus.wire),
            "type" to quote("medication_result"),
            *(p.userResult?.let { arrayOf("user_result" to quote(it.wire)) } ?: emptyArray()),
        )
        is SyncPayload.EnvelopeCounter -> obj("last_number" to p.lastNumber.toString(), "type" to quote("envelope_counter"))
    }

    private fun obj(vararg pairs: Pair<String, String>): String =
        pairs.sortedBy { it.first }.joinToString(",", "{", "}") { quote(it.first) + ":" + it.second }

    private fun epoch(i: Instant): String = "${i.epochSeconds}.${i.nanosecondsOfSecond.toString().padStart(9, '0')}"

    private fun quote(s: String) = "\"" + s + "\""
}
