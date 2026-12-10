package carefull.feature.medication.alarm

import carefull.checkin.CheckinPlanner
import carefull.checkin.CheckinWindow
import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Platform-independent scheduling rules for platforms whose alarm API fires one exact moment at a time (Android
 * AlarmManager), where iOS has calendar triggers. Pure, so the same rules run in the JVM unit tests.
 */
@OptIn(ExperimentalTime::class)
object PlanSchedule {
    /**
     * The zone a request's wall-clock time is read in: a check-in is asked in the Asia/Seoul day (its window and day
     * records are), whatever the device zone is; dose alarms keep the device's local time (as the iOS calendar trigger).
     */
    fun zoneFor(p: PlannedNotification, device: TimeZone): TimeZone =
        if (p.category == CheckinPlanner.CATEGORY) CheckinWindow.SEOUL else device

    /** The first moment strictly after [after] this request fires, or null when it never fires again (a past one-shot). */
    fun nextFire(p: PlannedNotification, after: Instant, device: TimeZone): Instant? {
        val zone = zoneFor(p, device)
        return when (val t = p.trigger) {
            is NotificationTrigger.Once -> t.at.toInstant(zone).takeIf { it > after }
            is NotificationTrigger.Daily -> {
                val today = after.toLocalDateTime(zone).date
                val first = LocalDateTime(today, t.time).toInstant(zone)
                if (first > after) first else LocalDateTime(today.plus(1, DateTimeUnit.DAY), t.time).toInstant(zone)
            }
        }
    }
}

/** The pending plan as the platform keeps it on the device (what a reboot must re-arm). Generic text only (MVP §6.2). */
object PlanCodec {
    fun encode(plan: List<PlannedNotification>): String = StrictJson.write(
        JsonValue.JArray(
            plan.map { p ->
                val t = p.trigger
                JsonValue.JObject(
                    linkedMapOf(
                        "id" to JsonValue.JString(p.id),
                        "kind" to JsonValue.JString(if (t is NotificationTrigger.Daily) "daily" else "once"),
                        "at" to JsonValue.JString(
                            when (t) {
                                is NotificationTrigger.Daily -> t.time.toString()
                                is NotificationTrigger.Once -> t.at.toString()
                            },
                        ),
                        "title" to JsonValue.JString(p.title),
                        "body" to JsonValue.JString(p.body),
                        "alarmKey" to (p.alarmKey?.let { JsonValue.JString(it) } ?: JsonValue.JNull),
                        "category" to (p.category?.let { JsonValue.JString(it) } ?: JsonValue.JNull),
                    ),
                )
            },
        ),
    )

    /** Null for an unreadable value (the caller then treats the device as having no pending plan). */
    fun decode(text: String): List<PlannedNotification>? = runCatching {
        (StrictJson.parse(text) as JsonValue.JArray).items.map { item ->
            val m = (item as JsonValue.JObject).members
            fun s(k: String) = (m.getValue(k) as JsonValue.JString).value
            fun sOrNull(k: String) = (m[k] as? JsonValue.JString)?.value
            val trigger = when (s("kind")) {
                "daily" -> NotificationTrigger.Daily(LocalTime.parse(s("at")))
                "once" -> NotificationTrigger.Once(LocalDateTime.parse(s("at")))
                else -> error("kind")
            }
            PlannedNotification(s("id"), trigger, s("title"), s("body"), sOrNull("alarmKey"), sOrNull("category"))
        }
    }.getOrNull()
}
