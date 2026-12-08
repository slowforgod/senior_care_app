package carefull.qa.ui

import carefull.checkin.CheckinSlot
import carefull.qa.llm.CheckinReplyRequest
import carefull.qa.llm.CheckinReplyResult
import kotlinx.datetime.LocalDate

/**
 * What the Q&A screen's view model needs for a morning/evening check-in answer (docs/checkin-plan.md §3-§4). Like the
 * other ports it is a thin adapter: the relay call, the on-device emergency words and the "answered today" record.
 */
interface QaCheckinPort {
    /** The fixed emergency notice when [text] has emergency words (checked on the device first, as for `/v1/ask`, so it works offline). */
    fun emergencyNotice(text: String): AnswerLine.Notice?

    /** Never throws (other than cancellation): any trouble is [CheckinReplyResult.Failed]. */
    suspend fun reply(request: CheckinReplyRequest): CheckinReplyResult

    /** The slot of that local day has its answer (saved or on screen): it is not asked again today. */
    suspend fun markAnswered(slot: CheckinSlot, localDate: LocalDate)
}
