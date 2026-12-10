package carefull.domain.pill.fixtures

import carefull.contract.MealSlot.Breakfast
import carefull.contract.MealSlot.Dinner
import carefull.domain.pill.ManualReason
import carefull.domain.pill.ParseOutcome.Confirm
import carefull.domain.pill.ParseOutcome.Reject
import carefull.domain.pill.TimingKind.AfterMeal

/*
 * 인쇄된 투약표(조제약&복약안내 서식) fixture. 실제 봉투의 줄 배치만 따른 합성 줄 목록이다 — 사람·기관·번호는 가림 표기,
 * 약품명은 ALLOWED_DRUG_NAMES, 사업자번호·금액은 실제와 무관한 모양만 같은 값. 사진·좌표·원문을 복사하지 않았다.
 * 손글씨 칸(1일 N회·N일분)은 OCR이 읽지 못해 줄에 없는 것이 기본형이다.
 */

private const val PHARMACY_T = "○○약국  ☎ 000-0000-0000"
private const val PATIENT_T = "환자명: 홍○○"
private val HEAD = listOf("조제약&복약안내", PHARMACY_T, PATIENT_T, "조제일자: 2026-11-30")
private val TAIL = listOf("약제비 총액  17,640", "본인부담금  5,200", "사업자등록번호 123-45-67890")
private val NAMES = listOf("테스트정10밀리그램", "예시캡슐")
private val BD_T = ExpSlots.Preselected(Breakfast, Dinner)

/** ExtraSpaces는 숫자 사이 공백까지 지워 `1 2 7`이 `127`이 되므로 표 사례에서 뺀다(그 결과는 NotRead — 아래 음성 사례). */
private val TABLE_VARIANTS = Variant.entries.toSet() - Variant.ExtraSpaces

private fun table(id: String, note: String, lines: List<String>, expect: Expected, family: Family = Family.Envelope) =
    EnvelopeFixture(id, family, note, lines, expect, TABLE_VARIANTS)

private fun tableExpect(
    doses: Exp<Int>, days: Exp<Int>, slots: ExpSlots?, timings: List<ExpTiming> = emptyList(),
    names: List<String> = NAMES, manual: Set<ManualReason> = emptySet(), outcome: carefull.domain.pill.ParseOutcome = Confirm,
) = Expected(outcome, doses, days, timings, drugNames = names, manualReasons = manual, slots = slots)

val TABLE_FIXTURES: List<EnvelopeFixture> = listOf(
    table(
        "T01", "실제 봉투 배치: 손글씨 칸 없음, 표만 — 두 약 모두 1 2 7",
        HEAD + listOf("1회 투약량   일투여횟수   총투약일수", "테스트정10밀리그램", "[0.1g/1정] 1 2 7", "예시캡슐", "10mg [10mg/1정] 1 2 7") + TAIL,
        tableExpect(Exp.Read(2), Exp.Read(7), BD_T),
    ),
    table(
        "T02", "머리글이 두 줄로 쪼개짐: '1회 일투여총투약' / '투약량 횟수 일수'",
        HEAD + listOf("1회 일투여총투약", "투약량 횟수 일수", "테스트정10밀리그램", "[0.1g/1정] 1 2 7", "예시캡슐", "10mg [10mg/1정] 1 2 7") + TAIL,
        tableExpect(Exp.Read(2), Exp.Read(7), BD_T),
    ),
    table(
        "T03", "머리글이 세 줄",
        HEAD + listOf("1회 투약량", "1일 투여횟수", "총 투약일수", "테스트정10밀리그램", "[0.1g/1정] 1 2 7", "예시캡슐", "10mg [10mg/1정] 1 2 7") + TAIL,
        tableExpect(Exp.Read(2), Exp.Read(7), BD_T),
    ),
    table(
        "T04", "숫자가 줄마다 따로(1 / 2 / 7)",
        HEAD + listOf("1회 투약량   일투여횟수   총투약일수", "테스트정10밀리그램", "[0.1g/1정]", "1", "2", "7") + TAIL,
        tableExpect(Exp.Read(2), Exp.Read(7), BD_T, names = listOf("테스트정10밀리그램")),
    ),
    table(
        "T05", "숫자 둘+하나로 쪼개짐('1 2' / '7') — 합쳐서 셋",
        HEAD + listOf("1회 투약량   일투여횟수   총투약일수", "테스트정10밀리그램", "[0.1g/1정]", "1 2", "7") + TAIL,
        tableExpect(Exp.Read(2), Exp.Read(7), BD_T, names = listOf("테스트정10밀리그램")),
    ),
    table(
        "T06", "표와 손글씨 문구가 같음 — Read, 복약시기는 문구에서",
        HEAD + listOf("1회 투약량   일투여횟수   총투약일수", "[0.1g/1정] 1 2 7", "1일 2회 식후 7일분") + TAIL,
        tableExpect(Exp.Read(2), Exp.Read(7), BD_T, timings = listOf(ExpTiming(AfterMeal)), names = emptyList()),
    ),
    table(
        "T07", "표(2회)와 손글씨 '1일 3회' 불일치 — Conflict(문구, 표 순), 일수는 같아 Read",
        HEAD + listOf("1회 투약량   일투여횟수   총투약일수", "[0.1g/1정] 1 2 7", "1일 3회 식후 30분 7일분") + TAIL,
        tableExpect(
            Exp.Conflict(3, 2), Exp.Read(7), ExpSlots.NoPreselection("count_conflict"),
            timings = listOf(ExpTiming(AfterMeal, Exp.Read(30))), names = emptyList(),
        ),
    ),
    table(
        "T08", "표(7일)와 손글씨 '5일분' 불일치 — 일수 Conflict",
        HEAD + listOf("1회 투약량   일투여횟수   총투약일수", "[0.1g/1정] 1 2 7", "1일 2회 식후 5일분") + TAIL,
        tableExpect(
            Exp.Read(2), Exp.Conflict(5, 7), BD_T, timings = listOf(ExpTiming(AfterMeal)), names = emptyList(),
        ),
    ),
    table(
        "T09", "두 약의 행이 다름(횟수 2 / 3) — 횟수 Conflict",
        HEAD + listOf("1회 투약량   일투여횟수   총투약일수", "테스트정10밀리그램", "[0.1g/1정] 1 2 7", "예시캡슐", "10mg [10mg/1정] 1 3 7") + TAIL,
        tableExpect(Exp.Conflict(2, 3), Exp.Read(7), ExpSlots.NoPreselection("count_conflict")),
    ),
    table(
        "T10", "두 약의 일수가 다름(7 / 5) — 일수 Conflict",
        HEAD + listOf("1회 투약량   일투여횟수   총투약일수", "테스트정10밀리그램", "[0.1g/1정] 1 2 7", "예시캡슐", "10mg [10mg/1정] 1 2 5") + TAIL,
        tableExpect(Exp.Read(2), Exp.Conflict(7, 5), BD_T),
    ),
    table(
        "T11", "표 횟수 7(범위 밖) — 믿지 않는 표: 값을 후보로 넣지 않아 5회 이상 경로도 켜지 않음, 필수 신호 없으면 거부",
        HEAD + listOf("1회 투약량   일투여횟수   총투약일수", "테스트정10밀리그램", "[0.1g/1정] 1 7 7") + TAIL,
        tableExpect(Exp.NotRead, Exp.NotRead, null, names = listOf("테스트정10밀리그램"), outcome = Reject),
    ),
    table(
        "T12", "표 일수 400(범위 밖) + 손글씨 '1일 2회' — 표를 믿을 수 없어 횟수·일수 모두 NotRead",
        HEAD + listOf("1회 투약량   일투여횟수   총투약일수", "[0.1g/1정] 1 2 400", "1일 2회 식후") + TAIL,
        tableExpect(
            Exp.NotRead, Exp.NotRead, ExpSlots.NoPreselection("count_missing"),
            timings = listOf(ExpTiming(AfterMeal)), names = emptyList(),
        ),
    ),
    table(
        "T13", "행 하나는 정상, 하나는 숫자 둘뿐 — 열 위치를 믿을 수 없어 NotRead(필수 신호 없으면 거부)",
        HEAD + listOf("1회 투약량   일투여횟수   총투약일수", "테스트정10밀리그램", "[0.1g/1정] 1 2 7", "예시캡슐", "10mg [10mg/1정]", "1 2") + TAIL,
        tableExpect(Exp.NotRead, Exp.NotRead, null, outcome = Reject),
    ),
)

