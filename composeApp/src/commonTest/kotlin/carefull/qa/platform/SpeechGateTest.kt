package carefull.qa.platform

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpeechGateTest {
    private fun pcm(seconds: Double, amplitude: Float, voicedSeconds: Double = seconds): PcmBuffer {
        val n = (PcmBuffer.SAMPLE_RATE * seconds).toInt()
        val voiced = (PcmBuffer.SAMPLE_RATE * voicedSeconds).toInt()
        val data = FloatArray(n) { i -> if (i < voiced) (amplitude * sin(2 * PI * 220 * i / PcmBuffer.SAMPLE_RATE)).toFloat() else 0.0005f }
        return PcmBuffer(data, n)
    }

    private fun t(text: String, logProb: Float = -0.3f, noSpeech: Float = 0.05f) = Transcript(text, logProb, 2000, noSpeech)

    @Test
    fun silenceAndRoomNoiseNeverReachSpeechRecognition() {
        assertFalse(SpeechGate.hasSpeech(pcm(3.0, 0f)))
        assertFalse(SpeechGate.hasSpeech(pcm(3.0, 0.005f)), "quiet room hum below the speech level")
        assertFalse(SpeechGate.hasSpeech(pcm(3.0, 0.2f, voicedSeconds = 0.2)), "a click or a cough shorter than 0.3 s")
        assertTrue(SpeechGate.hasSpeech(pcm(3.0, 0.2f, voicedSeconds = 1.0)))
        assertEquals(1000, SpeechGate.voicedMs(pcm(3.0, 0.2f, voicedSeconds = 1.0)))
    }

    @Test
    fun wipedAudioHasNoSpeech() {
        val p = pcm(2.0, 0.2f)
        p.wipe()
        assertFalse(SpeechGate.hasSpeech(p))
    }

    @Test
    fun aClearQuestionPasses() {
        assertNull(SpeechGate.rejectReason(t("혈압약은 언제 먹어야 하나요?")))
        assertNull(SpeechGate.rejectReason(t("나트륨은 하루에 얼마나 먹어도 돼요")))
        assertNull(SpeechGate.rejectReason(t("고혈압에 좋은 운동이 뭐예요")))
    }

    @Test
    fun guessesAndHallucinationsAreRejected() {
        assertEquals("known_hallucination", SpeechGate.rejectReason(t("시청해 주셔서 감사합니다.")))
        assertEquals("known_hallucination", SpeechGate.rejectReason(t("구독과 좋아요 부탁드립니다!")))
        assertEquals("known_hallucination", SpeechGate.rejectReason(t("음...")))
        assertEquals("prompt_echo", SpeechGate.rejectReason(t("고혈압 혈압약 수축기 이완기 나트륨 칼륨 mmHg")))
        assertEquals("prompt_echo", SpeechGate.rejectReason(t("고혈압, 혈압약.")))
        assertEquals("no_hangul", SpeechGate.rejectReason(t("...")))
        assertEquals("no_hangul", SpeechGate.rejectReason(t("♪ ♪")))
        assertEquals("no_speech_prob", SpeechGate.rejectReason(t("혈압약은 언제 먹어요", noSpeech = 0.8f)))
        assertEquals("low_confidence", SpeechGate.rejectReason(t("혈압약은 언제 먹어요", logProb = -1.4f)))
        assertEquals("low_confidence", SpeechGate.rejectReason(t("혈압약은 언제 먹어요", logProb = Float.NaN)))
    }
}
