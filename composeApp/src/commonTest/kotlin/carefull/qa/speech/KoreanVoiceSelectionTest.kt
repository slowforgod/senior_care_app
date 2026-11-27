package carefull.qa.speech

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KoreanVoiceSelectionTest {
    @Test
    fun noKoreanVoiceMeansScreenOnly() {
        assertNull(selectKoreanVoice(emptyList()))
        assertNull(selectKoreanVoice(listOf(VoiceCandidate("en", "en-US", 3), VoiceCandidate("ja", "ja-JP", 2))))
    }

    @Test
    fun prefersTheBestKoreanQualityWithStableTieBreak() {
        val voices = listOf(
            VoiceCandidate("ko.b", "ko-KR", 1),
            VoiceCandidate("en.premium", "en-US", 3),
            VoiceCandidate("ko.enhanced.z", "ko-KR", 2),
            VoiceCandidate("ko.enhanced.a", "ko_KR", 2),
        )
        assertEquals("ko.enhanced.a", selectKoreanVoice(voices)?.identifier)
        assertEquals("ko.b", selectKoreanVoice(voices.take(2))?.identifier)
    }
}
