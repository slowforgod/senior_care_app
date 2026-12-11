package carefull.feature.medication.alarm

import carefull.contract.MealSlot
import carefull.data.engine.CareEngine
import carefull.domain.alarm.AlarmCalculator
import carefull.domain.alarm.AlarmSetting
import carefull.domain.alarm.DomainValidationException
import carefull.domain.care.CareSnapshot
import carefull.domain.care.MedicationPeriod
import carefull.domain.care.OccurrenceEntry
import carefull.domain.care.ScheduleId
import carefull.domain.care.ScheduleView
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
import kotlin.time.Duration.Companion.minutes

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

    /**
     * Removes already delivered dose notifications of [answered] doses, so an answered dose leaves the lock screen
     * (현 2026-12-07: the reminder stays until the dose is marked). Default: nothing to remove.
     */
    suspend fun removeDeliveredFor(answered: List<AnsweredDose>) {}

    /** Removes the delivered notifications whose request id starts with [prefix] (e.g. the check-ins on logout). Default: nothing. */
    suspend fun removeDeliveredWithPrefix(prefix: String) {}

    /** Opens the app's notification settings so the user can turn notifications on. */
    fun openSettings()
}

/** A dose (alarm [alarmKey] scheduled at [scheduledAt]) that already has a recorded answer. */
data class AnsweredDose(val alarmKey: String, val scheduledAt: Instant)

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
 * Pure: which notification requests the saved schedules need right now (multi-schedule design §5).
 *
 * The unit is the time slot: every running schedule that has an alarm at the same time of day shares one notification
 * (slot key `alarm:fixed_time:HH:mm`, so the request ids and buttons keep working). Its body names the schedules by
 * number only ("약 드실 시간이에요 (일정 1·일정 2)"), never a medicine or disease (MVP §6.2). The numbers appear when
 * two or more schedules are running; with a single schedule the text stays as it always was.
 *
 * - A slot whose members never change (all started, none with an end date): one daily repeating request. iOS keeps at
 *   most 64 pending requests, so dates are never laid out far ahead.
 * - A slot whose membership changes soon (a member ends or starts later): dated one-shots that list, per day, only the
 *   schedules that really run that day. An ended or not yet started schedule never appears in a body (F6).
 * - A slot with a change too far ahead for the one-shot budget: a daily request with the generic text (no numbers; a
 *   wrong number is worse than none). The app rebuilds the plan at every start.
 * - Each schedule with an end date gets its own one-shot "일정 N 복약 기간이 내일 끝나요" the evening before.
 * - Until a dose is answered it is reminded again, listing only the schedules still unanswered.
 */
@OptIn(ExperimentalTime::class)
object NotificationPlanner {
    const val PREFIX = "carefull."
    const val ALARM_PREFIX = "carefull.alarm."

    /** Id of the ending notice of the original schedule; a schedule of its own uses `<this>.<schedule_id>` (F5). */
    const val PERIOD_ENDING_ID = "carefull.period.ending"
    const val TITLE = "복약 알림"
    const val BODY = "약 드실 시간이에요"
    const val ENDING_BODY = "복약 기간이 내일 끝나요"
    const val FOLLOW_UP_BODY = "아직 약 먹음을 누르지 않으셨어요"

    /**
     * Until a dose is marked it is reminded again: [FOLLOW_UP_COUNT] more notifications, [FOLLOW_UP_MINUTES] apart (현
     * 2026-12-07: every 10 minutes). They are dated one-shots laid out for the next days only; iOS keeps 64 pending
     * requests, so the dose requests stay within [PENDING_BUDGET] (the check-ins, at most 2, are added outside it).
     * Marking the dose (in the app or on a notification button) rebuilds the plan without them and removes the
     * delivered ones. Budget order: ending notices, slot requests, then follow-ups with what is left.
     */
    const val FOLLOW_UP_COUNT = 5
    const val FOLLOW_UP_MINUTES = 10
    const val PENDING_BUDGET = 60

    /** Pending one-shot requests allowed for doses and ending notices (iOS limit 64, the rest is headroom). */
    const val ONCE_BUDGET = 48
    val ENDING_REMINDER_TIME = LocalTime(19, 0)

    private const val FOLLOW_UP_DAYS = 3
    private const val UNBOUNDED = Int.MAX_VALUE

    /** One schedule's membership of a slot: its period and the alarm that rings at the slot's time. */
    private class Member(val schedule: ScheduleView, val period: MedicationPeriod, val alarm: AlarmSetting)

