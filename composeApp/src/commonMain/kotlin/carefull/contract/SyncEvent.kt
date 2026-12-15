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

enum class MealSlot(val wire: String) {
    Breakfast("breakfast"), Lunch("lunch"), Dinner("dinner");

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

/** Lowercase only (multi-schedule 2026-12-11, audit F11): one schedule must never have two spellings (keys, fingerprints). */
private val scheduleIdShape = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

/** Largest display number of a schedule (wire integer bound; not reachable in practice). */
const val MAX_SCHEDULE_NO = 999

internal fun requireScheduleId(path: String, v: String?) {
    if (v != null && !scheduleIdShape.matches(v)) throw ContractException(path, "bad schedule id")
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
 * `schedule_id` (period, alarms, results) and `schedule_no` (period only) are additive optional v1.0 fields (2026-12-11,
 * multi-schedule): absent = the original schedule ("일정 1"). They are encoded only when present, so the canonical body
 * and fingerprint of an event without them are unchanged byte for byte.
 */
sealed interface SyncPayload {
    /** Medication period: [startDate]..[endDate] (both local dates, inclusive); a null [endDate] means "no end date". */
    data class MedicationPeriod(
        val startDate: String,
        val endDate: String?,
        val timeZone: String,
        val scheduleId: String? = null,
        val scheduleNo: Int? = null,
    ) : SyncPayload {
        init {
            val start = requireLocalDate("payload.start_date", startDate)
            if (endDate != null && requireLocalDate("payload.end_date", endDate) < start) {
                throw ContractException("payload.end_date", "end before start")
            }
            requireZone("payload.time_zone", timeZone)
            requireScheduleId("payload.schedule_id", scheduleId)
            if ((scheduleId == null) != (scheduleNo == null)) throw ContractException("payload.schedule_no", "schedule_id and schedule_no go together")
            if (scheduleNo != null && scheduleNo !in 1..MAX_SCHEDULE_NO) throw ContractException("payload.schedule_no", "out of range")
        }
    }

    data class MealTime(val mealSlot: MealSlot, val localTime: String, val timeZone: String) : SyncPayload {
        init {
            requireLocalTime("payload.local_time", localTime)
            requireZone("payload.time_zone", timeZone)
        }
    }

    data class AlarmRelative(
        val alarmType: AlarmType,
        val mealSlot: MealSlot,
        val offsetMinutes: Long,
        val timeZone: String,
        val scheduleId: String? = null,
    ) : SyncPayload {
        init {
            if (alarmType == AlarmType.FixedTime) throw ContractException("payload.alarm_type", "relative alarm needs before/after")
            if (offsetMinutes < 1 || offsetMinutes > MAX_SAFE_INTEGER) throw ContractException("payload.offset_minutes", "out of range")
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
}

/** A validated event: every construction path (decode or direct) runs the same invariants. */
data class SyncEvent(
    val eventId: String,
    val recordId: String,
    val revision: Long,
    val operation: Operation,
    val occurredAt: WireTimestamp,
    val payload: SyncPayload?,
) {
    init {
        requireUuid("event_id", eventId)
        requireUuid("record_id", recordId)
        if (revision < 1 || revision > MAX_SAFE_INTEGER) throw ContractException("revision", "out of range")
        when (operation) {
            Operation.Upsert -> if (payload == null) throw ContractException("payload", "upsert needs payload")
            Operation.DeleteTombstone -> if (payload != null) throw ContractException("payload", "tombstone payload must be null")
        }
    }

    companion object {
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
        if (string("schema_version", fields) != SyncEvent.SCHEMA_VERSION) throw ContractException("schema_version", "unsupported version")
        val operation = Operation.fromWire("operation", string("operation", fields))
        val payloadJson = fields.getValue("payload")
        val payload = when (operation) {
            Operation.DeleteTombstone -> {
                if (payloadJson != JsonValue.JNull) throw ContractException("payload", "tombstone payload must be null")
                null
            }
            Operation.Upsert -> decodePayload(payloadJson)
        }
        return SyncEvent(
            eventId = string("event_id", fields),
            recordId = string("record_id", fields),
            revision = integer("revision", fields),
            operation = operation,
            occurredAt = WireTimestamp.parse("occurred_at", string("occurred_at", fields)),
            payload = payload,
        )
    }

    fun encode(event: SyncEvent): String = StrictJson.write(toJson(event))

    fun toJson(event: SyncEvent): JsonValue {
        val m = LinkedHashMap<String, JsonValue>()
        m["schema_version"] = JsonValue.JString(SyncEvent.SCHEMA_VERSION)
        m["event_id"] = JsonValue.JString(event.eventId)
        m["record_id"] = JsonValue.JString(event.recordId)
        m["revision"] = JsonValue.JNumber(event.revision.toString())
        m["operation"] = JsonValue.JString(event.operation.wire)
        m["occurred_at"] = JsonValue.JString(event.occurredAt.raw)
        m["payload"] = event.payload?.let(::payloadJson) ?: JsonValue.JNull
        return JsonValue.JObject(m)
    }

    private val ENVELOPE_KEYS = setOf("schema_version", "event_id", "record_id", "revision", "operation", "occurred_at", "payload")

    private fun decodePayload(json: JsonValue): SyncPayload {
        val obj = json as? JsonValue.JObject ?: throw ContractException("payload", "expected object")
        val f = obj.members
        return when (string("payload.type", f, "type")) {
            "meal_time" -> {
                requireExactKeys("payload", f.keys, setOf("type", "meal_slot", "local_time", "time_zone"), setOf("type", "meal_slot", "local_time", "time_zone"))
                SyncPayload.MealTime(
                    MealSlot.fromWire("payload.meal_slot", string("payload.meal_slot", f, "meal_slot")),
                    string("payload.local_time", f, "local_time"),
                    string("payload.time_zone", f, "time_zone"),
                )
            }
            "alarm_setting" -> decodeAlarm(f)
            "medication_period" -> {
                requireExactKeys(
                    "payload", f.keys, setOf("type", "start_date", "time_zone"),
                    setOf("type", "start_date", "end_date", "time_zone", "schedule_id", "schedule_no"),
                )
                SyncPayload.MedicationPeriod(
                    string("payload.start_date", f, "start_date"),
                    if ("end_date" in f) string("payload.end_date", f, "end_date") else null,
                    string("payload.time_zone", f, "time_zone"),
                    optScheduleId(f),
                    if ("schedule_no" in f) {
                        integer("payload.schedule_no", f, "schedule_no").takeIf { it in 1..MAX_SCHEDULE_NO.toLong() }?.toInt()
                            ?: throw ContractException("payload.schedule_no", "out of range")
                    } else null,
                )
            }
            "medication_result" -> {
                val status = SystemStatus.fromWire("payload.system_status", string("payload.system_status", f, "system_status"))
                val required = mutableSetOf("type", "scheduled_at", "system_status")
                if (status == SystemStatus.Responded) required += "user_result"
                requireExactKeys("payload", f.keys, required, required + "schedule_id")
                SyncPayload.MedicationResult(
                    WireTimestamp.parse("payload.scheduled_at", string("payload.scheduled_at", f, "scheduled_at")),
                    status,
                    if (status == SystemStatus.Responded) UserResult.fromWire("payload.user_result", string("payload.user_result", f, "user_result")) else null,
                    optScheduleId(f),
                )
            }
            else -> throw ContractException("payload.type", "unknown or unsupported type")
        }
    }

    private fun decodeAlarm(f: Map<String, JsonValue>): SyncPayload {
        val alarmType = AlarmType.fromWire("payload.alarm_type", string("payload.alarm_type", f, "alarm_type"))
        return if (alarmType == AlarmType.FixedTime) {
            val keys = setOf("type", "alarm_type", "local_time", "time_zone")
            requireExactKeys("payload", f.keys, keys, keys + "schedule_id")
            SyncPayload.AlarmFixed(string("payload.local_time", f, "local_time"), string("payload.time_zone", f, "time_zone"), optScheduleId(f))
        } else {
            val keys = setOf("type", "alarm_type", "meal_slot", "offset_minutes", "time_zone")
            requireExactKeys("payload", f.keys, keys, keys + "schedule_id")
            SyncPayload.AlarmRelative(
                alarmType,
                MealSlot.fromWire("payload.meal_slot", string("payload.meal_slot", f, "meal_slot")),
                integer("payload.offset_minutes", f, "offset_minutes"),
                string("payload.time_zone", f, "time_zone"),
                optScheduleId(f),
            )
        }
    }

    /** Optional `schedule_id`: absent = the original schedule; present must be a string (shape checked by the payload). */
    private fun optScheduleId(f: Map<String, JsonValue>): String? =
        if ("schedule_id" in f) string("payload.schedule_id", f, "schedule_id") else null

    private fun payloadJson(p: SyncPayload): JsonValue {
        val m = LinkedHashMap<String, JsonValue>()
        when (p) {
            is SyncPayload.MedicationPeriod -> {
                m["type"] = JsonValue.JString("medication_period")
                m["start_date"] = JsonValue.JString(p.startDate)
                p.endDate?.let { m["end_date"] = JsonValue.JString(it) }
                m["time_zone"] = JsonValue.JString(p.timeZone)
                p.scheduleId?.let { m["schedule_id"] = JsonValue.JString(it) }
                p.scheduleNo?.let { m["schedule_no"] = JsonValue.JNumber(it.toString()) }
            }
            is SyncPayload.MealTime -> {
                m["type"] = JsonValue.JString("meal_time")
                m["meal_slot"] = JsonValue.JString(p.mealSlot.wire)
                m["local_time"] = JsonValue.JString(p.localTime)
                m["time_zone"] = JsonValue.JString(p.timeZone)
            }
            is SyncPayload.AlarmRelative -> {
                m["type"] = JsonValue.JString("alarm_setting")
                m["alarm_type"] = JsonValue.JString(p.alarmType.wire)
                m["meal_slot"] = JsonValue.JString(p.mealSlot.wire)
                m["offset_minutes"] = JsonValue.JNumber(p.offsetMinutes.toString())
                m["time_zone"] = JsonValue.JString(p.timeZone)
                p.scheduleId?.let { m["schedule_id"] = JsonValue.JString(it) }
            }
            is SyncPayload.AlarmFixed -> {
                m["type"] = JsonValue.JString("alarm_setting")
                m["alarm_type"] = JsonValue.JString(AlarmType.FixedTime.wire)
                m["local_time"] = JsonValue.JString(p.localTime)
                m["time_zone"] = JsonValue.JString(p.timeZone)
                p.scheduleId?.let { m["schedule_id"] = JsonValue.JString(it) }
            }
            is SyncPayload.MedicationResult -> {
                m["type"] = JsonValue.JString("medication_result")
                m["scheduled_at"] = JsonValue.JString(p.scheduledAt.raw)
                m["system_status"] = JsonValue.JString(p.systemStatus.wire)
                p.userResult?.let { m["user_result"] = JsonValue.JString(it.wire) }
                p.scheduleId?.let { m["schedule_id"] = JsonValue.JString(it) }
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
        sb.append(",\"schema_version\":").append(quote(SyncEvent.SCHEMA_VERSION)).append('}')
        return sb.toString()
    }

    fun fingerprint(event: SyncEvent): String = Sha256.hexDigest(body(event).encodeToByteArray())

    private fun payload(p: SyncPayload): String = when (p) {
        is SyncPayload.MedicationPeriod -> obj(
            *(p.endDate?.let { arrayOf("end_date" to quote(it)) } ?: emptyArray()),
            "start_date" to quote(p.startDate), "time_zone" to quote(p.timeZone), "type" to quote("medication_period"),
            *schedule(p.scheduleId),
            *(p.scheduleNo?.let { arrayOf("schedule_no" to it.toString()) } ?: emptyArray()),
        )
        is SyncPayload.MealTime -> obj(
            "local_time" to quote(p.localTime), "meal_slot" to quote(p.mealSlot.wire),
            "time_zone" to quote(p.timeZone), "type" to quote("meal_time"),
        )
        is SyncPayload.AlarmRelative -> obj(
            "alarm_type" to quote(p.alarmType.wire), "meal_slot" to quote(p.mealSlot.wire),
            "offset_minutes" to p.offsetMinutes.toString(), "time_zone" to quote(p.timeZone), "type" to quote("alarm_setting"),
            *schedule(p.scheduleId),
        )
        is SyncPayload.AlarmFixed -> obj(
            "alarm_type" to quote("fixed_time"), "local_time" to quote(p.localTime),
            "time_zone" to quote(p.timeZone), "type" to quote("alarm_setting"),
            *schedule(p.scheduleId),
        )
        is SyncPayload.MedicationResult -> obj(
            "scheduled_at" to quote(epoch(p.scheduledAt.instant)), "system_status" to quote(p.systemStatus.wire),
            "type" to quote("medication_result"),
            *(p.userResult?.let { arrayOf("user_result" to quote(it.wire)) } ?: emptyArray()),
            *schedule(p.scheduleId),
        )
    }

    /** Present only when the record belongs to a schedule other than the original one (keeps old bodies byte-identical). */
    private fun schedule(id: String?): Array<Pair<String, String>> = id?.let { arrayOf("schedule_id" to quote(it)) } ?: emptyArray()

    private fun obj(vararg pairs: Pair<String, String>): String =
        pairs.sortedBy { it.first }.joinToString(",", "{", "}") { quote(it.first) + ":" + it.second }

    private fun epoch(i: Instant): String = "${i.epochSeconds}.${i.nanosecondsOfSecond.toString().padStart(9, '0')}"

    private fun quote(s: String) = "\"" + s + "\""
}
