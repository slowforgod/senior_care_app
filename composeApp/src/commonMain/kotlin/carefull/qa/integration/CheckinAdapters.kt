package carefull.qa.integration

import carefull.checkin.CheckinDayState
import carefull.checkin.CheckinSlot
import carefull.checkin.CheckinStore
import carefull.qa.llm.CheckinReplyClient
import carefull.qa.llm.CheckinReplyRequest
import carefull.qa.llm.CheckinReplyResult
import carefull.qa.llm.LlmFailureReason
import carefull.qa.rules.EmergencyDetector
import carefull.qa.rules.FixedNotice
import carefull.qa.rules.Normalizer
import carefull.qa.rules.QaRules
import carefull.qa.ui.AnswerLine
import carefull.qa.ui.QaCheckinPort
import kotlinx.datetime.LocalDate

/**
 * [QaCheckinPort] over the relay's POST /v1/checkin/reply, the device's emergency words (the same detector and fixed
 * notice as `/v1/ask`, in the same fail-safe way: a detector error counts as an emergency) and the check-in store.
 * [client] is null when no relay is configured: every reply is then answered locally by the view model.
 */
class RelayCheckinPort(
    rules: QaRules,
    private val client: CheckinReplyClient?,
    private val store: CheckinStore?,
) : QaCheckinPort {
    private val normalizer = Normalizer(rules.normalize)
    private val emergency = EmergencyDetector(rules.emergency)
    private val emergencyNotice = AnswerLine.Notice(FixedNotice.EMERGENCY.code, rules.message(FixedNotice.EMERGENCY))

    override fun emergencyNotice(text: String): AnswerLine.Notice? {
        val normalized = try {
            normalizer.normalize(text)
        } catch (e: Exception) {
            return null // the relay checks again; nothing is stored or answered from here
        } ?: return null
        val found = try {
            emergency.detect(normalized) != null
        } catch (e: Exception) {
            true
        }
        return if (found) emergencyNotice else null
    }

    override suspend fun reply(request: CheckinReplyRequest): CheckinReplyResult =
        client?.reply(request) ?: CheckinReplyResult.Failed(LlmFailureReason.UNAUTHORIZED)

    override suspend fun markAnswered(slot: CheckinSlot, localDate: LocalDate) {
        store?.markDay(localDate, slot, CheckinDayState.Answered)
    }
}
