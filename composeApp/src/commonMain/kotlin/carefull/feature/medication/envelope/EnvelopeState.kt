package carefull.feature.medication.envelope

import androidx.compose.ui.graphics.ImageBitmap
import carefull.contract.MealSlot
import carefull.domain.care.EnvelopeEntry
import carefull.domain.pill.ManualReason
import carefull.domain.pill.TimingKind
import kotlinx.datetime.LocalDate
import carefull.feature.medication.UiMessage

/** 값이 어디서 왔는지(T3 §5 I2). 기본값을 "읽음"처럼 보이게 하지 않는다. */
enum class ValueSource { Read, Default, Typed }

/** 필수 숫자 값 하나. [value]가 null이면 빈칸(못 읽음·충돌)이고 기본값으로 채우지 않는다(AC-05). */
data class IntValue(
    val value: Int?,
    val source: ValueSource = ValueSource.Read,
    /** 값은 그대로 두고 화면에서 강조만 한다(T3 I5). */
    val attention: Boolean = false,
    /** 충돌한 후보. 미리 선택하지 않고 안내 글에만 쓴다. */
    val candidates: List<Int> = emptyList(),
) {
    val blank: Boolean get() = value == null
}

/**
 * 복약시기 하나. [minutes]가 null이면 같은 시기에 다른 분 값이 읽힌 충돌이라 사용자가 고르기 전까지 빈칸이다(T3 I4).
 * [minutesSource]가 Default이면 D5 기본값 30분이다.
 */
data class TimingItem(
    val kind: TimingKind,
    val minutes: Int?,
    val minutesSource: ValueSource,
    val candidates: List<Int> = emptyList(),
    val attention: Boolean = false,
    val kindSource: ValueSource = ValueSource.Read,
)

/** 표시 전용. 저장 명령·계약 타입에는 필드가 없다(AC-22). 확인 화면을 떠나면 비운다. */
data class DisplayExtras(
    val drugNames: List<String> = emptyList(),
    val syrupMl: String? = null,
    val storage: String? = null,
) {
    val isEmpty: Boolean get() = drugNames.isEmpty() && syrupMl == null && storage == null

    /** 약 이름·시럽 양·보관 값은 로그·크래시 글에 나오지 않게 개수·유무만(리뷰 F5, T3 `DrugName`과 같은 원칙). */
    override fun toString(): String =
        "DisplayExtras(drugNames=${drugNames.size}, syrupMl=${if (syrupMl == null) "none" else "set"}, storage=${if (storage == null) "none" else "set"})"
}

/** 사진을 어디서 얻는가(T4 `EnvelopePhotoSession.capture`/`pick`). */
enum class CaptureChoice { Camera, Gallery }

enum class RejectReason { NoMedicationInfo, Unreadable, Timeout, CannotOpen }

enum class RequiredField { Doses, Days, Timing }

/** 화면이 한국어로 바꾸는 알림 종류. 사진·약 이름·저장소 상세를 싣지 않는다. */
enum class EnvelopeNotice { ImageCleared, CameraEnabled, MealsSaved }

enum class EnvelopeError { DaysInvalid, MinutesInvalid, MinutesRequired, MealInvalid, SlotsNone, TimingNone, MealsBlank, SaveFailed, DeleteFailed }

sealed interface EnvelopeStep {
    /** 복약 첫 화면(오늘 드실 약). */
    data object Closed : EnvelopeStep
    data object Chooser : EnvelopeStep
    data class PermissionDenied(val canAskAgain: Boolean, val noCamera: Boolean) : EnvelopeStep
    data object Recognizing : EnvelopeStep
    data class Rejected(val reason: RejectReason) : EnvelopeStep
    data object Confirm : EnvelopeStep
    data object EditDoses : EnvelopeStep
    data object EditDays : EnvelopeStep
    data object EditTimings : EnvelopeStep
    data object TimingChoice : EnvelopeStep
    data object SlotPick : EnvelopeStep
    data object MealTimes : EnvelopeStep
    data object Review : EnvelopeStep
    data object StartDate : EnvelopeStep
    data object Saved : EnvelopeStep

    /** 기존 3단계 편집기(새 약봉투 만들기). [fromPhoto]이면 사진에서 읽은 값으로 채워 열렸다. */
    data class Manual(val fromPhoto: Boolean) : EnvelopeStep
    data object List : EnvelopeStep
    data object Past : EnvelopeStep
    data class Detail(val scheduleId: String) : EnvelopeStep

    /** 목록에서 여는 식사·취침 시간 단독 화면. */
    data object MealTimesOnly : EnvelopeStep
}

/**
 * 약봉투 흐름의 화면 상태. 메모리 전용이다: Parcelable·Serializable이 아니고 `rememberSaveable`·로그에 넣지 않는다(AC-21).
 * 사진 자체는 ViewModel의 세션에만 있고 여기에는 미리보기 비트맵 한 장만 노출한다. OCR 줄은 어디에도 없다.
 */
