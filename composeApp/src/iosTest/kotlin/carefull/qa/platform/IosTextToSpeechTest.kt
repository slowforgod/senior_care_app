package carefull.qa.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Real AVSpeechSynthesizer bridge on the Intel Simulator (spec §10.6). Audio callbacks are not awaited. */
class IosTextToSpeechTest {
    @Test
    fun noKoreanVoiceIsScreenOnlyAndEveryCallIsANoOp() {
        val nonKorean = IosTextToSpeech.installedVoices().filter { !it.language.startsWith("ko") }
        val tts = IosTextToSpeech(voices = { nonKorean })
        assertFalse(tts.isAvailable)
        assertNull(tts.voiceIdentifier)
        assertFalse(tts.speak("혈압은 아침저녁으로 재세요."))
        tts.skip()
        tts.stop()
        assertFalse(tts.isSpeaking)
        tts.close()
        assertFalse(tts.isAvailable)
    }

    @Test
    fun emptyVoiceListIsScreenOnly() {
        val tts = IosTextToSpeech(voices = { emptyList() })
        assertFalse(tts.isAvailable)
        assertFalse(tts.speak("안녕하세요"))
    }

    @Test
    fun installedKoreanVoiceIsPickedAndCanBeQueuedAndStopped() {
        val korean = IosTextToSpeech.installedVoices().filter { it.language == "ko-KR" }
        val tts = IosTextToSpeech()
        if (korean.isEmpty()) {
            println("IosTextToSpeechTest: no ko-KR voice on this Simulator; screen-only path only")
            assertFalse(tts.isAvailable)
            return
        }
        println("IosTextToSpeechTest: ko-KR voice ${tts.voiceIdentifier} (installed: ${korean.map { "${it.identifier}/q${it.quality}" }})")
        assertTrue(tts.isAvailable)
        assertTrue(korean.any { it.identifier == tts.voiceIdentifier })
        assertEquals(korean.maxOf { it.quality }, korean.first { it.identifier == tts.voiceIdentifier }.quality)
        assertFalse(tts.speak("  "))
        assertTrue(tts.speak("혈압은 아침저녁으로 재세요."))
        assertTrue(tts.speak("짜게 드시지 마세요."))
        assertTrue(tts.isSpeaking)
        tts.stop()
        assertFalse(tts.isSpeaking)
        tts.close()
        assertFalse(tts.speak("닫힌 뒤"))
    }

    @Test
    fun rateIsClampedAndSlightlySlowerByDefault() {
        val tts = IosTextToSpeech(voices = { emptyList() })
        assertEquals(TextToSpeech.DEFAULT_RATE, tts.rate)
        tts.rate = 9f
        assertEquals(TextToSpeech.MAX_RATE, tts.rate)
        tts.rate = Float.NaN
        assertEquals(TextToSpeech.DEFAULT_RATE, tts.rate)
        assertTrue(IosTextToSpeech.platformRate(TextToSpeech.DEFAULT_RATE) < IosTextToSpeech.platformRate(1f))
    }
}