private const val H = "1회 투약량   일투여횟수   총투약일수"
private const val ROW = "[0.1g/1정] 1 2 7"

private fun notRead(id: String, note: String, lines: List<String>, names: List<String> = emptyList()) =
    table(id, note, lines, tableExpect(Exp.NotRead, Exp.NotRead, null, names = names, outcome = Reject))

/** 코드 리뷰 프로브 P01–P24(review-table.md)를 옮긴 사례. 표 안에서 깨진 행은 표 전체를 믿지 않는다. */
val TABLE_PROBE_FIXTURES: List<EnvelopeFixture> = listOf(
    notRead("T14", "P01 반 알 0.5 행", listOf(H, ROW, "[10mg/1정] 0.5 3 7")),
    notRead("T15", "P02 반 알 1/2 행", listOf(H, ROW, "[10mg/1정] 1/2 3 7")),
    notRead("T16", "P03 숫자 1이 l로 읽힘", listOf(H, ROW, "[10mg/1정] l 3 7")),
    notRead("T17", "P04 투약량 칸 누락(숫자 둘)", listOf(H, ROW, "[10mg/1정] 3 7")),
    notRead("T18", "P05 행이 글자로 읽힘(숫자 꼬리 없음)", listOf(H, ROW, "[10mg/1정] 1정 3회 7일")),
    table(
        "T19", "P06 약 설명 3줄이 행 사이에 있어도 둘째 행을 읽음 — 횟수 Conflict",
        listOf(H, "테스트정10밀리그램", ROW, "예시캡슐", "고혈압 약", "어지러울 수 있음", "[10mg/1정] 1 3 7"),
        tableExpect(Exp.Conflict(2, 3), Exp.Read(7), ExpSlots.NoPreselection("count_conflict")),
    ),
    notRead(
        "T20", "P06b 설명 줄 5개로 표가 끝난 뒤 행이 또 나옴 — 믿지 않음",
        listOf(H, "테스트정10밀리그램", ROW, "예시캡슐", "고혈압 약", "어지러울 수 있음", "물과 함께", "빛을 피함", "잘 흔들기", "[10mg/1정] 1 3 7"),
        names = NAMES,
    ),
    notRead("T21", "P07 행 11개", listOf(H) + List(10) { ROW } + "[10mg/1정] 1 3 7"),
    notRead("T22", "P08a 열 단위 OCR 순서(2,3,1 / 1,3,3)", listOf(H, "2", "3", "1", "1", "3", "3")),
    notRead("T23", "P08b 열 단위 OCR 순서(1,3,2 / 1,3,2)", listOf(H, "1", "3", "2", "1", "3", "2")),
    notRead("T24", "P11 숫자 둘 행('12 7')", listOf(H, "[0.1g/1정] 12 7", "[10mg/1정] 1 3 7")),
    notRead("T25", "P12 깨진 행 + 주소 줄의 12 3 4", listOf(H, "[0.1g/1정] 0.5 2 7", "○○약국", "○○시 ○○로 12 3 4")),
    notRead("T26", "P14 행 끝 | 문자", listOf(H, ROW, "[10mg/1정] 1 3 7 |")),
    notRead("T27", "P21 깨진 행 + 손글씨 1일 2회 7일분 — 문구도 비움", listOf(H, ROW, "[10mg/1정] 0.5 2 5", "1일 2회 7일분")),
    notRead("T28", "P24 '조제 26 12 9' — 5회 이상 경로 없이 거부", listOf(H, "조제 26 12 9")),
    notRead("T29", "P09a 넷째 열(총량) 글자 줄", listOf(H, "[0.1g/1정] 1 2 7 14")),
    notRead("T30", "P09b 넷째 열 숫자 줄", listOf(H, "[0.1g/1정]", "1 2 7 14")),
    notRead("T31", "P10 머리글 순서 투약량·일수·횟수 — 표 아님", listOf("1회 투약량   총투약일수   일투여횟수", "[0.1g/1정] 1 7 2")),
    notRead(
        "T32", "P13 처방전 머리글 — 정수 셋 꼬리가 줄 처음/`)` 뒤가 아니라 읽지 않음(재검토 N3, 약봉투 범위)",
        listOf("처방 의약품의 명칭 1회 투약량 1일 투여횟수 총 투약일수 용법", "테스트정 1 3 5", "예시캡슐 1 3 5"),
    ),
    notRead("T33", "P15 4열 표 + 손글씨 — 문구도 비움", listOf(H, "[0.1g/1정] 1 2 7 14", "1일 2회 7일분")),
    table(
        "T34", "P17 라벨형 값 줄(:N)은 표 머리글이 아님 — 문구 규칙으로만 읽음",
        listOf("1회 투약량: 1정", "1일 투여횟수: 3", "총 투약일수: 7", "식후 30분", "1 2 7"),
        tableExpect(
            Exp.Read(3), Exp.Read(7), ExpSlots.Preselected(Breakfast, carefull.contract.MealSlot.Lunch, Dinner),
            timings = listOf(ExpTiming(AfterMeal, Exp.Read(30))), names = emptyList(),
        ),
    ),
    table(
        "T35", "P19 전각 숫자", listOf(H, "[0.1g/1정] １ ２ ７"),
        tableExpect(Exp.Read(2), Exp.Read(7), BD_T, names = emptyList()),
    ),
    table(
        "T36", "P22 머리글이 두 번(표 둘) — 횟수 Conflict",
        listOf(H, ROW, H, "[10mg/1정] 1 3 7"),
        tableExpect(Exp.Conflict(2, 3), Exp.Read(7), ExpSlots.NoPreselection("count_conflict"), names = emptyList()),
    ),
    table(
        "T37", "P23 첫 행 앞 일반 줄 3개", listOf(H, "가", "나", "다", ROW),
        tableExpect(Exp.Read(2), Exp.Read(7), BD_T, names = emptyList()),
    ),
)

