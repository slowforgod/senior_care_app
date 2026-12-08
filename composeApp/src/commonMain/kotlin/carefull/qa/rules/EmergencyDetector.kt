package carefull.qa.rules

/**
 * S5 (spec §5.2): emergency expressions. A hit shows the fixed safety notice before anything
 * else. This only matches words; it never decides whether something is an emergency.
 * The first matching entry wins, so its order in text-rules.json decides which notice (119 or the self-harm reply) is shown.
 */
class EmergencyDetector(private val patterns: List<EmergencyPattern>) {
    fun detect(question: NormalizedQuestion): EmergencyHit? =
        patterns.firstOrNull { it.regex.containsMatchIn(question.text) }?.let { EmergencyHit(it.id, it.notice) }

    /** The notice for [question], or null. A detector failure counts as an emergency ([FixedNotice.EMERGENCY]). */
    fun noticeOrFailSafe(question: NormalizedQuestion): FixedNotice? = try {
        detect(question)?.notice
    } catch (e: Exception) {
        FixedNotice.EMERGENCY
    }
}
