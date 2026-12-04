package carefull.qa.integration

import carefull.qa.platform.AudioCapture
import carefull.qa.platform.PcmBuffer
import carefull.qa.platform.SpeechServiceUnavailableException
import carefull.qa.platform.SpeechToText
import carefull.qa.platform.SpeechToTextException
import carefull.qa.platform.Transcript
import carefull.qa.ui.QaVoiceException
import kotlinx.coroutines.test.runTest
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** S1+S2 adapter: an unreachable recognition service is told apart from "didn't catch that" (MVP §6.9.1). */
class PipelineVoiceInputTest {
    private fun spoken(): PcmBuffer {
        val n = PcmBuffer.SAMPLE_RATE
        return PcmBuffer(FloatArray(n) { i -> (0.3 * sin(2 * PI * 220 * i / PcmBuffer.SAMPLE_RATE)).toFloat() }, n)
    }

    private class Capture(val pcm: PcmBuffer) : AudioCapture {
        override suspend fun requestPermission() = true
        override suspend fun record() = pcm
        override fun stop() = Unit
    }

    private class Stt(val result: () -> Transcript) : SpeechToText {
        var calls = 0
        override suspend fun transcribe(pcm: PcmBuffer): Transcript { calls++; return result() }
        override fun close() = Unit
    }

    private suspend fun run(pcm: PcmBuffer, stt: Stt): String {
        val input = PipelineVoiceInput(Capture(pcm)) { stt }
        return input.transcribe(input.record())
    }

    @Test
    fun transcriptPassesThrough() = runTest {
        val pcm = spoken()
        assertEquals("혈압약은 언제 먹어요?", run(pcm, Stt { Transcript("혈압약은 언제 먹어요? ", 0f, 1000) }))
        assertTrue(pcm.isWiped)
    }

    @Test
    fun serviceUnavailableIsFlagged() = runTest {
        val pcm = spoken()
        val e = assertFailsWith<QaVoiceException> {
            run(pcm, Stt { throw SpeechServiceUnavailableException(SpeechServiceUnavailableException.Reason.NETWORK) })
        }
        assertTrue(e.serviceUnavailable)
        assertTrue(pcm.isWiped)
    }

    @Test
    fun recognitionFailureAndSilenceAreSayAgain() = runTest {
        val e = assertFailsWith<QaVoiceException> { run(spoken(), Stt { throw SpeechToTextException("decode") }) }
        assertFalse(e.serviceUnavailable)

        val silent = Stt { Transcript("감사합니다", 0f, 1000) }
        val quiet = PcmBuffer(FloatArray(PcmBuffer.SAMPLE_RATE), PcmBuffer.SAMPLE_RATE)
        assertFalse(assertFailsWith<QaVoiceException> { run(quiet, silent) }.serviceUnavailable)
        assertEquals(0, silent.calls, "silence is never sent")
    }
}
