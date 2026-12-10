package carefull.feature.medication.envelope

import carefull.contract.MealSlot
import carefull.domain.pill.TimingKind

/**
 * 약봉투 흐름의 한국어 문구(설계 T5 §6 C-xx). 화면과 테스트가 같은 상수를 참조한다. 숫자가 들어가는 문구는 함수다.
 * 해요체, 버튼·제목에 질문형 없음(C-91의 "이대로 할까요?"는 바로 아래에 답 버튼이 있다).
 */
object EnvelopeCopy {
    // Today / 진입
    const val SCAN_ENTRY = "약봉투 찍어서 알람설정하기" // C-01
    const val MANUAL_ENTRY = "직접 입력하기" // C-02
    const val LIST_ENTRY = "내 약봉투 보기" // C-03
    const val SCAN_UNAVAILABLE = "이 기기에서는 사진 읽기를 쓸 수 없어요. 직접 입력해 주세요." // C-09

    // Chooser / 권한
    const val CHOOSER_TITLE = "약봉투 사진" // C-05
    const val CHOOSER_HINT_1 = "약봉투의 글자가 잘 보이게 찍어 주세요." // C-06
    const val CHOOSER_HINT_2 = "사진은 기기 안에서만 읽고 저장하지 않아요." // C-06
    const val CAMERA_BUTTON = "카메라로 찍기" // C-07
    const val GALLERY_BUTTON = "갤러리에서 첨부하기"
    const val CAMERA_OPENING = "카메라를 여는 중이에요." // C-08
    const val GALLERY_OPENING = "사진을 고르는 중이에요."
    const val DENIED_TITLE = "카메라를 쓸 수 없어요"
    const val DENIED_BODY = "카메라 사용을 허용하지 않아서 사진을 찍을 수 없어요." // C-10
    const val DENIED_HOW = "설정에서 카메라를 켜거나, 앨범에서 사진을 골라 주세요." // C-11
    const val NO_CAMERA = "이 기기에서는 카메라를 쓸 수 없어요. 앨범에서 사진을 골라 주세요." // C-12
    const val OPEN_SETTINGS = "설정 열기" // C-13
    const val ASK_AGAIN = "다시 허용 요청하기"
    const val CAMERA_ENABLED = "카메라를 켰어요. 이제 찍을 수 있어요." // C-14

    // 인식 / 거부 팝업
    const val RECOGNIZING = "사진을 읽고 있어요. 잠깐만 기다려 주세요." // C-20
    const val RECOGNIZING_TITLE = "사진 읽는 중"
    const val STOP_RECOGNIZING = "그만두기" // C-21
    const val REJECT_NO_INFO = "이 사진에서 복약 정보를 찾지 못했어요. 약봉투가 잘 보이게 다시 찍거나 다른 사진을 골라 주세요." // C-30 (D15 원문)
    const val REJECT_UNREADABLE = "사진을 읽지 못했어요. 약봉투가 잘 보이게 다시 찍거나 다른 사진을 골라 주세요." // C-31
    const val REJECT_TIMEOUT = "사진을 읽는 데 너무 오래 걸렸어요. 약봉투가 잘 보이게 다시 찍거나 다른 사진을 골라 주세요." // C-32
    const val REJECT_CANNOT_OPEN = "이 사진을 열지 못했어요. 다시 찍거나 다른 사진을 골라 주세요." // C-33
    const val RETAKE = "다시 찍기" // C-34
    const val PICK_OTHER = "다른 사진 고르기"
    const val REJECT_TITLE = "복약 정보를 찾지 못했어요"

    fun rejectText(r: RejectReason) = when (r) {
        RejectReason.NoMedicationInfo -> REJECT_NO_INFO
        RejectReason.Unreadable -> REJECT_UNREADABLE
        RejectReason.Timeout -> REJECT_TIMEOUT
        RejectReason.CannotOpen -> REJECT_CANNOT_OPEN
    }

