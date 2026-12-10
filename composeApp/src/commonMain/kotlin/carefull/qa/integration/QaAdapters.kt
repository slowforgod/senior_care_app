package carefull.qa.integration

import carefull.qa.history.QaInput
import carefull.qa.history.QaTurn
import carefull.qa.history.StoredSegment
import carefull.qa.llm.AnswerOutcome
import carefull.qa.model.RetrievedChunk
import carefull.qa.pipeline.Notice
import carefull.qa.pipeline.PipelineEvent
import carefull.qa.pipeline.PipelineLine
import carefull.qa.pipeline.QaPipeline
import carefull.qa.pipeline.QuestionPipeline
import carefull.qa.pipeline.StopReason
import carefull.qa.platform.AudioCapture
import carefull.qa.platform.MicrophonePermissionDeniedException
import carefull.qa.platform.PcmBuffer
import carefull.qa.platform.SpeechServiceUnavailableException
import carefull.qa.platform.SpeechToText
import carefull.qa.platform.TextToSpeech
import carefull.qa.platform.transcribeAndWipe
import carefull.qa.rules.FixedNotice
import carefull.qa.rules.HistoryTurn
import carefull.qa.rules.QaRules
import carefull.qa.speech.AnswerReadout
import carefull.qa.speech.QuestionInput
import carefull.qa.speech.SentenceSource
import carefull.qa.ui.AnswerLine
import carefull.qa.ui.QaAnswerEngine
import carefull.qa.ui.QaEvent
import carefull.qa.ui.QaNoticeTexts
import carefull.qa.ui.QaReadout
import carefull.qa.ui.QaReadoutFactory
import carefull.qa.ui.QaVoiceException
import carefull.qa.ui.QaVoiceInput
import carefull.qa.platform.SpeechGate
import carefull.qa.ui.RecordedAudio
import carefull.qa.ui.StopKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/*
 * Adapters from the M6 screen ports (qa/ui/QaPorts.kt) to the modules: M4 recording/STT, QaPipeline (M1+M2+M3),
 * M5 readout, M2 notice texts. No platform API here; the platform entry passes the concrete pieces in.
 */

/** S1 + S2 over M4. The PCM buffer is wiped by [transcribeAndWipe] on every path, or by [RecordedAudio.wipe]. */
class PipelineVoiceInput(private val capture: AudioCapture, private val stt: () -> SpeechToText) : QaVoiceInput {
    private class Audio(val pcm: PcmBuffer) : RecordedAudio {
        override fun wipe() = pcm.wipe()
    }

    override suspend fun requestPermission(): Boolean = capture.requestPermission()

    override suspend fun record(): RecordedAudio = try {
        Audio(capture.record())
    } catch (e: CancellationException) {
        throw e
    } catch (e: MicrophonePermissionDeniedException) {
        throw QaVoiceException("microphone permission denied", e)
    } catch (e: Exception) {
        throw QaVoiceException("recording failed", e)
    }

    override fun stopRecording() = capture.stop()

    override suspend fun transcribe(audio: RecordedAudio): String {
        val pcm = (audio as? Audio)?.pcm ?: run { audio.wipe(); throw QaVoiceException("foreign audio") }
        return try {
            // Off the main thread (the WAV encoding, or a model load for an on-device engine).
            // Nothing that was not clearly spoken may enter the pipeline (2026-12-02 현): silence or noise is never
            // sent for recognition, and a doubtful transcript or a known silence hallucination is dropped.
            if (!SpeechGate.hasSpeech(pcm)) throw QaVoiceException("no speech in recording")
            val engine = withContext(Dispatchers.Default) { stt() }
            val transcript = engine.transcribeAndWipe(pcm)
            SpeechGate.rejectReason(transcript)?.let { throw QaVoiceException("transcript rejected: $it") }
            transcript.text.trim()
        } catch (e: CancellationException) {
            pcm.wipe(); throw e
        } catch (e: SpeechServiceUnavailableException) {
            pcm.wipe(); throw QaVoiceException("speech service unavailable", e, serviceUnavailable = true)
        } catch (e: Exception) {
            pcm.wipe(); throw QaVoiceException("speech recognition failed", e)
        }
    }
}

/** Current wording of a stored notice code: M2 qa-rules, plus the three S11/S12 notices. */
class RulesNoticeTexts(private val rules: QaRules) : QaNoticeTexts {
    override fun text(code: String): String =
        QaPipeline.LLM_NOTICES[code]
            ?: FixedNotice.entries.firstOrNull { it.code == code }?.let { n ->
                if (n in QaRules.BP_NOTICES) rules.message(FixedNotice.DIAGNOSIS) else rules.message(n)
            }
            ?: rules.message(FixedNotice.CHECK_FAILED)
}