private val SPLIT_H = listOf("1회 일투여총투약", "투약량 횟수 일수")

/** 재검토 프로브 W01–W11·W31(+실물 4약). 깨진 행이 앞이든 뒤든, 앵커가 없든 있든 믿지 않는다. */
val TABLE_REREVIEW_FIXTURES: List<EnvelopeFixture> = listOf(
    notRead("T38", "W01 깨진 첫 행('|') 뒤에 정상 행", listOf(H, "[10mg/1정] 1 3 7 |", ROW)),
    table(
        "T39", "W02 깨진 첫 행(뒤에 글자) 뒤에 정상 행 — 글자 속 식후는 복약시기 신호",
        listOf(H, "[10mg/1정] 1 3 7 식후30분", ROW),
        tableExpect(
            Exp.NotRead, Exp.NotRead, ExpSlots.NoPreselection("count_missing"),
            timings = listOf(ExpTiming(AfterMeal, Exp.Read(30))), names = emptyList(),
        ),
    ),
    notRead("T40", "W03 첫 행 숫자 전부 누락(앵커만) 뒤에 정상 행", listOf(H, "[10mg/1정]", ROW)),
    notRead("T41", "W04 첫 행 횟수 1→l 뒤에 정상 행", listOf(H, "[10mg/1정] 1 l 7", ROW)),
    notRead("T42", "W05 첫 행 끝 아포스트로피", listOf(H, "[10mg/1정] 1 3 7'", ROW)),
    notRead(
        "T43", "W06 실물 두 줄 배치, 첫 약 행 끝 '|'",
        SPLIT_H + listOf("테스트정10밀리그램", "10mg [10mg/1정] 1 3 7 |", "예시캡슐", ROW), names = NAMES,
    ),
    table(
        "T44", "W07 앵커 없는 서식, 약 이름 + 숫자 + 용법 글자",
        listOf(H, "테스트정 1 3 7 식후", "예시캡슐 1 2 7"),
        tableExpect(
            Exp.NotRead, Exp.NotRead, ExpSlots.NoPreselection("count_missing"),
            timings = listOf(ExpTiming(AfterMeal)), names = emptyList(),
        ),
    ),
    notRead("T45", "W08 앵커 없는 서식, 횟수 1→l", listOf(H, "테스트정 1 l 7", "예시캡슐 1 2 7")),
    notRead("T46", "W09/P16 함량 숫자 + 일수 칸 누락('테스트정 5 1 2')", listOf(H, "테스트정 5 1 2")),
    notRead("T47", "W10 약 이름 끝 숫자 + 횟수 칸 누락('테스트정10 1 7')", listOf(H, "테스트정10 1 7")),
    notRead("T48", "W11 정상 행 + 함량 숫자 행('테스트정5 1 2')", listOf(H, ROW, "테스트정5 1 2")),
    table(
        "T49", "W31 처방전: 약품 코드 + 용법 열",
        listOf(
            "처방 의약품의 명칭 1회 투약량 1일 투여횟수 총 투약일수 용법",
            "641900040 테스트정 1 3 5 식후30분", "641900041 예시캡슐 1 2 5",
        ),
        tableExpect(
            Exp.NotRead, Exp.NotRead, ExpSlots.NoPreselection("count_missing"),
            timings = listOf(ExpTiming(AfterMeal, Exp.Read(30))), names = emptyList(),
        ),
    ),
    table(
        "T50", "실물 배치 4약: 머리글 분할, 약마다 설명 2–4줄 — 정상으로 읽음",
        HEAD + SPLIT_H + listOf(
            "테스트정10밀리그램", "고혈압 약", "어지러울 수 있음", ROW,
            "예시캡슐", "혈압을 낮춥니다", "10mg [10mg/1정] 1 2 7",
            "가상현탁액", "고혈압 약", "어지러울 수 있음", "물과 함께", "[5mg/1정] 1 2 7",
            "샘플서방정", "혈압을 낮춥니다", "[2.5mg/1정] 1 2 7",
        ) + TAIL,
        tableExpect(Exp.Read(2), Exp.Read(7), BD_T, names = NAMES + listOf("가상현탁액", "샘플서방정")),
    ),
)

private val H2L = SPLIT_H
private val ROW2 = "10mg [10mg/1정] 1 2 7"

