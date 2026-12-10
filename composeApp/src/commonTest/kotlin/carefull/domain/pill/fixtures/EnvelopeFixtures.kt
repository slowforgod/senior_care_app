package carefull.domain.pill.fixtures

import carefull.contract.MealSlot
import carefull.contract.MealSlot.Bedtime
import carefull.contract.MealSlot.Breakfast
import carefull.contract.MealSlot.Dinner
import carefull.contract.MealSlot.Lunch
import carefull.domain.pill.ManualReason
import carefull.domain.pill.ParseOutcome
import carefull.domain.pill.ParseOutcome.Confirm
import carefull.domain.pill.ParseOutcome.Reject
import carefull.domain.pill.StorageKind
import carefull.domain.pill.StorageKind.Refrigerated
import carefull.domain.pill.StorageKind.RoomTemperature
import carefull.domain.pill.TimingKind
import carefull.domain.pill.TimingKind.AfterMeal
import carefull.domain.pill.TimingKind.AfterMealImmediately
import carefull.domain.pill.TimingKind.BeforeMeal

/*
 * 손으로 쓴 합성 fixture(설계 T3 §6). 실제 환자·병원·약국·의사 이름, 주소, 전화번호, 처방전 번호, 실제 제품명을 쓰지 않는다.
 * 사람·기관 자리는 가림 표기(홍○○, ○○약국, 000-0000-0000)만, 약품명은 ALLOWED_DRUG_NAMES의 합성명만 쓴다.
 * FixtureHygieneTest가 이 규칙을 검사한다.
 */

enum class Family { Envelope, NonEnvelope, Ambiguous, Edge }

sealed interface Exp<out T> {
    data class Read<T>(val value: T) : Exp<T>
    data object NotRead : Exp<Nothing>
    data class Conflict<T>(val candidates: List<T>) : Exp<T> {
        constructor(vararg c: T) : this(c.toList())
    }
}

data class ExpTiming(val kind: TimingKind, val offset: Exp<Int> = Exp.NotRead)

sealed interface ExpSlots {
    data class Preselected(val slots: List<MealSlot>) : ExpSlots {
        constructor(vararg s: MealSlot) : this(s.toList())
    }
    data class NoPreselection(val reason: String) : ExpSlots
    data class Manual(val reasons: Set<ManualReason>) : ExpSlots {
        constructor(vararg r: ManualReason) : this(r.toSet())
    }
}

data class Expected(
    val outcome: ParseOutcome,
    val dosesPerDay: Exp<Int> = Exp.NotRead,
    val days: Exp<Int> = Exp.NotRead,
    val timings: List<ExpTiming> = emptyList(),
    val unsupportedTimings: List<String> = emptyList(),
    val syrupMlTenths: Exp<Int> = Exp.NotRead,
    val storage: Exp<StorageKind> = Exp.NotRead,
    val drugNames: List<String> = emptyList(),
    val manualReasons: Set<ManualReason> = emptySet(),
    /** null: SlotSuggester를 확인하지 않는다(Reject 사례). */
    val slots: ExpSlots?,
    /** needsAttention이 켜져야 하는 필드: "dosesPerDay" | "days" | "offset" */
    val attention: Set<String> = emptySet(),
    val timingNeedsChoice: Boolean = false,
)

data class EnvelopeFixture(
    val id: String,
    val family: Family,
    val note: String,
    val lines: List<String>,
    val expect: Expected,
    val variants: Set<Variant> = if (family == Family.Envelope) Variant.entries.toSet() else emptySet(),
)

/** 허용 합성 약품명(FixtureHygieneTest (c)). 실제 제품명이 아니다. */
val ALLOWED_DRUG_NAMES = setOf(
    "테스트정10밀리그램", "예시캡슐", "가상시럽", "가상시럽60ml", "샘플서방정", "가상현탁액", "가상건조시럽",
)

private const val PHARMACY = "○○약국  ☎ 000-0000-0000"
private const val PATIENT = "환자명: 홍○○"

private fun envelope(id: String, note: String, lines: List<String>, expect: Expected) =
    EnvelopeFixture(id, Family.Envelope, note, lines, expect)

private val BLD = ExpSlots.Preselected(Breakfast, Lunch, Dinner)
private val BD = ExpSlots.Preselected(Breakfast, Dinner)

