package carefull.qa.pipeline

import carefull.qa.llm.AnswerEvent
import carefull.qa.llm.AnswerOutcome
import carefull.qa.llm.DeidentificationFailed
import carefull.qa.llm.LlmAnswerer
import carefull.qa.llm.PromptBuilder
import carefull.qa.model.AnswerSegment
import carefull.qa.model.FixedKind
import carefull.qa.model.RetrievedChunk
import carefull.qa.rules.FixedNotice
import carefull.qa.rules.GateResult
import carefull.qa.rules.HistoryTurn
import carefull.qa.rules.QaRules
import carefull.qa.rules.TextRuleGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/** S8 port: [carefull.qa.rag.Retriever.search] in the app, a fake in tests. Blocking; may throw. */
fun interface ChunkRetriever {
    fun search(question: String, userConditions: Collection<String>): List<RetrievedChunk>
}

/** A fixed notice as shown and stored: qa-rules [code] and its current [text]. */
data class Notice(val code: String, val text: String, val sourceChunkIds: List<String> = emptyList())

enum class StopReason { EMPTY, EMERGENCY, REFUSED, OUT_OF_SCOPE }

/** One shown sentence (already through S12). */
sealed interface PipelineLine {
    data class Sourced(val text: String, val chunks: List<RetrievedChunk>) : PipelineLine
    /** [preface]: see [carefull.qa.ui.AnswerLine.General]. */
    data class General(val text: String, val preface: Boolean = true) : PipelineLine
    data class Fixed(val notice: Notice) : PipelineLine
}

/** S4–S12 for one confirmed question. Exactly one terminal event ([Stopped] or [Finished]) ends the flow. */
sealed interface PipelineEvent {
    data object Checking : PipelineEvent
    /** Ended on the device, no external call. [notice] is null only for [StopReason.EMPTY]. */
    data class Stopped(val reason: StopReason, val notice: Notice?) : PipelineEvent
    data object Retrieving : PipelineEvent
    data class Retrieved(val chunks: List<RetrievedChunk>) : PipelineEvent
    data class Append(val line: PipelineLine) : PipelineEvent
    data class ReplaceAll(val notice: Notice) : PipelineEvent
    data class Finished(val outcome: AnswerOutcome) : PipelineEvent
}

/**
 * One confirmed question → [PipelineEvent]s. The default path is [RelayQaPipeline] (checks and retrieval on the relay,
 * 2026-12-04); [QaPipeline] is the on-device path, kept but no longer wired by default.
 */
interface QuestionPipeline {
    val rulesVersion: String

    /**
     * [symptomFollowUp]: the previous turn asked the symptom follow-up questions (see [TextRuleGate.evaluate]).
     * [turnId]: the id the turn will be saved under; the relay stores the answered turn under it for a signed-in user
     * (cloud-history, 7 days). The on-device path ignores it.
     */
    fun ask(confirmedText: String, history: List<HistoryTurn>, symptomFollowUp: Boolean = false, turnId: String? = null): Flow<PipelineEvent>
}

/** Notice codes and wording shared by both pipelines. */
class PipelineNotices(private val rules: QaRules) {
    /** M3's notice kinds as qa-rules codes; the three S11/S12 notices are worded in spec §3 and §8. */
    fun of(kind: FixedKind): Notice = when (kind) {
        FixedKind.REFUSE_DIAGNOSIS -> of(FixedNotice.DIAGNOSIS)
        FixedKind.REFUSE_DOSE_CHANGE -> of(FixedNotice.DOSE_CHANGE)
        FixedKind.REFUSE_PERSONAL_DEFICIENCY -> of(FixedNotice.PERSONAL_DEFICIENCY)
        FixedKind.REFUSE_DOCTOR_JUDGMENT -> of(FixedNotice.DOCTOR_JUDGMENT)
        FixedKind.CHECK_FAILED -> of(FixedNotice.CHECK_FAILED)
        FixedKind.OUT_OF_SCOPE -> of(FixedNotice.OUT_OF_SCOPE)
        FixedKind.ANSWER_BLOCKED -> llm(QaPipeline.ANSWER_BLOCKED)
        FixedKind.ANSWER_INCOMPLETE -> llm(QaPipeline.ANSWER_INCOMPLETE)
        FixedKind.UNAVAILABLE -> llm(QaPipeline.UNAVAILABLE)
    }

    fun of(n: FixedNotice): Notice = Notice(n.code, rules.message(n), rules.sources[n].orEmpty())

    private fun llm(code: String) = Notice(code, QaPipeline.LLM_NOTICES.getValue(code))
}

/**
 * S4 → S12 (spec §2): text rules (M2) → RAG on the device (M1) → prompt (M3, de-identified text only) → relay and
 * output checks (M3). The relay is reached only after [GateResult.Proceed] and a successful retrieval; every
 * failure before it ends without a network call (fail-closed). S1–S3 (recording, STT, confirmation) happen before
 * [ask]; S13–S14 (display, TTS, storage) consume its events.
 *
 * [userConditions] are the user's registered condition codes. They only narrow retrieval on the device and are
 * never passed to [PromptBuilder] (T-LLM-1). [work] runs the blocking classifier and Core ML calls.
 */