/** 3차 리뷰 프로브 X01–X19(review3-table.md). 하나라도 수정이 빠지면 wrong-Read로 실패한다. */
val TABLE_REVIEW3_FIXTURES: List<EnvelopeFixture> = listOf(
    notRead("T51", "X01 두 행이 한 줄로 합쳐짐", listOf(H, "[10mg/1정] 1 3 7 [0.1g/1정] 1 2 7")),
    notRead("T52", "X01b 실물 배치, 두 행 합쳐짐", H2L + listOf("10mg [10mg/1정] 1 3 7 테스트정 [0.1g/1정] 1 2 7")),
    notRead("T53", "X01c 합쳐진 줄 + 별도 행", listOf(H, "[10mg/1정] 1 3 7 [0.1g/1정] 1 2 7", "[5mg/1정] 1 2 7")),
    notRead("T54", "X03 앵커 없음, 숫자 줄 분리, 1→l", listOf(H, "테스트정10밀리그램", "1 l 7", "예시캡슐", "1 2 7"), names = NAMES),
    notRead("T55", "X03b 칸 테두리 1 | 3 | 7", listOf(H, "테스트정10밀리그램", "1 | 3 | 7", "예시캡슐", "1 2 7"), names = NAMES),
    notRead("T56", "X03c '1,3,7'", listOf(H, "테스트정10밀리그램", "1,3,7", "예시캡슐", "1 2 7"), names = NAMES),
    notRead("T57", "X03d 'I I 7'", listOf(H, "테스트정10밀리그램", "I I 7", "예시캡슐", "1 2 7"), names = NAMES),
    notRead("T58", "X03f 깨진 행이 마지막", listOf(H, "예시캡슐", "1 2 7", "테스트정10밀리그램", "1 l 7"), names = listOf("예시캡슐", "테스트정10밀리그램")),
    notRead("T59", "X03g '1.3.7'", listOf(H, "테스트정10밀리그램", "1.3.7", "예시캡슐", "1 2 7"), names = NAMES),
    notRead("T60", "X03i 앵커 줄 + 합쳐진 깨진 행", listOf(H, "[10mg/1정]", "1 l 7", "1 2 7")),
    notRead("T61", "X19 앵커도 깨짐 [O.1g/l정] 1 l 7", listOf(H, "[O.1g/l정] 1 l 7", ROW2)),
    notRead("T62", "X06 행이 머리글 앞에", listOf("[10mg/1정] 1 3 7", H, ROW)),
    notRead("T63", "X06b 실물 행이 분할 머리글 앞에", listOf("10mg [10mg/1정] 1 3 7") + H2L + listOf(ROW)),
    notRead("T64", "X07 머리글 두 줄 사이에 행", listOf(H2L[0], "[10mg/1정] 1 3 7", H2L[1], ROW)),
    notRead("T65", "X08 머리글과 첫 행이 한 줄", listOf("1회 투약량 일투여횟수 총투약일수 [10mg/1정] 1 3 7", ROW)),
    notRead("T66", "X08b 분할 머리글 둘째 줄에 행이 합쳐짐", listOf(H2L[0], "투약량 횟수 일수 [10mg/1정] 1 3 7", ROW)),
    notRead("T67", "X08c 3줄 머리글 가운데에 행", listOf("1회 투약량", "[10mg/1정] 1 3 7", "일투여횟수 총투약일수", ROW)),
    table(
        "T68", "X10 설명 문구가 머리글 단어를 나눠 가짐 — 행은 그대로 읽어 횟수 Conflict",
        listOf(H, ROW, "1회 투약량을 지키세요", "[10mg/1정] 1 3 7", "복용 횟수와 일수를 지키세요"),
        tableExpect(Exp.Conflict(2, 3), Exp.Read(7), ExpSlots.NoPreselection("count_conflict"), names = emptyList()),
    ),
    table(
        "T69", "쪽 표기 1/2가 표 뒤에 있어도 읽음(과잉 불신 방지)",
        HEAD + SPLIT_H + listOf("테스트정10밀리그램", ROW, "예시캡슐", ROW2) + TAIL + "1/2",
        tableExpect(Exp.Read(2), Exp.Read(7), BD_T),
    ),
    table(
        "T70", "쪽 표기 '- 1 -'가 표 뒤에 있어도 읽음",
        HEAD + SPLIT_H + listOf("테스트정10밀리그램", ROW, "예시캡슐", ROW2) + TAIL + "- 1 -",
        tableExpect(Exp.Read(2), Exp.Read(7), BD_T),
    ),
)

/** 4차 리뷰 프로브 Z·A·B·M(review4-table.md). 글자 종류와 상관없이 칸 사이에 끼면 행이 빠지지 않는다. */
val TABLE_REVIEW4_FIXTURES: List<EnvelopeFixture> = listOf(
    notRead("T71", "Z01 앵커 없음, 횟수 1→ㅣ", listOf(H, "테스트정10밀리그램", "1 ㅣ 7", "예시캡슐", "1 2 7"), names = NAMES),
    notRead("T72", "Z01b 깨진 행이 마지막", listOf(H, "예시캡슐", "1 2 7", "테스트정10밀리그램", "1 ㅣ 7"), names = listOf("예시캡슐", "테스트정10밀리그램")),
    notRead("T73", "Z16 칸선을 ㅣ로 읽음(값은 맞음)", listOf(H, "테스트정10밀리그램", "1 ㅣ 3 ㅣ 7", "예시캡슐", "1 2 7"), names = NAMES),
    notRead("T74", "Z02 가운데 칸 i", listOf(H, "테스트정10밀리그램", "1 i 7", "예시캡슐", "1 2 7"), names = NAMES),
    notRead("T75", "Z05 가운데 칸 Z", listOf(H, "테스트정10밀리그램", "1 Z 7", "예시캡슐", "1 2 7"), names = NAMES),
    notRead("T76", "Z06 가운데 칸 ㄹ", listOf(H, "테스트정10밀리그램", "1 ㄹ 7", "예시캡슐", "1 2 7"), names = NAMES),
    notRead("T77", "Z07 가운데 칸 S", listOf(H, "테스트정10밀리그램", "1 S 7", "예시캡슐", "1 2 7"), names = NAMES),
    notRead("T78", "Z03 칸선을 /로 읽음 '1 / 3 / 7'", listOf(H, "테스트정10밀리그램", "1 / 3 / 7", "예시캡슐", "1 2 7"), names = NAMES),
    notRead("T79", "Z03b '1/3/7'", listOf(H, "테스트정10밀리그램", "1/3/7", "예시캡슐", "1 2 7"), names = NAMES),
    notRead("T80", "Z04 빈 칸을 -로 인쇄 '1 - 7'", listOf(H, "테스트정10밀리그램", "1 - 7", "예시캡슐", "1 2 7"), names = NAMES),
    notRead("T81", "Z09 가운데 칸 [", listOf(H, "테스트정10밀리그램", "1 [ 7", "예시캡슐", "1 2 7"), names = NAMES),
    notRead("T82", "Z10 가운데 칸 :", listOf(H, "테스트정10밀리그램", "1 : 7", "예시캡슐", "1 2 7"), names = NAMES),
    notRead("T83", "Z15 가운데 칸 따옴표 '1 \" 3 \" 7'", listOf(H, "테스트정10밀리그램", "1 \" 3 \" 7", "예시캡슐", "1 2 7"), names = NAMES),
    notRead(
        "T84", "A02b 실물 배치, 앵커 0→O + 횟수 1→ㅣ",
        HEAD + SPLIT_H + listOf("테스트정10밀리그램", "[O.1g/1정] 1 ㅣ 7", "예시캡슐", ROW2) + TAIL, names = NAMES,
    ),
    notRead("T85", "A02 앵커 0→O + ㅣ", listOf(H, "[O.1g/1정] 1 ㅣ 7", ROW2)),
    notRead("T86", "A03 앵커의 / 탈락", listOf(H, "[0.1g 1정] 1 ㅣ 7", ROW2)),
    notRead("T87", "A04 앵커 깨짐 + '1 / 3 / 7'", listOf(H, "[O.1g/1정] 1 / 3 / 7", ROW2)),
    notRead("T88", "A06 괄호가 { }로 읽힘", listOf(H, "{0.1g/1정} 1 l 7", ROW2)),
    notRead("T89", "A07 괄호가 |로 읽힘", listOf(H, "|0.1g/1정| 1 l 7", ROW2)),
    notRead("T90", "A08 앵커 깨짐 + '1 - 7'", listOf(H, "[O.1g/1정] 1 - 7", ROW2)),
    notRead("T91", "A10 앵커 줄 분리 + ㅣ 행", listOf(H, "[O.1g/1정]", "1 ㅣ 7", "[10mg/1정]", "1 2 7")),
    notRead("T92", "B01 머리글 앞 행, 앵커 0→O", listOf("[O.1g/1정] 1 3 7", H, ROW)),
    notRead("T93", "B02 머리글 앞 행, 앵커 { }", listOf("{10mg/1정} 1 3 7", H, ROW)),
    notRead("T94", "B03 머리글 앞 행 끝 |", listOf("1 3 7 |", H, ROW)),
    notRead("T95", "B04 머리글 앞 행, 앵커 / 탈락", listOf("10mg (10mg 1정) 1 3 7", H, ROW)),
    notRead("T96", "M03 합쳐진 두 행, 앞 행 붙음 + 뒤 앵커 깨짐", listOf(H, "[10mg/1정] 1ㅣ7 [O.1g/1정] 1 2 7")),
    notRead("T97", "M04 합쳐진 두 행, 앞 행 붙음 + 뒤 앵커 / 탈락", listOf(H, "[10mg/1정] 137 [0.1g 1정] 1 2 7")),
)

