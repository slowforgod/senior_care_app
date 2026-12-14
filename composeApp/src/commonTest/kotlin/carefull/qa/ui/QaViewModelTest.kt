package carefull.qa.ui

import carefull.feature.medication.IdGenerator
import carefull.fixtures.FixedAppClock
import carefull.qa.history.InMemoryQaHistoryStore
import carefull.qa.history.QaHistoryStore
import carefull.qa.history.QaInput
import carefull.qa.history.QaTurn
import carefull.qa.history.StoredSegment
import carefull.sync.SyncingQaHistoryStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class QaViewModelTest {
    private val now = Instant.parse("2026-11-27T03:00:00Z")
    private val clock = FixedAppClock(now)

    private class Ids : IdGenerator {
        private var n = 0
        override fun newId() = "turn-${++n}"
    }

    private class FakeAudio : RecordedAudio {
        var wiped = 0
        override fun wipe() { wiped++ }
    }

    private class FakeVoice : QaVoiceInput {
        var permission = true
        val audio = FakeAudio()
        var recordGate = CompletableDeferred<Unit>()
        var transcript: () -> String = { "혈압약은 언제 먹어요?" }
        var stops = 0
        override suspend fun requestPermission() = permission
        private var recording = false
        override suspend fun record(): RecordedAudio {
            recording = true
            try { recordGate.await() } finally { recording = false }
            recordGate = CompletableDeferred()
            return audio
        }
        // like AudioCapture.stop(): no effect when nothing is recording
        override fun stopRecording() { stops++; if (recording) recordGate.complete(Unit) }
        override suspend fun transcribe(audio: RecordedAudio): String = try { transcript() } finally { audio.wipe() }
    }

    private class FakeEngine : QaAnswerEngine {
        var online = true
        var events: (String) -> Flow<QaEvent> = { kotlinx.coroutines.flow.emptyFlow() }
        val asked = mutableListOf<Pair<String, List<QaTurn>>>()
        val turnIds = mutableListOf<String>()
        override fun isOnline() = online
        override val rulesVersion = "rules-1"
        override val bundleSha256 = "b".repeat(64)
        override fun unavailableNotice() = AnswerLine.Notice("unavailable", "지금은 답할 수 없어요.")
        override fun ask(question: String, recent: List<QaTurn>, turnId: String): Flow<QaEvent> { asked += question to recent; turnIds += turnId; return events(question) }
    }

    private fun flowOf(vararg e: QaEvent): Flow<QaEvent> = flow { e.forEach { emit(it) } }

    private class FakeReadout(override val readsAutomatically: Boolean) : QaReadout {
        val spoken = mutableListOf<String>()
        var stops = 0
        var generalSeen = false
        override val canRead = true
        /** What the speaker still has queued; [stop] empties it. */
        var speaking = false
        override val isSpeaking get() = speaking
        override fun accept(line: AnswerLine): String {
            val t = when (line) {
                is AnswerLine.General -> if (!generalSeen && !line.text.contains("AI")) "이건 AI의 일반적인 설명인데요, ${line.text}" else line.text
                is AnswerLine.Sourced -> line.text
                is AnswerLine.Notice -> line.text
            }
            if (line is AnswerLine.General) generalSeen = true
            if (readsAutomatically) spoken += t
            return t
        }
        override fun acceptFixed(text: String, replaceAll: Boolean): String { if (replaceAll) stops++; if (readsAutomatically) spoken += text; return text }
        override fun readAll() = true
        override fun stop() { stops++; speaking = false }
    }

    private class Readouts : QaReadoutFactory {
        val made = mutableListOf<Pair<QaInput, FakeReadout>>()
        /** New readouts start with speech still queued (the speaker is behind the text). */
        var speakingAtCreate = false
        override fun create(input: QaInput, readingEnabled: Boolean): QaReadout =
            FakeReadout(input == QaInput.VOICE && readingEnabled).also { it.speaking = speakingAtCreate; made += input to it }
    }

    private class Fixture(val vm: QaViewModel, val voice: FakeVoice, val engine: FakeEngine, val readouts: Readouts, val history: QaHistoryStore)

    private fun TestScope.fixture(history: QaHistoryStore = InMemoryQaHistoryStore()): Fixture {
        val voice = FakeVoice()
        val engine = FakeEngine()
        val readouts = Readouts()
        val vm = QaViewModel(voice, engine, readouts, history, clock, Ids(), CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob()))
        return Fixture(vm, voice, engine, readouts, history)
    }

    private val sourced = AnswerLine.Sourced("질병관리청 자료를 보면, 정해진 시간에 드세요.", listOf("kdca:6765#4"), "질병관리청 · 고혈압 · 2024-01-01")
    private val general = AnswerLine.General("꾸준히 드시는 게 중요해요.")

    @Test
    fun cancelOfferedWhileFinishedAnswerIsStillReadAndStopsOnlyTheReading() = runTest {
        val f = fixture()
        f.engine.events = { flowOf(QaEvent.Append(sourced), QaEvent.Append(general), QaEvent.Finished("completed")) }
        f.vm.onDraftChanged("혈압약은 언제 먹어요?")
        // a voice question reads automatically; the fake speaker keeps the queue going after Done
        f.readouts.speakingAtCreate = true
        f.vm.onSubmit()
        runCurrent()
        val before = f.vm.state.value
        assertEquals(QaPhase.Done, before.phase)
        assertTrue(before.speaking, "(a) Done while the speaker is still speaking: 취소 is available")
        val savedBefore = f.history.turns(now)

        f.vm.onStopReading()

        val after = f.vm.state.value
        assertEquals(1, f.readouts.made.single().second.stops, "(b) the speaker was stopped")
        assertFalse(after.speaking)
        assertEquals(QaPhase.Done, after.phase)
        assertEquals(before.lines, after.lines, "the answer text, labels and lines stay")
        assertEquals(before.question, after.question)
        assertEquals(savedBefore, f.history.turns(now), "the saved history is untouched")
    }

    @Test
    fun cancelIsNoLongerOfferedWhenReadingEndsByItself() = runTest {
        val f = fixture()
        f.engine.events = { flowOf(QaEvent.Append(sourced), QaEvent.Finished("completed")) }
        f.readouts.speakingAtCreate = true
        f.vm.onDraftChanged("혈압약은 언제 먹어요?")
        f.vm.onSubmit()
        runCurrent()
        assertTrue(f.vm.state.value.speaking)

        f.readouts.made.single().second.speaking = false // the last sentence ended
        advanceTimeBy(1_000)
        runCurrent()

        assertFalse(f.vm.state.value.speaking, "(c) reading ended by itself: 취소 is gone")
        assertEquals(QaPhase.Done, f.vm.state.value.phase)
    }

    @Test
    fun cancelIsNotOfferedAfterDoneWhenNothingIsBeingRead() = runTest {
        val f = fixture()
        f.engine.events = { flowOf(QaEvent.Append(sourced), QaEvent.Finished("completed")) }
        f.vm.onDraftChanged("혈압약은 언제 먹어요?")
        f.vm.onSubmit()
        runCurrent()
        assertFalse(f.vm.state.value.speaking)
    }

    @Test
    fun voiceQuestionGoesThroughEveryStateAndIsSavedOnce() = runTest {
        val f = fixture()
        val seen = mutableListOf<QaPhase>()
        f.engine.events = {
            flow {
                emit(QaEvent.Checking); seen += f.vm.state.value.phase
                emit(QaEvent.Retrieving); seen += f.vm.state.value.phase
                emit(QaEvent.Retrieved(listOf("약 일반", "약 일반", "측정"))); seen += f.vm.state.value.phase
                emit(QaEvent.Append(sourced)); seen += f.vm.state.value.phase
                emit(QaEvent.Append(general))
                emit(QaEvent.Finished("completed"))
            }
        }
        f.vm.onMicTapped()
        assertEquals(QaPhase.Recording, f.vm.state.value.phase)
        f.vm.onMicTapped() // second tap ends the recording
        advanceUntilIdle()
        assertTrue(f.voice.audio.wiped >= 1, "audio wiped after STT")
        assertEquals("혈압약은 언제 먹어요?", f.engine.asked.single().first, "the transcript is asked without a confirm step")
        assertEquals(listOf(QaPhase.Checking, QaPhase.Retrieving, QaPhase.Waiting, QaPhase.Answering), seen)
        val s = f.vm.state.value
        assertEquals(QaPhase.Done, s.phase)
        assertEquals(listOf("질병관리청 · 고혈압 · 2024-01-01", GENERAL_LABEL), s.lines.map { it.label })
        assertEquals("이건 AI의 일반적인 설명인데요, 꾸준히 드시는 게 중요해요.", s.lines[1].text, "the app adds the AI mention the model left out")
        val readout = f.readouts.made.single()
        assertEquals(QaInput.VOICE, readout.first)
        assertEquals(2, readout.second.spoken.size, "voice answers are read automatically")

        val saved = f.history.turns(now).single()
        assertEquals(f.engine.turnIds.single(), saved.id, "the relay is asked with the id the turn is saved under (cloud-history)")
        assertEquals("혈압약은 언제 먹어요?", saved.question)
        assertEquals("completed", saved.outcome)
        assertEquals(QaInput.VOICE, saved.input)
        assertEquals(listOf("kdca:6765#4"), (saved.segments[0] as StoredSegment.Sourced).chunkIds)
        assertEquals(listOf("약 일반" to 2L, "측정" to 1L), f.history.profile().topics.map { it.topic to it.count })
    }

    @Test
    fun voiceQuestionIsShownAndAskedWithoutConfirmStep() = runTest {
        val f = fixture()
        f.engine.events = { flowOf(QaEvent.Finished("completed")) }
        f.voice.transcript = { "  혈압약은 아침에 먹나요?  " }
        f.vm.onMicTapped(); f.vm.onMicTapped(); advanceUntilIdle()
        assertEquals("혈압약은 아침에 먹나요?", f.engine.asked.single().first)
        assertEquals("혈압약은 아침에 먹나요?", f.vm.state.value.question, "the heard question stays on screen")
        assertEquals(QaInput.VOICE, f.history.turns(now).single().input)
    }

    @Test
    fun blankTranscriptAsksNothingAndSaysAgain() = runTest {
        val f = fixture()
        f.voice.transcript = { "   " }
        f.vm.onMicTapped(); f.vm.onMicTapped(); advanceUntilIdle()
        assertTrue(f.engine.asked.isEmpty())
        assertEquals(QaPhase.Idle, f.vm.state.value.phase)
        assertEquals(QaMessage.SayAgain, f.vm.state.value.message)
    }

    @Test
    fun typedQuestionIsNotReadAutomatically() = runTest {
        val f = fixture()
        f.engine.events = { flowOf(QaEvent.Append(general), QaEvent.Finished("completed")) }
        f.vm.onDraftChanged("짜게 먹으면 안 되나요")
        f.vm.onSubmit(); advanceUntilIdle()
        val (input, readout) = f.readouts.made.single()
        assertEquals(QaInput.TEXT, input)
        assertTrue(readout.spoken.isEmpty())
        assertEquals(QaInput.TEXT, f.history.turns(now).single().input)
    }

    @Test
    fun refusalEmergencyAndScopeStopsAreFinalAndSavedWithTheirCode() = runTest {
        val cases = listOf(
            Triple(StopKind.REFUSED, QaPhase.Refused, "dose_change"),
            Triple(StopKind.EMERGENCY, QaPhase.Emergency, "emergency"),
            Triple(StopKind.OUT_OF_SCOPE, QaPhase.OutOfScope, "out_of_scope"),
        )
        for ((kind, phase, code) in cases) {
            val f = fixture()
            f.engine.events = { flowOf(QaEvent.Checking, QaEvent.Stopped(kind, AnswerLine.Notice(code, "안내 $code"))) }
            f.vm.onDraftChanged("질문"); f.vm.onSubmit(); advanceUntilIdle()
            val s = f.vm.state.value
            assertEquals(phase, s.phase)
            assertEquals(listOf("안내 $code"), s.lines.map { it.text })
            assertEquals(listOf<StoredSegment>(StoredSegment.Fixed(code)), f.history.turns(now).single().segments)
        }
    }

    @Test
    fun emptyQuestionAfterNormalizationReturnsToIdleWithoutSaving() = runTest {
        val f = fixture()
        f.engine.events = { flowOf(QaEvent.Checking, QaEvent.Stopped(StopKind.EMPTY, null)) }
        f.vm.onDraftChanged("…"); f.vm.onSubmit(); advanceUntilIdle()
        assertEquals(QaPhase.Idle, f.vm.state.value.phase)
        assertTrue(f.history.turns(now).isEmpty())
    }

    @Test
    fun replaceAllTakesEarlierSentencesAway() = runTest {
        val f = fixture()
        f.engine.events = {
            flowOf(QaEvent.Append(sourced), QaEvent.ReplaceAll(AnswerLine.Notice("diagnosis", "진단은 의사에게")), QaEvent.Finished("refused"))
        }
        f.vm.onDraftChanged("q"); f.vm.onSubmit(); advanceUntilIdle()
        assertEquals(listOf("진단은 의사에게"), f.vm.state.value.lines.map { it.text })
        assertEquals(QaPhase.Done, f.vm.state.value.phase)
    }

    @Test
    fun blockedAndUnavailableOutcomes() = runTest {
        val f = fixture()
        f.engine.events = { flowOf(QaEvent.Append(sourced), QaEvent.Append(AnswerLine.Notice("answer_blocked", "막힘")), QaEvent.Finished("blocked")) }
        f.vm.onDraftChanged("q"); f.vm.onSubmit(); advanceUntilIdle()
        assertEquals(QaPhase.Blocked, f.vm.state.value.phase)
        assertEquals(2, f.vm.state.value.lines.size, "earlier checked sentences stay")

        f.engine.events = { flowOf(QaEvent.Finished("unavailable")) }
        f.vm.onDraftChanged("q2"); f.vm.onSubmit(); advanceUntilIdle()
        assertEquals(QaPhase.Error, f.vm.state.value.phase)
        assertEquals(listOf("지금은 답할 수 없어요."), f.vm.state.value.lines.map { it.text })
    }

    @Test
    fun engineExceptionFailsClosedWithTheFixedNotice() = runTest {
        val f = fixture()
        f.engine.events = { flow { emit(QaEvent.Append(sourced)); throw IllegalStateException("boom") } }
        f.vm.onDraftChanged("q"); f.vm.onSubmit(); advanceUntilIdle()
        assertEquals(QaPhase.Error, f.vm.state.value.phase)
        assertEquals(listOf("지금은 답할 수 없어요."), f.vm.state.value.lines.map { it.text })
        assertEquals("unavailable", f.history.turns(now).single().outcome)
    }

    @Test
    fun offlineBlocksRecordingAndAsking() = runTest {
        val f = fixture()
        f.engine.online = false
        f.vm.onMicTapped()
        assertEquals(QaPhase.Idle, f.vm.state.value.phase)
        assertEquals(QaMessage.Offline, f.vm.state.value.message)
        f.vm.onDraftChanged("q"); f.vm.onSubmit(); advanceUntilIdle()
        assertTrue(f.engine.asked.isEmpty())
        assertEquals(QaPhase.Error, f.vm.state.value.phase)
    }

    @Test
    fun deniedMicrophoneSwitchesToTextOnly() = runTest {
        val f = fixture()
        f.voice.permission = false
        f.vm.onMicTapped(); advanceUntilIdle()
        assertEquals(QaPhase.Idle, f.vm.state.value.phase)
        assertTrue(f.vm.state.value.textOnly)
        assertEquals(QaMessage.MicDenied, f.vm.state.value.message)
    }

    @Test
    fun failedTranscriptionAsksAgainAndWipesAudio() = runTest {
        val f = fixture()
        f.voice.transcript = { throw QaVoiceException("empty") }
        f.vm.onMicTapped(); f.vm.onMicTapped(); advanceUntilIdle()
        assertEquals(QaPhase.Idle, f.vm.state.value.phase)
        assertEquals(QaMessage.SayAgain, f.vm.state.value.message)
        assertTrue(f.voice.audio.wiped >= 1)
    }

    @Test
    fun unreachableSpeechServiceSwitchesToTextInput() = runTest {
        val f = fixture()
        f.voice.transcript = { throw QaVoiceException("speech service unavailable", serviceUnavailable = true) }
        f.vm.onMicTapped(); f.vm.onMicTapped(); advanceUntilIdle()
        assertEquals(QaPhase.Idle, f.vm.state.value.phase)
        assertEquals(QaMessage.VoiceUnavailable, f.vm.state.value.message)
        assertTrue(f.voice.audio.wiped >= 1)
        assertTrue(f.engine.asked.isEmpty())
    }

    @Test
    fun cancelDuringRecordingStopsAndReturnsToIdle() = runTest {
        val f = fixture()
        f.vm.onMicTapped()
        f.vm.onCancel(); advanceUntilIdle()
        assertEquals(QaPhase.Idle, f.vm.state.value.phase)
        assertTrue(f.voice.stops >= 1)
        assertTrue(f.engine.asked.isEmpty())
    }

    @Test
    fun cancelWhileAnsweringStopsReadingAndSavesNothing() = runTest {
        val f = fixture()
        val more = Channel<QaEvent>()
        f.engine.events = { flow { emit(QaEvent.Append(sourced)); more.receiveAsFlow().collect { emit(it) }; awaitCancellation() } }
        f.vm.onMicTapped(); f.vm.onMicTapped(); advanceUntilIdle()
        assertEquals(QaPhase.Answering, f.vm.state.value.phase)
        f.vm.onCancel(); advanceUntilIdle()
        assertEquals(QaPhase.Idle, f.vm.state.value.phase)
        assertTrue(f.vm.state.value.lines.isEmpty())
        assertTrue(f.readouts.made.single().second.stops >= 1)
        assertTrue(f.history.turns(now).isEmpty())
    }

    @Test
    fun previousTwoTurnsOfTheSessionArePassedAsContext() = runTest {
        val f = fixture()
        f.engine.events = { flowOf(QaEvent.Append(general), QaEvent.Finished("completed")) }
        listOf("a", "b", "c", "d").forEach { q -> f.vm.onDraftChanged(q); f.vm.onSubmit(); advanceUntilIdle() }
        assertEquals(listOf("b", "c"), f.engine.asked.last().second.map { it.question })
    }

    @Test
    fun earlierTurnsAreLoadedIntoTheThreadOldestFirstAndNewestStaysOnScreen() = runTest {
        val store = InMemoryQaHistoryStore()
        fun turn(id: String, q: String, at: Instant) = QaTurn(id, at, q, QaInput.TEXT, listOf(StoredSegment.General("답 $q")), "completed", "r", "b")
        store.saveTurn(turn("t2", "둘째", now), emptyList())
        store.saveTurn(turn("t1", "첫째", now - kotlin.time.Duration.parse("1h")), emptyList())
        val f = fixture(store)
        advanceUntilIdle()
        val thread = f.vm.state.value.thread
        assertEquals(listOf("q-t1", "a-t1", "q-t2", "a-t2"), thread.map { it.id })
        assertEquals("첫째", (thread[0] as ChatMessage.UserQuestion).text)
        assertEquals(GENERAL_LABEL, (thread[1] as ChatMessage.AssistantAnswer).lines.single().label)

        // The next question moves the finished one up; refresh never shows the turn on screen twice.
        f.engine.events = { flowOf(QaEvent.Append(general), QaEvent.Finished("completed")) }
        f.vm.onDraftChanged("셋째"); f.vm.onSubmit(); advanceUntilIdle()
        assertEquals("셋째", f.vm.state.value.question)
        assertEquals(4, f.vm.state.value.thread.size)
        f.vm.refresh(); advanceUntilIdle()
        assertEquals(4, f.vm.state.value.thread.size, "the turn on screen is not in the thread")
        f.vm.onDraftChanged("넷째"); f.vm.onSubmit(); advanceUntilIdle()
        assertEquals(listOf("첫째", "둘째", "셋째"), f.vm.state.value.thread.filterIsInstance<ChatMessage.UserQuestion>().map { it.text })
        assertEquals("넷째", f.vm.state.value.question)
    }

    @Test
    fun deletedHistoryDisappearsFromTheThreadOnRefresh() = runTest {
        val f = fixture()
        f.engine.events = { flowOf(QaEvent.Append(general), QaEvent.Finished("completed")) }
        f.vm.onDraftChanged("a"); f.vm.onSubmit(); advanceUntilIdle()
        f.vm.onDraftChanged("b"); f.vm.onSubmit(); advanceUntilIdle()
        assertEquals(2, f.vm.state.value.thread.size)
        f.history.deleteAllTurns(now)
        f.vm.refresh(); advanceUntilIdle()
        assertTrue(f.vm.state.value.thread.isEmpty())
    }

    @Test
    fun deletedLastTurnLeavesTheScreenAndNeverReturnsInTheThread() = runTest {
        val f = fixture()
        f.engine.events = { flowOf(QaEvent.Append(general), QaEvent.Finished("completed")) }
        f.vm.onDraftChanged("X"); f.vm.onSubmit(); advanceUntilIdle()
        f.history.deleteAllTurns(now)
        f.vm.refresh(); advanceUntilIdle()
        assertNull(f.vm.state.value.question)
        assertTrue(f.vm.state.value.lines.isEmpty())
        f.vm.onDraftChanged("Y"); f.vm.onSubmit(); advanceUntilIdle()
        assertTrue(f.vm.state.value.thread.isEmpty(), "X is gone from the thread")
        assertEquals("Y", f.vm.state.value.question)
        assertEquals(emptyList(), f.engine.asked.last().second, "X is not passed as context either")
    }

    @Test
    fun deletedEarlierTurnsAreNotSentAsContext() = runTest {
        val f = fixture()
        f.engine.events = { flowOf(QaEvent.Append(general), QaEvent.Finished("completed")) }
        f.vm.onDraftChanged("X"); f.vm.onSubmit(); advanceUntilIdle()
        f.vm.onDraftChanged("Y"); f.vm.onSubmit(); advanceUntilIdle()
        f.history.deleteAllTurns(now)
        f.vm.refresh(); advanceUntilIdle()
        f.vm.onDraftChanged("Z"); f.vm.onSubmit(); advanceUntilIdle()
        assertEquals(emptyList(), f.engine.asked.last().second)
        assertTrue(f.vm.state.value.thread.isEmpty())
    }

    @Test
    fun saveFailureKeepsTheAnswerAndShowsTheNotice() = runTest {
        val failing = object : QaHistoryStore by InMemoryQaHistoryStore() {
            override suspend fun saveTurn(turn: QaTurn, retrievedTopics: List<String>) = throw IllegalStateException("disk")
        }
        val f = fixture(failing)
        f.engine.events = { flowOf(QaEvent.Append(sourced), QaEvent.Finished("completed")) }
        f.vm.onDraftChanged("q"); f.vm.onSubmit(); advanceUntilIdle()
        assertEquals(QaPhase.Done, f.vm.state.value.phase)
        assertEquals(1, f.vm.state.value.lines.size)
        assertEquals(QaMessage.HistorySaveFailed, f.vm.state.value.message)
    }

    @Test
    fun readingToggleOffStopsReadingAndNextVoiceAnswerIsSilent() = runTest {
        val f = fixture()
        f.engine.events = { flowOf(QaEvent.Append(general), QaEvent.Finished("completed")) }
        f.vm.onReadingEnabledChanged(false)
        f.vm.onMicTapped(); f.vm.onMicTapped(); advanceUntilIdle()
        assertFalse(f.readouts.made.single().second.readsAutomatically)
        assertNull(f.vm.state.value.message)
    }

    // ---- 대화 기록 모두 지우기 (현 2026-12-14) ----------------------------------------------------------------

    /** Counts deletes; wrapped in the production SyncingQaHistoryStore so the sync request is the real one. */
    private class CountingStore(private val inner: InMemoryQaHistoryStore = InMemoryQaHistoryStore()) : QaHistoryStore by inner {
        val deleteAllAt = mutableListOf<Instant>()
        var fail = false
        override suspend fun deleteAllTurns(now: Instant) {
            if (fail) throw IllegalStateException("disk")
            deleteAllAt += now
            inner.deleteAllTurns(now)
        }
    }

    @Test
    fun deleteAllAsksFirstThenDeletesEveryTurnUpToNowAndRequestsASync() = runTest {
        val store = CountingStore()
        var syncRequests = 0
        val f = fixture(SyncingQaHistoryStore(store) { syncRequests++ })
        f.engine.events = { flowOf(QaEvent.Append(general), QaEvent.Finished("completed")) }
        f.vm.onDraftChanged("a"); f.vm.onSubmit(); advanceUntilIdle()
        f.vm.onDraftChanged("b"); f.vm.onSubmit(); advanceUntilIdle()
        assertEquals(2, store.turns(now).size)

        f.vm.askDeleteAll()
        assertTrue(f.vm.state.value.confirmingDeleteAll)
        assertTrue(store.deleteAllAt.isEmpty() && syncRequests == 0, "nothing is deleted before 지우기")
        f.vm.confirmDeleteAll(); advanceUntilIdle()

        assertEquals(listOf(now), store.deleteAllAt, "one delete-all with the clock's now (the server cutoff)")
        assertEquals(1, syncRequests, "CloudSync is asked to send the server delete")
        assertTrue(store.turns(now).isEmpty())
        val s = f.vm.state.value
        assertFalse(s.confirmingDeleteAll)
        assertEquals(DeleteAllResult.Deleted, s.deleteAllResult)
        assertTrue(s.thread.isEmpty() && s.question == null && s.lines.isEmpty(), "the screen shows no conversation")
        f.vm.onDraftChanged("c"); f.vm.onSubmit(); advanceUntilIdle()
        assertEquals(emptyList(), f.engine.asked.last().second, "deleted turns are not sent as context")
        assertNull(f.vm.state.value.deleteAllResult, "the result goes with the next question")
    }

    @Test
    fun cancelDeletesNothing() = runTest {
        val store = CountingStore()
        val f = fixture(store)
        f.engine.events = { flowOf(QaEvent.Append(general), QaEvent.Finished("completed")) }
        f.vm.onDraftChanged("a"); f.vm.onSubmit(); advanceUntilIdle()
        f.vm.askDeleteAll()
        f.vm.cancelDeleteAll(); advanceUntilIdle()
        f.vm.confirmDeleteAll(); advanceUntilIdle() // a stray press after 취소 does nothing
        assertTrue(store.deleteAllAt.isEmpty())
        assertEquals(1, store.turns(now).size)
        assertFalse(f.vm.state.value.confirmingDeleteAll)
        assertNull(f.vm.state.value.deleteAllResult)
        assertEquals("a", f.vm.state.value.question)
    }

    @Test
    fun deleteAllIsNotOfferedWhileRecordingOrReadingAloud() = runTest {
        val store = CountingStore()
        val f = fixture(store)
        f.vm.onMicTapped()
        assertEquals(QaPhase.Recording, f.vm.state.value.phase)
        f.vm.askDeleteAll()
        assertFalse(f.vm.state.value.confirmingDeleteAll, "recording: not offered")
        f.vm.onMicTapped(); advanceUntilIdle()

        f.readouts.speakingAtCreate = true
        f.engine.events = { flowOf(QaEvent.Append(general), QaEvent.Finished("completed")) }
        f.vm.onDraftChanged("q"); f.vm.onSubmit(); runCurrent()
        f.vm.askDeleteAll()
        assertFalse(f.vm.state.value.confirmingDeleteAll, "reading aloud: not offered")
        assertTrue(store.deleteAllAt.isEmpty())
    }

    @Test
    fun aFailedDeleteAllIsReportedAndKeepsTheConversation() = runTest {
        val store = CountingStore().apply { fail = true }
        val f = fixture(store)
        f.engine.events = { flowOf(QaEvent.Append(general), QaEvent.Finished("completed")) }
        f.vm.onDraftChanged("a"); f.vm.onSubmit(); advanceUntilIdle()
        f.vm.askDeleteAll(); f.vm.confirmDeleteAll(); advanceUntilIdle()
        assertEquals(DeleteAllResult.Failed, f.vm.state.value.deleteAllResult)
        assertEquals("a", f.vm.state.value.question)
        assertEquals(1, store.turns(now).size)
    }

    @Test
    fun deleteAllWordingIsFixed() {
        assertEquals("건강 질문 대화 기록을 모두 지울까요? 지운 기록은 되돌릴 수 없어요.", DELETE_ALL_CONFIRM_TEXT)
        assertEquals("대화 기록을 모두 지웠어요.", deleteAllResultText(DeleteAllResult.Deleted))
        assertEquals("지우지 못했어요. 다시 눌러 주세요.", deleteAllResultText(DeleteAllResult.Failed))
    }
}
