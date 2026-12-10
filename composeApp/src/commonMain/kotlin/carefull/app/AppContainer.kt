package carefull.app

import carefull.core.time.AppClock
import carefull.data.CareMaintenance
import carefull.data.CareRepository
import carefull.feature.medication.alarm.MedicationAlarmCoordinator
import carefull.feature.medication.alarm.MedicationNotifier
import carefull.feature.medication.alarm.NoopMedicationNotifier
import carefull.data.memory.InMemoryCareStore
import carefull.data.sql.CommitDisposition
import carefull.data.sql.StorageUnavailableException
import carefull.domain.care.CareSnapshot
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.MutationResult
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.SaveScheduleCommand
import carefull.feature.medication.IdGenerator
import carefull.feature.medication.MedicationFlowViewModel
import carefull.platform.PersistenceFailure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** Which storage graph the app is composed with. A security failure never switches the graph silently. */
enum class GraphMode {
    /** The installed app: encrypted local database. The only graph an app entry point composes. */
    EncryptedDevice,

    /** Synthetic in-memory data for tests and explicit demos; no entry point selects it. */
    InMemoryDemo,
}

@OptIn(ExperimentalUuidApi::class)
object RandomIdGenerator : IdGenerator {
    override fun newId(): String = Uuid.random().toString()
}

/** Explicit composition root over the repository that was supplied; it never builds a store of its own. */
class AppContainer(
    val mode: GraphMode,
    val repository: CareRepository,
    clock: AppClock,
    ids: IdGenerator,
    scope: CoroutineScope,
    storageAvailable: Boolean = true,
    notifier: MedicationNotifier = NoopMedicationNotifier,
    log: (String) -> Unit = {},
    /** The saved check-in settings (device store); merged into the same notification plan as the doses. */
    checkinSettings: (suspend () -> carefull.checkin.CheckinSettings)? = null,
) {
    /** Null when the store cannot be used: nothing to keep in step, no requests to schedule. */
    val alarms: MedicationAlarmCoordinator? =
        if (storageAvailable) MedicationAlarmCoordinator(repository, repository as? CareMaintenance, notifier, clock, ids, log = log, checkin = checkinSettings) else null

    val medicationFlow = MedicationFlowViewModel(repository, clock, ids, scope, storageAvailable = storageAvailable, alarms = alarms)

    companion object {
        /** Tests and explicit demos only. */
        fun inMemoryDemo(clock: AppClock, ids: IdGenerator, scope: CoroutineScope) =
            AppContainer(GraphMode.InMemoryDemo, InMemoryCareStore(), clock, ids, scope)

        /** The device store could not be opened: same screen, every control disabled, nothing behind it. */
        fun unavailable(failure: PersistenceFailure, clock: AppClock, ids: IdGenerator, scope: CoroutineScope) =
            AppContainer(GraphMode.EncryptedDevice, UnavailableCareRepository(failure), clock, ids, scope, storageAvailable = false)
    }
}

/** Behind a failed open: an empty projection and writes that refuse. Not a store; it keeps nothing. */
internal class UnavailableCareRepository(private val failure: PersistenceFailure) : CareRepository {
    override fun observeSnapshot(): Flow<CareSnapshot> = flowOf(CareSnapshot.Empty)
    override suspend fun saveSchedule(command: SaveScheduleCommand): MutationResult = refuse()
    override suspend fun saveMealTimes(command: carefull.domain.care.SaveMealTimesCommand): MutationResult = refuse()
    override suspend fun recordResult(command: RecordResultCommand): MutationResult = refuse()
    override suspend fun deleteSchedule(command: carefull.domain.care.DeleteScheduleCommand): MutationResult = refuse()
    override suspend fun deleteAll(command: DeleteAllCommand): MutationResult = refuse()
    private fun refuse(): Nothing = throw StorageUnavailableException(failure, CommitDisposition.Unknown)
}