/** T50 실물 배치에서 넷째 약의 행만 바꾼 줄 목록. */
private fun realLast(lastRow: String) = HEAD + SPLIT_H + listOf(
    "테스트정10밀리그램", "고혈압 약", "어지러울 수 있음", ROW,
    "예시캡슐", "혈압을 낮춥니다", "10mg [10mg/1정] 1 2 7",
    "가상현탁액", "고혈압 약", "어지러울 수 있음", "물과 함께", "[5mg/1정] 1 2 7",
    "샘플서방정", "혈압을 낮춥니다", lastRow,
) + TAIL
private val REAL_NAMES = NAMES + listOf("가상현탁액", "샘플서방정")

private fun al(row: String) = listOf(H, "테스트정10밀리그램", row, "예시캡슐", "1 2 7")

/** 5차 리뷰 프로브 J·R·T(review5-table.md). 숫자 덩어리가 하나뿐인 깨진 행, 깨진 행 뒤에 한글이 붙은 줄. */
val TABLE_REVIEW5_FIXTURES: List<EnvelopeFixture> = listOf(
    notRead("T98", "J01 'ㅣ ㅣ 7'(1 1 7의 두 1이 ㅣ)", al("ㅣ ㅣ 7"), names = NAMES),
    notRead("T99", "J02 'ㅣ ㅣ 14'", al("ㅣ ㅣ 14"), names = NAMES),
    notRead("T100", "J06 'i i 7'", al("i i 7"), names = NAMES),
    notRead("T101", "J07 'ㅣ 3 ㄱ'(1→ㅣ, 7→ㄱ)", al("ㅣ 3 ㄱ"), names = NAMES),
    notRead("T102", "J13 '1 ㅣ ㄱ'", al("1 ㅣ ㄱ"), names = NAMES),
    notRead("T103", "R02 실물 배치 마지막 행 '[2.5mg/ㅣ정] ㅣ ㅣ 7'", realLast("[2.5mg/ㅣ정] ㅣ ㅣ 7"), names = REAL_NAMES),
    notRead("T104", "R01 실물 배치 마지막 행 '[O.1g/1정] ㅣ ㅣ 7'", realLast("[O.1g/1정] ㅣ ㅣ 7"), names = REAL_NAMES),
    notRead("T105", "R06 실물 배치 마지막 행 '[O.1g/1정] ㅣ 3 ㄱ'", realLast("[O.1g/1정] ㅣ 3 ㄱ"), names = REAL_NAMES),
    notRead("T106", "R11 실물 배치 마지막 행 앵커가 통째로 안 읽힘 'ㅣ ㅣ 7'", realLast("ㅣ ㅣ 7"), names = REAL_NAMES),
    notRead(
        "T107", "R09 실물 배치 둘째 약(설명 줄 없음) '[O.1g/1정] ㅣ ㅣ 7'",
        HEAD + SPLIT_H + listOf("테스트정10밀리그램", ROW, "예시캡슐", "[O.1g/1정] ㅣ ㅣ 7") + TAIL, names = NAMES,
    ),
    table(
        "T108", "T01 '1 ㅣ 7 식후30분' — 글자 속 식후는 복약시기 신호",
        al("1 ㅣ 7 식후30분"),
        tableExpect(
            Exp.NotRead, Exp.NotRead, ExpSlots.NoPreselection("count_missing"),
            timings = listOf(ExpTiming(AfterMeal, Exp.Read(30))), names = listOf("테스트정10밀리그램", "예시캡슐"),
        ),
    ),
    table(
        "T109", "T12 '1 ㅣ 7 식후'",
        al("1 ㅣ 7 식후"),
        tableExpect(
            Exp.NotRead, Exp.NotRead, ExpSlots.NoPreselection("count_missing"),
            timings = listOf(ExpTiming(AfterMeal)), names = listOf("테스트정10밀리그램", "예시캡슐"),
        ),
    ),
    notRead("T110", "T05 '1 ㅣ 7 예시캡슐'(다음 약 이름이 합쳐짐)", listOf(H, "테스트정10밀리그램", "1 ㅣ 7 예시캡슐", "1 2 7"), names = listOf("테스트정10밀리그램")),
    notRead("T111", "T11 '1 ㅣ 7 약제비총액 17,640'", al("1 ㅣ 7 약제비총액 17,640"), names = NAMES),
    table(
        "T112", "T15 '1 - 7 식후'",
        al("1 - 7 식후"),
        tableExpect(
            Exp.NotRead, Exp.NotRead, ExpSlots.NoPreselection("count_missing"),
            timings = listOf(ExpTiming(AfterMeal)), names = listOf("테스트정10밀리그램", "예시캡슐"),
        ),
    ),
    table(
        "T113", "T18 실물 배치 마지막 행 '[O.1g/1정] 1 ㅣ 7 식후30분'",
        realLast("[O.1g/1정] 1 ㅣ 7 식후30분"),
        tableExpect(
            Exp.NotRead, Exp.NotRead, ExpSlots.NoPreselection("count_missing"),
            timings = listOf(ExpTiming(AfterMeal, Exp.Read(30))), names = REAL_NAMES,
        ),
    ),
    table(
        "T114", "R08 실물 배치 마지막 행 '{2.5mg/1정} 1 - 7 식후'",
        realLast("{2.5mg/1정} 1 - 7 식후"),
        tableExpect(
            Exp.NotRead, Exp.NotRead, ExpSlots.NoPreselection("count_missing"),
            timings = listOf(ExpTiming(AfterMeal)), names = REAL_NAMES,
        ),
    ),
)