val ENVELOPE_FIXTURES: List<EnvelopeFixture> = listOf(
    envelope(
        "F01", "기본 한 줄 복약안내, 두 약",
        listOf(PHARMACY, PATIENT, "1. 테스트정10밀리그램", "2. 예시캡슐", "1일 3회 식후 30분 3일분", "실온보관"),
        Expected(
            Confirm, Exp.Read(3), Exp.Read(3), listOf(ExpTiming(AfterMeal, Exp.Read(30))),
            storage = Exp.Read(RoomTemperature), drugNames = listOf("테스트정10밀리그램", "예시캡슐"), slots = BLD,
        ),
    ),
    envelope(
        "F02", "줄 나뉨: 횟수 / 시기 / 일수",
        listOf("1. 예시캡슐", "1일 3회", "식후 30분", "5일분"),
        Expected(
            Confirm, Exp.Read(3), Exp.Read(5), listOf(ExpTiming(AfterMeal, Exp.Read(30))),
            drugNames = listOf("예시캡슐"), slots = BLD,
        ),
    ),
    envelope(
        "F03", "하루 N번 + 슬롯 단어(D-10: 슬롯 단어는 읽지 않음), 분 값 없음",
        listOf("샘플서방정", "하루 2번 아침 저녁 식후", "7일분"),
        Expected(
            Confirm, Exp.Read(2), Exp.Read(7), listOf(ExpTiming(AfterMeal)),
            drugNames = listOf("샘플서방정"), slots = BD,
        ),
    ),
    envelope(
        "F04", "한글 수사 '하루 세 번', 식전 30분, N일치",
        listOf("가상현탁액", "하루 세 번 식전 30분", "4일치"),
        Expected(
            Confirm, Exp.Read(3), Exp.Read(4), listOf(ExpTiming(BeforeMeal, Exp.Read(30))),
            drugNames = listOf("가상현탁액"), slots = BLD,
        ),
    ),
    envelope(
        "F05", "취침전 단독, 1일 1회 → 취침 슬롯",
        listOf("예시캡슐", "1일 1회 취침전", "30일분"),
        Expected(
            Confirm, Exp.Read(1), Exp.Read(30), listOf(ExpTiming(TimingKind.Bedtime)),
            drugNames = listOf("예시캡슐"), slots = ExpSlots.Preselected(Bedtime),
        ),
    ),
    envelope(
        "F06", "자기 30분 전",
        listOf("1일 1회 자기 30분 전", "14일분"),
        Expected(
            Confirm, Exp.Read(1), Exp.Read(14), listOf(ExpTiming(TimingKind.Bedtime, Exp.Read(30))),
            slots = ExpSlots.Preselected(Bedtime),
        ),
    ),
    envelope(
        "F07", "식후 즉시 — AfterMeal mark가 따로 생기지 않음",
        listOf("1일 2회 식후 즉시 3일분"),
        Expected(
            Confirm, Exp.Read(2), Exp.Read(3), listOf(ExpTiming(AfterMealImmediately, Exp.Read(0))), slots = BD,
        ),
    ),
    envelope(
        "F08", "식사 직후",
        listOf("1일 3회 식사 직후 5일분"),
        Expected(
            Confirm, Exp.Read(3), Exp.Read(5), listOf(ExpTiming(AfterMealImmediately, Exp.Read(0))), slots = BLD,
        ),
    ),
    envelope(
        "F09", "식후 1시간",
        listOf("1일 3회 식후 1시간 3일분"),
        Expected(Confirm, Exp.Read(3), Exp.Read(3), listOf(ExpTiming(AfterMeal, Exp.Read(60))), slots = BLD),
    ),
    envelope(
        "F10", "식후 1시간 30분 이내 + 총 투약일수 머리글",
        listOf("1일 3회 식후 1시간 30분 이내", "총 투약일수: 5일"),
        Expected(Confirm, Exp.Read(3), Exp.Read(5), listOf(ExpTiming(AfterMeal, Exp.Read(90))), slots = BLD),
    ),
    envelope(
        "F11", "같은 줄 머리글:값",
        listOf("1일 투여횟수: 3", "총 투약일수: 7", "식후 30분"),
        Expected(Confirm, Exp.Read(3), Exp.Read(7), listOf(ExpTiming(AfterMeal, Exp.Read(30))), slots = BLD),
    ),
    envelope(
        "F12", "시럽 1회 5ml + 냉장",
        listOf("가상시럽", "1회 5ml 1일 3회 식후", "5일분", "냉장보관"),
        Expected(
            Confirm, Exp.Read(3), Exp.Read(5), listOf(ExpTiming(AfterMeal)),
            syrupMlTenths = Exp.Read(50), storage = Exp.Read(Refrigerated), drugNames = listOf("가상시럽"), slots = BLD,
        ),
    ),
    envelope(
        "F13", "시럽 소수 2.5㎖",
        listOf("가상건조시럽", "1회 2.5㎖", "1일 2회", "3일분", "실온보관"),
        Expected(
            Confirm, Exp.Read(2), Exp.Read(3), syrupMlTenths = Exp.Read(25), storage = Exp.Read(RoomTemperature),
            drugNames = listOf("가상건조시럽"), slots = BD,
        ),
    ),
    envelope(
        "F14", "병 용량 60ml만 — 1회 용량 아님",
        listOf("가상시럽 60ml", "1일 3회 식후 3일분"),
        Expected(
            Confirm, Exp.Read(3), Exp.Read(3), listOf(ExpTiming(AfterMeal)),
            drugNames = listOf("가상시럽60ml"), slots = BLD,
        ),
    ),
    envelope(
        "F15", "약마다 같은 문구 반복 — Read 하나, 시기 mark 하나",
        listOf(
            "1. 테스트정10밀리그램", "1일 3회 식후 30분 3일분",
            "2. 예시캡슐", "1일 3회 식후 30분 3일분",
            "3. 샘플서방정", "1일 3회 식후 30분 3일분",
        ),
        Expected(
            Confirm, Exp.Read(3), Exp.Read(3), listOf(ExpTiming(AfterMeal, Exp.Read(30))),
            drugNames = listOf("테스트정10밀리그램", "예시캡슐", "샘플서방정"), slots = BLD,
        ),
    ),
    envelope(
        "F16", "두 시기: 식후 30분 + 취침전",
        listOf("1일 3회", "아침 저녁 식후 30분", "취침전", "7일분"),
        Expected(
            Confirm, Exp.Read(3), Exp.Read(7),
            listOf(ExpTiming(AfterMeal, Exp.Read(30)), ExpTiming(TimingKind.Bedtime)),
            slots = BLD, timingNeedsChoice = true,
        ),
    ),
    envelope(
        "F17", "식전·식후 섞임 — 합치지 않음",
        listOf("1. 테스트정10밀리그램", "식전 30분", "2. 예시캡슐", "식후 30분", "1일 3회 3일분"),
        Expected(
            Confirm, Exp.Read(3), Exp.Read(3),
            listOf(ExpTiming(BeforeMeal, Exp.Read(30)), ExpTiming(AfterMeal, Exp.Read(30))),
            drugNames = listOf("테스트정10밀리그램", "예시캡슐"), slots = BLD, timingNeedsChoice = true,
        ),
    ),
    envelope(
        "F18", "1일 4회 (아침·점심·저녁 식후, 취침전)",
        listOf("1일 4회 (아침·점심·저녁 식후, 취침전)", "5일분"),
        Expected(
            Confirm, Exp.Read(4), Exp.Read(5), listOf(ExpTiming(AfterMeal), ExpTiming(TimingKind.Bedtime)),
            slots = ExpSlots.Preselected(Breakfast, Lunch, Dinner, Bedtime), timingNeedsChoice = true,
        ),
    ),
    envelope(
        "F19", "전각 숫자",
        listOf("１일 ３회 식후 ３０분 ７일분"),
        Expected(Confirm, Exp.Read(3), Exp.Read(7), listOf(ExpTiming(AfterMeal, Exp.Read(30))), slots = BLD),
    ),
    envelope(
        "F20", "N회/일, N일간",
        listOf("3회/일", "5일간", "식후"),
        Expected(Confirm, Exp.Read(3), Exp.Read(5), listOf(ExpTiming(AfterMeal)), slots = BLD),
    ),
    envelope(
        "F21", "잡음 많음: 주소 가림, 조제일자, 'N월 N일', 금액 — 날짜가 일수로 읽히지 않음",
        listOf(
            "○○약국", "주소: ○○시 ○○구 ○○로 00", "조제일자 2026.12.09", "12월 9일 조제", "본인부담금 ₩0",
            "1일 2회 식후 30분 5일분", "예시캡슐",
        ),
        Expected(
            Confirm, Exp.Read(2), Exp.Read(5), listOf(ExpTiming(AfterMeal, Exp.Read(30))),
            drugNames = listOf("예시캡슐"), slots = BD,
        ),
    ),
    envelope(
        "F22", "보관 문구 '냉장고에 보관하세요'",
        listOf("냉장고에 보관하세요", "1일 2회 식후 30분 10일분"),
        Expected(
            Confirm, Exp.Read(2), Exp.Read(10), listOf(ExpTiming(AfterMeal, Exp.Read(30))),
            storage = Exp.Read(Refrigerated), slots = BD,
        ),
    ),
    envelope(
        "F23", "괄호 안 주의 문구 섞임",
        listOf("1일 2회 아침 저녁 식전 30분 14일분 (서방정, 씹지 마세요)"),
        Expected(Confirm, Exp.Read(2), Exp.Read(14), listOf(ExpTiming(BeforeMeal, Exp.Read(30))), slots = BD),
    ),
    envelope(
        "F24", "90일분 — attention 경계 아래",
        listOf("1일 1회 아침 식후 90일분"),
        Expected(
            Confirm, Exp.Read(1), Exp.Read(90), listOf(ExpTiming(AfterMeal)),
            slots = ExpSlots.Preselected(Breakfast),
        ),
    ),
    envelope(
        "F25", "최소 정보: 시기만 — 나머지 빈칸(AC-05)",
        listOf("식후 30분"),
        Expected(
            Confirm, timings = listOf(ExpTiming(AfterMeal, Exp.Read(30))),
            slots = ExpSlots.NoPreselection("count_missing"),
        ),
    ),
)

