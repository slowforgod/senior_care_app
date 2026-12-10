package carefull.domain.pill.fixtures

/**
 * 설계 T3 §6.3 변형. 기대값은 기본형과 같다. 순수 함수이며 결과가 기본형과 같으면(적용할 토큰 없음) 테스트가 그 사례를 건너뛴다.
 * 변형은 하나씩만 적용한다(조합하지 않음).
 */
enum class Variant {
    /** V1: 숫자-숫자 사이를 제외한 공백 제거 */
    NoSpaces,
    /** V2: 글자마다 공백(숫자 덩어리는 나누지 않음) — `1 일 3 회` */
    ExtraSpaces,
    /** V3: 숫자 바로 뒤 단위 앞에서 줄 끊기 — `1일 3` / `회 식후 30` / `분 3` / `일분` */
    LineSplit,
    /** V4: 숫자·영문·`:` 전각 */
    FullWidth,
    /** V5: 접두 `1일`(뒤에 횟수 숫자)을 `l일`/`I일`/`ㅣ일`로 */
    PrefixConfusion,
    /** V6: 숫자 뒤 `회`→`외`/`희`, `일분`→`일븐` */
    UnitConfusion,
    /** V7: 숫자 뒤 `ml`/`㎖`→`mL`/`㎖`/`mI` */
    MlConfusion,
    /** V8: 앞뒤에 가림 처리된 약국·환자 줄, 날짜, 금액 줄 추가 */
    NoiseLines;

    fun apply(lines: List<String>): List<String> = when (this) {
        NoSpaces -> lines.map(::removeSpacesExceptBetweenDigits)
        ExtraSpaces -> lines.map(::spaceEverySyllable)
        LineSplit -> lines.flatMap(::splitBeforeUnits)
        FullWidth -> lines.map(::toFullWidth)
        PrefixConfusion -> cycleReplace(lines, PREFIX, listOf("l일", "I일", "ㅣ일")) { "" }
        UnitConfusion -> cycleReplace(
            cycleReplace(lines, UNIT_HOE, listOf("외", "희")) { it.groupValues[1] },
            UNIT_ILBUN, listOf("일븐"),
        ) { it.groupValues[1] }
        MlConfusion -> cycleReplace(lines, ML, listOf("mL", "㎖", "mI")) { it.groupValues[1] }
        NoiseLines -> NOISE_HEAD + lines + NOISE_TAIL
    }

    private companion object {
        val PREFIX = Regex("(?<![0-9])1일(?=\\s*[0-9])")
        val UNIT_HOE = Regex("([0-9])회")
        val UNIT_ILBUN = Regex("([0-9])일분")
        val ML = Regex("([0-9])(ml|㎖)")
        val SPLIT_AFTER = Regex("[0-9](?=회|번|일분|일치|일간|분|시간|ml|㎖)")
        val NOISE_HEAD = listOf("○○약국  ☎ 000-0000-0000", "환자명: 홍○○ (만 00세)", "조제일자: 2026.12.09")
        val NOISE_TAIL = listOf("약제비 총액: ₩0", "12월 9일 조제 · 다음 방문 12월 16일")

        fun isDigit(c: Char) = c in '0'..'9' || c in '０'..'９'

        fun removeSpacesExceptBetweenDigits(s: String): String = buildString {
            s.forEachIndexed { i, c ->
                val keep = c != ' ' || (i > 0 && i < s.length - 1 && isDigit(s[i - 1]) && isDigit(s[i + 1]))
                if (keep) append(c)
            }
        }

        fun spaceEverySyllable(s: String): String = buildString {
            val chars = s.filter { it != ' ' }
            chars.forEachIndexed { i, c ->
                if (i > 0 && !(isDigit(chars[i - 1]) && isDigit(c))) append(' ')
                append(c)
            }
        }

        fun splitBeforeUnits(s: String): List<String> {
            val cuts = SPLIT_AFTER.findAll(s).map { it.range.last + 1 }.toList()
            val bounds = listOf(0) + cuts + s.length
            return bounds.zipWithNext { a, b -> s.substring(a, b).trim() }.filter { it.isNotEmpty() }
        }

        fun toFullWidth(s: String): String = s.map { c ->
            when (c) {
                in '0'..'9', in 'A'..'Z', in 'a'..'z', ':' -> c + 0xFEE0
                else -> c
            }
        }.joinToString("")

        /** [regex] 일치를 순환 치환. [keep]은 치환 앞에 남길 그룹(앞 숫자 등). 줄을 넘어 순번이 이어진다. */
        fun cycleReplace(lines: List<String>, regex: Regex, forms: List<String>, keep: (MatchResult) -> String): List<String> {
            var n = 0
            return lines.map { line -> regex.replace(line) { m -> keep(m) + forms[n++ % forms.size] } }
        }
    }
}
