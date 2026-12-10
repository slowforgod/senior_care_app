package carefull.domain.pill

import carefull.contract.AlarmType
import carefull.contract.MealSlot
import carefull.domain.alarm.AlarmSetting
import carefull.domain.alarm.DomainValidationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** 설계 T3 §2.3 표(D5). */
class PillAlarmMappingTest {
    private val meals = listOf(MealSlot.Breakfast, MealSlot.Lunch, MealSlot.Dinner)

    @Test
    fun specTable() {
        for (slot in meals) {
            assertEquals(PillAlarmSpec(AlarmType.BeforeMeal, slot, 30), PillAlarmMapping.specFor(slot, TimingKind.BeforeMeal, null))
            assertEquals(PillAlarmSpec(AlarmType.BeforeMeal, slot, 15), PillAlarmMapping.specFor(slot, TimingKind.BeforeMeal, 15))
            assertEquals(PillAlarmSpec(AlarmType.AfterMeal, slot, 30), PillAlarmMapping.specFor(slot, TimingKind.AfterMeal, null))
            assertEquals(PillAlarmSpec(AlarmType.AfterMeal, slot, 60), PillAlarmMapping.specFor(slot, TimingKind.AfterMeal, 60))
            assertEquals(PillAlarmSpec(AlarmType.AfterMeal, slot, 0), PillAlarmMapping.specFor(slot, TimingKind.AfterMealImmediately, null))
            assertEquals(PillAlarmSpec(AlarmType.AfterMeal, slot, 0), PillAlarmMapping.specFor(slot, TimingKind.AfterMealImmediately, 0))
        }
        assertEquals(
            PillAlarmSpec(AlarmType.BeforeMeal, MealSlot.Bedtime, 30),
            PillAlarmMapping.specFor(MealSlot.Bedtime, TimingKind.Bedtime, null),
        )
        assertEquals(
            PillAlarmSpec(AlarmType.BeforeMeal, MealSlot.Bedtime, 10),
            PillAlarmMapping.specFor(MealSlot.Bedtime, TimingKind.Bedtime, 10),
        )
    }

    @Test
    fun alarmForBuildsRelativeSetting() {
        assertEquals(
            AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Lunch, 30),
            PillAlarmMapping.alarmFor(MealSlot.Lunch, TimingKind.AfterMeal, null),
        )
        assertEquals(
            AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Bedtime, 30),
            PillAlarmMapping.alarmFor(MealSlot.Bedtime, TimingKind.Bedtime, null),
        )
        // AfterMealImmediately(offset 0)의 AlarmSetting 생성은 T2가 AfterMeal offset 0을 허용한 뒤에 검증한다(보고서 open item).
    }

    @Test
    fun invalidCombinationsThrowStableCodes() {
        fun code(block: () -> Unit) = assertFailsWith<DomainValidationException> { block() }.code
        for (k in listOf(TimingKind.BeforeMeal, TimingKind.AfterMeal, TimingKind.AfterMealImmediately)) {
            assertEquals("timing_slot_mismatch", code { PillAlarmMapping.specFor(MealSlot.Bedtime, k, null) })
        }
        for (slot in meals) {
            assertEquals("timing_slot_mismatch", code { PillAlarmMapping.specFor(slot, TimingKind.Bedtime, null) })
        }
        assertEquals("immediate_offset_not_zero", code { PillAlarmMapping.specFor(MealSlot.Lunch, TimingKind.AfterMealImmediately, 30) })
        assertEquals("offset_out_of_range", code { PillAlarmMapping.specFor(MealSlot.Lunch, TimingKind.AfterMeal, 0) })
        assertEquals("offset_out_of_range", code { PillAlarmMapping.specFor(MealSlot.Lunch, TimingKind.BeforeMeal, 1441) })
        assertEquals("offset_out_of_range", code { PillAlarmMapping.specFor(MealSlot.Bedtime, TimingKind.Bedtime, -5) })
    }
}
