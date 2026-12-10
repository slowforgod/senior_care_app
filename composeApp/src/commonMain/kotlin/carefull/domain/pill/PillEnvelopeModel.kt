package carefull.domain.pill

/** T4가 넘기는 OCR 한 줄. 읽기 순서, NFC 문자열. 좌표·신뢰도는 v1에서 받지 않는다. */
data class OcrLine(val text: String)

/** 필드 하나의 인식 상태. 추측값을 담을 자리가 없다. */
sealed interface Reading<out T> {
    /** 약봉투에서 읽음. [evidence]는 정규화된 일치 구간(예 "1일3회")만 — 줄 전체가 아니다. */
    data class Read<T>(val value: T, val evidence: String, val needsAttention: Boolean = false) : Reading<T>

    /** 못 읽음. 화면은 빈칸. 기본값으로 바꾸지 않는다. */
    data object NotRead : Reading<Nothing>

    /** 서로 다른 값이 둘 이상. 다수결·첫 값 채택 없음. 화면은 빈칸 + 후보 표시(선택은 사용자). */
    data class Conflict<T>(val candidates: List<T>, val evidence: List<String>) : Reading<T>
}

enum class TimingKind { BeforeMeal, AfterMeal, AfterMealImmediately, Bedtime }

/**
 * 읽힌 복약시기 하나. [explicitOffsetMinutes]:
 *  Read(n)  — 약봉투에 분 값이 있음(식후 30분, 식후 1시간=60, 취침 30분 전=30). AfterMealImmediately는 항상 Read(0).
 *  NotRead  — 분 값 없음(또는 범위 밖). D5 기본값은 PillAlarmMapping이 적용하고 화면은 "기본값"으로 표시.
 *  Conflict — 같은 시기에 다른 분 값(식후 30분 / 식후 1시간). 사용자가 골라야 함.
 */
data class TimingMark(val kind: TimingKind, val explicitOffsetMinutes: Reading<Int>, val evidence: String)

enum class StorageKind { Refrigerated, RoomTemperature }

/** 표시 전용. 저장·직렬화·로그 금지(D9, AC-22). toString은 값을 가린다. */
class DrugName(val text: String) {
    override fun toString() = "DrugName(***)"
}

/** 알람 자동 제안을 하지 않고 고정 시각 직접 입력으로 보내는 이유(AC-08, D6). */
enum class ManualReason { FivePlusPerDay, IntervalHours, AsNeeded, NotDaily, UnsupportedTiming }

enum class ParseOutcome { Reject, Confirm }

/**
 * 파서 결과. 사실만 담고 기본값을 채우지 않는다(AC-05). data class·@Serializable이 아니다:
 * toString으로 약품명 등이 로그·크래시 리포트에 흘러가지 않게 한다(AC-21·22).
 */
class PillEnvelopeParse(
    /** 최대 10개, 등장 순서. 표시 전용. */
    val drugNames: List<DrugName>,
    /** 필수 */
    val dosesPerDay: Reading<Int>,
    /** 필수 (N일분) */
    val days: Reading<Int>,
    /** 필수. 등장 순서, kind마다 하나. 서로 다른 kind는 합치지 않는다. */
    val timings: List<TimingMark>,
    /** "식간", "공복" 등 D5 밖의 시기 문구(정규화된 원 표기). */
    val unsupportedTimings: List<String>,
    /** 1회 ml × 10 (2.5ml → 25). 표시 전용. */
    val syrupMlTenths: Reading<Int>,
    /** 표시 전용. */
    val storage: Reading<StorageKind>,
    val manualReasons: Set<ManualReason>,
) {
    /**
     * D15·AC-03(설계 I5): 필수 신호(1일 횟수·일수·복약시기, 또는 횟수 정보로 보는 간격·필요시·격일·5회 이상)를
     * 하나라도 찾았는가. false이면 거부 팝업.
     */
    val hasAnyRequired: Boolean =
        dosesPerDay !is Reading.NotRead ||
            days !is Reading.NotRead ||
            timings.isNotEmpty() ||
            unsupportedTimings.isNotEmpty() ||
            manualReasons.any { it in COUNT_SIGNAL_REASONS }

    /** D15: 필수 신호가 하나도 없을 때만 Reject. */
    val outcome: ParseOutcome = if (hasAnyRequired) ParseOutcome.Confirm else ParseOutcome.Reject

    /** 화면용: 복약시기 필드가 사용자 선택을 요구하는가(AC-07). */
    val timingNeedsChoice: Boolean =
        timings.map { it.kind }.distinct().size >= 2 ||
            unsupportedTimings.isNotEmpty() ||
            timings.any { it.explicitOffsetMinutes is Reading.Conflict }

    override fun toString() = "PillEnvelopeParse(outcome=$outcome)"

    private companion object {
        val COUNT_SIGNAL_REASONS = setOf(
            ManualReason.IntervalHours, ManualReason.AsNeeded, ManualReason.NotDaily, ManualReason.FivePlusPerDay,
        )
    }
}
