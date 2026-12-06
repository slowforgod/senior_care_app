package carefull.qa.pipeline

import carefull.qa.llm.AnswerOutcome
import carefull.qa.llm.AskLine
import carefull.qa.llm.AskLineParser
import carefull.qa.llm.AskRequest
import carefull.qa.llm.LlmException
import carefull.qa.llm.RelayClient
import carefull.qa.llm.SourceChunk
import carefull.qa.llm.OutputChecker.Companion.refusalKind
import carefull.qa.model.FixedKind
import carefull.qa.model.RetrievedChunk
import carefull.qa.model.SourceMeta
import carefull.qa.rules.EmergencyDetector
import carefull.qa.rules.FixedNotice
import carefull.qa.rules.HistoryTurn
import carefull.qa.rules.Normalizer
import carefull.qa.rules.QaRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.transformWhile

/**
 * The default Q&A path since 2026-12-04: the relay's POST /v1/ask runs the refusal, scope and de-identification rules,
 * retrieval (bge-m3) and the S12 output checks, and sends only checked lines. The device keeps S4–S5: an empty
 * question and an emergency question end here without any network call, so the emergency notice and the 119 button
 * work offline. [QaPipeline] (on-device RAG and checks) stays in the code but is not wired by default.
 *
 * [userConditions] are sent only for retrieval scope (the relay never forwards them upstream). Fail-closed as
 * [carefull.qa.llm.LlmAnswerer]: a relay or network failure is `unavailable`, an unexpected line is `answer_blocked`,
 * a stream without `end` is `answer_incomplete`.
 */