private val AFTER = listOf(ExpTiming(AfterMeal))
private val AFTER30 = listOf(ExpTiming(AfterMeal, Exp.Read(30)))

/** 횟수·일수 NotRead. 복약시기 신호가 있으면 Confirm(count_missing), 없으면 Reject. */
private fun broken(id: String, note: String, lines: List<String>, names: List<String>, timings: List<ExpTiming> = emptyList()) =
    if (timings.isEmpty()) notRead(id, note, lines, names)
    else table(id, note, lines, tableExpect(Exp.NotRead, Exp.NotRead, ExpSlots.NoPreselection("count_missing"), timings = timings, names = names))

private fun nd2(row: String) = HEAD + SPLIT_H + listOf("테스트정10밀리그램", ROW, "예시캡슐", row) + TAIL

/** 넷째 약 이름·설명이 행과 한 줄로 합쳐진 실물 배치. */
private fun realMerged(bad: String) = HEAD + SPLIT_H + listOf(
    "테스트정10밀리그램", "고혈압 약", "어지러울 수 있음", ROW,
    "예시캡슐", "혈압을 낮춥니다", "10mg [10mg/1정] 1 2 7",
    "가상현탁액", "고혈압 약", "어지러울 수 있음", "물과 함께", "[5mg/1정] 1 2 7",
    bad,
) + TAIL

/** 정상 T50 배치에 설명·꼬리 줄만 바꾼 변형(읽혀야 한다). */
private fun real(desc1: String = "고혈압 약", desc2: String = "혈압을 낮춥니다", name1: String = "테스트정10밀리그램", tail: List<String> = TAIL) =
    HEAD + SPLIT_H + listOf(
        name1, desc1, "어지러울 수 있음", ROW,
        "예시캡슐", desc2, "10mg [10mg/1정] 1 2 7",
        "가상현탁액", "고혈압 약", "어지러울 수 있음", "물과 함께", "[5mg/1정] 1 2 7",
        "샘플서방정", "혈압을 낮춥니다", "[2.5mg/1정] 1 2 7",
    ) + tail

private fun readsOk(id: String, note: String, lines: List<String>, names: List<String> = REAL_NAMES) =
    table(id, note, lines, tableExpect(Exp.Read(2), Exp.Read(7), BD_T, names = names))

/** 6차 리뷰 화이트리스트 반전(strayNumber): 깨진 행 + 뒤 한글(K), 줄 끝 `)`(P), 왼쪽에 한글이 합쳐진 행(M)은 불신, 흔한 설명·꼬리 숫자는 읽힘(V). */
val TABLE_REVIEW6_FIXTURES: List<EnvelopeFixture> = listOf(
    broken("T115", "K01 'ㅣ ㅣ 7 식후'", al("ㅣ ㅣ 7 식후"), NAMES, AFTER),
    broken("T116", "K02 'ㅣ ㅣ 7 식후30분'", al("ㅣ ㅣ 7 식후30분"), NAMES, AFTER30),
    broken("T117", "K03 실물 마지막 행 '[O.1g/1정] ㅣ ㅣ 7 식후30분'", realLast("[O.1g/1정] ㅣ ㅣ 7 식후30분"), REAL_NAMES, AFTER30),
    broken("T118", "K04 실물 마지막 행 '[2.5mg/ㅣ정] ㅣ ㅣ 7 식후'", realLast("[2.5mg/ㅣ정] ㅣ ㅣ 7 식후"), REAL_NAMES, AFTER),
    broken("T119", "K05 'ㅣ 3 ㄱ 아침저녁'", al("ㅣ 3 ㄱ 아침저녁"), NAMES),
    broken("T120", "K06 둘째 약(설명 줄 없음) '[O.1g/1정] ㅣ ㅣ 7 식후30분'", nd2("[O.1g/1정] ㅣ ㅣ 7 식후30분"), NAMES, AFTER30),
    broken("T121", "K07 앵커 탈락 'ㅣ ㅣ 7 아침,저녁'", realLast("ㅣ ㅣ 7 아침,저녁"), REAL_NAMES),
    broken("T122", "P01 '1 ㅣ 7 (식후)'", al("1 ㅣ 7 (식후)"), NAMES, AFTER),
    broken("T123", "P02 실물 마지막 행 '[O.1g/1정] 1 ㅣ 7 (식후30분)'", realLast("[O.1g/1정] 1 ㅣ 7 (식후30분)"), REAL_NAMES, AFTER30),
    broken("T124", "P03 'ㅣ ㅣ 7)'(칸 테두리가 ')'로 읽힘)", al("ㅣ ㅣ 7)"), NAMES),
    broken("T125", "P04 '1 ㅣ 7)'", al("1 ㅣ 7)"), NAMES),
    broken("T126", "P05 실물 마지막 행 '[O.1g/1정] 1 ㅣ 7 ]'", realLast("[O.1g/1정] 1 ㅣ 7 ]"), REAL_NAMES),
    broken("T127", "P06 둘째 약 '[O.1g/1정] ㅣ 3 ㄱ (식후)'", nd2("[O.1g/1정] ㅣ 3 ㄱ (식후)"), NAMES, AFTER),
    broken("T128", "P07 실물 마지막 행 '(O.1g/1정) 1-7 (아침,저녁)'", realLast("(O.1g/1정) 1-7 (아침,저녁)"), REAL_NAMES),
    broken("T129", "M01 이름이 왼쪽에 합쳐진 '테스트정10밀리그램 ㅣ ㅣ 7'", al("테스트정10밀리그램 ㅣ ㅣ 7"), NAMES),
    broken("T130", "M02 설명 줄이 합쳐진 '혈압을 낮춥니다 ㅣ ㅣ 7'", realLast("혈압을 낮춥니다 ㅣ ㅣ 7"), REAL_NAMES),
    broken("T131", "M04 넷째 약 이름이 합쳐진 '샘플서방정 ㅣ ㅣ 7'", realMerged("샘플서방정 ㅣ ㅣ 7"), NAMES + listOf("가상현탁액")),
    broken("T132", "M05 '식후30분 ㅣ ㅣ 7'", al("식후30분 ㅣ ㅣ 7"), NAMES, AFTER30),
    broken("T133", "M06 '아침 ㅣ 3 ㄱ'", realLast("아침 ㅣ 3 ㄱ"), REAL_NAMES),
    readsOk("T134", "V05 설명 '상온 1~30℃ 보관'(범위·단위)", real(desc1 = "상온 1~30℃ 보관")),
    readsOk("T135", "V06 복합제 이름 '테스트정 5/80mg'", real(name1 = "테스트정 5/80mg"), names = listOf("예시캡슐", "가상현탁액", "샘플서방정")),
    readsOk("T136", "V08 꼬리 'TEL 000-0000-0000', '조제시각 14:30'", real(tail = TAIL + listOf("TEL 000-0000-0000", "조제시각 14:30"))),
    readsOk("T137", "V10 금액 오인식 '17.640'", real(tail = listOf("약제비 총액  17.640", "본인부담금  5,200"))),
    readsOk("T138", "V11 설명 '65세 이상 주의', '2~8℃ 냉장'", real(desc1 = "65세 이상 주의", desc2 = "2~8℃ 냉장")),
    table(
        "T139", "V16 앵커 '[500mg/1T]' 줄 분리(T는 단위)", HEAD + listOf(H, "테스트정10밀리그램", "[500mg/1T]", "1 2 7") + TAIL,
        tableExpect(Exp.Read(2), Exp.Read(7), BD_T, names = listOf("테스트정10밀리그램")),
    ),
)

