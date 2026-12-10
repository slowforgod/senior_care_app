package carefull.domain.pill

import carefull.contract.AlarmType
import carefull.contract.MealSlot
import carefull.domain.alarm.AlarmSetting
import carefull.domain.alarm.DEFAULT_ALARM_OFFSET_MINUTES
import carefull.domain.alarm.DomainValidationException
import carefull.domain.alarm.MAX_ALARM_OFFSET_MINUTES

/** 사용자가 확정한 (슬롯, 시기, 분)의 알람 형태. AlarmSetting.Relative의 검증과 독립된 순수 값. */
data class PillAlarmSpec(val alarmType: AlarmType, val mealSlot: MealSlot, val offsetMinutes: Int)

/**
 * D5 매핑(설계 T3 §2.3). offsetMinutes == null은 D5 기본값(30분)이며 T5가 "기본값"으로 표시한다.
 * 취침전은 Relative(BeforeMeal, Bedtime, 30)으로 표현한다(별도 AlarmType 없음, 설계 I6).
 */
object PillAlarmMapping {
    private val MEALS = setOf(MealSlot.Breakfast, MealSlot.Lunch, MealSlot.Dinner)

    /** 잘못된 조합은 DomainValidationException: timing_slot_mismatch | immediate_offset_not_zero | offset_out_of_range. */
    fun specFor(slot: MealSlot, kind: TimingKind, offsetMinutes: Int?): PillAlarmSpec {
        val slotOk = if (kind == TimingKind.Bedtime) slot == MealSlot.Bedtime else slot in MEALS
        if (!slotOk) throw DomainValidationException("timing_slot_mismatch")
        if (kind == TimingKind.AfterMealImmediately) {
            if (offsetMinutes != null && offsetMinutes != 0) throw DomainValidationException("immediate_offset_not_zero")
            return PillAlarmSpec(AlarmType.AfterMeal, slot, 0)
        }
        val offset = offsetMinutes ?: DEFAULT_ALARM_OFFSET_MINUTES
        if (offset < 1 || offset > MAX_ALARM_OFFSET_MINUTES) throw DomainValidationException("offset_out_of_range")
        val type = if (kind == TimingKind.AfterMeal) AlarmType.AfterMeal else AlarmType.BeforeMeal
        return PillAlarmSpec(type, slot, offset)
    }

    /**
     * T2의 AlarmSetting으로. AfterMealImmediately(offset 0)는 T2가 AfterMeal offset 0을 허용한 뒤에만 성공한다
     * (그 전에는 AlarmSetting.Relative가 offset_out_of_range를 던진다).
     */
    fun alarmFor(slot: MealSlot, kind: TimingKind, offsetMinutes: Int?): AlarmSetting.Relative =
        specFor(slot, kind, offsetMinutes).let { AlarmSetting.Relative(it.alarmType, it.mealSlot, it.offsetMinutes) }
}