    private class Slot(val time: LocalTime, val key: String, val members: List<Member>) {
        fun membersOn(day: LocalDate) = members.filter { day in it.period }
    }

    /** The slot key of a time of day: the key format the engine and the notification buttons already use. */
    fun slotKey(time: LocalTime): String = CareEngine.alarmKey(AlarmSetting.Fixed(time))

    /** Schedules with a period that has not ended before [today], by display number. */
    private fun running(snapshot: CareSnapshot, today: LocalDate) =
        snapshot.schedules.filter { s -> s.period != null && (s.period.endDate == null || s.period.endDate >= today) }

    private fun slotsOf(schedules: List<ScheduleView>, meals: Map<MealSlot, LocalTime>): List<Slot> {
        val byTime = mutableMapOf<Int, MutableList<Member>>()
        for (schedule in schedules) {
            val period = schedule.period ?: continue
            val seen = mutableSetOf<LocalTime>()
            for (alarm in schedule.alarms) {
                val time = try { timeOfDay(alarm.setting, meals) } catch (e: DomainValidationException) { continue }
                if (!seen.add(time)) continue
                byTime.getOrPut(time.toSecondOfDay()) { mutableListOf() } += Member(schedule, period, alarm.setting)
            }
        }
        return byTime.entries.sortedBy { it.key }.map { (sec, members) -> LocalTime.fromSecondOfDay(sec).let { Slot(it, slotKey(it), members) } }
    }

    private fun withLabels(text: String, schedules: List<ScheduleView>, labelled: Boolean): String =
        if (!labelled || schedules.isEmpty()) text else "$text (" + schedules.map { "일정 ${it.no}" }.distinct().joinToString("·") + ")"

    fun plan(snapshot: CareSnapshot, now: Instant, zone: TimeZone): List<PlannedNotification> {
        val today = now.toLocalDateTime(zone).date
        val meals: Map<MealSlot, LocalTime> = snapshot.meals.associate { it.slot to it.localTime }
        val slots = slotsOf(running(snapshot, today), meals)
        if (slots.isEmpty()) return emptyList()
        val schedules = slots.flatMap { s -> s.members.map { it.schedule } }.distinctBy { it.id }
        val labelled = schedules.size >= 2

        val endings = endingNotices(schedules, labelled, now, zone)
        val layout = layOut(slots, today, endings.size)

        val out = mutableListOf<PlannedNotification>()
        for (slot in slots) {
            val days = layout[slot]
            if (days == null) {
                // A daily request carries the numbers only when nothing about its membership can change (F6).
                val stable = slot.members.all { it.period.startDate <= today && it.period.endDate == null }
                val body = if (stable) withLabels(BODY, slot.members.map { it.schedule }, labelled) else BODY
                out += PlannedNotification(ALARM_PREFIX + slot.key, NotificationTrigger.Daily(slot.time), TITLE, body, slot.key)
            } else {
                out += once(slot, days, today, labelled, meals, now, zone)
            }
        }
        out += endings
        out += followUps(snapshot, slots, labelled, meals, now, zone, PENDING_BUDGET - out.size)
        return out
    }

    private class Layout(val slot: Slot, val need: Int, val minDays: Int, val must: Boolean)

    /**
     * Days of one-shots per slot; a slot without an entry gets a daily request (always so when a member runs today with
     * no end date; its body then names nobody unless nothing can change, see [plan]). A slot is laid out as one-shots when its
     * membership changes (a member ends, or starts later) within the days its share of the budget covers, or when it
     * must be: nobody runs today yet, and a daily request would ring before the start.
     */
    private fun layOut(slots: List<Slot>, today: LocalDate, endingCount: Int): Map<Slot, Int> {
        var candidates = slots.mapNotNull { slot ->
            val changes = slot.members.flatMap { m ->
                listOfNotNull(
                    m.period.startDate.takeIf { it > today }?.let { today.daysUntil(it) },
                    m.period.endDate?.let { today.daysUntil(it) + 1 },
                )
            }
            if (changes.isEmpty()) return@mapNotNull null
            // an open-ended member (running or starting later) next to a member running today keeps one repeating request:
            // dated one-shots would stop after the last one if the app is never opened, and a daily next to them would
            // ring twice (R1). It may ring generically in a gap before the later member starts, like the fallback daily
            // alarm until the app is opened. A slot whose members all start later keeps dated one-shots (it must not ring
            // before the start).
            val runningToday = slot.members.any { it.period.startDate <= today && (it.period.endDate?.let { e -> e >= today } ?: true) }
            if (runningToday && slot.members.any { it.period.endDate == null }) return@mapNotNull null
            val first = slot.members.minOf { maxOf(today, it.period.startDate) }
            val ends = slot.members.map { it.period.endDate }
            val need = if (ends.all { it != null }) first.daysUntil(ends.filterNotNull().max()) + 1 else UNBOUNDED
            val must = slot.membersOn(today).isEmpty()
            Layout(slot, need, if (must) 1 else minOf(need, changes.min() + 1), must)
        }
        while (true) {
            // every slot that stays a daily request takes one of the dose requests
            val budget = minOf(ONCE_BUDGET, PENDING_BUDGET - (slots.size - candidates.size)) - endingCount
            val shares = share(candidates, budget.coerceAtLeast(0))
            val bad = candidates.filter { !it.must && shares.getValue(it) < it.minDays }
            if (bad.isEmpty()) return candidates.associate { it.slot to shares.getValue(it) }
            candidates = candidates - bad.toSet()
        }
    }