class QaPipeline(
    private val rules: QaRules,
    private val gate: TextRuleGate,
    private val retriever: ChunkRetriever,
    private val prompts: PromptBuilder,
    /** Null when no relay is configured: answerable questions end in `unavailable` after the on-device steps. */
    private val answerer: LlmAnswerer?,
    private val userConditions: () -> Collection<String>,
    private val knownConditions: Set<String>,
    private val work: CoroutineDispatcher = Dispatchers.Default,
) : QuestionPipeline {
    private val notices = PipelineNotices(rules)

    override val rulesVersion: String get() = rules.version

    override fun ask(confirmedText: String, history: List<HistoryTurn>, symptomFollowUp: Boolean, turnId: String?): Flow<PipelineEvent> = flow {
        emit(PipelineEvent.Checking)
        val gated = withContext(work) { gate.evaluate(confirmedText, history, symptomFollowUp) }
        val proceed = when (gated) {
            is GateResult.Proceed -> gated
            GateResult.Empty -> { emit(PipelineEvent.Stopped(StopReason.EMPTY, null)); return@flow }
            is GateResult.Emergency -> { emit(PipelineEvent.Stopped(StopReason.EMERGENCY, notice(gated))); return@flow }
            is GateResult.OutOfScope -> { emit(PipelineEvent.Stopped(StopReason.OUT_OF_SCOPE, notice(gated))); return@flow }
            is GateResult.Refused, GateResult.DeidentificationFailed -> {
                emit(PipelineEvent.Stopped(StopReason.REFUSED, notice(gated))); return@flow
            }
        }

        emit(PipelineEvent.Retrieving)
        val chunks = try {
            val conditions = userConditions().filter { it in knownConditions }
            withContext(work) { retriever.search(proceed.question.text, conditions) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(PipelineEvent.Append(PipelineLine.Fixed(notice(FixedKind.UNAVAILABLE))))
            emit(PipelineEvent.Finished(AnswerOutcome.UNAVAILABLE))
            return@flow
        }
        emit(PipelineEvent.Retrieved(chunks))

        val request = try {
            prompts.build(
                proceed.outboundQuestion.text,
                proceed.outboundHistory.turns.map { carefull.qa.llm.HistoryTurn(it.question, it.answerSentences) },
                chunks,
                proceed.symptomDetail,
            )
        } catch (e: DeidentificationFailed) {
            emit(PipelineEvent.Stopped(StopReason.REFUSED, notice(FixedKind.CHECK_FAILED)))
            return@flow
        }

        if (answerer == null) {
            emit(PipelineEvent.Append(PipelineLine.Fixed(notice(FixedKind.UNAVAILABLE))))
            emit(PipelineEvent.Finished(AnswerOutcome.UNAVAILABLE))
            return@flow
        }
        val byId = chunks.associateBy { it.chunkId }
        answerer.answer(request, chunks, longer = proceed.symptomDetail).collect { event ->
            when (event) {
                is AnswerEvent.Append -> emit(PipelineEvent.Append(line(event.segment, byId, preface = !proceed.symptomDetail)))
                is AnswerEvent.ReplaceAll -> emit(PipelineEvent.ReplaceAll(notice(event.notice.kind)))
                is AnswerEvent.Finished -> emit(PipelineEvent.Finished(event.outcome))
            }
        }
    }.flowOn(work)

    private fun line(segment: AnswerSegment, byId: Map<String, RetrievedChunk>, preface: Boolean): PipelineLine = when (segment) {
        is AnswerSegment.Sourced -> PipelineLine.Sourced(segment.text, segment.chunkIds.mapNotNull { byId[it] })
        is AnswerSegment.General -> PipelineLine.General(segment.text, preface)
        is AnswerSegment.Fixed -> PipelineLine.Fixed(notice(segment.kind))
    }

    private fun notice(result: GateResult): Notice {
        val fixed = result.notice ?: FixedNotice.CHECK_FAILED
        val reading = (result as? GateResult.Refused)?.reading
        val text = try {
            rules.message(fixed, reading)
        } catch (e: Exception) {
            rules.message(FixedNotice.CHECK_FAILED)
        }
        return Notice(fixed.code, text, rules.sources[fixed].orEmpty())
    }

    /** M3's notice kinds as qa-rules codes ([PipelineNotices.of]). */
    fun notice(kind: FixedKind): Notice = notices.of(kind)

    /** Current wording for a stored notice code (for showing old turns), or null if the code is unknown. */
    fun noticeText(code: String): String? =
        LLM_NOTICES[code] ?: FixedNotice.entries.firstOrNull { it.code == code && it !in QaRules.BP_NOTICES }?.let { rules.message(it) }

    companion object {
        const val ANSWER_BLOCKED = "answer_blocked"
        const val ANSWER_INCOMPLETE = "answer_incomplete"
        const val UNAVAILABLE = "unavailable"

        // TODO(M2 rules): move into qa-rules/refusal-messages.json once 현 reviews the notice wording.
        val LLM_NOTICES = mapOf(
            ANSWER_BLOCKED to "이 답은 안전 기준을 통과하지 못해 보여드리지 않아요.",
            ANSWER_INCOMPLETE to "답이 중간에 끊겼어요. 다시 물어봐 주세요.",
            UNAVAILABLE to "지금은 답할 수 없어요. 잠시 뒤에 다시 물어봐 주세요.",
        )
    }
}
