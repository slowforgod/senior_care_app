package carefull.feature.medication.envelope

import carefull.contract.MealSlot
import carefull.core.time.AppClock
import carefull.domain.alarm.AlarmCalculator
import carefull.domain.alarm.DomainValidationException
import carefull.domain.care.EnvelopeEntry
import carefull.domain.care.EnvelopeLabels
import carefull.domain.care.EnvelopeStatus
import carefull.domain.care.MedicationPeriod
import carefull.domain.pill.ManualReason
import carefull.domain.pill.OcrLine
import carefull.domain.pill.PillEnvelopeParse
import carefull.domain.pill.PillEnvelopeParser
import carefull.domain.pill.SlotSuggestion
import carefull.domain.pill.TimingKind
import carefull.envelope.capture.CameraAccess
import carefull.envelope.capture.CaptureFailure
import carefull.envelope.capture.CaptureOutcome
import carefull.envelope.capture.EnvelopePhotoSession
import carefull.envelope.capture.EnvelopePlatform
import carefull.envelope.capture.OcrFailure
import carefull.envelope.capture.OcrOutcome
import carefull.feature.medication.DraftPrefill
import carefull.feature.medication.MAX_PERIOD_DAYS
import carefull.feature.medication.MedicationFlowViewModel
import carefull.feature.medication.UiMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime

/** 알람 한 줄(확인 화면·상세): "08:30 · 아침 식사 후 30분". [pastToday]이면 오늘은 이미 지난 시각(AC-12). */
data class AlarmLine(val time: LocalTime, val text: String, val pastToday: Boolean = false)

/**
 * 약봉투 촬영·확인·알람 설정·관리 흐름(설계 T5). 사진은 [session]에만 있고 상태에는 미리보기 한 장만 나간다. OCR 줄은 파서를
 * 부른 직후 지운다. 저장은 [MedicationFlowViewModel.createEnvelope] 한 곳에서만 일어나고, 그 전에는 어떤 알람도 예약하지
 * 않는다(AC-13). [platform]이 null이면(촬영 미배선·테스트) 직접 입력·목록·삭제만 쓸 수 있다.
 */
