package carefull.feature.medication.alarm

import carefull.contract.MealSlot
import carefull.data.engine.CareEngine
import carefull.domain.alarm.AlarmCalculator
import carefull.domain.alarm.AlarmSetting
import carefull.domain.alarm.DomainValidationException
import carefull.contract.SystemStatus
import carefull.domain.care.AlarmEntry
import carefull.domain.care.CareSnapshot
import carefull.domain.care.EnvelopeEntry
import carefull.domain.care.EnvelopeLabels
import carefull.domain.care.EnvelopeStatus
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

enum class NotificationPermission { Granted, Denied, NotDetermined }

sealed interface NotificationTrigger {
    /** Repeats every day at this local time (iOS: one `UNCalendarNotificationTrigger(repeats: true)`). */
    data class Daily(val time: LocalTime) : NotificationTrigger

    /** Fires once at this local date-time. */
    data class Once(val at: LocalDateTime) : NotificationTrigger
}

/** One local notification request. Text is generic: never a disease name or medicine (MVP §6.2); only `약봉투 N` labels. */
data class PlannedNotification(
    val id: String,
    val trigger: NotificationTrigger,
    val title: String,
    val body: String,
    /** The envelope alarms this request reminds of (`env:<sid>:alarm:…`); empty: not a dose request. */
    val alarmKeys: List<String> = emptyList(),
    /**
     * The notification offers `약 먹음 / 약 안 먹음 / 기억이 안남`, recorded on every one of [alarmKeys]. Only when they all
     * belong to one envelope: a merged request of two envelopes has no buttons, the answer is given per envelope in the
     * app (pill-envelope D11, T2-Q1).
     */
    val answerable: Boolean = false,
    /** Notification category (iOS `categoryIdentifier`); null: dose requests use the dose categories, everything else none. */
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
     * Removes already delivered dose notifications whose alarms are *all* answered ([NotificationPlanner.allAnswered]),
     * so an answered dose leaves the lock screen (현 2026-12-07: the reminder stays until the dose is marked). A merged
     * notification with one envelope still unanswered stays. Default: nothing to remove.
     */
    suspend fun removeDeliveredFor(answered: List<AnsweredDose>) {}

    /**
     * Removes delivered dose notifications whose alarms are all among [alarmKeys] (a deleted envelope's, AC-19;
     * [NotificationPlanner.namesOnly]): a merged one that also names an envelope still there stays. Old notifications
     * with an envelope-free key match too. Default: nothing.
     */
    suspend fun removeDeliveredForKeys(alarmKeys: Set<String>) {}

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
 * Pure: which notification requests the saved envelopes need right now (pill-envelope T2 §7).
 *
 * - Doses of every running envelope are grouped by the minute they ring at: two envelopes (or two alarms of one) at the
 *   same minute are one request whose body lists the `약봉투 N` labels; it offers the answer buttons only when all its
 *   alarms belong to one envelope.
 * - A time whose envelopes stay the same for the next [HORIZON_DAYS] days is one daily repeating request (iOS keeps at
 *   most 64 pending requests, so dates are never laid out far ahead). Otherwise (an envelope starts or ends in that
 *   window) one dated request per day of the window; when that overruns [ONCE_BUDGET] the window is today and tomorrow.
 * - A time whose envelopes all have an end date is laid out day by day up to the last end date, earliest end first,
 *   while the dated requests fit [ONCE_BUDGET]: nothing rings after the end even if the app is never opened again.
 * - Until a dose is marked it is reminded [FOLLOW_UP_COUNT] more times, naming only the envelopes not answered yet.
 * - The evening before an envelope's end date, one notice per date (the nearest [EVE_BUDGET] dates).
 *
 * Budget: dated + daily dose requests <= [ONCE_BUDGET] (saving is capped at [CareEngine.MAX_DOSE_TIMES] = 24 times of
 * day, so 2 per time always fits), notices <= [EVE_BUDGET], follow-ups fill up to [PENDING_BUDGET]; with the 2 check-ins
 * at most 62 of the iOS limit of 64.
 */
@OptIn(ExperimentalTime::class)
object NotificationPlanner {
    const val PREFIX = "carefull."
    const val DOSE_PREFIX = "carefull.dose."

    /** Request ids before pill envelopes (`carefull.alarm.<key>…`): only still delivered or pending from an older version. */
    const val ALARM_PREFIX = "carefull.alarm."
    const val PERIOD_ENDING_PREFIX = "carefull.period.ending."
    const val TITLE = "복약 알림"
    const val BODY = "약 드실 시간이에요"
    const val ENDING_BODY = "복약 기간이 내일 끝나요"
    const val FOLLOW_UP_BODY = "아직 약 먹음을 누르지 않으셨어요"

    /**
     * Until a dose is marked it is reminded again: [FOLLOW_UP_COUNT] more notifications, [FOLLOW_UP_MINUTES] apart (현
     * 2026-12-07: every 10 minutes). They are dated one-shots laid out for the next days only; iOS keeps 64 pending
     * requests, so the total stays under [PENDING_BUDGET]. Marking the dose (in the app or on a notification button)
     * rebuilds the plan without them and removes the delivered ones.
     */
    const val FOLLOW_UP_COUNT = 5
    const val FOLLOW_UP_MINUTES = 10
    const val PENDING_BUDGET = 60

    /** Pending dose requests (daily + dated) allowed (iOS limit 64, the rest is headroom for other notifications). */
    const val ONCE_BUDGET = 48

    /** Pending "기간이 내일 끝나요" notices (one per evening). */
    const val EVE_BUDGET = 3
    const val HORIZON_DAYS = 7
    const val MAX_LABELS_SHOWN = 3
    val ENDING_REMINDER_TIME = LocalTime(19, 0)

    private const val FOLLOW_UP_DAYS = 3
    private const val KEY_SEPARATOR = "|"

    /** One alarm of a running envelope, with the wall-clock time it rings at. */
    private class Member(val envelope: EnvelopeEntry, val alarm: AlarmEntry, val time: LocalTime)

    /** One member's dose on a day: the meal date it belongs to and the moment it rings. */
    private class Dose(val member: Member, val mealDate: LocalDate, val at: Instant, val local: LocalDateTime)

    fun plan(snapshot: CareSnapshot, now: Instant, zone: TimeZone): List<PlannedNotification> {
        val meals: Map<MealSlot, LocalTime> = snapshot.meals.associate { it.slot to it.localTime }
        val today = now.toLocalDateTime(zone).date
        val members = members(snapshot, meals, today)
        if (members.isEmpty()) return eveNotices(snapshot, today, now, zone)
        val times = members.map { it.time }.distinct().sorted().take(CareEngine.MAX_DOSE_TIMES)
        val byTime = members.groupBy { it.time }

        fun doses(time: LocalTime, day: LocalDate): List<Dose> = byTime.getValue(time).mapNotNull { m -> doseOn(m, meals, day, zone) }
        fun signature(time: LocalTime, day: LocalDate) = doses(time, day).map { it.member.alarm.key }.sorted()

        // A time whose envelopes all start later is laid out from that start (nothing would ring before it, and the app
        // may not be opened in between); the others from today.
        fun window(t: LocalTime, days: Int): List<LocalDate> {
            val from = maxOf(today, byTime.getValue(t).minOf { it.envelope.period.startDate })
            return (0 until days).map { from.plus(it, DateTimeUnit.DAY) }
        }
        val daily = times.filter { t ->
            val first = signature(t, today)
            first.isNotEmpty() && window(t, HORIZON_DAYS).all { signature(t, it) == first }
        }.toSet()
        fun dated(t: LocalTime, days: List<LocalDate>) = days.mapNotNull { day ->
            doses(t, day).filter { it.at > now }.takeIf { it.isNotEmpty() }?.let { day to it }
        }
        var chosen: MutableMap<LocalTime, List<Pair<LocalDate, List<Dose>>>> =
            times.filter { it !in daily }.associateWith { dated(it, window(it, HORIZON_DAYS)) }.toMutableMap()
        fun cost() = daily.size - chosen.keys.count { it in daily } + chosen.values.sumOf { it.size }
        if (cost() > ONCE_BUDGET) {
            chosen = times.filter { it !in daily }.associateWith { dated(it, window(it, 2)) }.toMutableMap()
        }
        // Times whose envelopes all end: laid out to the end, so nothing rings after it (earliest end first).
        val finite = times.mapNotNull { t ->
            val ends = byTime.getValue(t).map { it.envelope.period.endDate }
            if (ends.any { it == null }) null else t to ends.maxOf { it!! }
        }.sortedWith(compareBy({ it.second }, { it.first }))
        for ((t, end) in finite) {
            // the last night's dose can ring after midnight (bedtime before 04:00, dinner + offset): end + 1 is still
            // laid out, and the per-dose meal-date check keeps the night after the end out (review 2026-12-10, F2)
            val lastRing = end.plus(1, DateTimeUnit.DAY)
            if (lastRing < today) continue
            val days = generateSequence(window(t, 1).first()) { it.plus(1, DateTimeUnit.DAY) }.takeWhile { it <= lastRing }.toList()
            val full = dated(t, days)
            val before = cost()
            val current = if (t in chosen) chosen.getValue(t).size else if (t in daily) 1 else 0
            if (before - current + full.size <= ONCE_BUDGET) chosen[t] = full
        }

        val out = mutableListOf<PlannedNotification>()
        for (t in times) {
            if (t in chosen) {
                for ((day, ds) in chosen.getValue(t)) {
                    out += doseRequest("$DOSE_PREFIX${hhmm(t)}.$day", NotificationTrigger.Once(ds.minOf { it.at }.toLocalDateTime(zone)), BODY, ds.map { it.member })
                }
            } else if (t in daily) {
                out += doseRequest("$DOSE_PREFIX${hhmm(t)}", NotificationTrigger.Daily(t), BODY, doses(t, today).map { it.member })
            }
        }
        val eve = eveNotices(snapshot, today, now, zone)
        out += followUps(snapshot, times, ::doses, today, now, zone, budget = PENDING_BUDGET - out.size - eve.size)
        out += eve
        return out
    }

    /**
     * Alarms of envelopes that may still ring (AC-18: an envelope past its end date stops ringing). The day after the end
     * stays in, for the last night's dose after midnight; [doseOn] keeps only doses whose meal date is in the period.
     */
    private fun members(snapshot: CareSnapshot, meals: Map<MealSlot, LocalTime>, today: LocalDate): List<Member> =
        snapshot.envelopes.filter { it.mayRingOn(today) }.flatMap { e ->
            e.alarms.mapNotNull { a ->
                val time = try { AlarmCalculator.timeOfDay(a.setting, meals) } catch (ex: DomainValidationException) { return@mapNotNull null }
                Member(e, a, time)
            }
        }

    private fun doseOn(m: Member, meals: Map<MealSlot, LocalTime>, day: LocalDate, zone: TimeZone): Dose? = try {
        AlarmCalculator.occurrencesOn(m.alarm.setting, meals, day, zone)
            .firstOrNull { it.first in m.envelope.period }
            ?.let { (mealDate, o) -> Dose(m, mealDate, o.scheduledAt, o.localDateTime) }
    } catch (e: DomainValidationException) {
        null
    }

    private fun doseRequest(id: String, trigger: NotificationTrigger, body: String, members: List<Member>): PlannedNotification {
        val envelopes = members.map { it.envelope }.distinctBy { it.scheduleId }
        return PlannedNotification(
            id, trigger, TITLE, "$body · ${labels(envelopes.map { it.labelNumber })}",
            members.map { it.alarm.key }.distinct().sorted(), answerable = envelopes.size == 1,
        )
    }

    /** `약봉투 1, 약봉투 2`; more than [MAX_LABELS_SHOWN]: `약봉투 1, 약봉투 2, 약봉투 3 외 2개` (large text must not cut it). */
    fun labels(numbers: List<Int>): String {
        val sorted = numbers.distinct().sorted()
        val shown = sorted.take(MAX_LABELS_SHOWN).joinToString(", ") { EnvelopeLabels.short(it) }
        return if (sorted.size > MAX_LABELS_SHOWN) "$shown 외 ${sorted.size - MAX_LABELS_SHOWN}개" else shown
    }

    /** "복약 기간이 내일 끝나요" the evening before each end date, envelopes ending the same day in one notice. */
    private fun eveNotices(snapshot: CareSnapshot, today: LocalDate, now: Instant, zone: TimeZone): List<PlannedNotification> =
        snapshot.envelopes.filter { it.status(today) != EnvelopeStatus.Ended }.mapNotNull { e ->
            val end = e.period.endDate ?: return@mapNotNull null
            val eve = end.plus(-1, DateTimeUnit.DAY)
            if (eve < e.period.startDate || LocalDateTime(eve, ENDING_REMINDER_TIME).toInstant(zone) <= now) null else eve to e
        }.groupBy({ it.first }, { it.second }).entries.sortedBy { it.key }.take(EVE_BUDGET).map { (eve, envelopes) ->
            PlannedNotification(
                "$PERIOD_ENDING_PREFIX$eve", NotificationTrigger.Once(LocalDateTime(eve, ENDING_REMINDER_TIME)), TITLE,
                "${labels(envelopes.map { it.labelNumber })} $ENDING_BODY",
            )
        }

    /** The recorded dose of [alarm] at [at], if stored (and, for [answered], answered). */
    private fun stored(snapshot: CareSnapshot, alarm: AlarmEntry, at: Instant) = snapshot.occurrences.firstOrNull {
        it.scheduledAt == at && (it.alarmRecordId == alarm.recordId || (it.alarmRecordId == null && it.scheduleId == alarm.scheduleId))
    }

    /** Follow-up one-shots of doses not yet answered, earliest first, at most [budget]. */
    private fun followUps(
        snapshot: CareSnapshot,
        times: List<LocalTime>,
        doses: (LocalTime, LocalDate) -> List<Dose>,
        today: LocalDate,
        now: Instant,
        zone: TimeZone,
        budget: Int,
    ): List<PlannedNotification> {
        if (budget <= 0) return emptyList()
        val all = mutableListOf<Pair<Instant, PlannedNotification>>()
        for (d in -1..FOLLOW_UP_DAYS) {
            val day = today.plus(d, DateTimeUnit.DAY)
            for (t in times) {
                val open = doses(t, day).filter { dose ->
                    val record = stored(snapshot, dose.member.alarm, dose.at)
                    if (record?.systemStatus == SystemStatus.Responded) return@filter false
                    // A dose already past has a card (and so can be answered in the app) only if its occurrence was
                    // stored; a reminder that cannot be switched off from the screen must not ring (review 2026-12-08, F1).
                    dose.at > now || record != null
                }
                if (open.isEmpty()) continue
                val base = open.minOf { it.at }
                for (k in 1..FOLLOW_UP_COUNT) {
                    val at = base + (k * FOLLOW_UP_MINUTES).minutes
                    if (at <= now) continue
                    all += at to doseRequest(
                        "$DOSE_PREFIX${hhmm(t)}.$day.f$k", NotificationTrigger.Once(at.toLocalDateTime(zone)), FOLLOW_UP_BODY, open.map { it.member },
                    )
                }
            }
        }
        return all.sortedBy { it.first }.take(budget).map { it.second }
    }

    /** Doses with a recorded answer (any of 약 먹음 / 약 안 먹음 / 기억이 안남) near now, by their envelope alarm key. */
    fun answeredDoses(snapshot: CareSnapshot, now: Instant, zone: TimeZone): List<AnsweredDose> {
        val keyOf = snapshot.envelopes.flatMap { it.alarms }.associate { it.recordId to it.key }
        val from = now - (2 * 24).hours
        val to = now + ((FOLLOW_UP_DAYS + 1) * 24).hours
        return snapshot.occurrences.filter { it.systemStatus == SystemStatus.Responded && it.scheduledAt in from..to }
            .mapNotNull { o -> o.alarmRecordId?.let(keyOf::get)?.let { AnsweredDose(it, o.scheduledAt) } }
    }

    /**
     * A delivered dose notification of [keys], fired at [firedAtMs], may leave the screen: every one of its alarms has an
     * answer within [windowMs]. A key from before pill envelopes (`alarm:…`) matches the envelope alarm it became.
     */
    fun allAnswered(keys: List<String>, firedAtMs: Long, answered: List<AnsweredDose>, windowMs: Long): Boolean =
        keys.isNotEmpty() && keys.all { k ->
            answered.any { a ->
                (a.alarmKey == k || (CareEngine.scheduleIdOfKey(k) == null && a.alarmKey.endsWith(":$k"))) &&
                    kotlin.math.abs(a.scheduledAt.toEpochMilliseconds() - firedAtMs) <= windowMs
            }
        }

    /**
     * A delivered notification naming [keys] names only alarms of [deleted] (an old envelope-free key: the alarm it
     * became), so it may leave the screen. A merged one that also names an envelope still there stays (safety F4).
     */
    fun namesOnly(keys: List<String>, deleted: Set<String>): Boolean = keys.isNotEmpty() && keys.all { k ->
        k in deleted || (CareEngine.scheduleIdOfKey(k) == null && deleted.any { it.endsWith(":$k") })
    }

    /** The alarm keys as one platform string (iOS userInfo `alarmKey`, so the Swift host passes it on unchanged). */
    fun joinKeys(keys: List<String>): String = keys.joinToString(KEY_SEPARATOR)

    fun splitKeys(joined: String): List<String> = joined.split(KEY_SEPARATOR).filter { it.isNotEmpty() }

    /** Local time of day of an alarm (meal ± offset wraps around midnight). */
    fun timeOfDay(alarm: AlarmSetting, meals: Map<MealSlot, LocalTime>): LocalTime = AlarmCalculator.timeOfDay(alarm, meals)

    /** Alarm key carried by an old dose request id ("carefull.alarm.<key>", "….<key>.<date>" or "….<key>.<date>.f<k>"). */
    fun alarmKeyOf(requestId: String): String? {
        if (!requestId.startsWith(ALARM_PREFIX)) return null
        val rest = requestId.removePrefix(ALARM_PREFIX)
        return Regex("^(.*)\\.[0-9]{4}-[0-9]{2}-[0-9]{2}(\\.f[0-9]+)?$").matchEntire(rest)?.groupValues?.get(1) ?: rest
    }

    private fun hhmm(t: LocalTime) = t.hour.toString().padStart(2, '0') + ":" + t.minute.toString().padStart(2, '0')
}