    // 확인 화면
    const val CONFIRM_TITLE = "사진에서 읽은 내용" // C-40
    const val CONFIRM_HINT = "사진과 맞는지 확인해 주세요. 틀린 곳은 눌러서 고쳐요." // C-41
    const val FIELD_DOSES = "하루에 먹는 횟수" // C-42
    const val FIELD_DAYS = "먹는 날 수"
    const val FIELD_TIMING = "약 먹는 때"
    const val BLANK = "빈칸 · 눌러서 채우기" // C-43
    const val FIX = "고치기"
    const val SOURCE_READ = "약봉투에서 읽음"
    const val SOURCE_TYPED = "직접 입력"
    const val ATTENTION = "한 번 더 확인해 주세요"
    const val MANUAL_TIMES = "시간을 직접 정해요"
    const val MULTI_TIMING_NOTE = "복약시기가 여러 개예요. 맞아요를 누르면 알람 받을 때를 직접 골라요." // C-45
    const val EXTRAS_TITLE = "참고용이에요. 알람에는 쓰이지 않고 저장되지 않아요." // C-46
    const val EXTRA_DRUG = "약 이름" // C-47
    const val EXTRA_SYRUP = "1회 시럽 양"
    const val EXTRA_STORAGE = "보관 방법"
    const val CONFIRM_OK = "맞아요" // C-49
    const val RETAKE_PHOTO = "사진 다시 고르기" // C-50
    const val MANUAL_NOTE = "하루 6번보다 많거나 시간 간격으로 적혀 있어요. 맞아요를 누르면 시간을 직접 정해요." // C-51
    const val PHOTO_DESC = "찍은 약봉투 사진. 아래 읽은 내용과 맞는지 비교해 보세요." // C-52
    const val RETAKE_WARN = "고친 값은 지워지고 새 사진으로 처음부터 읽어요."
    const val RETAKE_CONFIRM = "고친 값을 지우고 다시 고르기"
    const val CANCEL = "취소"
    const val MANUAL_NOTE_UNSUPPORTED = "약봉투에 앱이 모르는 복약시기가 적혀 있어요. 맞아요를 누르면 시간을 직접 정해요."
    fun conflictNote(values: List<String>) = "읽힌 값이 서로 달라요: ${values.joinToString(", ")}"
    fun minutesDefaultNote(minutes: Int) = "분은 ${defaultMinutesNote(minutes)}이에요"
    const val UNSUPPORTED_TIMING_NOTE = "약봉투에 앱이 모르는 복약시기도 적혀 있어요. 알람 받을 때를 직접 골라 주세요."

    const val CONFIRM_DISABLED_A11Y = "맞아요, 사용할 수 없어요"
    fun blankReason(n: Int) = "빈칸 ${n}개를 채우면 누를 수 있어요." // C-48
    fun blankReasonA11y(n: Int) = "빈칸 ${n}개를 먼저 채워 주세요"

    // 수정 화면
    const val EDIT_DOSES_TITLE = "하루에 먹는 횟수" // C-60
    const val EDIT_DAYS_TITLE = "먹는 날 수"
    const val EDIT_TIMING_TITLE = "약 먹는 때"
    const val DAYS_INVALID = "며칠 동안 드시는지 1부터 3650 사이 숫자로 적어 주세요." // C-61
    const val DAYS_EXAMPLE = "예시: 일주일 동안 먹으면 7" // C-62
    const val MINUTES_LABEL = "몇 분"
    const val MINUTES_INVALID = "분은 1부터 240 사이 숫자로 적어 주세요."
    const val MINUTES_DEFAULT_NOTE = "비워 두면 기본값 30분으로 해요."
    const val MINUTES_CONFLICT_NOTE = "약봉투에 서로 다른 분이 적혀 있어요. 사진을 보고 몇 분인지 골라 주세요." // 리뷰 F1·T3 I4
    const val MINUTES_REQUIRED = "몇 분인지 골라 주세요. 비워 둘 수 없어요."
    fun minuteCandidate(minutes: Int) = "${minutes}분"
    const val CONFIRM_EDIT = "확인"
    fun dosesChoice(n: Int) = "하루 ${n}번"

    // 복약시기 고르기
    const val TIMING_CHOICE_TITLE = "복약시기가 여러 개예요" // C-70
    const val TIMING_CHOICE_BODY = "알람 받을 때를 직접 골라 주세요. 읽은 내용을 하나로 합치지 않아요."
    const val TIMING_EXCLUSIVE = "식사 기준은 하나만 고를 수 있어요." // C-71
    const val TIMING_NONE = "하나 이상 골라 주세요." // C-72
    const val SELECTED = "선택됨" // C-73
    const val NOT_SELECTED = "선택 안 됨"
    const val NEXT = "다음" // C-83

    // 슬롯
    const val SLOT_TITLE = "알림받을 때" // C-80
    fun slotBody(n: Int) = "하루 ${n}번 드시니 알림받을 때를 골라 주세요."
    fun slotMismatch(n: Int, m: Int) = "${n}번 드시는데 ${m}개를 골랐어요. 맞으면 다음을 눌러 주세요." // C-81
    const val SLOT_DEFAULT = "기본으로 골랐어요. 바꿀 수 있어요."
    const val SLOT_NONE = "하나 이상 골라 주세요."

    fun slotLabel(s: MealSlot) = when (s) {
        MealSlot.Breakfast -> "아침"
        MealSlot.Lunch -> "점심"
        MealSlot.Dinner -> "저녁"
        MealSlot.Bedtime -> "자기 전"
    }

    // 식사·취침 시간
    const val MEALS_TITLE = "식사·취침 시간" // C-90
    const val MEALS_ASK = "이대로 할까요?" // C-91
    const val MEALS_KEEP = "이대로 할게요"
    const val MEALS_CHANGE = "시간 바꾸기"
    const val MEALS_EXAMPLE = "예시: 아침 8시는 08:00, 밤 10시 30분은 22:30" // C-92
    const val MEALS_INVALID = "시간을 08:00처럼 시와 분으로 적어 주세요." // C-94
    const val MEALS_SAVE = "저장"
    const val MEALS_SAVED = "식사·취침 시간을 저장했어요."
    const val MEALS_ALL_BLANK = "바꿀 시간을 적어 주세요."
    fun mealsOthers(k: Int) = "이 시간을 쓰는 다른 약봉투 ${k}개의 아직 안 울린 알람도 같이 바뀌어요. 이미 기록한 것은 그대로예요." // C-93
    fun mealFieldLabel(s: MealSlot) = when (s) {
        MealSlot.Breakfast -> "아침 식사 시간"
        MealSlot.Lunch -> "점심 식사 시간"
        MealSlot.Dinner -> "저녁 식사 시간"
        MealSlot.Bedtime -> "취침 시간"
    }

