package carefull.qa.speech

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CloudTextToSpeechTest {
    private class FakePlayer : ClipPlayer {
        val played = mutableListOf<String>()
        var ends = mutableListOf<() -> Unit>()
        var stops = 0
        var playable = true
        override fun play(audio: ByteArray, rate: Float, onEnd: () -> Unit): Boolean {
            if (!playable) return false
            played += audio.decodeToString(); ends += onEnd; return true
        }
        override fun stop() { stops++ }
        fun finishCurrent() = ends.removeAt(0)()
    }

    private class FakeDevice : SentenceSpeaker {
        val spoken = mutableListOf<String>()
        val ends = mutableListOf<() -> Unit>()
        var stops = 0
        var available = true
        var closed = false
        override fun speakOne(text: String, onEnd: () -> Unit): Boolean {
            if (!available) return false
            spoken += text; ends += onEnd; return true
        }
        override fun stop() { stops++ }
        override fun close() { closed = true }
    }

    private class Fixture(scope: TestScope) {
        val requested = mutableListOf<String>()
        val gates = mutableMapOf<String, CompletableDeferred<Unit>>()
        val failing = mutableSetOf<String>()
        val player = FakePlayer()
        val device = FakeDevice()
        val tts = CloudTextToSpeech(
            synthesize = { text ->
                requested += text
                gates[text]?.await()
                if (text in failing) throw IllegalStateException("relay down")
                text.encodeToByteArray()
            },
            player = player,
            fallback = device,
            dispatcher = StandardTestDispatcher(scope.testScheduler),
        )
    }

    @Test
    fun sentencesPlayInOrderAndTheNextIsFetchedWhileOnePlays() = runTest {
        val f = Fixture(this)
        f.tts.speak("첫 문장."); f.tts.speak("둘째 문장.")
        advanceUntilIdle()
        assertEquals(listOf("첫 문장.", "둘째 문장."), f.requested, "both fetched up front")
        assertEquals(listOf("첫 문장."), f.player.played)
        assertTrue(f.tts.isSpeaking)
        f.player.finishCurrent(); advanceUntilIdle()
        assertEquals(listOf("첫 문장.", "둘째 문장."), f.player.played)
        f.player.finishCurrent(); advanceUntilIdle()
        assertFalse(f.tts.isSpeaking)
        assertTrue(f.device.spoken.isEmpty())
    }

    @Test
    fun aSentenceTheRelayCannotVoiceIsReadByTheDeviceVoiceInOrder() = runTest {
        val f = Fixture(this)
        f.failing += "둘째."
        f.tts.speak("첫째."); f.tts.speak("둘째."); f.tts.speak("셋째.")
        advanceUntilIdle()
        f.player.finishCurrent(); advanceUntilIdle()
        assertEquals(listOf("둘째."), f.device.spoken)
        assertEquals(listOf("첫째."), f.player.played, "third waits for the device sentence")
        f.device.ends.removeAt(0)(); advanceUntilIdle()
        assertEquals(listOf("첫째.", "셋째."), f.player.played)
    }

    @Test
    fun unplayableClipFallsBackAndNoVoiceAtAllSkipsTheSentence() = runTest {
        val f = Fixture(this)
        f.player.playable = false
        f.device.available = false
        f.tts.speak("하나."); f.tts.speak("둘.")
        advanceUntilIdle()
        assertFalse(f.tts.isSpeaking, "nothing can read: the queue drains instead of hanging")
    }

    @Test
    fun stopDropsTheRestAndCancelsFetchesAndANewAnswerStartsCleanly() = runTest {
        val f = Fixture(this)
        f.gates["둘."] = CompletableDeferred()
        f.tts.speak("하나."); f.tts.speak("둘."); f.tts.speak("셋.")
        advanceUntilIdle()
        f.tts.stop(); advanceUntilIdle()
        assertTrue(f.player.stops >= 1)
        assertFalse(f.tts.isSpeaking)
        f.player.finishCurrent() // a late end for the stopped clip is ignored
        advanceUntilIdle()
        assertEquals(listOf("하나."), f.player.played)

        f.tts.speak("새 답."); advanceUntilIdle()
        assertEquals(listOf("하나.", "새 답."), f.player.played)
    }

    @Test
    fun skipWhileFetchingMovesToTheNextSentence() = runTest {
        val f = Fixture(this)
        f.gates["느린."] = CompletableDeferred()
        f.tts.speak("느린."); f.tts.speak("다음.")
        advanceUntilIdle()
        assertTrue(f.player.played.isEmpty())
        f.tts.skip(); advanceUntilIdle()
        assertEquals(listOf("다음."), f.player.played)
    }

    @Test
    fun skipWhileTheDeviceReadsStopsItAndGoesOn() = runTest {
        val f = Fixture(this)
        f.failing += "기기."
        f.tts.speak("기기."); f.tts.speak("클라우드.")
        advanceUntilIdle()
        assertEquals(listOf("기기."), f.device.spoken)
        f.tts.skip(); advanceUntilIdle()
        assertEquals(1, f.device.stops)
        assertEquals(listOf("클라우드."), f.player.played)
    }

    @Test
    fun closeReleasesEverything() = runTest {
        val f = Fixture(this)
        f.tts.speak("하나."); advanceUntilIdle()
        f.tts.close()
        assertTrue(f.device.closed)
        assertFalse(f.tts.isAvailable)
        assertFalse(f.tts.speak("둘."))
    }
}
