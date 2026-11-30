package carefull.qa.llm

import carefull.qa.model.RetrievedChunk

enum class ChatRole(val wire: String) { SYSTEM("system"), USER("user"), ASSISTANT("assistant") }

data class ChatMessage(val role: ChatRole, val content: String)

/** Everything that leaves the device for one question (spec §2: only S11's body). */
data class LlmRequest(val messages: List<ChatMessage>)

/** One earlier exchange as stored on the device, before de-identification. */
data class HistoryTurn(val question: String, val answerSentences: List<String>)

/**
 * S9 port (spec §5.5). Implemented by qa/rules (M2). Must replace identifiers (name, phone, resident number, date,
 * address/hospital, email) and keep disease names. Throwing stops the request: nothing is sent (fail-closed).
 */
fun interface Deidentifier {
    fun deidentify(text: String): String
}

class DeidentificationFailed(cause: Throwable) : Exception("de-identification failed", cause)

/**
 * S10 (spec §7.3). Builds `[system, user]` where the user message carries [자료], [이전 대화], [질문].
 *
 * The registered condition, user id and device data are not parameters here, so they cannot reach the request.
 * Every piece of user text (question and each history line) goes through [deidentifier] inside this class, so a caller
 * cannot pass un-de-identified text by mistake. Retrieved chunks are bundle text and are not de-identified.
 */
class PromptBuilder(
    private val deidentifier: Deidentifier,
    private val systemPrompt: String = SystemPrompt.KO,
    private val historyTurns: Int = HISTORY_TURNS,
) {
    /**
     * [symptomDetail]: the question answers the app's symptom follow-up questions; a fixed `[상황]` line tells the
     * model so (system prompt rule 8). It carries no user text.
     */
    fun build(question: String, history: List<HistoryTurn>, chunks: List<RetrievedChunk>, symptomDetail: Boolean = false): LlmRequest {
        val user = buildString {
            append("[자료]\n")
            if (chunks.isEmpty()) append("(없음)\n")
            for (chunk in chunks) appendDoc(chunk)
            val recent = history.takeLast(historyTurns)
            if (recent.isNotEmpty()) {
                append("\n[이전 대화]\n")
                for (turn in recent) {
                    append("사용자: ").append(clean(turn.question)).append('\n')
                    append("도우미: ").append(clean(turn.answerSentences.joinToString(" "))).append('\n')
                }
            }
            if (symptomDetail) append("\n[상황]\n").append(SYMPTOM_DETAIL_SITUATION).append('\n')
            append("\n[질문]\n").append(clean(question))
        }
        return LlmRequest(listOf(ChatMessage(ChatRole.SYSTEM, systemPrompt), ChatMessage(ChatRole.USER, user)))
    }

    private fun clean(text: String): String {
        val deidentified = try {
            deidentifier.deidentify(text)
        } catch (e: Exception) {
            throw DeidentificationFailed(e)
        }
        return neutralizeMarkup(deidentified).replace(Regex("\\s*\\n\\s*"), " ").trim()
    }

    private fun StringBuilder.appendDoc(chunk: RetrievedChunk) {
        val s = chunk.source
        append("<doc id=\"").append(attr(chunk.chunkId))
        append("\" publisher=\"").append(attr(s.publisher))
        append("\" title=\"").append(attr(s.title))
        append("\" section=\"").append(attr(s.field ?: "미상"))
        append("\" updated=\"").append(attr(s.updated ?: "미상"))
        append("\">\n")
        append(neutralizeMarkup(chunk.text).trim()).append('\n')
        append("</doc>\n")
    }

    private fun attr(value: String) = value.replace(Regex("[\"<>\\n\\r]"), " ")

    /** Keeps document tags and section headers unforgeable from inside a chunk or the user's own words. */
    private fun neutralizeMarkup(text: String) = text
        .replace(Regex("</?\\s*doc\\b", RegexOption.IGNORE_CASE), "‹doc")
        .replace(Regex("\\[(자료|이전 대화|상황|질문)\\]"), "($1)")

    companion object {
        /** Spec §7.3 / MVP §11-13 (2026-11-25). */
        const val HISTORY_TURNS = 2

        const val SYMPTOM_DETAIL_SITUATION = "앱이 증상을 자세히 물었고, [질문]은 그에 대한 사용자의 대답이다."
    }
}