    /** Water-filling: a slot that needs fewer days than an equal share takes only that and leaves the rest to the others. */
    private fun share(items: List<Layout>, budget: Int): Map<Layout, Int> {
        var left = budget
        var n = items.size
        val out = LinkedHashMap<Layout, Int>()
        for (item in items.sortedBy { it.need }) {
            val take = minOf(item.need, if (n > 0) left / n else 0)
            out[item] = take
            left -= take
            n--
        }
        return out
    }

    private fun once(
        slot: Slot,
        days: Int,
        today: LocalDate,
        labelled: Boolean,
        meals: Map<MealSlot, LocalTime>,
        now: Instant,
        zone: TimeZone,
    ): List<PlannedNotification> = buildList {
        var day = slot.members.minOf { maxOf(today, it.period.startDate) }
        repeat(days) {
            val members = slot.membersOn(day)
            if (members.isNotEmpty()) {
                val occurrence = occurrenceOrNull(members.first().alarm, meals, day, zone)
                if (occurrence != null && occurrence.scheduledAt > now) {
                    add(
                        PlannedNotification(
                            "$ALARM_PREFIX${slot.key}.$day", NotificationTrigger.Once(occurrence.localDateTime), TITLE,
                            withLabels(BODY, members.map { it.schedule }, labelled), slot.key,
                        ),
                    )
                }
            }
            day = day.plus(1, DateTimeUnit.DAY)
        }
    }

    /** One "내일 끝나요" notice per running schedule that has an end date (F5: its own id, whatever the numbers are). */
    private fun endingNotices(schedules: List<ScheduleView>, labelled: Boolean, now: Instant, zone: TimeZone): List<PlannedNotification> =
        schedules.mapNotNull { s ->
            val period = s.period ?: return@mapNotNull null
            val end = period.endDate ?: return@mapNotNull null
            val eve = end.plus(-1, DateTimeUnit.DAY)
            val at = LocalDateTime(eve, ENDING_REMINDER_TIME)
            if (eve < period.startDate || at.toInstant(zone) <= now) return@mapNotNull null
            val id = when (val sid = s.id) {
                ScheduleId.Legacy -> PERIOD_ENDING_ID
                is ScheduleId.Id -> "$PERIOD_ENDING_ID.${sid.uuid}"
            }
            PlannedNotification(id, NotificationTrigger.Once(at), TITLE, if (labelled) "일정 ${s.no} $ENDING_BODY" else ENDING_BODY, null)
        }

    private fun occurrenceOrNull(a: AlarmSetting, meals: Map<MealSlot, LocalTime>, day: LocalDate, zone: TimeZone) =
        try { AlarmCalculator.calculate(a, meals, day, zone) } catch (e: DomainValidationException) { null }

    /**
     * Slot doses whose notification can leave the lock screen: every stored occurrence of the slot at that time (of the
     * schedules that still exist) has an answer (any of 약 먹음 / 약 안 먹음 / 기억이 안남). One unanswered schedule keeps
     * it, and so does a running schedule of the slot that has no stored occurrence yet: it has not answered either.
     */
    fun answeredDoses(snapshot: CareSnapshot, now: Instant, zone: TimeZone): List<AnsweredDose> {
        val today = now.toLocalDateTime(zone).date
        val live = snapshot.schedules.map { it.id }.toSet()
        return snapshot.occurrences
            .filter { it.scheduleId in live }
            .filter { o ->
                val day = o.scheduledAt.toLocalDateTime(o.zone).date
                day >= today.plus(-1, DateTimeUnit.DAY) && day <= today.plus(FOLLOW_UP_DAYS, DateTimeUnit.DAY)
            }
            .groupBy { slotKey(it.scheduledAt.toLocalDateTime(it.zone).time) to it.scheduledAt }
            .filter { (k, group) -> group.all { it.systemStatus == carefull.contract.SystemStatus.Responded } && everyRunningMemberStored(snapshot, k.second, group) }
            .map { (k, _) -> AnsweredDose(k.first, k.second) }
            .sortedBy { it.scheduledAt }
    }

