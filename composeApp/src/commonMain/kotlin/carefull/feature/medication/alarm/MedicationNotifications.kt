package carefull.feature.medication.alarm

import carefull.contract.MealSlot
import carefull.data.engine.CareEngine
import carefull.domain.alarm.AlarmCalculator
import carefull.domain.alarm.AlarmSetting
import carefull.domain.alarm.DomainValidationException
import carefull.domain.care.CareSnapshot
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

enum class NotificationPermission { Granted, Denied, NotDetermined }

sealed interface NotificationTrigger {
    /** Repeats every day at this local time (iOS: one `UNCalendarNotificationTrigger(repeats: true)`). */
    data class Daily(val time: LocalTime) : NotificationTrigger

    /** Fires once at this local date-time. */
    data class Once(val at: LocalDateTime) : NotificationTrigger
}

/** One local notification request. Text is generic: never a disease name or medicine (MVP §6.2). */
data class PlannedNotification(
    val id: String,
    val trigger: NotificationTrigger,
    val title: String,
    val body: String,
    /** Set for dose alarms: the notification offers `약 먹음 / 약 안 먹음 / 기억이 안남` and the response is recorded on this alarm. */
    val alarmKey: String?,
    /** Notification category (iOS `categoryIdentifier`); null: dose alarms use the dose category, everything else none. */
    val category: String? = null,
)

/** Platform local notifications. iOS: UNUserNotificationCenter; Android: not wired yet ([NoopMedicationNotifier]). */
interface MedicationNotifier {
    suspend fun permission(): NotificationPermission

    /** Shows the system prompt only when the user was never asked; otherwise returns the current permission. */
    suspend fun requestPermission(): NotificationPermission

    /** Removes every pending Carefull request ([NotificationPlanner.PREFIX]) and adds [plan]. */
    suspend fun replaceAll(plan: List<PlannedNotification>)

    /**
     * Removes Carefull notifications already delivered (still shown in Notification Center), e.g. on withdrawal.
     * Default: nothing to remove (platforms without system notifications).
     */
    suspend fun removeDelivered() {}

    /** Removes the delivered notifications whose request id starts with [prefix] (e.g. the check-ins on logout). Default: nothing. */
    suspend fun removeDeliveredWithPrefix(prefix: String) {}

    /** Opens the app's notification settings so the user can turn notifications on. */
    fun openSettings()
}

/** Android (and tests): alarms are stored and shown in the app, but no system notification is scheduled yet. */
object NoopMedicationNotifier : MedicationNotifier {
    override suspend fun permission() = NotificationPermission.NotDetermined
    override suspend fun requestPermission() = NotificationPermission.NotDetermined
    override suspend fun replaceAll(plan: List<PlannedNotification>) = Unit
    override fun openSettings() = Unit
}

/** Process-wide signals from the platform host to the composed app. */
object MedicationSignals {
    private val foregroundFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val openFlow = MutableSharedFlow<Unit>(replay = 1, extraBufferCapacity = 1)
    private val changedFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** The app came to the foreground (iOS scenePhase .active). */
    val foreground: SharedFlow<Unit> = foregroundFlow.asSharedFlow()

    /** A medication notification was tapped: show the medication screen (replayed once for a cold start). */
    val openMedication: SharedFlow<Unit> = openFlow.asSharedFlow()

    fun appBecameActive() { foregroundFlow.tryEmit(Unit) }
    fun requestOpenMedication() { openFlow.tryEmit(Unit) }
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun consumeOpenMedication() { openFlow.resetReplayCache() }
}

/**
 * Pure: which notification requests a saved schedule needs right now.
 *
 * - Period running and long or open-ended: one daily repeating request per alarm (iOS keeps at most 64 pending
 *   requests, so dates are never laid out far ahead). Past the end date the app removes them at its next start, and a
 *   one-shot "복약 기간이 내일 끝나요" request fires the evening before the end.
 * - Period with an end date that fits the budget: one request per alarm and day, so nothing fires after the end even if
 *   the app is never opened again.
 * - Period starting later: one-shot requests for its first days; the next app start switches to daily requests.
 */
@OptIn(ExperimentalTime::class)
object NotificationPlanner {
    const val PREFIX = "carefull."
    const val ALARM_PREFIX = "carefull.alarm."
    const val PERIOD_ENDING_ID = "carefull.period.ending"
    const val TITLE = "복약 알림"
    const val BODY = "약 드실 시간이에요"
    const val ENDING_BODY = "복약 기간이 내일 끝나요"

