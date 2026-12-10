package carefull.feature.medication.envelope

import carefull.contract.MealSlot
import carefull.domain.alarm.AlarmSetting
import carefull.domain.pill.ManualReason
import carefull.domain.pill.PillAlarmMapping
import carefull.domain.pill.PillEnvelopeParse
import carefull.domain.pill.Reading
import carefull.domain.pill.SlotSuggester
import carefull.domain.pill.SlotSuggestion
import carefull.domain.pill.StorageKind
import carefull.domain.pill.TimingKind
import carefull.domain.pill.TimingMark

/**
 * 파서 결과(T3)를 확인 화면의 값으로, 확인한 값을 알람(T2)으로 잇는 순수 함수들(T5-8 통합). 규칙은 T3(`SlotSuggester`,
 * `PillAlarmMapping`)가 소유하고 여기서는 다시 정하지 않는다.
 */
internal object EnvelopeLogic {
    const val DEFAULT_MINUTES = 30

    /** 읽은 값만 담은 초안. 파서 결과 객체(약품명 원문 포함)는 이 변환 뒤 버린다. */
    class ReadDraft(
        val doses: IntValue,
        val days: IntValue,
        val timings: List<TimingItem>,
        val unsupported: List<String>,
        val manualReasons: Set<ManualReason>,
        val extras: DisplayExtras,
    )

    fun draftFrom(parse: PillEnvelopeParse): ReadDraft = ReadDraft(
        doses = intValue(parse.dosesPerDay),
        days = intValue(parse.days),
        timings = parse.timings.map(::timingItem),
        unsupported = parse.unsupportedTimings,
        manualReasons = parse.manualReasons,
        extras = DisplayExtras(
            drugNames = parse.drugNames.map { it.text },
            syrupMl = (parse.syrupMlTenths as? Reading.Read)?.let { EnvelopeCopy.syrupText(it.value) },
            storage = (parse.storage as? Reading.Read)?.let { EnvelopeCopy.storageText(it.value == StorageKind.Refrigerated) },
        ),
    )

    private fun intValue(r: Reading<Int>): IntValue = when (r) {
        is Reading.Read -> IntValue(r.value, ValueSource.Read, attention = r.needsAttention)
        Reading.NotRead -> IntValue(null)
        is Reading.Conflict -> IntValue(null, candidates = r.candidates)
    }

    private fun timingItem(m: TimingMark): TimingItem = when (val o = m.explicitOffsetMinutes) {
        is Reading.Read -> TimingItem(m.kind, o.value, ValueSource.Read, attention = o.needsAttention)
        Reading.NotRead ->
            if (m.kind == TimingKind.AfterMealImmediately) TimingItem(m.kind, 0, ValueSource.Read)
            else TimingItem(m.kind, DEFAULT_MINUTES, ValueSource.Default)
        is Reading.Conflict -> TimingItem(m.kind, null, ValueSource.Read, candidates = o.candidates)
    }

    /** 현재 값으로 D6 슬롯 제안을 다시 구한다(T3 `SlotSuggester`에 합성 입력을 넘긴다). */
    fun suggestion(s: EnvelopeUiState): SlotSuggestion = suggest(
        doses = s.doses.value,
        dosesBlankConflict = s.doses.candidates.isNotEmpty(),
        kinds = if (s.timingsChosen.isNotEmpty()) s.timingsChosen else s.effectiveTimings.map { it.kind }.toSet(),
        unsupported = s.unsupportedTimings,
        manualReasons = s.manualReasons,
    )

    fun suggest(
        doses: Int?,
        dosesBlankConflict: Boolean,
        kinds: Set<TimingKind>,
        unsupported: List<String>,
        manualReasons: Set<ManualReason>,
    ): SlotSuggestion {
        val synthetic = PillEnvelopeParse(
            drugNames = emptyList(),
            dosesPerDay = when {
                doses != null -> Reading.Read(doses, "")
                dosesBlankConflict -> Reading.Conflict(emptyList(), emptyList())
                else -> Reading.NotRead
            },
            days = Reading.NotRead,
            timings = kinds.map { TimingMark(it, Reading.NotRead, "") },
            unsupportedTimings = unsupported,
            syrupMlTenths = Reading.NotRead,
            storage = Reading.NotRead,
            manualReasons = manualReasons,
        )
        return SlotSuggester.suggest(synthetic)
    }

    /** 고른 시기로 알림받을 때로 보여 줄 슬롯: 식사 기준 시기가 없으면 취침만. */
    fun slotsOffered(kinds: Set<TimingKind>): List<MealSlot> =
        if (kinds.any { it != TimingKind.Bedtime }) MealSlot.entries.toList() else listOf(MealSlot.Bedtime)

    /** 식사 기준 시기끼리는 하나만(서로 바꿈), 자기 전은 따로(T5 §3.2). */
    fun toggleTiming(chosen: Set<TimingKind>, kind: TimingKind): Set<TimingKind> {
        if (kind in chosen) return chosen - kind
        return if (kind == TimingKind.Bedtime) chosen + kind else chosen.filter { it == TimingKind.Bedtime }.toSet() + kind
    }

    /** 확인한 값으로 만든 알람들. 잘못된 조합은 `DomainValidationException`. */
    fun alarms(s: EnvelopeUiState): List<AlarmSetting> {
        val items = s.effectiveTimings.filter { it.kind in s.timingsChosen }
        val mealItem = items.firstOrNull { it.kind != TimingKind.Bedtime }
        val bedItem = items.firstOrNull { it.kind == TimingKind.Bedtime }
        return s.slots.sortedBy { it.ordinal }.map { slot ->
            if (slot == MealSlot.Bedtime) PillAlarmMapping.alarmFor(slot, TimingKind.Bedtime, bedItem?.minutes)
            else {
                val item = mealItem ?: throw carefull.domain.alarm.DomainValidationException("timing_slot_mismatch")
                PillAlarmMapping.alarmFor(slot, item.kind, item.minutes)
            }
        }
    }

    /** 이 슬롯의 분 값이 기본값인가(화면에 "기본값"이라고 밝힌다). */
    fun slotMinutesIsDefault(s: EnvelopeUiState, slot: MealSlot): Boolean {
        val items = s.effectiveTimings.filter { it.kind in s.timingsChosen }
        val item = if (slot == MealSlot.Bedtime) items.firstOrNull { it.kind == TimingKind.Bedtime } else items.firstOrNull { it.kind != TimingKind.Bedtime }
        return item == null || item.minutesSource == ValueSource.Default
    }

    /** 슬롯에 적용되는 (시기, 분) — 화면 설명용. */
    fun slotTiming(s: EnvelopeUiState, slot: MealSlot): Pair<TimingKind, Int?>? {
        val items = s.effectiveTimings.filter { it.kind in s.timingsChosen }
        return if (slot == MealSlot.Bedtime) {
            val b = items.firstOrNull { it.kind == TimingKind.Bedtime }
            TimingKind.Bedtime to (b?.minutes ?: DEFAULT_MINUTES)
        } else items.firstOrNull { it.kind != TimingKind.Bedtime }?.let { it.kind to it.minutes }
    }
}
