package carefull.qa.integration

import carefull.qa.pipeline.QuestionPipeline
import carefull.qa.platform.AudioCapture
import carefull.qa.platform.PcmBuffer
import carefull.qa.rules.QaRules
import carefull.qa.speech.FakeTextToSpeech
import carefull.qa.ui.RegisteredConditions
import kotlinx.coroutines.CompletableDeferred
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QaPlatformForgetUserTest {
    private class StopCountingCapture : AudioCapture {
        var stops = 0
        override suspend fun requestPermission() = true
        override suspend fun record(): PcmBuffer = error("not recording in this test")
        override fun stop() { stops++ }
    }

    @Test
    fun forgetUserDropsConditionCodesAndStopsSpeechAndRecording() {
        val tts = FakeTextToSpeech()
        val capture = StopCountingCapture()
        val conditions = RegisteredConditions().apply { codes = setOf("hypertension") }
        val platform = QaPlatform(
            rules = QaRules.bundled(),
            pipeline = CompletableDeferred<QuestionPipeline>(),
            bundleSha = { "" },
            online = { true },
            capture = capture,
            stt = { error("unused") },
            tts = tts,
            conditions = conditions,
        )
        tts.speak("이전 사용자의 답을 읽는 중")

        platform.forgetUser()

        assertTrue(conditions.codes.isEmpty(), "the next user's questions carry no previous condition")
        assertEquals(1, tts.stops)
        assertTrue(tts.spoken.isEmpty())
        assertEquals(1, capture.stops)
    }
}
