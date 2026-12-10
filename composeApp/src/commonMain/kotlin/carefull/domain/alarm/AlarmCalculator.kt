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

sealed interface AlarmSetting {
    /** Meal-relative alarm. The 30-minute default is only a suggestion until the user saves. */
    data class Relative(
        val alarmType: AlarmType,
        val mealSlot: MealSlot,
        val offsetMinutes: Int = DEFAULT_ALARM_OFFSET_MINUTES,
    ) : AlarmSetting {
        init {
            if (alarmType == AlarmType.FixedTime) throw DomainValidationException("alarm_type_not_relative")
            if (offsetMinutes < 1 || offsetMinutes > MAX_ALARM_OFFSET_MINUTES) throw DomainValidationException("offset_out_of_range")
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
     * calendar day. DST gaps/overlaps follow kotlinx-datetime (gap: shifted forward; overlap: earlier offset).
     */
    fun calculate(setting: AlarmSetting, meals: Map<MealSlot, LocalTime>, mealDate: LocalDate, zone: TimeZone): Occurrence =
        when (setting) {
            is AlarmSetting.Fixed -> Occurrence(mealDate.atTime(setting.localTime).toInstant(zone), zone)
            is AlarmSetting.Relative -> {
                val mealTime = meals[setting.mealSlot] ?: throw DomainValidationException("meal_time_missing")
                val meal = mealDate.atTime(mealTime).toInstant(zone)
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
}
