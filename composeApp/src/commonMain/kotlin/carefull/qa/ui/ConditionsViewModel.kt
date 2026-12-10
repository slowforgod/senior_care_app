package carefull.qa.ui

import carefull.core.time.AppClock
import carefull.qa.history.QaHistoryStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile
import kotlin.time.ExperimentalTime

/** A condition the user can register. v1: hypertension only (2026-11-30, 현). */
data class ConditionOption(val code: String, val label: String)

/**
 * The registered conditions as the Q&A pipeline reads them (synchronously, on its worker thread). Only narrows
 * retrieval on the device; never part of the LLM request (T-LLM-1).
 */
class RegisteredConditions {
    @Volatile
    var codes: Set<String> = emptySet()
        internal set
}

enum class ConditionsMessage { Saved, SaveFailed, LoadFailed }

data class ConditionsUiState(
    val options: List<ConditionOption>,
    val selected: Set<String> = emptySet(),
    val loading: Boolean = true,
    val message: ConditionsMessage? = null,
)

/** "내 질환" screen: pick registered conditions; stored encrypted on the device (schema v3 `qa_condition`). */
@OptIn(ExperimentalTime::class)
class ConditionsViewModel(
    private val history: QaHistoryStore,
    private val registered: RegisteredConditions,
    private val clock: AppClock,
    private val scope: CoroutineScope,
    options: List<ConditionOption> = V1_OPTIONS,
) {
    private val known = options.map { it.code }.toSet()
    private val mutable = MutableStateFlow(ConditionsUiState(options))
    val state: StateFlow<ConditionsUiState> = mutable.asStateFlow()

    fun load() = scope.launch {
        try {
            val codes = history.conditions().filter { it in known }.toSet()
            registered.codes = codes
            mutable.update { it.copy(selected = codes, loading = false) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            mutable.update { it.copy(loading = false, message = ConditionsMessage.LoadFailed) }
        }
    }

    fun toggle(code: String) {
        if (code !in known || mutable.value.loading) return
        val next = mutable.value.selected.let { if (code in it) it - code else it + code }
        scope.launch {
            try {
                history.setConditions(next, clock.now())
                registered.codes = next
                mutable.update { it.copy(selected = next, message = ConditionsMessage.Saved) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutable.update { it.copy(message = ConditionsMessage.SaveFailed) }
            }
        }
    }

    companion object {
        val V1_OPTIONS = listOf(ConditionOption("hypertension", "고혈압"))
    }
}

fun conditionsMessageText(m: ConditionsMessage): String = when (m) {
    ConditionsMessage.Saved -> "저장했어요."
    ConditionsMessage.SaveFailed -> "저장하지 못했어요. 다시 눌러 주세요."
    ConditionsMessage.LoadFailed -> "등록한 질환을 불러오지 못했어요."
}