private fun nonEnvelope(id: String, note: String, lines: List<String>, drugNames: List<String> = emptyList(),
                        syrup: Exp<Int> = Exp.NotRead, storage: Exp<StorageKind> = Exp.NotRead) =
    EnvelopeFixture(
        id, Family.NonEnvelope, note, lines,
        Expected(Reject, drugNames = drugNames, syrupMlTenths = syrup, storage = storage, slots = null),
    )

val NON_ENVELOPE_FIXTURES: List<EnvelopeFixture> = listOf(
    nonEnvelope("N01", "빈 목록", emptyList()),
    nonEnvelope("N02", "공백·기호만", listOf(" ", "---", "...")),
    nonEnvelope(
        "N03", "카페 영수증",
        listOf("카페 ○○", "아메리카노 1", "카페라떼 2", "합계 ₩0", "2026-12-09 08:30", "포인트 3일 후 적립"),
    ),
    nonEnvelope("N04", "마트 영수증", listOf("○○마트", "12월 1일", "사과 3개", "1+1 행사", "30일 이내 교환 가능")),
    nonEnvelope(
        "N05", "진료비 영수증(처방전 아닌 문서)",
        listOf("진료비 영수증", "○○의원", "진료일 2026.12.01", "본인부담금 ₩0", "공단부담금 ₩0"),
    ),
    nonEnvelope(
        "N06", "신문 기사 문단",
        listOf(
            "2026년 12월 9일 ○○일보",
            "올겨울 기온이 평년보다 3도 낮을 것으로 보인다.",
            "기상청은 10일부터 사흘 동안 추위가 이어진다고 밝혔다.",
            "시민 1200명이 참여한 조사에서 응답자 40%가 난방비를 걱정했다.",
        ),
    ),
    nonEnvelope("N07", "영어만", listOf("Take care", "Day 1", "See you at 3 pm")),
    nonEnvelope(
        "N08", "약품명만 나열 — 복약 정보 없음",
        listOf("테스트정10밀리그램", "예시캡슐"), drugNames = listOf("테스트정10밀리그램", "예시캡슐"),
    ),
    nonEnvelope("N09", "보관 문구만", listOf("냉장보관"), storage = Exp.Read(Refrigerated)),
    nonEnvelope("N10", "시럽 용량만 — 필수값 아님", listOf("가상시럽 1회 5ml"), syrup = Exp.Read(50)),
    nonEnvelope("N11", "달력·일정표", listOf("12월", "월 화 수 목 금", "1 2 3 4 5", "3일", "15일 모임")),
    nonEnvelope("N12", "OCR 쓰레기", listOf("ㅁㄴㅇㄹ", "|||", "0O0O")),
)

