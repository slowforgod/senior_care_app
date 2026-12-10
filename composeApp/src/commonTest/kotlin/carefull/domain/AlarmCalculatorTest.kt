package carefull.domain

import carefull.contract.AlarmType
import carefull.contract.MealSlot
import carefull.domain.alarm.AlarmCalculator
import carefull.domain.alarm.AlarmSetting
import carefull.domain.alarm.DEFAULT_ALARM_OFFSET_MINUTES
import carefull.domain.alarm.DomainValidationException
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class AlarmCalculatorTest {
    private val seoul = TimeZone.of("Asia/Seoul")
    private val date = LocalDate(2026, 10, 7)
    private val meals = mapOf(MealSlot.Breakfast to LocalTime(8, 0))

    @Test
    fun defaultOffsetIsThirtyMinutes() {
        assertEquals(30, DEFAULT_ALARM_OFFSET_MINUTES)
        assertEquals(30, AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Breakfast).offsetMinutes)
    }

    @Test
    fun beforeMealThirtyMinutesIs0730Kst() {
        val o = AlarmCalculator.calculate(AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Breakfast), meals, date, seoul)
        assertEquals(Instant.parse("2026-10-06T22:30:00Z"), o.scheduledAt)
        assertEquals(LocalTime(7, 30), o.localDateTime.time)
        assertEquals(date, o.localDate)
    }

    @Test
    fun afterMealThirtyMinutesIs0830Kst() {
        val o = AlarmCalculator.calculate(AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast), meals, date, seoul)
        assertEquals(Instant.parse("2026-10-06T23:30:00Z"), o.scheduledAt)
        assertEquals(LocalTime(8, 30), o.localDateTime.time)
    }

    @Test
    fun userChosenOffsetIsApplied() {
        val o = AlarmCalculator.calculate(AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Breakfast, 45), meals, date, seoul)
        assertEquals(LocalTime(7, 15), o.localDateTime.time)
    }

    @Test
    fun fixedTimeIsTheGivenLocalTime() {
        val o = AlarmCalculator.calculate(AlarmSetting.Fixed(LocalTime(21, 0)), emptyMap(), date, seoul)
        assertEquals(LocalTime(21, 0), o.localDateTime.time)
        assertEquals(date, o.localDate)
    }

    @Test
    fun beforeMealPastMidnightLandsOnPreviousDay() {
        val m = mapOf(MealSlot.Breakfast to LocalTime(0, 10))
        val o = AlarmCalculator.calculate(AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Breakfast), m, date, seoul)
        assertEquals(LocalDate(2026, 10, 6), o.localDate)
        assertEquals(LocalTime(23, 40), o.localDateTime.time)
    }

    @Test
    fun afterMealPastMidnightLandsOnNextDay() {
        val m = mapOf(MealSlot.Dinner to LocalTime(23, 50))
        val o = AlarmCalculator.calculate(AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Dinner), m, date, seoul)
        assertEquals(LocalDate(2026, 10, 8), o.localDate)
        assertEquals(LocalTime(0, 20), o.localDateTime.time)
    }

    @Test
    fun inputsAreNotMutated() {
        val mutable = mutableMapOf(MealSlot.Breakfast to LocalTime(0, 10))
        val before = mutable.toMap()
        AlarmCalculator.calculate(AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Breakfast), mutable, date, seoul)
        assertEquals(before, mutable)
    }

    @Test
    fun missingMealIsAValidationError() {
        val e = assertFailsWith<DomainValidationException> {
            AlarmCalculator.calculate(AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Lunch), meals, date, seoul)
        }
        assertEquals("meal_time_missing", e.code)
    }

    @Test
    fun offsetOutOfRangeIsRejectedNotReplacedByDefault() {
        assertFailsWith<DomainValidationException> { AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Breakfast, 0) }
        assertFailsWith<DomainValidationException> { AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast, -1) }
        assertFailsWith<DomainValidationException> { AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast, 1441) }
        assertFailsWith<DomainValidationException> { AlarmSetting.Relative(AlarmType.FixedTime, MealSlot.Breakfast, 30) }
    }

    @Test
    fun nextOccurrenceIsStrictlyAfterTheGivenInstant() {
        val setting = AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast)
        val exactly = Instant.parse("2026-10-06T23:30:00Z") // 08:30 KST on 10-07
        val next = AlarmCalculator.nextOccurrence(setting, meals, exactly, seoul)
        assertEquals(Instant.parse("2026-10-07T23:30:00Z"), next.scheduledAt)
        val before = AlarmCalculator.nextOccurrence(setting, meals, Instant.parse("2026-10-06T23:29:59Z"), seoul)
        assertEquals(exactly, before.scheduledAt)
    }

    @Test
    fun occurrencesOnFiltersByOwnLocalDate() {
        val m = mapOf(MealSlot.Breakfast to LocalTime(0, 10))
        val before = AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Breakfast)
        val onSixth = AlarmCalculator.occurrencesOn(before, m, LocalDate(2026, 10, 6), seoul)
        assertEquals(listOf(LocalDate(2026, 10, 7)), onSixth.map { it.first }) // meal date 10-07, alarm lands on 10-06
        val onSeventh = AlarmCalculator.occurrencesOn(before, m, LocalDate(2026, 10, 7), seoul)
        assertEquals(listOf(LocalDate(2026, 10, 8)), onSeventh.map { it.first })
    }

    @Test
    fun dstGapAndOverlapFollowTheDocumentedRule() {
        val ny = TimeZone.of("America/New_York")
        val fixedGap = AlarmCalculator.calculate(AlarmSetting.Fixed(LocalTime(2, 30)), emptyMap(), LocalDate(2026, 3, 8), ny)
        assertEquals(Instant.parse("2026-03-08T07:30:00Z"), fixedGap.scheduledAt) // 02:30 does not exist -> shifted forward to 03:30 EDT
        val fixedOverlap = AlarmCalculator.calculate(AlarmSetting.Fixed(LocalTime(1, 30)), emptyMap(), LocalDate(2026, 11, 1), ny)
        assertEquals(Instant.parse("2026-11-01T05:30:00Z"), fixedOverlap.scheduledAt) // ambiguous -> earlier offset (EDT)
    }

    // ---- pill-envelope schedules (AC-11): 식후 즉시, 취침전, 분 값, 자정 넘김 ------------------------------------------

    private val day = LocalDate(2026, 12, 9)

    private fun at(setting: AlarmSetting, m: Map<MealSlot, LocalTime>) = AlarmCalculator.calculate(setting, m, day, seoul).localDateTime

    @Test
    fun envelopeTimingsFollowTheMealAndBedtime() {
        val m = mapOf(MealSlot.Breakfast to LocalTime(8, 0), MealSlot.Bedtime to LocalTime(22, 0))
        assertEquals(LocalTime(7, 30), at(AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Breakfast, 30), m).time, "식전 30분")
        assertEquals(LocalTime(8, 30), at(AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast, 30), m).time, "식후 30분")
        assertEquals(LocalTime(8, 0), at(AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast, 0), m).time, "식후 즉시 = 식사 시각")
        assertEquals(LocalTime(21, 30), at(AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Bedtime, 30), m).time, "취침 30분 전")
        assertEquals(LocalTime(9, 0), at(AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast, 60), m).time, "약봉투의 분 값(식후 1시간)")
    }

    @Test
    fun onlyAfterMealMayBeImmediateAndBedtimeIsOnlyBefore() {
        assertEquals(0, AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Dinner, 0).offsetMinutes)
        assertEquals("offset_out_of_range", assertFailsWith<DomainValidationException> { AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Bedtime, 0) }.code)
        assertEquals("bedtime_needs_before", assertFailsWith<DomainValidationException> { AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Bedtime, 30) }.code)
        assertEquals(1440, AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Bedtime, 1440).offsetMinutes)
    }

    @Test
    fun bedtimeAfterMidnightIsTheNightOfThatDay() {
        val before30 = AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Bedtime, 30)
        // 취침 00:20 on the night of 12-09 -> 12-09 23:50 (not 12-08 23:50)
        assertEquals(LocalDateTime(2026, 12, 9, 23, 50), at(before30, mapOf(MealSlot.Bedtime to LocalTime(0, 20))))
        // 00:40 - 30 = 00:10 of the next calendar day, still the night of 12-09
        assertEquals(LocalDateTime(2026, 12, 10, 0, 10), at(before30, mapOf(MealSlot.Bedtime to LocalTime(0, 40))))
        // 03:59 is still that night, 04:00 is the morning of the same date
        assertEquals(LocalDateTime(2026, 12, 10, 3, 29), at(before30, mapOf(MealSlot.Bedtime to LocalTime(3, 59))))
        assertEquals(LocalDateTime(2026, 12, 9, 3, 30), at(before30, mapOf(MealSlot.Bedtime to LocalTime(4, 0))))
        // a breakfast at 00:10 keeps the old rule (the alarm moves to the previous day)
        assertEquals(LocalDateTime(2026, 12, 8, 23, 40), at(AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Breakfast, 30), mapOf(MealSlot.Breakfast to LocalTime(0, 10))))
    }

    @Test
    fun occurrencesOnFindsTheBedtimeNightAcrossMidnight() {
        val before30 = AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Bedtime, 30)
        val m = mapOf(MealSlot.Bedtime to LocalTime(0, 40)) // night of D rings D+1 00:10
        assertEquals(emptyList(), AlarmCalculator.occurrencesOn(before30, m, day, seoul).map { it.first }.filter { it == day })
        assertEquals(listOf(day), AlarmCalculator.occurrencesOn(before30, m, LocalDate(2026, 12, 10), seoul).map { it.first }.filter { it == day })
        val late = mapOf(MealSlot.Bedtime to LocalTime(0, 20)) // night of D rings D 23:50
        assertEquals(listOf(day), AlarmCalculator.occurrencesOn(before30, late, day, seoul).map { it.first })
        // the largest shift back (1440) still lands inside the ±1 day window
        val longBefore = AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Bedtime, 1440)
        assertEquals(listOf(day), AlarmCalculator.occurrencesOn(longBefore, mapOf(MealSlot.Bedtime to LocalTime(3, 59)), day, seoul).map { it.first }.filter { it == day })
    }

    @Test
    fun timeOfDayIsTheWallClockTimeOfEveryOccurrence() {
        val m = mapOf(MealSlot.Breakfast to LocalTime(0, 10), MealSlot.Dinner to LocalTime(23, 50), MealSlot.Bedtime to LocalTime(0, 20))
        val cases = listOf(
            AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Breakfast, 30) to LocalTime(23, 40),
            AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Dinner, 30) to LocalTime(0, 20),
            AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Dinner, 0) to LocalTime(23, 50),
            AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Bedtime, 30) to LocalTime(23, 50),
            AlarmSetting.Fixed(LocalTime(21, 5)) to LocalTime(21, 5),
        )
        for ((setting, want) in cases) {
            assertEquals(want, AlarmCalculator.timeOfDay(setting, m), setting.toString())
            assertEquals(want, at(setting, m).time, setting.toString())
        }
        assertEquals("meal_time_missing", assertFailsWith<DomainValidationException> { AlarmCalculator.timeOfDay(AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Lunch, 30), m) }.code)
    }
}
