package carefull.domain.pill

import carefull.contract.MealSlot

/** D6 슬롯 제안(설계 T3 §2.2, AC-08). 약봉투에서 읽은 값이 아니라 규칙 기본값이므로 파서 결과와 타입으로 분리한다. */
sealed interface SlotSuggestion {
    /** D6 기본 슬롯을 체크한 채 보여 준다. 사용자가 바꿀 수 있다. */
    data class Preselected(val slots: List<MealSlot>) : SlotSuggestion

    /** 체크 없이 사용자가 고른다. reason: "count_missing" | "count_conflict" | "bedtime_only_count_mismatch" */
    data class NoPreselection(val reason: String) : SlotSuggestion

    /** 고정 시각 직접 입력으로(5회 이상, 간격, 필요시, 매일 아님, 지원 안 되는 시기만 있음). */
    data class ManualFixedTime(val reasons: Set<ManualReason>) : SlotSuggestion
}

object SlotSuggester {
    private val MANUAL = setOf(
        ManualReason.IntervalHours, ManualReason.AsNeeded, ManualReason.NotDaily, ManualReason.FivePlusPerDay,
    )

    /** 표의 위에서부터 첫 일치. 약봉투의 슬롯 단어(아침·저녁·자기 전)는 쓰지 않는다(D-10). */
    fun suggest(parse: PillEnvelopeParse): SlotSuggestion {
        val manual = parse.manualReasons intersect MANUAL
        if (manual.isNotEmpty()) return SlotSuggestion.ManualFixedTime(manual)
        if (parse.timings.isEmpty() && parse.unsupportedTimings.isNotEmpty()) {
            return SlotSuggestion.ManualFixedTime(setOf(ManualReason.UnsupportedTiming))
        }
        val doses = parse.dosesPerDay
        val bedtimeOnly = parse.timings.isNotEmpty() && parse.timings.all { it.kind == TimingKind.Bedtime }
        if (bedtimeOnly) {
            if (doses is Reading.NotRead || (doses is Reading.Read && doses.value == 1)) {
                return SlotSuggestion.Preselected(listOf(MealSlot.Bedtime))
            }
            if (doses is Reading.Read && doses.value >= 2) return SlotSuggestion.NoPreselection("bedtime_only_count_mismatch")
        }
        return when (doses) {
            is Reading.Read -> when (doses.value) {
                1 -> SlotSuggestion.Preselected(listOf(MealSlot.Breakfast))
                2 -> SlotSuggestion.Preselected(listOf(MealSlot.Breakfast, MealSlot.Dinner))
                3 -> SlotSuggestion.Preselected(listOf(MealSlot.Breakfast, MealSlot.Lunch, MealSlot.Dinner))
                4 -> SlotSuggestion.Preselected(listOf(MealSlot.Breakfast, MealSlot.Lunch, MealSlot.Dinner, MealSlot.Bedtime))
                // 5·6은 파서가 FivePlusPerDay를 붙여 위에서 걸러진다. 직접 만든 결과에도 기본값을 만들지 않는다.
                else -> SlotSuggestion.ManualFixedTime(setOf(ManualReason.FivePlusPerDay))
            }
            Reading.NotRead -> SlotSuggestion.NoPreselection("count_missing")
            is Reading.Conflict -> SlotSuggestion.NoPreselection("count_conflict")
        }
    }
}
