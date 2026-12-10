package carefull.checkin

import carefull.feature.medication.alarm.PlannedNotification
import carefull.feature.medication.alarm.NotificationTrigger
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * The morning/evening "몸은 어떠세요?" check-in (docs/checkin-plan.md). [prompt] is both the notification text and the
 * question shown in the popup and the chat: generic, never a disease or medicine.
 */
enum class CheckinSlot(val wire: String, val origin: String, val prompt: String) {
    MORNING("morning", "checkin_morning", "좋은 아침이에요. 오늘 몸은 어떠세요?"),
    NIGHT("night", "checkin_night", "오늘 하루 몸은 어떠셨어요?");

    /** Local notification request id `carefull.checkin.<slot>` (starts with the shared `carefull.` prefix). */
    val notificationId: String get() = CheckinPlanner.ID_PREFIX + wire

    companion object {
        fun fromWire(s: String?): CheckinSlot? = entries.firstOrNull { it.wire == s }
        fun fromOrigin(s: String?): CheckinSlot? = entries.firstOrNull { it.origin == s }
        fun fromNotificationId(id: String): CheckinSlot? =
            if (id.startsWith(CheckinPlanner.ID_PREFIX)) fromWire(id.removePrefix(CheckinPlanner.ID_PREFIX)) else null
    }
}

/** One slot's state for one local day. Stored once per slot and day; the first write wins. */
enum class CheckinDayState(val wire: String) {
    None("none"), Answered("answered"), Skipped("skipped");

    companion object {
        fun fromWire(s: String): CheckinDayState = entries.firstOrNull { it.wire == s } ?: throw IllegalArgumentException("checkin state")
    }
}

data class CheckinSlotSetting(val enabled: Boolean, val time: LocalTime)

/**
 * Device-only settings (plan Q3: no sync). Morning must start at [EARLIEST_MORNING] or later and before the night
 * time, so the two windows never overlap (night runs until [CheckinWindow.NIGHT_END] the next day).
 */
data class CheckinSettings(val morning: CheckinSlotSetting, val night: CheckinSlotSetting) {
    fun slot(slot: CheckinSlot): CheckinSlotSetting = if (slot == CheckinSlot.MORNING) morning else night

    fun valid(): Boolean = morning.time >= EARLIEST_MORNING && morning.time < night.time

    fun with(slot: CheckinSlot, value: CheckinSlotSetting): CheckinSettings =
        if (slot == CheckinSlot.MORNING) copy(morning = value) else copy(night = value)

    companion object {
        val DEFAULT_MORNING = LocalTime(8, 0)
        val DEFAULT_NIGHT = LocalTime(21, 0)
        val EARLIEST_MORNING = LocalTime(4, 0)

        /** 08:00 and 21:00 (현 2026-12-07), both [enabled] or both off. */
        fun defaults(enabled: Boolean) =
            CheckinSettings(CheckinSlotSetting(enabled, DEFAULT_MORNING), CheckinSlotSetting(enabled, DEFAULT_NIGHT))

        /**
         * The settings in use: the saved ones, else (nothing saved, or a damaged row) everything off. The defaults are
         * written to the store by [CheckinController] only once the account is on the consent version that covers the
         * check-in, so a background notification action never switches a check-in on by itself.
         */
        fun fromStore(stored: CheckinSettings?): CheckinSettings = stored?.takeIf { it.valid() } ?: defaults(false)
    }
}

/** Texts that are not the question itself. */
object CheckinTexts {
    const val TITLE = "몸 상태 물어보기"

    /** Shown (and stored) when the reply could not be sent: no medical text, nothing summarised (plan §3). */
    const val LOCAL_REPLY = "말씀해 주셔서 고마워요. 기록해 둘게요."
}

/** Pure: the notification requests of a settings value. Daily, repeating, no re-reminder (plan Q5). */
object CheckinPlanner {
    const val ID_PREFIX = "carefull.checkin."
    const val CATEGORY = "carefull.checkin"

    fun plan(settings: CheckinSettings): List<PlannedNotification> =
        CheckinSlot.entries.filter { settings.slot(it).enabled }.map { slot ->
            PlannedNotification(
                id = slot.notificationId,
                trigger = NotificationTrigger.Daily(settings.slot(slot).time),
                title = CheckinTexts.TITLE,
                body = slot.prompt,
                alarmKey = null,
                category = CATEGORY,
            )
        }
}

/** A slot whose window is open: the answer is recorded for [localDate] (Asia/Seoul day the app counts it for). */
data class DueCheckin(val slot: CheckinSlot, val localDate: LocalDate)

/**
 * Pure window and day logic (plan §2). Morning: from the morning time up to the night time. Night: from the night
 * time until 04:00 the next day; after midnight it still counts as the evening before. Disabled slots never open.
 */
@OptIn(ExperimentalTime::class)
object CheckinWindow {
    val NIGHT_END = LocalTime(4, 0)
    val SEOUL: TimeZone = TimeZone.of("Asia/Seoul")

    fun open(now: Instant, settings: CheckinSettings, zone: TimeZone = SEOUL): DueCheckin? {
        val local = now.toLocalDateTime(zone)
        val t = local.time
        if (settings.morning.enabled && t >= settings.morning.time && t < settings.night.time) {
            return DueCheckin(CheckinSlot.MORNING, local.date)
        }
        if (settings.night.enabled) {
            if (t >= settings.night.time) return DueCheckin(CheckinSlot.NIGHT, local.date)
            if (t < NIGHT_END) return DueCheckin(CheckinSlot.NIGHT, local.date.minus(DatePeriod(days = 1)))
        }
        return null
    }

    /** The window of [slot] only (a tapped notification asks for one slot); null when it is not open. */
    fun openFor(slot: CheckinSlot, now: Instant, settings: CheckinSettings, zone: TimeZone = SEOUL): DueCheckin? =
        open(now, settings, zone)?.takeIf { it.slot == slot }
}
