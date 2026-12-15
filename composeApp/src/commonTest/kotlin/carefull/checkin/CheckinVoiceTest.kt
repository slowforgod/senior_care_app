package carefull.checkin

import carefull.fixtures.FixedAppClock
import carefull.qa.ui.QaVoiceException
import carefull.qa.ui.QaVoiceInput
import carefull.qa.ui.RecordedAudio
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
class CheckinVoiceTest {
    private class Audio : RecordedAudio {
        var wiped = 0
        override fun wipe() { wiped++ }
    }

    private class FakeVoice : QaVoiceInput {
        var permission = true
        var transcript: String = "머리가 아파요"
        var failure: Exception? = null
        val recording = CompletableDeferred<Unit>()
        val audio = Audio()
        var stops = 0
        override suspend fun requestPermission() = permission
        override suspend fun record(): RecordedAudio { recording.await(); return audio }
        override fun stopRecording() { stops++; recording.complete(Unit) }
        override suspend fun transcribe(audio: RecordedAudio): String { failure?.let { throw it }; return transcript }
    }

    private fun TestScope.controller(voice: FakeVoice?, online: Boolean = true, sent: MutableList<String> = mutableListOf()): CheckinController {
        val now = LocalDateTime(2026, 12, 8, 9, 0).toInstant(TimeZone.of("Asia/Seoul"))
        return CheckinController(
            InMemoryCheckinStore(), FixedAppClock(now), CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob()),
            consented = { true }, alarms = null, answer = { _, _, r -> sent += r; true }, voice = voice, isOnline = { online },
        )
    }

    private suspend fun CheckinController.open() { loadNow(); onForeground() }

    @Test
    fun spokenAnswerGoesIntoTheFieldAndIsNotSent() = runTest {
        val v = FakeVoice(); val sent = mutableListOf<String>()
        val c = controller(v, sent = sent); c.open()
        c.onDraftChanged("어제부터")
        c.onMicTapped()
        assertEquals(CheckinVoicePhase.Recording, c.state.value.voice)
        c.onMicTapped()
        assertEquals(CheckinVoicePhase.Idle, c.state.value.voice)
        assertEquals("어제부터 머리가 아파요", c.state.value.draft)
        assertEquals(1, v.audio.wiped)
        assertTrue(sent.isEmpty(), "the person reads it and presses 보내기")
    }

    @Test
    fun failuresKeepTheDraftAndOfferTyping() = runTest {
        val v = FakeVoice().apply { failure = QaVoiceException("x", serviceUnavailable = true) }
        val c = controller(v); c.open()
        c.onMicTapped(); c.onMicTapped()
        assertEquals(CheckinMessage.VoiceUnavailable, c.state.value.message)
        assertEquals("", c.state.value.draft)
        assertEquals(1, v.audio.wiped)

        val denied = FakeVoice().apply { permission = false }
        val d = controller(denied); d.open(); d.onMicTapped()
        assertEquals(CheckinMessage.MicDenied, d.state.value.message)
        assertEquals(false, d.state.value.voiceAvailable)

        val off = controller(FakeVoice(), online = false); off.open(); off.onMicTapped()
        assertEquals(CheckinMessage.Offline, off.state.value.message)
        assertEquals(CheckinVoicePhase.Idle, off.state.value.voice)
    }

    @Test
    fun closingTheQuestionWhileRecordingStopsIt() = runTest {
        val v = FakeVoice(); val c = controller(v); c.open()
        c.onMicTapped()
        c.later()
        assertEquals(1, v.stops)
        assertEquals(CheckinVoicePhase.Idle, c.state.value.voice)
        assertNull(c.state.value.popup)
        assertEquals("", c.state.value.draft)
    }

    @Test
    fun noVoiceWiredMeansNoMicButton() = runTest {
        val c = controller(null); c.open()
        assertEquals(false, c.state.value.voiceAvailable)
        c.onMicTapped()
        assertEquals(CheckinVoicePhase.Idle, c.state.value.voice)
    }
}