private fun ambiguous(id: String, note: String, lines: List<String>, expect: Expected) =
    EnvelopeFixture(id, Family.Ambiguous, note, lines, expect)

val AMBIGUOUS_FIXTURES: List<EnvelopeFixture> = listOf(
    ambiguous(
        "A01", "시간 간격", listOf("8시간마다 1정 5일분"),
        Expected(
            Confirm, days = Exp.Read(5), manualReasons = setOf(ManualReason.IntervalHours),
            slots = ExpSlots.Manual(ManualReason.IntervalHours),
        ),
    ),
    ambiguous(
        "A02", "1일 5회 — 읽되 강조, 고정 시각으로", listOf("1일 5회 3일분 식후"),
        Expected(
            Confirm, Exp.Read(5), Exp.Read(3), listOf(ExpTiming(AfterMeal)),
            manualReasons = setOf(ManualReason.FivePlusPerDay), slots = ExpSlots.Manual(ManualReason.FivePlusPerDay),
            attention = setOf("dosesPerDay"),
        ),
    ),
    ambiguous(
        "A03", "1일 8회 — 범위 밖", listOf("1일 8회"),
        Expected(
            Confirm, manualReasons = setOf(ManualReason.FivePlusPerDay),
            slots = ExpSlots.Manual(ManualReason.FivePlusPerDay),
        ),
    ),
    ambiguous(
        "A04", "약마다 다른 횟수 — 다수결 없음",
        listOf("1. 테스트정10밀리그램", "1일 3회", "2. 예시캡슐", "1일 2회", "3일분 식후"),
        Expected(
            Confirm, Exp.Conflict(3, 2), Exp.Read(3), listOf(ExpTiming(AfterMeal)),
            drugNames = listOf("테스트정10밀리그램", "예시캡슐"), slots = ExpSlots.NoPreselection("count_conflict"),
        ),
    ),
    ambiguous(
        "A05", "일수 혼재", listOf("1일 2회 식후 3일분", "1일 2회 식후 5일분"),
        Expected(Confirm, Exp.Read(2), Exp.Conflict(3, 5), listOf(ExpTiming(AfterMeal)), slots = BD),
    ),
    ambiguous(
        "A06", "범위 1일 2~3회", listOf("1일 2~3회 식후"),
        Expected(
            Confirm, Exp.Conflict(2, 3), timings = listOf(ExpTiming(AfterMeal)),
            slots = ExpSlots.NoPreselection("count_conflict"),
        ),
    ),
    ambiguous(
        "A07", "필요시", listOf("통증시 1정 필요시 복용"),
        Expected(
            Confirm, manualReasons = setOf(ManualReason.AsNeeded), slots = ExpSlots.Manual(ManualReason.AsNeeded),
        ),
    ),
    ambiguous(
        "A08", "격일·주 1회", listOf("격일 1회 아침 식후", "주 1회"),
        Expected(
            Confirm, timings = listOf(ExpTiming(AfterMeal)), manualReasons = setOf(ManualReason.NotDaily),
            slots = ExpSlots.Manual(ManualReason.NotDaily),
        ),
    ),
    ambiguous(
        "A09", "지원 안 되는 시기 식간", listOf("1일 3회 식간 5일분"),
        Expected(
            Confirm, Exp.Read(3), Exp.Read(5), unsupportedTimings = listOf("식간"),
            slots = ExpSlots.Manual(ManualReason.UnsupportedTiming), timingNeedsChoice = true,
        ),
    ),
    ambiguous(
        "A10", "숫자 사이 공백 '1 2일분' — 버림", listOf("1 2일분 1일 2회 식후"),
        Expected(Confirm, Exp.Read(2), timings = listOf(ExpTiming(AfterMeal)), slots = BD),
    ),
    ambiguous(
        "A11", "보관 충돌", listOf("냉장보관", "실온보관", "1일 1회 식후 3일분"),
        Expected(
            Confirm, Exp.Read(1), Exp.Read(3), listOf(ExpTiming(AfterMeal)),
            storage = Exp.Conflict(Refrigerated, RoomTemperature), slots = ExpSlots.Preselected(Breakfast),
        ),
    ),
    ambiguous(
        "A12", "보관 부정형", listOf("냉장보관 하지 마세요", "1일 1회 식후 3일분"),
        Expected(
            Confirm, Exp.Read(1), Exp.Read(3), listOf(ExpTiming(AfterMeal)), slots = ExpSlots.Preselected(Breakfast),
        ),
    ),
    ambiguous(
        "A13", "같은 시기 다른 분 값",
        listOf("1. 테스트정10밀리그램", "식후 30분", "2. 예시캡슐", "식후 1시간", "1일 3회 3일분"),
        Expected(
            Confirm, Exp.Read(3), Exp.Read(3), listOf(ExpTiming(AfterMeal, Exp.Conflict(30, 60))),
            drugNames = listOf("테스트정10밀리그램", "예시캡슐"), slots = BLD, timingNeedsChoice = true,
        ),
    ),
    ambiguous(
        "A14", "분 값 범위 밖", listOf("1일 3회 식후 300분 3일분"),
        Expected(Confirm, Exp.Read(3), Exp.Read(3), listOf(ExpTiming(AfterMeal)), slots = BLD),
    ),
    ambiguous(
        "A15", "같은 줄 두 횟수", listOf("1일 1회 취침전 1일 2회"),
        Expected(
            Confirm, Exp.Conflict(1, 2), timings = listOf(ExpTiming(TimingKind.Bedtime)),
            slots = ExpSlots.NoPreselection("count_conflict"),
        ),
    ),
    ambiguous(
        "A16", "취침전만 있는데 1일 2회", listOf("1일 2회 취침전 7일분"),
        Expected(
            Confirm, Exp.Read(2), Exp.Read(7), listOf(ExpTiming(TimingKind.Bedtime)),
            slots = ExpSlots.NoPreselection("bedtime_only_count_mismatch"),
        ),
    ),
    ambiguous(
        "A17", "값 자리 OCR 오인식 — 교정 없음", listOf("1일 S회 식후", "1일 O회", "3일분"),
        Expected(
            Confirm, days = Exp.Read(3), timings = listOf(ExpTiming(AfterMeal)),
            slots = ExpSlots.NoPreselection("count_missing"),
        ),
    ),
    ambiguous(
        "A18", "일수 범위 밖", listOf("1일 1회 식후 400일분"),
        Expected(
            Confirm, Exp.Read(1), timings = listOf(ExpTiming(AfterMeal)), slots = ExpSlots.Preselected(Breakfast),
        ),
    ),
    // 리뷰 F6: 'N일 간격'·'N일마다'는 일수가 아니고 매일 먹는 약도 아니다(고정 시각 직접 입력으로).
    ambiguous(
        "A19", "N일 간격 — 일수 아님, 매일 아님", listOf("1일 1회 아침 식후 2일 간격"),
        Expected(
            Confirm, Exp.Read(1), timings = listOf(ExpTiming(AfterMeal)), manualReasons = setOf(ManualReason.NotDaily),
            slots = ExpSlots.Manual(ManualReason.NotDaily),
        ),
    ),
    ambiguous(
        "A20", "N일마다 — 일수 아님, 매일 아님", listOf("3일마다 1정 식후 5일분"),
        Expected(
            Confirm, days = Exp.Read(5), timings = listOf(ExpTiming(AfterMeal)), manualReasons = setOf(ManualReason.NotDaily),
            slots = ExpSlots.Manual(ManualReason.NotDaily),
        ),
    ),
    ambiguous(
        "A21", "N일 간격과 N일분이 같이 — 간격은 일수 후보가 아님", listOf("1회 1정 2일 간격 복용 5일분", "격일 복용"),
        Expected(
            Confirm, days = Exp.Read(5), manualReasons = setOf(ManualReason.NotDaily),
            slots = ExpSlots.Manual(ManualReason.NotDaily),
        ),
    ),
)

