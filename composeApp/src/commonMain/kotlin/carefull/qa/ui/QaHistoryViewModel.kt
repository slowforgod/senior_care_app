package carefull.qa.ui

import carefull.core.time.AppClock
import carefull.qa.history.QaHistoryStore
import carefull.qa.history.QaProfile
import carefull.qa.history.QaTurn
import carefull.qa.history.StoredSegment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime

enum class HistoryMessage { LoadFailed, DeleteFailed, Deleted }

data class HistoryUiState(
    val turns: List<HistoryTurnUi> = emptyList(),
    val profile: QaProfile = QaProfile.Empty,
    val loading: Boolean = true,
    val confirmingDeleteAll: Boolean = false,
    val message: HistoryMessage? = null,
)

data class HistoryTurnUi(val id: String, val turn: QaTurn, val lines: List<ShownLine>)

/**
 * Conversation history (7 days, spec §10.8) and the profile the user can see and clear. Fixed notices are shown with
 * the current qa-rules wording of their stored code.
 */
@OptIn(ExperimentalTime::class)
class QaHistoryViewModel(
    private val history: QaHistoryStore,
    private val notices: QaNoticeTexts,
    private val clock: AppClock,
    private val scope: CoroutineScope,
) {
    private val mutable = MutableStateFlow(HistoryUiState())
    val state: StateFlow<HistoryUiState> = mutable.asStateFlow()

    /** Purges expired turns now (app start) and then once every [period] while [scope] lives. */
    fun startRetention(period: Duration = 1.days): Job = scope.launch {
        while (isActive) {
            try {
                history.purgeExpired(clock.now())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // reads still hide expired turns; the next run retries
            }
            delay(period)
        }
    }

    fun refresh() = run { reload() }

    fun deleteTurn(id: String) = mutate { history.deleteTurn(id) }
    fun askDeleteAll() = mutable.update { it.copy(confirmingDeleteAll = true) }
    fun cancelDeleteAll() = mutable.update { it.copy(confirmingDeleteAll = false) }
    fun confirmDeleteAll() {
        mutable.update { it.copy(confirmingDeleteAll = false) }
        mutate { history.deleteAllTurns(clock.now()) }
    }
    fun deleteTopic(topic: String) = mutate { history.deleteTopic(topic) }
    fun deleteCitedChunk(chunkId: String) = mutate { history.deleteCitedChunk(chunkId) }
    fun clearProfile() = mutate { history.clearProfile() }
    fun onMessageShown() = mutable.update { it.copy(message = null) }

    private fun mutate(block: suspend () -> Unit) = run {
        try {
            block()
            mutable.update { it.copy(message = HistoryMessage.Deleted) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            mutable.update { it.copy(message = HistoryMessage.DeleteFailed) }
            return@run
        }
        reload()
    }

    private suspend fun reload() {
        try {
            val turns = history.turns(clock.now())
            val profile = history.profile()
            mutable.update { it.copy(turns = turns.map(::toUi), profile = profile, loading = false) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            mutable.update { it.copy(loading = false, message = HistoryMessage.LoadFailed) }
        }
    }

    private fun run(block: suspend () -> Unit) {
        scope.launch { block() }
    }

    private fun toUi(t: QaTurn) = HistoryTurnUi(
        t.id, t,
        t.segments.map {
            when (it) {
                is StoredSegment.Sourced -> ShownLine(it.text, it.sourceLabel, ShownLine.Kind.Sourced)
                is StoredSegment.General -> ShownLine(it.text, GENERAL_LABEL, ShownLine.Kind.General)
                is StoredSegment.Fixed -> ShownLine(notices.text(it.noticeCode), null, ShownLine.Kind.Notice)
            }
        },
    )
}
