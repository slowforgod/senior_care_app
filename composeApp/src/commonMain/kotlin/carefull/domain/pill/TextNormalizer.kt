package carefull.domain.pill

/**
 * 설계 T3 §3.1 정규화. 결과는 비교용 문자열이다(원문은 바꾸지 않고 파서 밖으로 내보내지 않는다).
 *
 * 순서: [basic](전각→반각, 단위 기호, 구두점, 공백 하나로) → [correct](고정 토큰 OCR 교정) → [compact](숫자–숫자 사이를
 * 제외한 공백 제거). 교정을 compact보다 먼저 하는 것은 `5ml l일`처럼 공백이 토큰 경계를 알려 주는 동안 교정하기 위해서다.
 * 값 자리 문자는 교정하지 않는다: 교정은 앞이 실제 숫자인 단위 토큰과, 숫자 1이 고정 상수인 접두 `1일`(뒤에 횟수 숫자)에만.
 * NFC 정규화는 T4 adapter가 한다(commonMain에 표준 API 없음).
 */
object TextNormalizer {
    private val whitespace = Regex("\\s+")
    private val mlCase = Regex("mL|ML|Ml")

    // 고정 접두 `1일`(뒤에 횟수 숫자가 올 때만 — `l일분`의 1은 일수 값 자리라 교정하지 않는다).
    private val prefixLetter = Regex("(^|[^0-9A-Za-z])[lI|ㅣ]일(?= ?[0-9])")
    private val prefixSyllable = Regex("(^|[^0-9])1[윌읠](?= ?[0-9])")

    // 단위 토큰: 앞이 실제 숫자일 때만.
    private val unitHoe = Regex("([0-9]) ?(외|희|호l)")
    private val unitIlbun = Regex("([0-9]) ?(일 ?븐|일 ?푼|잃 ?분)")
    private val unitMl = Regex("([0-9]) ?(mI|m1(?![0-9])|rnl)")

    fun normalize(raw: String): String = compact(correct(basic(raw)))

    /** §3.1-1~3 + 공백을 하나로. */
    fun basic(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (c in raw) {
            when (c) {
                '　' -> sb.append(' ')
                in '！'..'～' -> sb.append(mapPunct(c - 0xFEE0))
                '㎖' -> sb.append("ml")
                '㎎' -> sb.append("mg")
                'ℓ' -> sb.append('l')
                else -> sb.append(mapPunct(c))
            }
        }
        val unified = mlCase.replace(sb.toString(), "ml")
        return whitespace.replace(unified, " ").trim()
    }

    private fun mapPunct(c: Char): Char = when (c) {
        '~', '∼', '〜', '–', '—' -> '-'
        '·', 'ㆍ', '•', '‧' -> ','
        '[', '【' -> '('
        ']', '】' -> ')'
        else -> c
    }

    /** §3.1-5 고정 토큰 교정(목록에 있는 것만). */
    fun correct(spaced: String): String {
        var s = prefixLetter.replace(spaced) { it.groupValues[1] + "1일" }
        s = prefixSyllable.replace(s) { it.groupValues[1] + "1일" }
        s = unitHoe.replace(s) { it.groupValues[1] + "회" }
        s = unitIlbun.replace(s) { it.groupValues[1] + "일분" }
        s = unitMl.replace(s) { it.groupValues[1] + "ml" }
        return s
    }

    /** §3.1-4: 숫자–숫자 사이 공백만 남긴다(`1 2일분`은 두 숫자인지 띄어 쓴 12인지 알 수 없어 그대로 둔다). */
    fun compact(spaced: String): String {
        val sb = StringBuilder(spaced.length)
        for (i in spaced.indices) {
            val c = spaced[i]
            if (c == ' ') {
                val betweenDigits = i > 0 && i < spaced.length - 1 && isDigit(spaced[i - 1]) && isDigit(spaced[i + 1])
                if (!betweenDigits) continue
            }
            sb.append(c)
        }
        return sb.toString()
    }

    internal fun isDigit(c: Char) = c in '0'..'9'
}