    private fun everyRunningMemberStored(snapshot: CareSnapshot, scheduledAt: Instant, group: List<OccurrenceEntry>): Boolean {
        val local = scheduledAt.toLocalDateTime(group.first().zone)
        val meals: Map<MealSlot, LocalTime> = snapshot.meals.associate { it.slot to it.localTime }
        val stored = group.map { it.scheduleId }.toSet()
        return snapshot.schedules.all { s ->
            val period = s.period
            val rings = period != null && local.date in period && s.alarms.any { a ->
                try { timeOfDay(a.setting, meals) == local.time } catch (e: DomainValidationException) { false }
            }
            !rings || s.id in stored
        }
    }

    /**
     * The slot keys that only schedule [id] has among the running schedules: when it is deleted, the notifications of
     * these slots already delivered must leave the lock screen too (F9).
     */
    fun exclusiveSlotKeys(snapshot: CareSnapshot, id: ScheduleId, now: Instant, zone: TimeZone): Set<String> {
        val meals: Map<MealSlot, LocalTime> = snapshot.meals.associate { it.slot to it.localTime }
        val today = now.toLocalDateTime(zone).date
        val others = slotsOf(running(snapshot, today).filter { it.id != id }, meals).map { it.key }.toSet()
        val own = snapshot.schedules.firstOrNull { it.id == id } ?: return emptySet()
        return slotsOf(listOf(own), meals).map { it.key }.filter { it !in others }.toSet()
    }

    /**
     * Follow-up one-shots of doses not yet answered, earliest first, at most [budget]. A slot dose is reminded while at
     * least one of its schedules has no answer; the text names only those.
     */
    private fun followUps(
        snapshot: CareSnapshot,
        slots: List<Slot>,
        labelled: Boolean,
        meals: Map<MealSlot, LocalTime>,
        now: Instant,
        zone: TimeZone,
        budget: Int,
    ): List<PlannedNotification> {
        if (budget <= 0) return emptyList()
        val today = now.toLocalDateTime(zone).date
        val stored = snapshot.occurrences.groupBy { it.scheduleId to it.scheduledAt }
        val all = mutableListOf<Pair<Instant, PlannedNotification>>()
        for (d in -1..FOLLOW_UP_DAYS) {
            val day = today.plus(d, DateTimeUnit.DAY)
            for (slot in slots) {
                val members = slot.membersOn(day)
                if (members.isEmpty()) continue
                val base = occurrenceOrNull(members.first().alarm, meals, day, zone) ?: continue
                // A dose already past has a card (and so can be answered in the app) only if its occurrence was stored; the
                // app never creates past occurrences when an alarm is first set, and a reminder that cannot be switched
                // off from the screen must not ring (review 2026-12-08, F1).
                val unanswered = members.filter { m ->
                    val occurrences = stored[m.schedule.id to base.scheduledAt]
                    if (occurrences == null) base.scheduledAt > now else occurrences.any { it.systemStatus != carefull.contract.SystemStatus.Responded }
                }
                if (unanswered.isEmpty()) continue
                val body = withLabels(FOLLOW_UP_BODY, unanswered.map { it.schedule }, labelled)
                for (k in 1..FOLLOW_UP_COUNT) {
                    val at = base.scheduledAt + (k * FOLLOW_UP_MINUTES).minutes
                    if (at <= now) continue
                    all += at to PlannedNotification(
                        "$ALARM_PREFIX${slot.key}.$day.f$k", NotificationTrigger.Once(at.toLocalDateTime(zone)), TITLE, body, slot.key,
                    )
                }
            }
        }
        return all.sortedBy { it.first }.take(budget).map { it.second }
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

    /** Alarm key carried by a dose request id ("carefull.alarm.<key>", "….<key>.<date>" or "….<key>.<date>.f<k>"). */
    fun alarmKeyOf(requestId: String): String? {
        if (!requestId.startsWith(ALARM_PREFIX)) return null
        val rest = requestId.removePrefix(ALARM_PREFIX)
        return Regex("^(.*)\\.[0-9]{4}-[0-9]{2}-[0-9]{2}(\\.f[0-9]+)?$").matchEntire(rest)?.groupValues?.get(1) ?: rest
    }
}