    // 확인·저장
    const val REVIEW_TITLE = "알람 확인" // C-100
    const val CHANGE_START = "시작일 바꾸기" // C-101
    const val PAST_TODAY = "오늘은 이미 지나서 알람이 울리지 않아요." // C-102
    const val SAVE = "알람 저장하기" // C-103
    const val SAVING = "저장 중…"
    const val SAVED_BUTTON = "오늘 드실 약 보기" // C-106
    const val START_TITLE = "약 먹기 시작하는 날"
    const val START_MINUS = "하루 전"
    const val START_TODAY = "오늘"
    const val START_PLUS = "하루 뒤"
    const val DEFAULT_TAG = "기본값"
    const val SAVED_TITLE = "저장했어요"
    const val NOTICE_IMAGE_CLEARED = "화면을 벗어나서 사진을 지웠어요. 다시 찍거나 골라 주세요." // C-120
    const val MANUAL_FROM_PHOTO = "사진에서 읽은 값으로 채웠어요. 맞는지 확인해 주세요."
    fun savedBody(month: Int, day: Int) = "저장했어요. 알람은 ${month}월 ${day}일부터 울려요." // C-104
    fun startLine(dateText: String, isToday: Boolean) = "시작일: $dateText" + if (isToday) " · 오늘" else ""

    // 목록·상세·삭제
    const val LIST_TITLE = "내 약봉투" // C-110
    const val LIST_EMPTY = "아직 약봉투가 없어요."
    const val PAST_ENTRY = "지난 약봉투 보기" // C-111
    const val PAST_TITLE = "지난 약봉투"
    const val PAST_EMPTY = "지난 약봉투가 없어요."
    const val MEALS_ENTRY = "식사·취침 시간 바꾸기"
    const val DELETE_ENTRY = "이 약봉투 지우기" // C-113
    const val DELETE_ALL_ENTRY = "모든 기록 지우기" // C-117
    const val DETAIL_ALARMS = "알람 시각"
    const val DETAIL_RECORDS = "복용 기록"
    const val DETAIL_ENDED = "끝났어요"
    const val DETAIL_NO_RECORDS = "아직 기록이 없어요."
    const val DELETE_FAILED = "지우지 못했어요. 다시 해 주세요."
    fun rowPeriod(endText: String?) = if (endText == null) "끝나는 날 없음" else "${endText}까지" // C-112
    fun pastEnded(text: String) = "${text}에 끝났어요" // C-111
    fun deleteConfirm(n: Int) = "약봉투 ${n}의 일정, 알람, 복용 기록이 지워져요. 식사·취침 시간과 다른 약봉투는 그대로예요. 되돌릴 수 없어요." // C-114
    fun deleteButton(n: Int) = "약봉투 $n 지우기" // C-115
    fun deleteDone(n: Int) = "약봉투 ${n}${eulReul(n)} 지웠어요." // C-116

    /** 숫자 뒤 조사: 읽을 때 받침이 없는 끝자리(2·4·5·9)는 "를", 나머지는 "을". */
    fun eulReul(n: Int) = if (n % 10 in setOf(2, 4, 5, 9)) "를" else "을"

    fun monthDay(month: Int, day: Int) = "${month}월 ${day}일"

    // 값 표기 (C-44)
    fun dosesText(n: Int) = "${n}번"
    fun daysText(n: Int) = "${n}일"
    fun kindLabel(k: TimingKind) = when (k) {
        TimingKind.BeforeMeal -> "식사 전"
        TimingKind.AfterMeal -> "식사 후"
        TimingKind.AfterMealImmediately -> "식사 바로 후"
        TimingKind.Bedtime -> "자기 전"
    }

    /** "식사 후 30분", "식사 바로 후", "자기 30분 전", 분이 비면 종류만. */
    fun timingText(kind: TimingKind, minutes: Int?): String = when (kind) {
        TimingKind.AfterMealImmediately -> kindLabel(kind)
        TimingKind.Bedtime -> if (minutes == null) kindLabel(kind) else "자기 ${minutes}분 전"
        else -> if (minutes == null) kindLabel(kind) else "${kindLabel(kind)} ${minutes}분"
    }

    fun defaultMinutesNote(minutes: Int) = "기본값 ${minutes}분"
    fun storageText(refrigerated: Boolean) = if (refrigerated) "냉장" else "실온"
    fun syrupText(tenths: Int) = (tenths / 10).toString() + (if (tenths % 10 != 0) ".${tenths % 10}" else "") + "ml"
}
