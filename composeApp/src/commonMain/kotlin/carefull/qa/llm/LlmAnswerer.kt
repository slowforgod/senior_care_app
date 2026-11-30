package carefull.qa.llm

import carefull.qa.model.AnswerSegment
import carefull.qa.model.FixedKind
import carefull.qa.model.RetrievedChunk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.transformWhile

/** What the screen/TTS layer receives for one answer. Only checked content is ever in here. */
sealed interface AnswerEvent {
    /** Append and read this segment. */
    data class Append(val segment: AnswerSegment) : AnswerEvent
    /** Remove everything shown for this answer, stop reading, and show only [notice]. */
    data class ReplaceAll(val notice: AnswerSegment.Fixed) : AnswerEvent
    /** Always the last event. */
    data class Finished(val outcome: AnswerOutcome) : AnswerEvent
}

enum class AnswerOutcome { COMPLETED, TRUNCATED, REFUSED, BLOCKED, INCOMPLETE, UNAVAILABLE }

/**
 * S11 + S12: streams one request through the relay, parses NDJSON lines and lets only checked segments out.
 * Every failure ends in a fixed notice and a non-COMPLETED outcome (fail-closed, spec §2, §8).
 */
class LlmAnswerer(
    private val relay: RelayClient,
    private val rules: AnswerTextRules = DefaultAnswerTextRules,
    /** S12 rule 3b sentence cap; the app passes 1 (2026-11-27 현: only the best sentence). */
    private val maxSentences: Int = 4,
) {
    /** [longer]: a symptom-detail answer (system prompt rule 8) may use [LONGER_SENTENCES] sentences. */
    fun answer(request: LlmRequest, chunks: List<RetrievedChunk>, longer: Boolean = false): Flow<AnswerEvent> = flow {
        val parser = SegmentParser()
        val checker = if (longer) {
            OutputChecker(chunks, rules, maxOf(maxSentences, LONGER_SENTENCES), LONGER_CHARS)
        } else {
            OutputChecker(chunks, rules, maxSentences)
        }
        var outcome: AnswerOutcome? = null
        var shown = 0

        suspend fun apply(raw: RawSegment): Boolean {
            val event: AnswerEvent? = when (val verdict = checker.check(raw)) {
                is Verdict.Emit -> AnswerEvent.Append(verdict.segment).also { shown++ }
                is Verdict.ReplaceAll -> AnswerEvent.ReplaceAll(verdict.notice).also { outcome = AnswerOutcome.REFUSED }
                is Verdict.Block -> AnswerEvent.Append(AnswerSegment.Fixed(FixedKind.ANSWER_BLOCKED)).also { outcome = AnswerOutcome.BLOCKED }
                Verdict.Truncate -> null.also { outcome = AnswerOutcome.TRUNCATED }
                Verdict.End -> if (shown == 0) {
                    // an answer with no sentence is not an answer
                    AnswerEvent.Append(AnswerSegment.Fixed(FixedKind.ANSWER_BLOCKED)).also { outcome = AnswerOutcome.BLOCKED }
                } else {
                    null.also { outcome = AnswerOutcome.COMPLETED }
                }
            }
            if (event != null) emit(event)
            return outcome == null
        }

        try {
            relay.stream(request)
                .transformWhile<String, Unit> { delta ->
                    var go = true
                    for (raw in parser.push(delta)) if (!apply(raw)) { go = false; break }
                    go
                }
                .onCompletion { cause -> if (cause == null && outcome == null) for (raw in parser.finish()) if (!apply(raw)) break }
                .collect {}
            if (outcome == null) {
                emit(AnswerEvent.Append(AnswerSegment.Fixed(FixedKind.ANSWER_INCOMPLETE)))
                outcome = AnswerOutcome.INCOMPLETE
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: LlmException) {
            if (outcome == null) {
                emit(AnswerEvent.Append(AnswerSegment.Fixed(FixedKind.UNAVAILABLE)))
                outcome = AnswerOutcome.UNAVAILABLE
            }
        } catch (e: Exception) {
            if (outcome == null) {
                emit(AnswerEvent.Append(AnswerSegment.Fixed(FixedKind.ANSWER_BLOCKED)))
                outcome = AnswerOutcome.BLOCKED
            }
        }
        emit(AnswerEvent.Finished(outcome!!))
    }

    companion object {
        const val LONGER_SENTENCES = 3
        const val LONGER_CHARS = 400
    }
}