    /** Pending one-shot requests allowed for doses (iOS limit 64, the rest is headroom for other notifications). */
    const val ONCE_BUDGET = 48
    val ENDING_REMINDER_TIME = LocalTime(19, 0)

    fun plan(snapshot: CareSnapshot, now: Instant, zone: TimeZone): List<PlannedNotification> {
        val period = snapshot.period ?: return emptyList()
        val meals: Map<MealSlot, LocalTime> = snapshot.meals.associate { it.slot to it.localTime }
        val alarms = snapshot.alarms.map { it.setting }.filter { it !is AlarmSetting.Relative || it.mealSlot in meals }
        if (alarms.isEmpty()) return emptyList()
        val today = now.toLocalDateTime(zone).date
        val end = period.endDate
        if (end != null && end < today) return emptyList()
        val first = maxOf(today, period.startDate)
        val out = mutableListOf<PlannedNotification>()
        val onceDays = ONCE_BUDGET / alarms.size
        val remainingDays = end?.let { first.daysUntil(it) + 1 }
        when {
            remainingDays != null && remainingDays <= onceDays -> out += once(alarms, meals, first, end, now, zone)
            period.startDate <= today -> alarms.forEach { a ->
                out += PlannedNotification(ALARM_PREFIX + CareEngine.alarmKey(a), NotificationTrigger.Daily(timeOfDay(a, meals)), TITLE, BODY, CareEngine.alarmKey(a))
            }
            else -> {
                val last = first.plus(onceDays - 1, DateTimeUnit.DAY).let { if (end != null && end < it) end else it }
                out += once(alarms, meals, first, last, now, zone)
            }
        }
        if (end != null) {
            val eve = end.plus(-1, DateTimeUnit.DAY)
            val at = LocalDateTime(eve, ENDING_REMINDER_TIME)
            if (eve >= period.startDate && at.toInstant(zone) > now) {
                out += PlannedNotification(PERIOD_ENDING_ID, NotificationTrigger.Once(at), TITLE, ENDING_BODY, null)
            }
        }
        return out
    }

    private fun once(
        alarms: List<AlarmSetting>,
        meals: Map<MealSlot, LocalTime>,
        from: LocalDate,
        to: LocalDate,
        now: Instant,
        zone: TimeZone,
    ): List<PlannedNotification> = buildList {
        var day = from
        while (day <= to) {
            for (a in alarms) {
                val occurrence = try {
                    AlarmCalculator.calculate(a, meals, day, zone)
                } catch (e: DomainValidationException) {
                    continue
                }
                if (occurrence.scheduledAt <= now) continue
                val key = CareEngine.alarmKey(a)
                add(PlannedNotification("$ALARM_PREFIX$key.$day", NotificationTrigger.Once(occurrence.localDateTime), TITLE, BODY, key))
            }
            day = day.plus(1, DateTimeUnit.DAY)
        }
    }

    /** Local time of day of an alarm (meal ± offset wraps around midnight). */
    fun timeOfDay(alarm: AlarmSetting, meals: Map<MealSlot, LocalTime>): LocalTime = when (alarm) {
        is AlarmSetting.Fixed -> alarm.localTime
        is AlarmSetting.Relative -> {
            val meal = meals[alarm.mealSlot] ?: throw DomainValidationException("meal_time_missing")
            val sign = if (alarm.alarmType == carefull.contract.AlarmType.BeforeMeal) -1 else 1
            val minutes = ((meal.hour * 60 + meal.minute + sign * alarm.offsetMinutes) % 1440 + 1440) % 1440
            LocalTime(minutes / 60, minutes % 60)
        }
    }

    /** Alarm key carried by a dose request id ("carefull.alarm.<key>" or "carefull.alarm.<key>.<date>"). */
    fun alarmKeyOf(requestId: String): String? {
        if (!requestId.startsWith(ALARM_PREFIX)) return null
        val rest = requestId.removePrefix(ALARM_PREFIX)
        return Regex("^(.*)\\.[0-9]{4}-[0-9]{2}-[0-9]{2}$").matchEntire(rest)?.groupValues?.get(1) ?: rest
    }
}