val EDGE_FIXTURES: List<EnvelopeFixture> = listOf(
    EnvelopeFixture(
        "E01", Family.Edge, "일반의약품 상자 문구 — D15상 확인 화면(일수 빈칸)", listOf("1일 3회 식후 복용"),
        Expected(Confirm, Exp.Read(3), timings = listOf(ExpTiming(AfterMeal)), slots = BLD),
    ),
    EnvelopeFixture(
        "E02", Family.Edge, "식당 영수증 '식후 디저트' — D15 규칙의 알려진 한계(빈칸·진행 불가라 안전 영향 없음)",
        listOf("디저트 세트 ₩0", "식후 디저트"),
        Expected(Confirm, timings = listOf(ExpTiming(AfterMeal)), slots = ExpSlots.NoPreselection("count_missing")),
    ),
)

val ALL_FIXTURES: List<EnvelopeFixture> = ENVELOPE_FIXTURES + NON_ENVELOPE_FIXTURES + AMBIGUOUS_FIXTURES + EDGE_FIXTURES + TABLE_FIXTURES + TABLE_PROBE_FIXTURES + TABLE_REREVIEW_FIXTURES + TABLE_REVIEW3_FIXTURES + TABLE_REVIEW4_FIXTURES + TABLE_REVIEW5_FIXTURES + TABLE_REVIEW6_FIXTURES + TABLE_REVIEW7_FIXTURES + TABLE_REVIEW8_FIXTURES + TABLE_NEGATIVE_FIXTURES