class RelayQaPipeline(
    private val rules: QaRules,
    /** Null when no relay is configured: every non-empty, non-emergency question ends in `unavailable`. */
    private val relay: RelayClient?,
    private val userConditions: () -> Collection<String>,
    private val work: CoroutineDispatcher = Dispatchers.Default,
) : QuestionPipeline {
    private val normalizer = Normalizer(rules.normalize)
    private val emergency = EmergencyDetector(rules.emergency)
    private val notices = PipelineNotices(rules)

    override val rulesVersion: String get() = rules.version

    override fun ask(confirmedText: String, history: List<HistoryTurn>, symptomFollowUp: Boolean, turnId: String?): Flow<PipelineEvent> = flow {
        emit(PipelineEvent.Checking)
        // S4–S5 on the device, in TextRuleGate's order and failure handling.
        val question = try {
            normalizer.normalize(confirmedText)
        } catch (e: Exception) {
            emit(PipelineEvent.Stopped(StopReason.REFUSED, notices.of(FixedKind.CHECK_FAILED)))
            return@flow
        }
        if (question == null) {
            emit(PipelineEvent.Stopped(StopReason.EMPTY, null))
            return@flow
        }
        val isEmergency = try {
            emergency.detect(question) != null
        } catch (e: Exception) {
            true
        }
        if (isEmergency) {
            emit(PipelineEvent.Stopped(StopReason.EMERGENCY, notices.of(FixedNotice.EMERGENCY)))
            return@flow
        }
        if (relay == null) {
            emit(PipelineEvent.Append(PipelineLine.Fixed(notices.of(FixedKind.UNAVAILABLE))))
            emit(PipelineEvent.Finished(AnswerOutcome.UNAVAILABLE))
            return@flow
        }

        val request = AskRequest(
            question = confirmedText,
            history = history.map { carefull.qa.llm.HistoryTurn(it.question, it.answerSentences) },
            conditions = userConditions().toList(),
            symptomFollowUp = symptomFollowUp,
            turnId = turnId,
        )
        val parser = AskLineParser()
        var chunks: Map<String, RetrievedChunk>? = null
        var outcome: AnswerOutcome? = null
        var stopped = false
        var shown = 0

        suspend fun block() {
            emit(PipelineEvent.Append(PipelineLine.Fixed(notices.of(FixedKind.ANSWER_BLOCKED))))
            outcome = AnswerOutcome.BLOCKED
        }

        /** Emits the events for one line; false when the answer has ended. */
        suspend fun apply(line: AskLine): Boolean {
            val known = chunks
            when {
                // Before the sources: the gate stopped it. After them (S9 failed in the prompt, as QaPipeline) only
                // before any sentence.
                line is AskLine.Stop && shown == 0 && (known == null || line.reason == "refused") -> {
                    emit(PipelineEvent.Stopped(stopReason(line.reason), stopNotice(line)))
                    stopped = true
                }
                line is AskLine.Sources && known == null -> {
                    val retrieved = line.chunks.mapIndexed(::retrievedChunk)
                    chunks = retrieved.associateBy { it.chunkId }
                    emit(PipelineEvent.Retrieving)
                    emit(PipelineEvent.Retrieved(retrieved))
                }
                known == null -> block() // an answer line before the sources
                line is AskLine.Sourced -> {
                    val cited = line.ids.mapNotNull { known[it] }
                    if (cited.size != line.ids.size) {
                        block() // the relay only sends ids it retrieved
                    } else {
                        emit(PipelineEvent.Append(PipelineLine.Sourced(line.text, cited)))
                        shown++
                    }
                }
                line is AskLine.General -> {
                    // A symptom-detail answer has its own wording and no general-knowledge preface (QaPipeline).
                    emit(PipelineEvent.Append(PipelineLine.General(line.text, preface = !symptomFollowUp)))
                    shown++
                }
                line is AskLine.Refuse -> {
                    emit(PipelineEvent.ReplaceAll(notices.of(refusalKind(line.type))))
                    outcome = AnswerOutcome.REFUSED
                }
                line is AskLine.Notice && line.code == QaPipeline.ANSWER_INCOMPLETE -> {
                    emit(PipelineEvent.Append(PipelineLine.Fixed(notices.of(FixedKind.ANSWER_INCOMPLETE))))
                    outcome = AnswerOutcome.INCOMPLETE
                }
                line is AskLine.Notice -> {
                    emit(PipelineEvent.Append(PipelineLine.Fixed(notices.of(FixedKind.ANSWER_BLOCKED))))
                    outcome = AnswerOutcome.BLOCKED
                }
                line == AskLine.End -> if (shown == 0) block() else outcome = AnswerOutcome.COMPLETED
                else -> block() // malformed, a second sources/stop
            }
            return !stopped && outcome == null
        }

        try {
            relay.ask(request)
                .transformWhile<String, Unit> { delta ->
                    var go = true
                    for (line in parser.push(delta)) if (!apply(line)) { go = false; break }
                    go
                }
                .onCompletion { cause -> if (cause == null) parser.finish() }
                .collect {}
            if (stopped) return@flow
            if (outcome == null) {
                emit(PipelineEvent.Append(PipelineLine.Fixed(notices.of(FixedKind.ANSWER_INCOMPLETE))))
                outcome = AnswerOutcome.INCOMPLETE
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: LlmException) {
            if (stopped) return@flow
            if (outcome == null) {
                emit(PipelineEvent.Append(PipelineLine.Fixed(notices.of(FixedKind.UNAVAILABLE))))
                outcome = AnswerOutcome.UNAVAILABLE
            }
        } catch (e: Exception) {
            if (stopped) return@flow
            if (outcome == null) {
                emit(PipelineEvent.Append(PipelineLine.Fixed(notices.of(FixedKind.ANSWER_BLOCKED))))
                outcome = AnswerOutcome.BLOCKED
            }
        }
        emit(PipelineEvent.Finished(outcome))
    }.flowOn(work)

    private fun stopReason(reason: String) = when (reason) {
        "empty" -> StopReason.EMPTY
        "emergency" -> StopReason.EMERGENCY
        "out_of_scope" -> StopReason.OUT_OF_SCOPE
        else -> StopReason.REFUSED
    }

    /**
     * The relay's notice, kept only when its code is a qa-rules notice (its text carries a blood-pressure reading the
     * device no longer sees); anything else is `check_failed`. The `diagnosis_symptom` code is what marks the next
     * question as a symptom follow-up.
     */
    private fun stopNotice(stop: AskLine.Stop): Notice? {
        val n = stop.notice ?: return null
        return if (FixedNotice.entries.any { it.code == n.code }) Notice(n.code, n.text, n.ids) else notices.of(FixedKind.CHECK_FAILED)
    }

    private fun retrievedChunk(rank: Int, c: SourceChunk) = RetrievedChunk(
        chunkId = c.id,
        docId = c.id.substringBefore('#'),
        rank = rank + 1,
        score = 0.0, // ranking stays on the relay
        text = "", // the chunk text is used only on the relay
        source = SourceMeta(
            publisher = c.publisher,
            title = c.title,
            field = c.section,
            updated = c.updated,
            retrieved = "",
            license = c.license,
            noDerivatives = c.license == "KOGL-4",
        ),
    )

    companion object {
        /** Stored as the turn's `bundle_sha256`: the RAG data now lives on the relay. */
        const val BUNDLE_ID = "relay"
    }
}
