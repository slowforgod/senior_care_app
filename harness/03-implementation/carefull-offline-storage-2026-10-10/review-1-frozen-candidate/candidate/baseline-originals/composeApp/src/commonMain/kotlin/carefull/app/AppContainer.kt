package carefull.app

import carefull.core.time.AppClock
import carefull.data.memory.InMemoryCareStore
import carefull.feature.medication.IdGenerator
import carefull.feature.medication.MedicationFlowViewModel
import kotlinx.coroutines.CoroutineScope
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** Which storage graph the app is composed with. A security failure never switches the graph silently. */
enum class GraphMode { InMemoryDemo }

@OptIn(ExperimentalUuidApi::class)
object RandomIdGenerator : IdGenerator {
    override fun newId(): String = Uuid.random().toString()
}

/** Explicit composition root. The default Simulator flow is the synthetic in-memory graph. */
class AppContainer(val mode: GraphMode, clock: AppClock, ids: IdGenerator, scope: CoroutineScope) {
    val store = InMemoryCareStore()
    val medicationFlow = MedicationFlowViewModel(store, clock, ids, scope)
}