/**
 * QaAnswerEngine over a [QuestionPipeline] (default [carefull.qa.pipeline.RelayQaPipeline]; [QaPipeline] on the
 * device). [pipeline] is built in the background at start-up; a failed build means Q&A stays off and every question ends in the `unavailable` notice without any
 * network call (spec §3 S8 "번들 무결성 오류 → 질의응답 비활성").
 */
class PipelineAnswerEngine(
    private val rules: QaRules,
    private val pipeline: Deferred<QuestionPipeline>,
    private val bundleSha: () -> String,
    private val online: () -> Boolean,
) : QaAnswerEngine {
    override fun isOnline(): Boolean = online()
    override val rulesVersion: String get() = rules.version
    override val bundleSha256: String get() = bundleSha()

    override fun unavailableNotice() = AnswerLine.Notice(QaPipeline.UNAVAILABLE, QaPipeline.LLM_NOTICES.getValue(QaPipeline.UNAVAILABLE))

    override fun ask(question: String, recent: List<QaTurn>, turnId: String): Flow<QaEvent> = flow {
        val ready = try {
            pipeline.await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(QaEvent.Append(unavailableNotice()))
            emit(QaEvent.Finished(QaPipeline.UNAVAILABLE))
            return@flow
        }
        val history = recent.takeLast(2).map { turn -> HistoryTurn(turn.question, turn.segments.mapNotNull(::spokenText)) }
        val followUp = recent.lastOrNull()?.segments.orEmpty()
            .any { it is StoredSegment.Fixed && it.noticeCode == FixedNotice.DIAGNOSIS_SYMPTOM.code }
        ready.ask(question, history, followUp, turnId).collect { emit(map(it)) }
    }

    private fun spokenText(segment: StoredSegment): String? = when (segment) {
        is StoredSegment.Sourced -> segment.text
        is StoredSegment.General -> segment.text
        is StoredSegment.Fixed -> null
    }

    private fun map(event: PipelineEvent): QaEvent = when (event) {
        PipelineEvent.Checking -> QaEvent.Checking
        is PipelineEvent.Stopped -> QaEvent.Stopped(
            when (event.reason) {
                StopReason.EMPTY -> StopKind.EMPTY
                StopReason.EMERGENCY -> StopKind.EMERGENCY
                StopReason.REFUSED -> StopKind.REFUSED
                StopReason.OUT_OF_SCOPE -> StopKind.OUT_OF_SCOPE
            },
            event.notice?.let(::notice),
        )
        PipelineEvent.Retrieving -> QaEvent.Retrieving
        is PipelineEvent.Retrieved -> QaEvent.Retrieved(event.chunks.map { it.source.field ?: it.docId })
        is PipelineEvent.Append -> QaEvent.Append(
            when (val line = event.line) {
                is PipelineLine.Sourced -> AnswerLine.Sourced(line.text, line.chunks.map { it.chunkId }, sourceLabel(line.chunks))
                is PipelineLine.General -> AnswerLine.General(line.text, line.preface)
                is PipelineLine.Fixed -> notice(line.notice)
            },
        )
        is PipelineEvent.ReplaceAll -> QaEvent.ReplaceAll(notice(event.notice))
        is PipelineEvent.Finished -> QaEvent.Finished(outcomeCode(event.outcome))
    }

    private fun notice(n: Notice) = AnswerLine.Notice(n.code, n.text)

    companion object {
        /** `질병관리청 · <문서명> · <개정일>` (spec §9); the date is left out when the source has none. */
        fun sourceLabel(chunks: List<RetrievedChunk>): String {
            val source = chunks.firstOrNull()?.source ?: return "질병관리청"
            return listOfNotNull(source.publisher, source.title, source.updated).joinToString(" · ")
        }

        fun outcomeCode(outcome: AnswerOutcome) = outcome.name.lowercase()
    }
}

/** S13 over M5 [AnswerReadout] (adds the spoken source / general-knowledge preface when the model left it out). */
class AnswerReadoutFactory(private val tts: TextToSpeech) : QaReadoutFactory {
    override fun create(input: QaInput, readingEnabled: Boolean): QaReadout {
        val readout = AnswerReadout(tts, if (input == QaInput.VOICE) QuestionInput.VOICE else QuestionInput.TEXT, readingEnabled)
        return object : QaReadout {
            override val readsAutomatically get() = readout.readsAutomatically
            override val canRead get() = readout.canRead
            override val isSpeaking get() = readout.isSpeaking
            override fun accept(line: AnswerLine): String = when (line) {
                is AnswerLine.Sourced -> readout.accept(SentenceSource.SOURCED, line.text)
                is AnswerLine.General -> readout.accept(SentenceSource.GENERAL, line.text, line.preface)
                is AnswerLine.Notice -> readout.acceptFixed(line.text)
            }
            override fun acceptFixed(text: String, replaceAll: Boolean) = readout.acceptFixed(text, replaceAll)
            override fun readAll() = readout.readAll()
            override fun stop() = readout.stop()
        }
    }
}
