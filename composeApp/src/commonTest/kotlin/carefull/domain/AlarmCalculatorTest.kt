package carefull.domain

import carefull.contract.AlarmType
import carefull.contract.MealSlot
import carefull.domain.alarm.AlarmCalculator
import carefull.domain.alarm.AlarmSetting
import carefull.domain.alarm.DEFAULT_ALARM_OFFSET_MINUTES
import carefull.domain.alarm.DomainValidationException
import kotlinx.datetime.LocalDate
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
}
