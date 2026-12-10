package carefull.qa.speech

/**
 * Turns a display sentence into what the voice reads (spec §9, §7.1): blood-pressure pairs as "140에 90",
 * ranges as "30에서 40", and units after a number as Korean words. Only the spoken copy changes; the screen
 * keeps the original sentence. Idempotent.
 */
object SpokenText {
    private val pressurePair = Regex("""(?<![\d/])(\d{2,3})\s*/\s*(\d{2,3})(?![\d/])""")
    private val range = Regex("""(\d)\s*[~～]\s*(\d)""")
    private val units = listOf(
        "mmHg" to "밀리미터 수은주",
        "kcal" to "킬로칼로리",
        "mg" to "밀리그램",
        "kg" to "킬로그램",
        "km" to "킬로미터",
        "cm" to "센티미터",
        "mL" to "밀리리터",
        "ml" to "밀리리터",
        "g" to "그램",
        "%" to "퍼센트",
    )
    private val unit = Regex("""(\d)\s*(${units.joinToString("|") { Regex.escape(it.first) }})(?![A-Za-z])""")
    private val unitWords = units.toMap()

    fun forSpeech(sentence: String): String =
        sentence
            .replace(pressurePair) { "${it.groupValues[1]}에 ${it.groupValues[2]}" }
            .replace(range) { "${it.groupValues[1]}에서 ${it.groupValues[2]}" }
            .replace(unit) { m -> m.groupValues[1] + unitWords.getValue(m.groupValues[2]) }
            .trim()
}
