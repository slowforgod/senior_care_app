package carefull.qa.rules

/**
 * S5 (spec §5.2): emergency expressions. A hit shows the fixed safety notice and the 119 button before anything
 * else. This only matches words; it never decides whether something is an emergency.
 */
class EmergencyDetector(private val patterns: List<EmergencyPattern>) {
    fun detect(question: NormalizedQuestion): EmergencyHit? =
        patterns.firstOrNull { it.regex.containsMatchIn(question.text) }?.let { EmergencyHit(it.id) }
}
