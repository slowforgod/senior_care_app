package carefull.qa.ui

import carefull.qa.history.QaTurn
import carefull.qa.history.StoredSegment
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * One entry of the 건강 질문 conversation. The list is generic on purpose: the daily check-in thread adds its
 * [SystemPrompt] (the app's question) and the user's reply as [UserQuestion] to this same list.
 */
@OptIn(ExperimentalTime::class)
sealed interface ChatMessage {
    val id: String
    val at: Instant?

    /** What the user asked (or replied). */
    data class UserQuestion(override val id: String, override val at: Instant?, val text: String) : ChatMessage

    /** The app's answer, with the per-sentence source labels. */
    data class AssistantAnswer(override val id: String, override val at: Instant?, val lines: List<ShownLine>) : ChatMessage

    /** A question the app itself asks (e.g. the morning/evening check-in); there is no source label. */
    data class SystemPrompt(override val id: String, override val at: Instant?, val text: String) : ChatMessage
}

/**
 * A stored turn as two messages, oldest first; a check-in exchange has the app's question in front as a third
 * ([ChatMessage.SystemPrompt]). Fixed notices are shown with the current qa-rules wording. An everyday check-in reply is
 * the relay's (or the device's fixed) sentence, not an answer from sources: it carries no label.
 */
@OptIn(ExperimentalTime::class)
fun QaTurn.toChatMessages(notices: QaNoticeTexts): List<ChatMessage> {
    val asked = prompt?.takeIf { origin != null }
    return listOfNotNull(
        asked?.let { ChatMessage.SystemPrompt("p-$id", createdAt, it) },
        ChatMessage.UserQuestion("q-$id", createdAt, question),
        ChatMessage.AssistantAnswer(
            "a-$id", createdAt,
            segments.map {
                when (it) {
                    is StoredSegment.Sourced -> ShownLine(it.text, it.sourceLabel, ShownLine.Kind.Sourced)
                    is StoredSegment.General -> ShownLine(it.text, if (checkinOnly) null else GENERAL_LABEL, ShownLine.Kind.General)
                    is StoredSegment.Fixed -> ShownLine(notices.text(it.noticeCode), null, ShownLine.Kind.Notice)
                }
            },
        ),
    )
}
