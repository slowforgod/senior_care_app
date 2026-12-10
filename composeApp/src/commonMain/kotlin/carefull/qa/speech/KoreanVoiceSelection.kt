package carefull.qa.speech

/** A system voice reduced to what the choice needs. [quality]: 1 default, 2 enhanced, 3 premium (AVSpeechSynthesisVoiceQuality). */
data class VoiceCandidate(val identifier: String, val language: String, val quality: Int)

/**
 * Korean voice choice (spec §10.6): only `ko-KR` voices, the best installed quality first, identifier as a
 * stable tie-break. Null means no Korean voice, so the answer is shown on screen only.
 */
fun selectKoreanVoice(candidates: List<VoiceCandidate>): VoiceCandidate? =
    candidates
        .filter { it.language.replace('_', '-').equals(KOREAN, ignoreCase = true) }
        .sortedWith(compareByDescending<VoiceCandidate> { it.quality }.thenBy { it.identifier })
        .firstOrNull()

const val KOREAN = "ko-KR"