/** 7차 리뷰 U·J·MG·R(review7-table.md): 단위 허용은 왼쪽 문맥을 보고, 합쳐진 앞 행·머리글 위 깨진 행도 불신. V는 계속 읽혀야 한다. */
private fun realLastAfter(lastRow: String, after: String) = HEAD + SPLIT_H + listOf(
    "테스트정10밀리그램", "고혈압 약", "어지러울 수 있음", ROW,
    "예시캡슐", "혈압을 낮춥니다", "10mg [10mg/1정] 1 2 7",
    "가상현탁액", "고혈압 약", "어지러울 수 있음", "물과 함께", "[5mg/1정] 1 2 7",
    "샘플서방정", "혈압을 낮춥니다", lastRow, after,
) + TAIL

val TABLE_REVIEW7_FIXTURES: List<EnvelopeFixture> = listOf(
    broken("T140", "U02 실물 마지막 행 '[O.1g/1정] ㅣ ㅣ 7 매식후30분'", realLast("[O.1g/1정] ㅣ ㅣ 7 매식후30분"), REAL_NAMES, AFTER30),
    broken("T141", "U03 둘째 약 '[O.1g/1정] ㅣ ㅣ 7 매 식후 30분'", nd2("[O.1g/1정] ㅣ ㅣ 7 매 식후 30분"), NAMES, AFTER30),
    broken("T142", "U08 실물 마지막 행 '… ㅣ ㅣ 7 분할복용금지'", realLast("[O.1g/1정] ㅣ ㅣ 7 분할복용금지"), REAL_NAMES),
    broken("T143", "U12 실물 마지막 행 '… ㅣ ㅣ 7 일반의약품'", realLast("[O.1g/1정] ㅣ ㅣ 7 일반의약품"), REAL_NAMES),
    broken("T144", "U20 공백 탈락 '(O.1g/1정)117매식후30분'", realLast("(O.1g/1정)117매식후30분"), REAL_NAMES, AFTER30),
    broken("T145", "U21 칸 테두리가 '/' '(O.1g/1정) 1/1/7 매식후'", realLast("(O.1g/1정) 1/1/7 매식후"), REAL_NAMES, AFTER),
    broken("T146", "U23 반 알 '[O.1g/½정] ½ ㅣ 7 매식후'", realLast("[O.1g/½정] ½ ㅣ 7 매식후"), REAL_NAMES, AFTER),
    broken("T147", "J01 깨진 마지막 행 다음 줄 '분쇄하지 마세요'", realLastAfter("[O.1g/1정] ㅣ ㅣ 7", "분쇄하지 마세요"), REAL_NAMES),
    broken("T148", "MG01 합쳐진 두 행 'ㅣ ㅣ 7 [0.1g/1정] 1 2 7'", HEAD + listOf(H, "테스트정10밀리그램", "ㅣ ㅣ 7 [0.1g/1정] 1 2 7") + TAIL, listOf("테스트정10밀리그램")),
    broken("T149", "MG04 합쳐진 두 행 '샘플서방정 ㅣ ㅣ 7 예시캡슐 [0.1g/1정] 1 2 7'", HEAD + listOf(H, "테스트정10밀리그램", ROW, "샘플서방정 ㅣ ㅣ 7 예시캡슐 [0.1g/1정] 1 2 7") + TAIL, listOf("테스트정10밀리그램")),
    broken("T150", "R01 머리글 위로 올라간 'ㅣ ㅣ 7 식후30분'", HEAD + listOf("ㅣ ㅣ 7 식후30분") + SPLIT_H + listOf("예시캡슐", "혈압을 낮춥니다", ROW2) + TAIL, listOf("예시캡슐"), AFTER30),
    broken("T151", "R02 머리글 위 '[O.1g/1정] ㅣ ㅣ 7 매식후'", HEAD + listOf("테스트정10밀리그램", "[O.1g/1정] ㅣ ㅣ 7 매식후") + SPLIT_H + listOf("예시캡슐", ROW2) + TAIL, NAMES, AFTER),
    broken("T152", "R03 머리글 위 '[O.1g/1정] ㅣ ㅣ 7 (식후)'", HEAD + listOf("테스트정10밀리그램", "[O.1g/1정] ㅣ ㅣ 7 (식후)") + SPLIT_H + listOf("예시캡슐", ROW2) + TAIL, NAMES, AFTER),
    readsOk("T153", "V05 꼬리 '다음 방문일 12/7'", real(tail = TAIL + listOf("다음 방문일 12/7"))),
    table(
        "T154", "V06 설명 '3~4시간 간격'(횟수·일수는 Read, 간격 문구라 시각은 수동)", real(desc1 = "3~4시간 간격"),
        tableExpect(Exp.Read(2), Exp.Read(7), ExpSlots.Manual(ManualReason.IntervalHours), names = REAL_NAMES, manual = setOf(ManualReason.IntervalHours)),
    ),
    readsOk("T155", "V07 꼬리 '본인부담률 30%', '조제료 1,050'", real(tail = TAIL + listOf("본인부담률 30%", "조제료 1,050"))),
    readsOk("T156", "V08 복합제 이름 '테스트정 40/5밀리그램'", real(name1 = "테스트정 40/5밀리그램"), names = listOf("예시캡슐", "가상현탁액", "샘플서방정")),
    readsOk("T157", "V13 약국 줄 '☎ 00)000-0000' (머리글 앞)", real().let { listOf(it[0], "○○약국 ☎ 00)000-0000") + it.drop(2) }),
    readsOk("T158", "V14 기울기: 설명이 행과 합쳐짐 '어지러울 수 있음 [0.1g/1정] 1 2 7'", HEAD + SPLIT_H + listOf(
        "테스트정10밀리그램", "고혈압 약", "어지러울 수 있음 [0.1g/1정] 1 2 7",
        "예시캡슐", "혈압을 낮춥니다", "10mg [10mg/1정] 1 2 7",
        "가상현탁액", "고혈압 약", "어지러울 수 있음", "물과 함께", "[5mg/1정] 1 2 7",
        "샘플서방정", "혈압을 낮춥니다", "[2.5mg/1정] 1 2 7",
    ) + TAIL),
)

