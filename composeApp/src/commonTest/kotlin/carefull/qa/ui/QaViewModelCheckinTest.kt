package carefull.qa.ui

import carefull.checkin.CheckinSlot
import carefull.checkin.CheckinTexts
import carefull.feature.medication.IdGenerator
import carefull.fixtures.FixedAppClock
import carefull.qa.history.InMemoryQaHistoryStore
import carefull.qa.history.QaHistoryStore
import carefull.qa.history.QaInput
import carefull.qa.history.QaTurn
import carefull.qa.history.StoredSegment
import carefull.qa.llm.CheckinReplyRequest
import carefull.qa.llm.CheckinReplyResult
import carefull.qa.llm.LlmFailureReason
import carefull.qa.llm.StopNotice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class QaViewModelCheckinTest {
    private val now = Instant.parse("2026-12-08T00:00:00Z") // 09:00 in Seoul
    private val clock = FixedAppClock(now)
    private val day = LocalDate(2026, 12, 8)
    private val slot = CheckinSlot.MORNING
    private val prompt = slot.prompt

    private class Ids : IdGenerator {
        private var n = 0
        override fun newId() = "00000000-0000-4000-8000-" + (++n).toString().padStart(12, '0')
    }

    private class NoVoice : QaVoiceInput {
        override suspend fun requestPermission() = true
        override suspend fun record(): RecordedAudio = awaitCancellation()
        override fun stopRecording() = Unit
        override suspend fun transcribe(audio: RecordedAudio): String = ""
    }

    private class FakeEngine : QaAnswerEngine {
        var online = true
        var events: (String) -> Flow<QaEvent> = { flow { emit(QaEvent.Finished("completed")) } }
        val asked = mutableListOf<Triple<String, List<QaTurn>, String>>()
        override fun isOnline() = online
        override val rulesVersion = "rules-1"
        override val bundleSha256 = "b".repeat(64)
        override fun unavailableNotice() = AnswerLine.Notice("unavailable", "지금은 답할 수 없어요.")
        override fun ask(question: String, recent: List<QaTurn>, turnId: String): Flow<QaEvent> {
            asked += Triple(question, recent, turnId)
            return events(question)
        }
    }

    private class FakeReadout : QaReadout {
        override val readsAutomatically = false
        override val canRead = false
        override val isSpeaking = false
        override fun accept(line: AnswerLine) = when (line) {
            is AnswerLine.General -> line.text
            is AnswerLine.Sourced -> line.text
            is AnswerLine.Notice -> line.text
        }
        override fun acceptFixed(text: String, replaceAll: Boolean) = text
        override fun readAll() = false
        override fun stop() = Unit
    }

    private class FakePort : QaCheckinPort {
        var emergency: AnswerLine.Notice? = null
        var result: CheckinReplyResult = CheckinReplyResult.Everyday(listOf("말씀해 주셔서 고마워요."))
        val requests = mutableListOf<CheckinReplyRequest>()
        val answered = mutableListOf<Pair<CheckinSlot, LocalDate>>()
        override fun emergencyNotice(text: String) = emergency
        override suspend fun reply(request: CheckinReplyRequest): CheckinReplyResult { requests += request; return result }
        override suspend fun markAnswered(slot: CheckinSlot, localDate: LocalDate) { answered += slot to localDate }
    }

    /** A store whose saves fail (a full disk, a locked store). */
    private class FailingSave(val inner: InMemoryQaHistoryStore) : QaHistoryStore by inner {
        override suspend fun saveTurn(turn: QaTurn, retrievedTopics: List<String>) = throw IllegalStateException("disk")
    }

    private class Fixture(val vm: QaViewModel, val engine: FakeEngine, val port: FakePort, val history: QaHistoryStore)

    private fun TestScope.fixture(history: QaHistoryStore = InMemoryQaHistoryStore()): Fixture {
        val engine = FakeEngine()
        val port = FakePort()
        val vm = QaViewModel(
            NoVoice(), engine, QaReadoutFactory { _, _ -> FakeReadout() }, history, clock, Ids(),
            CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob()), checkin = port,
        )
        return Fixture(vm, engine, port, history)
    }

    private fun Fixture.reply(text: String = "잘 잤어요") = vm.submitCheckinReply(slot, day, prompt, text)

    @Test
    fun everydayReplyShowsTheQuestionTheReplyAndTheAnswerAndSavesOneTurn() = runTest {
        val f = fixture()
        assertTrue(f.reply())
        val s = f.vm.state.value
        assertEquals(prompt, s.prompt)
        assertEquals("잘 잤어요", s.question)
        assertEquals(QaPhase.Done, s.phase)
        assertEquals(listOf(ShownLine("말씀해 주셔서 고마워요.", null, ShownLine.Kind.General)), s.lines, "no source-less AI label on the relay's own sentence")
        val turn = f.history.turns(now).single()
        assertEquals("checkin_morning", turn.origin)
        assertEquals(prompt, turn.prompt)
        assertEquals("잘 잤어요", turn.question)
        assertEquals(QaTurn.CHECKIN_OUTCOME, turn.outcome)
        assertEquals(listOf(StoredSegment.General("말씀해 주셔서 고마워요.")), turn.segments)
        assertEquals(listOf(slot to day), f.port.answered)
        assertEquals(turn.id, f.port.requests.single().turnId)
        assertTrue(f.engine.asked.isEmpty(), "an everyday reply never reaches the question pipeline")
    }

    @Test
    fun theThreadGetsThePromptBubbleThenTheReplyThenTheAnswerInOrder() = runTest {
        val f = fixture()
        f.reply()
        f.vm.onDraftChanged("혈압약은 언제 먹어요")
        f.vm.onSubmit()
        val thread = f.vm.state.value.thread
        assertEquals(3, thread.size)
        assertIs<ChatMessage.SystemPrompt>(thread[0])
        assertEquals(prompt, (thread[0] as ChatMessage.SystemPrompt).text)
        assertEquals("잘 잤어요", (thread[1] as ChatMessage.UserQuestion).text)
        assertEquals("말씀해 주셔서 고마워요.", (thread[2] as ChatMessage.AssistantAnswer).lines.single().text)
        assertTrue(thread[0].id.startsWith("p-") && thread[1].id.startsWith("q-") && thread[2].id.startsWith("a-"))
        assertNull(f.vm.state.value.prompt, "the next, ordinary question has no check-in prompt")
        // after a reload from the store the same three messages come back in the same order
        f.vm.refresh()
        assertEquals(thread.map { it.id }, f.vm.state.value.thread.map { it.id })
    }

    @Test
    fun aCheckinExchangeIsNotContextForTheNextQuestion() = runTest {
        val f = fixture()
        f.reply("머리가 조금 아파요")
        f.vm.onDraftChanged("혈압은 언제 재요")
        f.vm.onSubmit()
        val (question, recent, _) = f.engine.asked.single()
        assertEquals("혈압은 언제 재요", question)
        assertEquals(emptyList(), recent, "no medical answer is built on a check-in reply the user did not ask about")
    }

    @Test
    fun aReplyWithAQuestionGoesThroughTheAskPathUnderTheSameTurnIdAndIsContextAfterwards() = runTest {
        val f = fixture()
        f.port.result = CheckinReplyResult.RouteToAsk
        f.engine.events = { flow { emit(QaEvent.Append(AnswerLine.General("일반적인 설명이에요."))); emit(QaEvent.Finished("completed")) } }
        f.reply("어제부터 머리가 아픈데 약 먹어도 되나요?")
        val s = f.vm.state.value
        val request = f.port.requests.single()
        assertEquals("어제부터 머리가 아픈데 약 먹어도 되나요?", f.engine.asked.single().first, "the same text is asked")
        assertEquals(request.turnId, f.engine.asked.single().third, "same turn id for the relay's /v1/ask copy and the device copy")
        assertEquals(prompt, s.prompt)
        assertEquals(QaPhase.Done, s.phase)
        assertEquals("출처 없음 · AI가 만든 설명", s.lines.single().label, "an answer to a question keeps its label")
        val turn = f.history.turns(now).single()
        assertEquals(request.turnId, turn.id)
        assertEquals("completed", turn.outcome)
        assertEquals("checkin_morning", turn.origin)
        assertEquals(prompt, turn.prompt)
        assertEquals(listOf(slot to day), f.port.answered)
        assertFalse(turn.checkinOnly)

        f.vm.onDraftChanged("그럼 언제 먹어요")
        f.vm.onSubmit()
        assertEquals(listOf(request.turnId), f.engine.asked.last().second.map { it.id }, "the routed exchange is a real question: it is context")
    }

    @Test
    fun emergencyWordsOnTheDeviceStopBeforeAnyNetworkCall() = runTest {
        val f = fixture()
        f.port.emergency = AnswerLine.Notice("emergency", "지금 바로 119에 전화하세요.")
        f.reply("가슴이 쥐어짜듯 아파요")
        val s = f.vm.state.value
        assertEquals(QaPhase.Emergency, s.phase)
        assertEquals("지금 바로 119에 전화하세요.", s.lines.single().text)
        assertEquals(ShownLine.Kind.Notice, s.lines.single().kind)
        assertTrue(f.port.requests.isEmpty())
        val turn = f.history.turns(now).single()
        assertEquals("emergency", turn.outcome)
        assertEquals(listOf(StoredSegment.Fixed("emergency")), turn.segments)
        assertEquals("checkin_morning", turn.origin)
        assertTrue(turn.checkinOnly, "an emergency stop is not context either")
        assertEquals(listOf(slot to day), f.port.answered)
    }

    @Test
    fun theRelaysEmergencyStopShowsTheSameNotice() = runTest {
        val f = fixture()
        f.port.result = CheckinReplyResult.Emergency(StopNotice("emergency", "지금 바로 119에 전화하세요.", emptyList()))
        f.reply("숨이 안 쉬어져요")
        assertEquals(QaPhase.Emergency, f.vm.state.value.phase)
        assertEquals("지금 바로 119에 전화하세요.", f.vm.state.value.lines.single().text)
        assertEquals("emergency", f.history.turns(now).single().outcome)
    }

    @Test
    fun whenTheReplyCannotBeSentTheFixedLocalReplyIsShownAndTheTextIsKept() = runTest {
        for (reason in listOf(LlmFailureReason.NETWORK, LlmFailureReason.CONSENT_OUTDATED, LlmFailureReason.RATE_LIMITED, LlmFailureReason.UPSTREAM, LlmFailureReason.BAD_REQUEST)) {
            val f = fixture()
            f.port.result = CheckinReplyResult.Failed(reason)
            f.reply("어제보다 좋아요")
            val s = f.vm.state.value
            assertEquals(QaPhase.Done, s.phase, reason.name)
            assertEquals("어제보다 좋아요", s.question)
            assertEquals(listOf(CheckinTexts.LOCAL_REPLY), s.lines.map { it.text })
            assertEquals("말씀해 주셔서 고마워요. 기록해 둘게요.", CheckinTexts.LOCAL_REPLY)
            val turn = f.history.turns(now).single()
            assertEquals("어제보다 좋아요", turn.question)
            assertEquals(QaTurn.CHECKIN_OUTCOME, turn.outcome)
            assertEquals(listOf(slot to day), f.port.answered, "answered: not asked again today")
        }
    }

    @Test
    fun offlineAnswersLocallyWithoutCallingTheRelay() = runTest {
        val f = fixture()
        f.engine.online = false
        f.reply("괜찮아요")
        assertTrue(f.port.requests.isEmpty())
        assertEquals(listOf(CheckinTexts.LOCAL_REPLY), f.vm.state.value.lines.map { it.text })
        assertEquals("괜찮아요", f.history.turns(now).single().question)
    }

    @Test
    fun anEmptyOrBusyOrUnwiredReplyIsNotTaken() = runTest {
        val f = fixture()
        assertFalse(f.reply("   "))
        f.port.result = CheckinReplyResult.Failed(LlmFailureReason.NETWORK)
        // a question being asked right now
        f.engine.events = { flow { awaitCancellation() } }
        f.vm.onDraftChanged("질문")
        f.vm.onSubmit()
        assertTrue(f.vm.state.value.busy)
        assertFalse(f.reply("답"), "the popup keeps the text")
        assertTrue(f.port.requests.isEmpty())

        val bare = QaViewModel(NoVoice(), FakeEngine(), QaReadoutFactory { _, _ -> FakeReadout() }, InMemoryQaHistoryStore(), clock, Ids(), CoroutineScope(SupervisorJob()))
        assertFalse(bare.submitCheckinReply(slot, day, prompt, "답"), "no check-in port: nothing starts")
    }

    @Test
    fun anEmptyReplyAfterNormalisationLeavesNothingOnScreenAndDoesNotCountAsAnswered() = runTest {
        val f = fixture()
        f.port.result = CheckinReplyResult.Empty
        f.reply("...")
        val s = f.vm.state.value
        assertNull(s.question)
        assertNull(s.prompt)
        assertEquals(QaPhase.Idle, s.phase)
        assertTrue(f.port.answered.isEmpty())
        assertTrue(f.history.turns(now).isEmpty())
    }

    @Test
    fun cancelWhileSendingHandsTheTextBackToTheCheckinNotTheQuestionField() = runTest {
        val f = fixture()
        f.port.result = CheckinReplyResult.Failed(LlmFailureReason.NETWORK)
        val hang = object : QaCheckinPort by f.port {
            override suspend fun reply(request: CheckinReplyRequest): CheckinReplyResult = awaitCancellation()
        }
        val vm = QaViewModel(NoVoice(), f.engine, QaReadoutFactory { _, _ -> FakeReadout() }, f.history, clock, Ids(),
            CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob()), checkin = hang)
        val handedBack = mutableListOf<Triple<CheckinSlot, LocalDate, String>>()
        vm.onCheckinCancelled = { s, d, t -> handedBack += Triple(s, d, t) }
        assertTrue(vm.submitCheckinReply(slot, day, prompt, "조금 피곤해요"))
        assertEquals(QaPhase.Checking, vm.state.value.phase)
        vm.onCancel()
        assertEquals("", vm.state.value.draft, "a check-in answer never becomes an ordinary /v1/ask question")
        assertEquals(listOf(Triple(slot, day, "조금 피곤해요")), handedBack, "the check-in keeps the text as its draft")
        assertNull(vm.state.value.prompt)
        assertTrue(f.engine.asked.isEmpty())
    }

    // ---- deleted conversations and failed saves ----------------------------------------------------------------

    @Test
    fun aDeletedCheckinExchangeLeavesTheChatAndTheNextContext() = runTest {
        val f = fixture()
        f.port.result = CheckinReplyResult.RouteToAsk
        f.reply("약 먹어도 되나요?") // routed: a real question, context-eligible
        f.vm.onDraftChanged("또 질문")
        f.vm.onSubmit()
        assertEquals(1, f.engine.asked.last().second.size)
        val checkinTurnId = f.port.requests.single().turnId
        assertEquals(3, f.vm.state.value.thread.size)

        f.history.deleteTurn(checkinTurnId)
        f.vm.refresh()
        assertTrue(f.vm.state.value.thread.none { it.id.endsWith(checkinTurnId) }, "the deleted exchange (prompt, reply, answer) is gone from the chat")
        f.vm.onDraftChanged("세 번째 질문")
        f.vm.onSubmit()
        assertTrue(f.engine.asked.last().second.none { it.id == checkinTurnId }, "and out of the next question's context")
    }

    @Test
    fun aDeletedCheckinExchangeStillOnScreenIsRemovedFromIt() = runTest {
        val f = fixture()
        f.reply("괜찮아요")
        val id = f.port.requests.single().turnId
        f.history.deleteTurn(id)
        f.vm.refresh()
        val s = f.vm.state.value
        assertNull(s.question)
        assertNull(s.prompt)
        assertTrue(s.lines.isEmpty())
        assertTrue(s.thread.isEmpty())
    }

    @Test
    fun aFailedSaveStaysOnScreenForTheSessionAndMovesIntoTheThread() = runTest {
        val f = fixture(FailingSave(InMemoryQaHistoryStore()))
        f.reply("괜찮아요")
        assertEquals(QaMessage.HistorySaveFailed, f.vm.state.value.message)
        assertEquals("괜찮아요", f.vm.state.value.question)
        assertEquals(listOf(slot to day), f.port.answered, "the answer is on screen: not asked again today")
        f.vm.onDraftChanged("다음 질문")
        f.vm.onSubmit()
        f.vm.refresh()
        val thread = f.vm.state.value.thread
        assertEquals(3, thread.size, "the unsaved exchange is kept above the next question")
        assertIs<ChatMessage.SystemPrompt>(thread[0])
    }

    @Test
    fun storedCheckinTurnsAreRestoredWithTheirQuestionAndWithoutTheAiLabel() = runTest {
        val f = fixture()
        val store = f.history as InMemoryQaHistoryStore
        store.saveTurn(
            QaTurn(
                "00000000-0000-4000-8000-0000000000f1", now - 30.minutes, "허리가 좀 뻐근해요", QaInput.TEXT,
                listOf(StoredSegment.General("말씀해 주셔서 고마워요.")), QaTurn.CHECKIN_OUTCOME, "restored", "restored",
                origin = "checkin_night", prompt = CheckinSlot.NIGHT.prompt,
            ),
            emptyList(),
        )
        f.vm.refresh()
        val thread = f.vm.state.value.thread
        assertEquals(listOf("p-", "q-", "a-").map { it + "00000000-0000-4000-8000-0000000000f1" }, thread.map { it.id })
        assertEquals(CheckinSlot.NIGHT.prompt, (thread[0] as ChatMessage.SystemPrompt).text)
        assertNull((thread[2] as ChatMessage.AssistantAnswer).lines.single().label)
    }

    @Test
    fun oldRowsWithoutOriginAreOrdinaryTurns() = runTest {
        val old = QaTurn("t", now, "q", QaInput.TEXT, listOf(StoredSegment.General("a")), "completed", "r", "b")
        assertNull(old.origin)
        assertNull(old.prompt)
        assertFalse(old.checkinOnly)
        val f = fixture()
        (f.history as InMemoryQaHistoryStore).saveTurn(old, emptyList())
        f.vm.refresh()
        assertEquals(2, f.vm.state.value.thread.size, "no prompt bubble")
        assertEquals("출처 없음 · AI가 만든 설명", (f.vm.state.value.thread[1] as ChatMessage.AssistantAnswer).lines.single().label)
    }

    // ---- spoken question (tapped notification) ------------------------------------------------------------------

    private class ScriptedVoice(var permitted: Boolean = true, var heard: String = "잘 잤어요") : QaVoiceInput {
        private var recording: CompletableDeferred<Unit>? = null
        var wiped = 0
        override suspend fun requestPermission() = permitted
        override suspend fun record(): RecordedAudio {
            CompletableDeferred<Unit>().also { recording = it }.await()
            return object : RecordedAudio { override fun wipe() { wiped++ } }
        }
        /** Like the real one: no effect when nothing is recording. */
        override fun stopRecording() { recording?.complete(Unit); recording = null }
        override suspend fun transcribe(audio: RecordedAudio): String { audio.wipe(); return heard }
    }

    private class SpeakingReadout(val input: QaInput, val said: MutableList<Pair<QaInput, String>>) : QaReadout {
        override val readsAutomatically = input == QaInput.VOICE
        override val canRead = true
        override val isSpeaking = false
        override fun accept(line: AnswerLine) = ""
        override fun acceptFixed(text: String, replaceAll: Boolean): String { said += input to text; return text }
        override fun readAll() = true
        override fun stop() = Unit
    }

    private class VoiceFixture(val vm: QaViewModel, val voice: ScriptedVoice, val engine: FakeEngine, val port: FakePort, val history: InMemoryQaHistoryStore, val said: MutableList<Pair<QaInput, String>>)

    private fun TestScope.voiceFixture(voice: ScriptedVoice = ScriptedVoice()): VoiceFixture {
        val engine = FakeEngine()
        val port = FakePort()
        val history = InMemoryQaHistoryStore()
        val said = mutableListOf<Pair<QaInput, String>>()
        val vm = QaViewModel(
            voice, engine, QaReadoutFactory { input, _ -> SpeakingReadout(input, said) }, history, clock, Ids(),
            CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob()), checkin = port,
        )
        return VoiceFixture(vm, voice, engine, port, history, said)
    }

    @Test
    fun aSpokenQuestionIsSaidThenHeardAndTheAnswerGoesOnAsTheCheckinReply() = runTest {
        val f = voiceFixture()
        assertTrue(f.vm.startVoiceCheckin(slot, day, prompt))
        assertEquals(QaPhase.Recording, f.vm.state.value.phase)
        assertEquals(prompt, f.vm.state.value.prompt, "the question is on screen while the user answers")
        assertNull(f.vm.state.value.question)
        assertEquals(listOf(QaInput.VOICE to prompt), f.said, "the question is said aloud first")

        f.vm.onMicTapped() // 말하기 끝
        val s = f.vm.state.value
        assertEquals(QaPhase.Done, s.phase)
        assertEquals("잘 잤어요", s.question)
        assertEquals(prompt, s.prompt)
        assertTrue(f.voice.wiped >= 1, "the audio is wiped")
        assertEquals("잘 잤어요", f.port.requests.single().reply)
        assertEquals(QaInput.VOICE to "말씀해 주셔서 고마워요.", f.said.last(), "the reply is read aloud")
        val turn = f.history.turns(now).single()
        assertEquals(QaInput.VOICE, turn.input)
        assertEquals("checkin_morning", turn.origin)
        assertEquals(listOf(slot to day), f.port.answered)
    }

    @Test
    fun noMicrophoneOrNothingHeardHandsTheQuestionBackAsWritten() = runTest {
        val denied = voiceFixture(ScriptedVoice(permitted = false))
        val failed = mutableListOf<Pair<CheckinSlot, LocalDate>>()
        denied.vm.onCheckinVoiceFailed = { a, b -> failed += a to b }
        assertTrue(denied.vm.startVoiceCheckin(slot, day, prompt))
        assertEquals(listOf(slot to day), failed)
        assertEquals(QaPhase.Idle, denied.vm.state.value.phase)
        assertNull(denied.vm.state.value.prompt)
        assertTrue(denied.vm.state.value.textOnly)
        assertTrue(denied.said.isEmpty(), "nothing is said when the answer cannot be heard")

        val silent = voiceFixture(ScriptedVoice(heard = "  "))
        val failed2 = mutableListOf<Pair<CheckinSlot, LocalDate>>()
        silent.vm.onCheckinVoiceFailed = { a, b -> failed2 += a to b }
        silent.vm.startVoiceCheckin(slot, day, prompt)
        silent.vm.onMicTapped()
        assertEquals(listOf(slot to day), failed2)
        assertTrue(silent.voice.wiped >= 1)
        assertTrue(silent.port.requests.isEmpty())
        assertTrue(silent.history.turns(now).isEmpty(), "nothing is saved")
    }

    @Test
    fun offlineTheSpokenQuestionDoesNotStart() = runTest {
        val f = voiceFixture()
        f.engine.online = false
        assertFalse(f.vm.startVoiceCheckin(slot, day, prompt), "speech recognition needs the network: the written question opens")
        assertEquals(QaPhase.Idle, f.vm.state.value.phase)
    }

    @Test
    fun cancelWhileListeningHandsTheSlotBackWithNoText() = runTest {
        val f = voiceFixture()
        val back = mutableListOf<Triple<CheckinSlot, LocalDate, String>>()
        f.vm.onCheckinCancelled = { a, b, c -> back += Triple(a, b, c) }
        f.vm.startVoiceCheckin(slot, day, prompt)
        f.vm.onCancel()
        assertEquals(listOf(Triple(slot, day, "")), back)
        assertEquals(QaPhase.Idle, f.vm.state.value.phase)
        assertTrue(f.port.requests.isEmpty())
    }
}