data class EnvelopeUiState(
    val step: EnvelopeStep = EnvelopeStep.Closed,
    /** 시스템 카메라·선택기가 떠 있는 동안 어느 쪽인지. 이때는 Chooser 버튼이 모두 비활성이다. */
    val capturing: CaptureChoice? = null,
    val hasPhoto: Boolean = false,
    val thumbnail: ImageBitmap? = null,

    // 읽은 값(확인 화면)
    val doses: IntValue = IntValue(null),
    val days: IntValue = IntValue(null),
    val timingsRead: List<TimingItem> = emptyList(),
    /** 사용자가 직접 고른 복약시기. 있으면 읽은 값 대신 이것 하나가 쓰인다. */
    val timingTyped: TimingItem? = null,
    val unsupportedTimings: List<String> = emptyList(),
    val manualReasons: Set<ManualReason> = emptySet(),
    val extras: DisplayExtras = DisplayExtras(),
    /** 고친 값이 있으면 재촬영 전에 경고한다(D-11). */
    val typedEdits: Boolean = false,
    val confirmingRetake: Boolean = false,

    // 수정 화면 입력
    val dosesPick: Int? = null,
    val daysInput: String = "",
    val editKind: TimingKind? = null,
    val minutesInput: String = "",

    // 복약시기·슬롯
    val timingsChosen: Set<TimingKind> = emptySet(),
    val slots: Set<MealSlot> = emptySet(),
    val slotsOffered: List<MealSlot> = emptyList(),
    val slotsPreselected: Boolean = false,

    // 식사·취침 시간
    val mealInputs: Map<MealSlot, String> = emptyMap(),
    val mealsEditing: Boolean = false,

    val startDate: LocalDate? = null,
    val savedStart: LocalDate? = null,
    val isSaving: Boolean = false,
    val pendingDeleteId: String? = null,
    val deletedLabel: Int? = null,
    val notice: EnvelopeNotice? = null,
    val error: EnvelopeError? = null,
    /** 저장 명령이 돌려준 구체 오류(Stale·알람 시각 초과 등). 문구는 기존 `messageText`. */
    val saveError: UiMessage? = null,
) {
    /** 알람 자동 제안을 하지 않고 고정 시각 직접 입력으로 보내는가(5회 이상·간격·필요시·격일·지원 안 되는 시기만). */
    val manualMode: Boolean get() = EnvelopeLogic.suggestion(this) is carefull.domain.pill.SlotSuggestion.ManualFixedTime

    val effectiveTimings: List<TimingItem> get() = timingTyped?.let { listOf(it) } ?: timingsRead

    val timingBlank: Boolean get() = effectiveTimings.isEmpty() || effectiveTimings.any { it.minutes == null }

    /** 복약시기가 여러 개라 알람 받을 때를 직접 골라야 하는가(AC-07). */
    val timingNeedsChoice: Boolean
        get() = timingTyped == null && !manualMode && effectiveTimings.map { it.kind }.distinct().size >= 2 ||
            timingTyped == null && !manualMode && unsupportedTimings.isNotEmpty() && timingsRead.isNotEmpty()

    val blankRequired: List<RequiredField>
        get() = buildList {
            if (!manualMode && doses.blank) add(RequiredField.Doses)
            if (days.blank) add(RequiredField.Days)
            if (!manualMode && timingBlank) add(RequiredField.Timing)
        }

    val canConfirm: Boolean get() = blankRequired.isEmpty()

    /**
     * 약봉투에서 같은 시기에 서로 다른 분 값이 읽혔다(T3 I4). 이때 수정 화면은 분을 비워 둔 채 끝낼 수 없고 기본값 30분으로
     * 채우지 않는다. `식사 바로 후`는 분이 없으니 해당하지 않는다.
     */
    val minutesRequired: Boolean
        get() = editKind != null && editKind != TimingKind.AfterMealImmediately &&
            timingsRead.any { it.minutes == null && it.candidates.isNotEmpty() }

    /** 고른 시기에 충돌한 분 값 후보(읽힌 순서). 미리 고르지 않고 버튼으로만 보인다. */
    val minuteCandidates: List<Int>
        get() = editKind?.let { k -> timingsRead.firstOrNull { it.kind == k && it.minutes == null }?.candidates }.orEmpty()

    /** 복약시기 수정 화면의 `확인`을 누를 수 있는가. */
    val canFinishTimings: Boolean get() = editKind != null && (!minutesRequired || minutesInput.isNotBlank())

    val photoStep: Boolean
        get() = step is EnvelopeStep.Recognizing || step is EnvelopeStep.Confirm || step is EnvelopeStep.EditDoses ||
            step is EnvelopeStep.EditDays || step is EnvelopeStep.EditTimings

    /**
     * 생성된 data class 문자열은 약 이름([extras])과 OCR 조각([unsupportedTimings])을 담으므로 쓰지 않는다(리뷰 F5·L-3).
     * 흐름 디버깅에 필요한 단계·빈칸·개수만 남긴다. 동등성(`equals`·`copy`)은 그대로다.
     */
    override fun toString(): String =
        "EnvelopeUiState(step=$step, capturing=$capturing, hasPhoto=$hasPhoto, doses=${doses.value}, days=${days.value}, " +
            "timings=${effectiveTimings.map { it.kind to it.minutes }}, unsupportedTimings=${unsupportedTimings.size}, " +
            "manualReasons=$manualReasons, extras=$extras, blankRequired=$blankRequired, error=$error)"
}

/** 목록 화면용 한 줄. */
data class EnvelopeRow(val entry: EnvelopeEntry, val label: String, val periodText: String)