/** 8차 리뷰 A·R2(review8-table.md): 칸 공백이 사라진 `)1130`은 4자리 허용으로 설명하지 않고, 머리글 앞 `i`·`j`·`¡`+숫자도 깨진 행으로 본다. */
val TABLE_REVIEW8_FIXTURES: List<EnvelopeFixture> = listOf(
    broken("T159", "A01 실물 마지막 행 '[O.1g/1정] 1130'(1 1 30 공백 탈락)", realLast("[O.1g/1정] 1130"), REAL_NAMES),
    broken("T160", "A02 실물 마지막 행 '[O.1g/1정] 1114'", realLast("[O.1g/1정] 1114"), REAL_NAMES),
    broken("T161", "A06 둘째 약(설명 줄 없음) '[O.1g/1정] 1128'", nd2("[O.1g/1정] 1128"), NAMES),
    broken("T162", "A09 실물 마지막 행 '[O.1g/1정] 1130 매식후30분'", realLast("[O.1g/1정] 1130 매식후30분"), REAL_NAMES, AFTER30),
    broken("T163", "F01 '[O.1g/1정] 1114' 다음 줄 '분쇄하지 마세요'", realLastAfter("[O.1g/1정] 1114", "분쇄하지 마세요"), REAL_NAMES),
    broken("T164", "D01 머리글 위 '[O.1g/1정] i i 7 매식후'", HEAD + listOf("테스트정10밀리그램", "[O.1g/1정] i i 7 매식후") + SPLIT_H + listOf("예시캡슐", ROW2) + TAIL, NAMES, AFTER),
    broken("T165", "D05 머리글 위 'i i 7 식후30분'", HEAD + listOf("i i 7 식후30분") + SPLIT_H + listOf("예시캡슐", "혈압을 낮춥니다", ROW2) + TAIL, listOf("예시캡슐"), AFTER30),
    readsOk("T166", "V17 꼬리 '(2026)', '(17,640원)'", real(tail = TAIL + listOf("(2026)", "(17,640원)"))),
    readsOk("T167", "V19 꼬리 'www.○○.kr ☎000-0000-0000'", real(tail = TAIL + listOf("www.○○.kr  ☎000-0000-0000"))),
    readsOk("T168", "V20 약국 줄 'i-pharm 00)0000-0000'(머리글 앞)", real().let { listOf(it[0], "i-pharm 00)0000-0000") + it.drop(2) }),
)

private fun negative(id: String, note: String, lines: List<String>) =
    EnvelopeFixture(
        id, Family.NonEnvelope, note, lines,
        Expected(Reject, slots = null),
    )

/** 투약표로 읽히면 안 되는 사례. 전부 Reject(필수 신호 없음)이고 횟수·일수는 NotRead여야 한다. */
val TABLE_NEGATIVE_FIXTURES: List<EnvelopeFixture> = listOf(
    negative("TN01", "머리글 없는 숫자 행 '1 2 7'", HEAD + listOf("[0.1g/1정] 1 2 7") + TAIL),
    negative(
        "TN02", "영수증 표(품명 수량 단가 합계) — 숫자 셋 행",
        listOf("○○약국", "품명   수량   단가   합계", "비급여 항목", "1 2 7", "약제비 총액  17,640", "본인부담금  5,200"),
    ),
    negative("TN03", "머리글에 일수가 없음(투약량·횟수만)", HEAD + listOf("1회 투약량   일투여횟수", "[0.1g/1정] 1 2 7") + TAIL),
    negative("TN04", "머리글 단어 순서가 반대(일수·횟수·투약량) — 열 위치 모름", HEAD + listOf("총투약일수   일투여횟수   1회 투약량", "[0.1g/1정] 7 2 1")),
    negative("TN05", "머리글 뒤에 금액·날짜·사업자번호뿐", HEAD + listOf("1회 투약량   일투여횟수   총투약일수") + TAIL),
    negative("TN06", "머리글 뒤 행의 숫자가 4개", HEAD + listOf("1회 투약량   일투여횟수   총투약일수", "[0.1g/1정] 1 2 7 3")),
    negative("TN07", "행 끝이 쉼표·하이픈·소수점 숫자(금액·번호·날짜)", HEAD + listOf("1회 투약량   일투여횟수   총투약일수", "합계 1 2 5,200", "123-45-67890", "2026-11-30", "1 2 7.5")),
    negative("TN08", "숫자 사이 공백이 사라져 127로 읽힘 — 추측하지 않음", HEAD + listOf("1회 투약량   일투여횟수   총투약일수", "[0.1g/1정] 127")),
    negative("TN09", "표와 상관없는 줄 사이에 머리글 단어가 흩어짐", listOf("투약량 안내문", "1 2 7", "횟수 확인", "x", "y", "일수 합계", "1 2 7")),
)
