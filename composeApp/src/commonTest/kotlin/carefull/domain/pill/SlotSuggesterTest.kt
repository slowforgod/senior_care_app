package carefull.domain.pill

import carefull.contract.MealSlot.Bedtime
import carefull.contract.MealSlot.Breakfast
import carefull.contract.MealSlot.Dinner
import carefull.contract.MealSlot.Lunch
import kotlin.test.Test
import kotlin.test.assertEquals

/** 설계 T3 §2.2 표 전 행(AC-08, D6). 파서 출력이 아니라 PillEnvelopeParse를 직접 만들어 규칙만 본다. */
class SlotSuggesterTest {
    private fun parse(
        doses: Reading<Int> = Reading.NotRead,
        timings: List<TimingKind> = emptyList(),
        unsupported: List<String> = emptyList(),
        manual: Set<ManualReason> = emptySet(),
    ) = PillEnvelopeParse(
        drugNames = emptyList(), dosesPerDay = doses, days = Reading.NotRead,
        timings = timings.map { TimingMark(it, Reading.NotRead, it.name) },
        unsupportedTimings = unsupported, syrupMlTenths = Reading.NotRead, storage = Reading.NotRead,
        manualReasons = manual,
    )

    private fun read(n: Int) = Reading.Read(n, "1일${n}회")
    private fun suggest(p: PillEnvelopeParse) = SlotSuggester.suggest(p)

    @Test
    fun manualReasonsWinFirst() {
        for (r in listOf(ManualReason.IntervalHours, ManualReason.AsNeeded, ManualReason.NotDaily, ManualReason.FivePlusPerDay)) {
            assertEquals(
                SlotSuggestion.ManualFixedTime(setOf(r)),
                suggest(parse(read(3), listOf(TimingKind.AfterMeal), manual = setOf(r))),
            )
        }
        assertEquals(
            SlotSuggestion.ManualFixedTime(setOf(ManualReason.FivePlusPerDay)),
            suggest(parse(Reading.Read(5, "1일5회", needsAttention = true), manual = setOf(ManualReason.FivePlusPerDay))),
        )
    }

    @Test
    fun onlyUnsupportedTimingGoesManual() {
        assertEquals(
            SlotSuggestion.ManualFixedTime(setOf(ManualReason.UnsupportedTiming)),
            suggest(parse(read(3), unsupported = listOf("식간"))),
        )
    }

    @Test
    fun unsupportedPlusSupportedTimingFollowsCount() {
        assertEquals(
            SlotSuggestion.Preselected(listOf(Breakfast, Lunch, Dinner)),
            suggest(parse(read(3), listOf(TimingKind.AfterMeal), unsupported = listOf("식간"))),
        )
    }

    @Test
    fun bedtimeOnly() {
        assertEquals(SlotSuggestion.Preselected(listOf(Bedtime)), suggest(parse(read(1), listOf(TimingKind.Bedtime))))
        assertEquals(SlotSuggestion.Preselected(listOf(Bedtime)), suggest(parse(Reading.NotRead, listOf(TimingKind.Bedtime))))
        assertEquals(
            SlotSuggestion.NoPreselection("bedtime_only_count_mismatch"),
            suggest(parse(read(2), listOf(TimingKind.Bedtime))),
        )
        assertEquals(
            SlotSuggestion.NoPreselection("bedtime_only_count_mismatch"),
            suggest(parse(read(4), listOf(TimingKind.Bedtime))),
        )
        assertEquals(
            SlotSuggestion.NoPreselection("count_conflict"),
            suggest(parse(Reading.Conflict(listOf(1, 2), listOf("a", "b")), listOf(TimingKind.Bedtime))),
        )
    }

    @Test
    fun countTable() {
        val t = listOf(TimingKind.AfterMeal)
        assertEquals(SlotSuggestion.Preselected(listOf(Breakfast)), suggest(parse(read(1), t)))
        assertEquals(SlotSuggestion.Preselected(listOf(Breakfast, Dinner)), suggest(parse(read(2), t)))
        assertEquals(SlotSuggestion.Preselected(listOf(Breakfast, Lunch, Dinner)), suggest(parse(read(3), t)))
        assertEquals(SlotSuggestion.Preselected(listOf(Breakfast, Lunch, Dinner, Bedtime)), suggest(parse(read(4), t)))
        assertEquals(SlotSuggestion.NoPreselection("count_missing"), suggest(parse(Reading.NotRead, t)))
        assertEquals(
            SlotSuggestion.NoPreselection("count_conflict"),
            suggest(parse(Reading.Conflict(listOf(3, 2), listOf("a", "b")), t)),
        )
    }

    @Test
    fun countWithoutAnyTiming() {
        assertEquals(SlotSuggestion.Preselected(listOf(Breakfast, Dinner)), suggest(parse(read(2))))
    }

    @Test
    fun mixedTimingsIncludingBedtimeUseCount() {
        assertEquals(
            SlotSuggestion.Preselected(listOf(Breakfast, Lunch, Dinner)),
            suggest(parse(read(3), listOf(TimingKind.AfterMeal, TimingKind.Bedtime))),
        )
    }
}
