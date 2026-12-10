package carefull.domain.alarm

import carefull.contract.AlarmType
import carefull.contract.MealSlot
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.minutes
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Invalid user/domain input (never a storage failure). [code] is a stable technical code. */
class DomainValidationException(val code: String) : Exception(code)

const val DEFAULT_ALARM_OFFSET_MINUTES = 30
const val MAX_ALARM_OFFSET_MINUTES = 24 * 60

/** Offset 0 is "식후 즉시" (right after the meal) and exists only for [AlarmType.AfterMeal] (pill-envelope D5, T2-Q4). */
const val MIN_ALARM_OFFSET_MINUTES = 0

/**
 * A bedtime before this is the night of the previous calendar date (취침 00:20 on the night of 12-09 is 12-10 00:20),
 * the same 04:00 boundary as the evening check-in (pill-envelope T2-Q3 / D-6).
 */
val BEDTIME_NIGHT_END = LocalTime(4, 0)

sealed interface AlarmSetting {
    /**
     * Meal-relative alarm. The 30-minute default is only a suggestion until the user saves. [MealSlot.Bedtime] is
     * "취침 전" and only exists as [AlarmType.BeforeMeal]; offset 0 only as [AlarmType.AfterMeal] ("식후 즉시").
     */
    data class Relative(
        val alarmType: AlarmType,
        val mealSlot: MealSlot,
        val offsetMinutes: Int = DEFAULT_ALARM_OFFSET_MINUTES,
    ) : AlarmSetting {
        init {
            if (alarmType == AlarmType.FixedTime) throw DomainValidationException("alarm_type_not_relative")
            if (offsetMinutes < MIN_ALARM_OFFSET_MINUTES || offsetMinutes > MAX_ALARM_OFFSET_MINUTES) throw DomainValidationException("offset_out_of_range")
            if (offsetMinutes == 0 && alarmType != AlarmType.AfterMeal) throw DomainValidationException("offset_out_of_range")
            if (mealSlot == MealSlot.Bedtime && alarmType != AlarmType.BeforeMeal) throw DomainValidationException("bedtime_needs_before")
        }
    }

    data class Fixed(val localTime: LocalTime) : AlarmSetting
}

@OptIn(ExperimentalTime::class)
data class Occurrence(val scheduledAt: Instant, val zone: TimeZone) {
    val localDateTime get() = scheduledAt.toLocalDateTime(zone)
    val localDate: LocalDate get() = localDateTime.date
}

/** Pure alarm-time calculation. No clock, no storage, no mutation of inputs. */
@OptIn(ExperimentalTime::class)
object AlarmCalculator {
    /**
     * The occurrence for the meal on [mealDate]. A before-meal alarm for a 00:10 meal lands on the previous
     * calendar day. A bedtime before [BEDTIME_NIGHT_END] belongs to the night of [mealDate], so it is on the next
     * calendar date. DST gaps/overlaps follow kotlinx-datetime (gap: shifted forward; overlap: earlier offset).
     */
    fun calculate(setting: AlarmSetting, meals: Map<MealSlot, LocalTime>, mealDate: LocalDate, zone: TimeZone): Occurrence =
        when (setting) {
            is AlarmSetting.Fixed -> Occurrence(mealDate.atTime(setting.localTime).toInstant(zone), zone)
            is AlarmSetting.Relative -> {
                val mealTime = meals[setting.mealSlot] ?: throw DomainValidationException("meal_time_missing")
                val anchor = if (setting.mealSlot == MealSlot.Bedtime && mealTime < BEDTIME_NIGHT_END) mealDate.plus(1, DateTimeUnit.DAY) else mealDate
                val meal = anchor.atTime(mealTime).toInstant(zone)
                val offset = setting.offsetMinutes.minutes
                Occurrence(if (setting.alarmType == AlarmType.BeforeMeal) meal - offset else meal + offset, zone)
            }
        }

    /** First occurrence strictly after [afterExclusive], looking at meal dates around its local date. */
    fun nextOccurrence(
        setting: AlarmSetting,
        meals: Map<MealSlot, LocalTime>,
        afterExclusive: Instant,
        zone: TimeZone,
    ): Occurrence {
        val day = afterExclusive.toLocalDateTime(zone).date
        for (offsetDays in -1..2) {
            val candidate = calculate(setting, meals, day.plus(offsetDays, DateTimeUnit.DAY), zone)
            if (candidate.scheduledAt > afterExclusive) return candidate
        }
        throw DomainValidationException("no_next_occurrence")
    }

    /** Occurrences whose own local date is [date] (start of day inclusive, next day start exclusive). */
    fun occurrencesOn(
        setting: AlarmSetting,
        meals: Map<MealSlot, LocalTime>,
        date: LocalDate,
        zone: TimeZone,
    ): List<Pair<LocalDate, Occurrence>> {
        val mealDates = if (setting is AlarmSetting.Fixed) listOf(date) else
            listOf(date.plus(-1, DateTimeUnit.DAY), date, date.plus(1, DateTimeUnit.DAY))
        return mealDates.mapNotNull { mealDate ->
            val occurrence = calculate(setting, meals, mealDate, zone)
            if (occurrence.localDate == date) mealDate to occurrence else null
        }
    }

    /**
     * Wall-clock time of day every occurrence of [setting] rings at (meal ± offset wraps around midnight). The one place
     * that decides it for notification grouping and the editor (pill-envelope T2 §5).
     */
    fun timeOfDay(setting: AlarmSetting, meals: Map<MealSlot, LocalTime>): LocalTime = when (setting) {
        is AlarmSetting.Fixed -> setting.localTime
        is AlarmSetting.Relative -> {
            val meal = meals[setting.mealSlot] ?: throw DomainValidationException("meal_time_missing")
            val sign = if (setting.alarmType == AlarmType.BeforeMeal) -1 else 1
            val minutes = ((meal.hour * 60 + meal.minute + sign * setting.offsetMinutes) % 1440 + 1440) % 1440
            LocalTime(minutes / 60, minutes % 60)
        }
    }
}