@OptIn(ExperimentalTime::class)
class EnvelopeFlowViewModel(
    private val platform: EnvelopePlatform?,
    private val medication: MedicationFlowViewModel,
    private val clock: AppClock,
    private val scope: CoroutineScope,
    private val zone: TimeZone = TimeZone.of("Asia/Seoul"),
    private val parser: (List<OcrLine>) -> PillEnvelopeParse = PillEnvelopeParser::parse,
) {
    private val session: EnvelopePhotoSession? = platform?.let(::EnvelopePhotoSession)
    private val mutable = MutableStateFlow(EnvelopeUiState())
    val state: StateFlow<EnvelopeUiState> = mutable.asStateFlow()

    private var captureJob: Job? = null
    private var recognizeJob: Job? = null
    private var viaTimingChoice = false

    val scanAvailable: Boolean get() = session != null

    // ---- 진입 ------------------------------------------------------------------------------------------------

    fun onScanEntry() {
        if (session == null || !medication.state.value.let { it.hydrated && !it.storageUnavailable }) return
        if (mutable.value.step != EnvelopeStep.Closed) return
        mutable.update { EnvelopeUiState(step = EnvelopeStep.Chooser) }
    }

    fun onManualEntry() {
        if (!medication.state.value.let { it.hydrated && !it.storageUnavailable }) return
        discardPhotoFlow()
        beginManual(null, fromPhoto = false)
    }

    private fun beginManual(prefill: DraftPrefill?, fromPhoto: Boolean) {
        medication.beginEnvelopeDraft(prefill)
        mutable.update { EnvelopeUiState(step = EnvelopeStep.Manual(fromPhoto)) }
    }

    // ---- 촬영 ------------------------------------------------------------------------------------------------

    fun onCameraChosen() = startCapture(CaptureChoice.Camera)
    fun onGalleryChosen() = startCapture(CaptureChoice.Gallery)

    private fun startCapture(source: CaptureChoice) {
        val session = session ?: return
        if (mutable.value.capturing != null) return
        mutable.update { it.copy(capturing = source, notice = null) }
        captureJob = scope.launch {
            val outcome = try {
                if (source == CaptureChoice.Camera) session.capture() else session.pick()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CaptureOutcome.Failed(CaptureFailure.DecodeFailed)
            }
            mutable.update { it.copy(capturing = null) }
            when (outcome) {
                is CaptureOutcome.Photo -> afterPhoto(outcome)
                CaptureOutcome.Cancelled -> mutable.update { if (it.step is EnvelopeStep.Closed) it else it.copy(step = EnvelopeStep.Chooser) }
                CaptureOutcome.CameraDenied -> denied(noCamera = false)
                CaptureOutcome.CameraUnavailable -> denied(noCamera = true)
                is CaptureOutcome.Failed ->
                    if (outcome.reason != CaptureFailure.Busy) reject(RejectReason.CannotOpen)
            }
        }
    }

    private suspend fun denied(noCamera: Boolean) {
        val canAskAgain = !noCamera && session?.cameraAccess() == CameraAccess.NotDetermined
        mutable.update { it.copy(step = EnvelopeStep.PermissionDenied(canAskAgain, noCamera)) }
    }

    private fun afterPhoto(outcome: CaptureOutcome.Photo) {
        val session = session ?: return
        if (mutable.value.step == EnvelopeStep.Closed) { session.release(); return }
        // the preview is read once, here; after release it is gone from the state in the same event (T4: never draw a recycled bitmap)
        val preview = try { outcome.photo.preview } catch (e: Exception) { null }
        mutable.update { it.copy(step = EnvelopeStep.Recognizing, hasPhoto = true, thumbnail = preview) }
        recognizeJob = scope.launch {
            val result = try {
                session.recognize()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                OcrOutcome.Failed(OcrFailure.EngineError)
            }
            onRecognized(result)
        }
    }

    private fun onRecognized(result: OcrOutcome) {
        if (mutable.value.step != EnvelopeStep.Recognizing) {
            // the user left meanwhile: nothing from this reading may survive
            if (result is OcrOutcome.Recognized) result.text.clear()
            return
        }
        when (result) {
            is OcrOutcome.Recognized -> {
                val parse = try { parser(result.text.readingRows().map(::OcrLine)) } finally { result.text.clear() }
                if (!parse.hasAnyRequired) return reject(RejectReason.NoMedicationInfo)
                val d = EnvelopeLogic.draftFrom(parse)
                mutable.update {
                    it.copy(
                        step = EnvelopeStep.Confirm, doses = d.doses, days = d.days, timingsRead = d.timings, timingTyped = null,
                        unsupportedTimings = d.unsupported, manualReasons = d.manualReasons, extras = d.extras,
                        typedEdits = false, confirmingRetake = false, timingsChosen = emptySet(),
                    )
                }
            }
            OcrOutcome.NoText -> reject(RejectReason.NoMedicationInfo)
            is OcrOutcome.Failed -> reject(if (result.reason == OcrFailure.Timeout) RejectReason.Timeout else RejectReason.Unreadable)
        }
    }

    private fun reject(reason: RejectReason) {
        releasePhoto()
        mutable.update { it.copy(step = EnvelopeStep.Rejected(reason), doses = IntValue(null), days = IntValue(null), timingsRead = emptyList(), extras = DisplayExtras()) }
    }

    fun onRejectRetake() { releasePhoto(); toChooser(); startCapture(CaptureChoice.Camera) }
    fun onRejectPickOther() { releasePhoto(); toChooser(); startCapture(CaptureChoice.Gallery) }
    fun onRejectManual() { releasePhoto(); beginManual(null, fromPhoto = false) }
    fun onRejectDismissed() { releasePhoto(); toChooser() }

    fun onAskAgain() { toChooser(); startCapture(CaptureChoice.Camera) }
    fun openAppSettings() { session?.openAppSettings() }

    /** 앱이 앞으로 돌아왔다: 설정에서 카메라를 켰는지 다시 본다. */
    fun onAppStarted() {
        val step = mutable.value.step
        if (step !is EnvelopeStep.PermissionDenied || step.noCamera) return
        scope.launch {
            if (session?.cameraAccess() == CameraAccess.Granted) mutable.update { it.copy(step = EnvelopeStep.Chooser, notice = EnvelopeNotice.CameraEnabled) }
        }
    }

    fun onCancelRecognition() {
        recognizeJob?.cancel()
        releasePhoto()
        toChooser()
    }

    // ---- 확인 ------------------------------------------------------------------------------------------------

    fun onEditDoses() = mutable.update { it.copy(step = EnvelopeStep.EditDoses, dosesPick = it.doses.value?.takeIf { v -> v in 1..MAX_DOSES }) }
    fun onEditDays() = mutable.update { it.copy(step = EnvelopeStep.EditDays, daysInput = it.days.value?.toString().orEmpty(), error = null) }
    fun onEditTimings() = mutable.update {
        val current = it.effectiveTimings.singleOrNull()
        it.copy(
            step = EnvelopeStep.EditTimings, editKind = current?.kind,
            minutesInput = if (it.timingTyped != null && it.timingTyped.minutesSource == ValueSource.Typed) it.timingTyped.minutes.toString() else "",
            error = null,
        )
    }

    fun onDosesPicked(n: Int) = mutable.update { it.copy(dosesPick = n.coerceIn(1, MAX_DOSES)) }

    fun onDosesDone() {
        val n = mutable.value.dosesPick ?: return
        mutable.update {
            val reasons = if (n <= 4) it.manualReasons - ManualReason.FivePlusPerDay else it.manualReasons + ManualReason.FivePlusPerDay
            it.copy(doses = IntValue(n, ValueSource.Typed), manualReasons = reasons, typedEdits = true, step = EnvelopeStep.Confirm)
        }
    }

    fun onDaysChanged(text: String) = mutable.update { it.copy(daysInput = text.filter(Char::isDigit).take(4), error = null) }

    fun onDaysDone() {
        val n = mutable.value.daysInput.toIntOrNull()?.takeIf { it in 1..MAX_PERIOD_DAYS }
        if (n == null) return mutable.update { it.copy(error = EnvelopeError.DaysInvalid) }
        mutable.update { it.copy(days = IntValue(n, ValueSource.Typed), typedEdits = true, step = EnvelopeStep.Confirm, error = null) }
    }

    fun onTimingKindPicked(kind: TimingKind) = mutable.update { it.copy(editKind = kind, error = null) }
    fun onMinutesChanged(text: String) = mutable.update { it.copy(minutesInput = text.filter(Char::isDigit).take(3), error = null) }

    /** 충돌한 분 값 후보 중 하나를 골랐다(T3 I4). 직접 적은 값과 같이 다룬다. */
    fun onMinuteCandidatePicked(minutes: Int) = mutable.update { it.copy(minutesInput = minutes.toString(), error = null) }

    fun onTimingsDone() {
        val s = mutable.value
        val kind = s.editKind ?: return
        val item = if (kind == TimingKind.AfterMealImmediately) TimingItem(kind, 0, ValueSource.Typed, kindSource = ValueSource.Typed)
        else if (s.minutesInput.isBlank() && s.minutesRequired) return mutable.update { it.copy(error = EnvelopeError.MinutesRequired) }
        else if (s.minutesInput.isBlank()) TimingItem(kind, EnvelopeLogic.DEFAULT_MINUTES, ValueSource.Default, kindSource = ValueSource.Typed)
        else {
            val m = s.minutesInput.toIntOrNull()?.takeIf { it in 1..240 } ?: return mutable.update { it.copy(error = EnvelopeError.MinutesInvalid) }
            TimingItem(kind, m, ValueSource.Typed, kindSource = ValueSource.Typed)
        }
        mutable.update { it.copy(timingTyped = item, typedEdits = true, step = EnvelopeStep.Confirm, error = null) }
    }

    /** `맞아요`. 필수 빈칸이 있으면 아무 일도 하지 않는다(버튼이 이미 비활성). 사진은 이 순간 놓는다(D-11). */
    fun onConfirm() {
        val s = mutable.value
        if (s.step != EnvelopeStep.Confirm || !s.canConfirm) return
        releasePhoto()
        if (s.manualMode) {
            val prefill = DraftPrefill(days = s.days.value, doseCount = s.doses.value?.takeIf { it in 1..MAX_DOSES })
            return beginManual(prefill, fromPhoto = true)
        }
        if (s.timingNeedsChoice) {
            viaTimingChoice = true
            return mutable.update { it.copy(step = EnvelopeStep.TimingChoice, timingsChosen = emptySet(), extras = DisplayExtras(), error = null) }
        }
        viaTimingChoice = false
        enterSlotPick(s.effectiveTimings.map { it.kind }.toSet())
    }

    fun onRetakeFromConfirm() {
        if (mutable.value.typedEdits) return mutable.update { it.copy(confirmingRetake = true) }
        retake()
    }

    fun onCancelRetake() = mutable.update { it.copy(confirmingRetake = false) }
    fun onConfirmRetake() = retake()

    private fun retake() {
        releasePhoto()
        toChooser()
    }

    // ---- 복약시기·슬롯 ---------------------------------------------------------------------------------------

    fun onTimingToggled(kind: TimingKind) = mutable.update { it.copy(timingsChosen = EnvelopeLogic.toggleTiming(it.timingsChosen, kind), error = null) }

    fun onTimingChoiceNext() {
        val chosen = mutable.value.timingsChosen
        if (chosen.isEmpty()) return mutable.update { it.copy(error = EnvelopeError.TimingNone) }
        enterSlotPick(chosen)
    }

    private fun enterSlotPick(kinds: Set<TimingKind>) {
        mutable.update { s0 ->
            val s = s0.copy(timingsChosen = kinds)
            val offered = EnvelopeLogic.slotsOffered(kinds)
            val pre = (EnvelopeLogic.suggestion(s) as? SlotSuggestion.Preselected)?.slots.orEmpty().filter { it in offered }
            s.copy(step = EnvelopeStep.SlotPick, slotsOffered = offered, slots = pre.toSet(), slotsPreselected = pre.isNotEmpty(), extras = DisplayExtras(), error = null)
        }
    }

    fun onSlotToggled(slot: MealSlot) = mutable.update {
        it.copy(slots = if (slot in it.slots) it.slots - slot else it.slots + slot, slotsPreselected = false, error = null)
    }

    fun onSlotsNext() {
        val s = mutable.value
        if (s.slots.isEmpty()) return mutable.update { it.copy(error = EnvelopeError.SlotsNone) }
        val existing = existingMeals()
        mutable.update {
            it.copy(step = EnvelopeStep.MealTimes, mealInputs = s.slots.associateWith { slot -> existing[slot]?.let(::formatTime).orEmpty() }, mealsEditing = false, error = null)
        }
    }

    // ---- 식사·취침 시간 ----------------------------------------------------------------------------------------

    private fun existingMeals(): Map<MealSlot, LocalTime> = medication.state.value.snapshot.meals.associate { it.slot to it.localTime }

    /** 이 화면에서 필요한 슬롯: 흐름 중에는 고른 슬롯, 단독 화면에서는 모두. */
    fun neededSlots(s: EnvelopeUiState = mutable.value): List<MealSlot> =
        if (s.step == EnvelopeStep.MealTimesOnly) MealSlot.entries.toList() else s.slots.sortedBy { it.ordinal }

    /** 필요한 시각이 모두 이미 있고 바꾸는 중이 아니면 "이대로 할까요?"만 보인다(AC-09). */
    fun mealsAllKnown(s: EnvelopeUiState = mutable.value): Boolean =
        s.step == EnvelopeStep.MealTimes && !s.mealsEditing && neededSlots(s).all { it in existingMeals() }

    fun existingMealText(slot: MealSlot): String? = existingMeals()[slot]?.let(::formatTime)

    /** C-93의 K: 이 슬롯을 쓰는 진행 중·시작 전 약봉투 수. */
    fun othersUsingMeals(s: EnvelopeUiState = mutable.value): Int {
        val needed = neededSlots(s).toSet()
        val today = medication.state.value.today ?: return 0
        return medication.state.value.snapshot.envelopes.count { e ->
            e.status(today) != EnvelopeStatus.Ended && e.alarms.any { a -> (a.setting as? carefull.domain.alarm.AlarmSetting.Relative)?.mealSlot in needed }
        }
    }

    /**
     * C-93 안내(`다른 약봉투도 바뀌어요`)에 넣을 K. 이 화면에서 이미 저장된 식사·취침 시각을 고칠 수 있을 때만 0보다 크다:
     * 일부만 미리 채워진 입력 화면, `시간 바꾸기`를 누른 뒤(리뷰 L-2). "이대로 할까요?"만 보이는 동안은 고칠 칸이 없어 0.
     */
    fun mealsOthersNotice(s: EnvelopeUiState = mutable.value): Int {
        if (mealsAllKnown(s)) return 0
        val existing = existingMeals()
        if (neededSlots(s).none { it in existing }) return 0
        return othersUsingMeals(s)
    }

    fun onMealChanged(slot: MealSlot, text: String) = mutable.update { it.copy(mealInputs = it.mealInputs + (slot to text), error = null) }
    fun onMealsEdit() = mutable.update { it.copy(mealsEditing = true, error = null) }

    fun onMealsNext() {
        val s = mutable.value
        if (!mealsAllKnown(s)) {
            val bad = neededSlots(s).any { parseTime(s.mealInputs[it].orEmpty()) == null }
            if (bad) return mutable.update { it.copy(error = EnvelopeError.MealInvalid) }
        }
        mutable.update { it.copy(step = EnvelopeStep.Review, startDate = it.startDate ?: today(), error = null) }
    }

    fun onOpenMealTimes() {
        val existing = existingMeals()
        mutable.update {
            EnvelopeUiState(step = EnvelopeStep.MealTimesOnly, mealInputs = MealSlot.entries.associateWith { slot -> existing[slot]?.let(::formatTime).orEmpty() }, mealsEditing = true)
        }
    }

    /** 단독 화면의 `저장`: 적은 칸만 모두 유효해야 한다. */
    fun onMealsSave() {
        val s = mutable.value
        if (s.step != EnvelopeStep.MealTimesOnly || s.isSaving) return
        val filled = s.mealInputs.filterValues { it.isNotBlank() }
        if (filled.isEmpty()) return mutable.update { it.copy(error = EnvelopeError.MealsBlank) }
        val parsed = filled.mapValues { parseTime(it.value) }
        if (parsed.values.any { it == null }) return mutable.update { it.copy(error = EnvelopeError.MealInvalid) }
        mutable.update { it.copy(isSaving = true, error = null, saveError = null) }
        scope.launch {
            medication.clearResult()
            medication.saveMealTimes(parsed.mapValues { it.value!! })
            val result = medication.state.first { !it.isSaving }
            mutable.update {
                if (result.success == UiMessage.SaveSucceeded) EnvelopeUiState(step = EnvelopeStep.List, notice = EnvelopeNotice.MealsSaved)
                else it.copy(isSaving = false, error = EnvelopeError.SaveFailed, saveError = result.error)
            }
        }
    }

    // ---- 시작일·저장 -----------------------------------------------------------------------------------------

    fun todayDate(): LocalDate = today()

    private fun today(): LocalDate = clock.now().toLocalDateTime(zone).date

    fun onOpenStartDate() = mutable.update { it.copy(step = EnvelopeStep.StartDate) }
    fun onStartShift(days: Int) = mutable.update { it.copy(startDate = (it.startDate ?: today()).plus(days, DateTimeUnit.DAY)) }
    fun onStartToday() = mutable.update { it.copy(startDate = today()) }
    fun onStartDone() = mutable.update { it.copy(step = EnvelopeStep.Review) }

    private fun finalMeals(s: EnvelopeUiState): Map<MealSlot, LocalTime> =
        neededSlots(s).associateWith { parseTime(s.mealInputs[it].orEmpty()) ?: error("validated") }

    /** 확인 화면에 보이는 알람 목록(시각순). */
    fun reviewLines(s: EnvelopeUiState = mutable.value): List<AlarmLine> {
        val meals = try { finalMeals(s) } catch (e: Exception) { return emptyList() }
        val now = clock.now().toLocalDateTime(zone)
        val isToday = s.startDate == now.date
        return try {
            EnvelopeLogic.alarms(s).map { setting ->
                val time = AlarmCalculator.timeOfDay(setting, meals)
                val slot = (setting as carefull.domain.alarm.AlarmSetting.Relative).mealSlot
                val (kind, minutes) = EnvelopeLogic.slotTiming(s, slot) ?: (TimingKind.AfterMeal to null)
                val desc = EnvelopeCopy.slotLabel(slot) + " " + EnvelopeCopy.timingText(kind, minutes) +
                    if (EnvelopeLogic.slotMinutesIsDefault(s, slot) && kind != TimingKind.AfterMealImmediately) " (${EnvelopeCopy.defaultMinutesNote(minutes ?: EnvelopeLogic.DEFAULT_MINUTES)})" else ""
                AlarmLine(time, "${formatTime(time)} · $desc", pastToday = isToday && (time.hour * 60 + time.minute) <= now.hour * 60 + now.minute)
            }.sortedBy { it.time }
        } catch (e: DomainValidationException) {
            emptyList()
        }
    }

    /** `알람 저장하기`: 알람은 이 호출이 성공한 뒤에만 예약된다(AC-13). */
    fun onSave() {
        val s = mutable.value
        if (s.step != EnvelopeStep.Review || s.isSaving) return
        val start = s.startDate ?: today()
        val days = s.days.value ?: return
        val command = try {
            Triple(MedicationPeriod(start, start.plus(days - 1, DateTimeUnit.DAY)), finalMeals(s), EnvelopeLogic.alarms(s))
        } catch (e: Exception) {
            return mutable.update { it.copy(error = EnvelopeError.SaveFailed) }
        }
        mutable.update { it.copy(isSaving = true, error = null, saveError = null) }
        scope.launch {
            medication.clearResult()
            medication.createEnvelope(command.first, command.second, command.third)
            val result = medication.state.first { !it.isSaving }
            mutable.update {
                if (result.success == UiMessage.SaveSucceeded) EnvelopeUiState(step = EnvelopeStep.Saved, savedStart = start)
                else it.copy(isSaving = false, error = EnvelopeError.SaveFailed, saveError = result.error)
            }
        }
    }

    fun onSavedDone() = reset()

    // ---- 목록·상세·삭제 ----------------------------------------------------------------------------------------

    fun activeRows(): List<EnvelopeEntry> = medication.activeEnvelopes()
    fun pastRows(): List<EnvelopeEntry> = medication.pastEnvelopes()

    // ---- D4 자동 라벨(AC-17). 문구의 단일 출처는 `EnvelopeLabels.full`이다(T5 §386). -----------------------------

    /** 상세 화면: `약봉투 N · M월 D일부터 K일` / `… (종료일 없음)`. */
    fun detailLabel(e: EnvelopeEntry): String = EnvelopeLabels.full(e)

    /** 내 약봉투 한 줄(C-112): 라벨 + 끝나는 날. */
    fun rowLabel(e: EnvelopeEntry): String =
        EnvelopeLabels.full(e) + (e.period.endDate?.let { " · " + EnvelopeCopy.rowPeriod(EnvelopeCopy.monthDay(it.month.number, it.day)) } ?: "")

    /** 지난 약봉투 한 줄(C-111): 라벨 + 끝난 날. */
    fun pastLabel(e: EnvelopeEntry): String =
        EnvelopeLabels.full(e) + (e.period.endDate?.let { " · " + EnvelopeCopy.pastEnded(EnvelopeCopy.monthDay(it.month.number, it.day)) } ?: "")

    /** 알람 확인 화면: 저장하면 새 약봉투가 받을 번호와 기간(T5 §4.9). 날 수가 비었으면 null. */
    fun reviewLabel(s: EnvelopeUiState = mutable.value): String? {
        val days = s.days.value?.takeIf { it >= 1 } ?: return null
        val start = s.startDate ?: today()
        val preview = EnvelopeEntry(
            scheduleId = "", labelNumber = medication.state.value.snapshot.nextLabelNumber,
            period = MedicationPeriod(start, start.plus(days - 1, DateTimeUnit.DAY)), zone = zone,
            alarms = emptyList(), periodRecordId = "", periodRevision = 0,
        )
        return EnvelopeLabels.full(preview)
    }

    fun onOpenList() { discardPhotoFlow(); mutable.update { EnvelopeUiState(step = EnvelopeStep.List) } }
    fun onOpenPast() = mutable.update { it.copy(step = EnvelopeStep.Past, pendingDeleteId = null, notice = null) }
    fun onOpenEnvelope(id: String) = mutable.update { it.copy(step = EnvelopeStep.Detail(id), pendingDeleteId = null, notice = null, error = null) }
    fun onRequestDeleteEnvelope(id: String) = mutable.update { it.copy(pendingDeleteId = id, error = null) }
    fun onCancelDeleteEnvelope() = mutable.update { it.copy(pendingDeleteId = null, error = null) }

    fun onConfirmDeleteEnvelope() {
        val s = mutable.value
        val id = s.pendingDeleteId ?: return
        if (s.isSaving) return
        val number = medication.state.value.snapshot.envelope(id)?.labelNumber
        mutable.update { it.copy(isSaving = true, error = null) }
        scope.launch {
            medication.clearResult()
            medication.deleteEnvelope(id)
            val result = medication.state.first { !it.isSaving }
            mutable.update {
                if (result.success == UiMessage.DeleteSucceeded) EnvelopeUiState(step = EnvelopeStep.List, deletedLabel = number)
                else it.copy(isSaving = false, error = EnvelopeError.DeleteFailed, saveError = result.error)
            }
        }
    }

    /** 약봉투의 알람 줄(상세). */
    fun alarmLines(e: EnvelopeEntry): List<AlarmLine> {
        val meals = existingMeals()
        return e.alarms.mapNotNull { a ->
            try {
                val time = AlarmCalculator.timeOfDay(a.setting, meals)
                val text = when (val st = a.setting) {
                    is carefull.domain.alarm.AlarmSetting.Fixed -> formatTime(time)
                    is carefull.domain.alarm.AlarmSetting.Relative -> {
                        val kind = when {
                            st.mealSlot == MealSlot.Bedtime -> TimingKind.Bedtime
                            st.alarmType == carefull.contract.AlarmType.BeforeMeal -> TimingKind.BeforeMeal
                            st.offsetMinutes == 0 -> TimingKind.AfterMealImmediately
                            else -> TimingKind.AfterMeal
                        }
                        "${formatTime(time)} · ${EnvelopeCopy.slotLabel(st.mealSlot)} ${EnvelopeCopy.timingText(kind, st.offsetMinutes)}"
                    }
                }
                AlarmLine(time, text)
            } catch (e: DomainValidationException) {
                null
            }
        }.sortedBy { it.time }
    }

    // ---- 수명 ------------------------------------------------------------------------------------------------

    /** 앱이 백그라운드로 갔다: 인식 중·확인 화면의 사진을 놓고 돌아오면 처음부터(D-11). 카메라·선택기가 앞에 있는 동안은 무시. */
    fun onAppStopped() {
        val s = mutable.value
        if (s.capturing != null) return
        if (s.photoStep) {
            recognizeJob?.cancel()
            releasePhoto()
            mutable.update { EnvelopeUiState(step = EnvelopeStep.Chooser, notice = EnvelopeNotice.ImageCleared) }
        }
    }

    fun onBack() {
        val s = mutable.value
        when (val step = s.step) {
            EnvelopeStep.Closed -> Unit
            EnvelopeStep.Chooser -> reset()
            is EnvelopeStep.PermissionDenied -> toChooser()
            EnvelopeStep.Recognizing -> onCancelRecognition()
            is EnvelopeStep.Rejected -> { releasePhoto(); toChooser() }
            EnvelopeStep.Confirm -> retake()
            EnvelopeStep.EditDoses, EnvelopeStep.EditDays, EnvelopeStep.EditTimings -> mutable.update { it.copy(step = EnvelopeStep.Confirm, error = null) }
            EnvelopeStep.TimingChoice -> { releasePhoto(); toChooser() }
            EnvelopeStep.SlotPick -> if (viaTimingChoice) mutable.update { it.copy(step = EnvelopeStep.TimingChoice, error = null) } else { releasePhoto(); toChooser() }
            EnvelopeStep.MealTimes -> mutable.update { it.copy(step = EnvelopeStep.SlotPick, error = null) }
            EnvelopeStep.Review -> mutable.update { it.copy(step = EnvelopeStep.MealTimes, error = null) }
            EnvelopeStep.StartDate -> mutable.update { it.copy(step = EnvelopeStep.Review) }
            EnvelopeStep.Saved -> reset()
            is EnvelopeStep.Manual -> {
                medication.endEnvelopeDraft()
                if (step.fromPhoto) toChooser() else reset()
            }
            EnvelopeStep.List -> reset()
            EnvelopeStep.Past -> mutable.update { it.copy(step = EnvelopeStep.List) }
            is EnvelopeStep.Detail -> {
                val ended = medication.pastEnvelopes().any { it.scheduleId == step.scheduleId }
                mutable.update { it.copy(step = if (ended) EnvelopeStep.Past else EnvelopeStep.List, pendingDeleteId = null, error = null) }
            }
            EnvelopeStep.MealTimesOnly -> mutable.update { EnvelopeUiState(step = EnvelopeStep.List) }
        }
    }

    /** 직접 입력 편집기에서 저장한 뒤 "오늘 드실 약 보기": 초안을 닫고 첫 화면으로. */
    fun onManualDone() { medication.endEnvelopeDraft(); reset() }

    /** 약 알림을 눌러 "오늘 드실 약"으로 간다: 열려 있던 흐름은 모두 닫는다. */
    fun onOpenToday() { discardPhotoFlow(); medication.endEnvelopeDraft(); reset() }

    fun close() {
        captureJob?.cancel()
        recognizeJob?.cancel()
        session?.release()
        mutable.value = EnvelopeUiState()
    }

    // ---- 내부 ------------------------------------------------------------------------------------------------

    private fun releasePhoto() {
        session?.release()
        mutable.update { it.copy(hasPhoto = false, thumbnail = null) }
    }

    /** 흐름을 떠나 처음 화면으로 가기 전에 사진·읽은 값을 모두 놓는다. */
    private fun discardPhotoFlow() {
        recognizeJob?.cancel()
        if (mutable.value.hasPhoto || mutable.value.photoStep) releasePhoto()
    }

    /** Chooser로: 사진·읽은 값·고친 값을 모두 버린다(T3 I6: 새 결과와 합치지 않는다). */
    private fun toChooser() {
        viaTimingChoice = false
        mutable.value = EnvelopeUiState(step = EnvelopeStep.Chooser)
    }

    private fun reset() {
        viaTimingChoice = false
        mutable.value = EnvelopeUiState()
    }

    companion object {
        const val MAX_DOSES = 6
    }

    private fun formatTime(t: LocalTime) = t.hour.toString().padStart(2, '0') + ":" + t.minute.toString().padStart(2, '0')

    private fun parseTime(text: String): LocalTime? {
        val m = Regex("^([0-9]{1,2}):([0-9]{2})$").matchEntire(text.trim()) ?: return null
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        return if (h in 0..23 && min in 0..59) LocalTime(h, min) else null
    }
}
