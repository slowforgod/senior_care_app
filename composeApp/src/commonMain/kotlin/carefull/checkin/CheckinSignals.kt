package carefull.checkin

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Process-wide signal from the platform host (a tapped check-in notification), like `MedicationSignals`. */
object CheckinSignals {
    private val openFlow = MutableSharedFlow<CheckinSlot>(replay = 1, extraBufferCapacity = 1)

    /** A check-in notification was tapped: open that slot's question (replayed once for a cold start). */
    val openCheckin: SharedFlow<CheckinSlot> = openFlow.asSharedFlow()

    fun requestOpenCheckin(slot: CheckinSlot) { openFlow.tryEmit(slot) }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun consumeOpenCheckin() { openFlow.resetReplayCache() }
}
